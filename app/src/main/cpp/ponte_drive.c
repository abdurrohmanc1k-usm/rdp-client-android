/*
 * CapivaRDP: drive redirection for folders the user picked with the storage access framework.
 *
 * FreeRDP's drive channel works on POSIX paths, which a content:// tree does not have. Drives
 * whose path is "saf:<index>" are served here instead: every file system request (MS-RDPEFS
 * IRP) is answered from the app's DriveCallbacks, which talk to DocumentsContract. Other drives
 * still go to FreeRDP's own drive channel.
 *
 * Requests run on one worker thread per drive so a slow provider never blocks the channel.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include <winpr/collections.h>
#include <winpr/file.h>
#include <winpr/stream.h>
#include <winpr/string.h>
#include <winpr/thread.h>
#include <freerdp/addin.h>
#include <freerdp/channels/rdpdr.h>
#include <freerdp/client/channels.h>
#include <freerdp/log.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.drive")

#define SAF_PREFIX "saf:"
#define DRIVE_SERVICE "drive"

/* FILETIME counts 100 ns steps since 1601; the app speaks Unix milliseconds. */
#define FILETIME_UNIX_EPOCH 116444736000000000ULL
#define FILETIME_PER_MS 10000ULL

#define BYTES_PER_SECTOR 512
#define SECTORS_PER_UNIT 8

/* Indexes of the arrays DriveCallbacks returns. */
enum
{
	OPEN_STATUS,
	OPEN_HANDLE,
	OPEN_INFORMATION,
	OPEN_FIELDS
};
enum
{
	STAT_SIZE,
	STAT_MODIFIED,
	STAT_CREATED,
	STAT_DIRECTORY,
	STAT_FIELDS
};
enum
{
	VOLUME_TOTAL,
	VOLUME_FREE,
	VOLUME_FIELDS
};

typedef struct
{
	UINT64 size;
	UINT64 modified;
	UINT64 created;
	BOOL directory;
	WCHAR* name;
	size_t nameBytes; /* without NUL */
} DriveEntry;

typedef struct
{
	DriveEntry* entries;
	size_t count;
	size_t next;
} DriveListing;

typedef struct
{
	DEVICE device; /* must stay first */
	int index;
	PonteContext* ctx;
	wMessageQueue* queue;
	HANDLE thread;
	wListDictionary* listings; /* FileId -> DriveListing */
} SafDrive;

static PDEVICE_SERVICE_ENTRY g_static_drive_entry = NULL;

BOOL ponte_drive_is_saf(const char* path)
{
	return path && (strncmp(path, SAF_PREFIX, strlen(SAF_PREFIX)) == 0);
}

static UINT64 to_filetime(UINT64 unixMs)
{
	return (unixMs * FILETIME_PER_MS) + FILETIME_UNIX_EPOCH;
}

static UINT32 attributes_of(BOOL directory)
{
	return directory ? FILE_ATTRIBUTE_DIRECTORY : FILE_ATTRIBUTE_ARCHIVE;
}

static void free_listing(void* value)
{
	DriveListing* listing = value;
	if (!listing)
		return;
	for (size_t i = 0; i < listing->count; i++)
		free(listing->entries[i].name);
	free(listing->entries);
	free(listing);
}

/* ---- calls into DriveCallbacks ---- */

typedef struct
{
	JNIEnv* env;
	BOOL attached;
	jobject drives;
} DriveCall;

static BOOL call_begin(SafDrive* drive, DriveCall* call)
{
	call->drives = drive->ctx->drives;
	if (!call->drives)
		return FALSE;
	call->env = ponte_env(&call->attached);
	if (!call->env)
		return FALSE;
	if ((*call->env)->PushLocalFrame(call->env, 32) != 0)
	{
		ponte_release_env(call->attached);
		return FALSE;
	}
	return TRUE;
}

static void call_end(DriveCall* call)
{
	ponte_check_exception(call->env);
	(*call->env)->PopLocalFrame(call->env, NULL);
	ponte_release_env(call->attached);
}

static BOOL read_longs(JNIEnv* env, jlongArray array, jlong* out, jsize count)
{
	if (ponte_check_exception(env) || !array || ((*env)->GetArrayLength(env, array) < count))
		return FALSE;
	(*env)->GetLongArrayRegion(env, array, 0, count, out);
	return TRUE;
}

static jstring new_wstring(JNIEnv* env, const WCHAR* text, size_t bytes)
{
	size_t units = bytes / sizeof(WCHAR);
	while ((units > 0) && (text[units - 1] == 0))
		units--;
	return (*env)->NewString(env, (const jchar*)text, (jsize)units);
}

/* ---- MS-RDPEFS requests ---- */

static UINT irp_create(SafDrive* drive, IRP* irp)
{
	wStream* in = irp->input;
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 32))
		return ERROR_INVALID_DATA;
	const UINT32 desiredAccess = Stream_Get_UINT32(in);
	Stream_Seek_UINT64(in); /* AllocationSize */
	const UINT32 fileAttributes = Stream_Get_UINT32(in);
	Stream_Seek_UINT32(in); /* SharedAccess */
	const UINT32 disposition = Stream_Get_UINT32(in);
	const UINT32 options = Stream_Get_UINT32(in);
	const UINT32 pathLength = Stream_Get_UINT32(in);
	if (!Stream_CheckAndLogRequiredLength(TAG, in, pathLength))
		return ERROR_INVALID_DATA;
	const WCHAR* path = Stream_ConstPointer(in);

	jlong result[OPEN_FIELDS] = { STATUS_UNSUCCESSFUL, 0, 0 };
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jstring jpath = new_wstring(call.env, path, pathLength);
		jlongArray answer = (*call.env)->CallObjectMethod(
		    call.env, call.drives, g_ponte.drive.open, (jint)drive->index, jpath,
		    (jint)desiredAccess, (jint)disposition, (jint)options, (jint)fileAttributes);
		(void)read_longs(call.env, answer, result, OPEN_FIELDS);
		call_end(&call);
	}

	irp->IoStatus = (NTSTATUS)result[OPEN_STATUS];
	if (!Stream_EnsureRemainingCapacity(irp->output, 5))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, (irp->IoStatus == STATUS_SUCCESS) ? (UINT32)result[OPEN_HANDLE] : 0);
	Stream_Write_UINT8(irp->output, (BYTE)result[OPEN_INFORMATION]);
	return CHANNEL_RC_OK;
}

static UINT irp_close(SafDrive* drive, IRP* irp)
{
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		(*call.env)->CallVoidMethod(call.env, call.drives, g_ponte.drive.close, (jlong)irp->FileId);
		call_end(&call);
	}
	ListDictionary_Remove(drive->listings, (void*)(size_t)irp->FileId);
	irp->IoStatus = STATUS_SUCCESS;
	if (!Stream_EnsureRemainingCapacity(irp->output, 4))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Zero(irp->output, 4); /* Padding */
	return CHANNEL_RC_OK;
}

static UINT irp_read(SafDrive* drive, IRP* irp)
{
	wStream* in = irp->input;
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 12))
		return ERROR_INVALID_DATA;
	const UINT32 length = Stream_Get_UINT32(in);
	const UINT64 offset = Stream_Get_UINT64(in);

	irp->IoStatus = STATUS_UNSUCCESSFUL;
	jsize got = 0;
	DriveCall call = { 0 };
	if (!Stream_EnsureRemainingCapacity(irp->output, 4ull + length))
		return CHANNEL_RC_NO_MEMORY;
	const size_t lengthPos = Stream_GetPosition(irp->output);
	Stream_Write_UINT32(irp->output, 0);
	if (call_begin(drive, &call))
	{
		jbyteArray data = (*call.env)->CallObjectMethod(call.env, call.drives, g_ponte.drive.read,
		                                                (jlong)irp->FileId, (jlong)offset,
		                                                (jint)length);
		if (!ponte_check_exception(call.env) && data)
		{
			got = MIN((*call.env)->GetArrayLength(call.env, data), (jsize)length);
			(*call.env)->GetByteArrayRegion(call.env, data, 0, got,
			                                (jbyte*)Stream_Pointer(irp->output));
			Stream_Seek(irp->output, (size_t)got);
			irp->IoStatus = STATUS_SUCCESS;
		}
		call_end(&call);
	}
	const size_t end = Stream_GetPosition(irp->output);
	Stream_SetPosition(irp->output, lengthPos);
	Stream_Write_UINT32(irp->output, (UINT32)got);
	Stream_SetPosition(irp->output, end);
	return CHANNEL_RC_OK;
}

static UINT irp_write(SafDrive* drive, IRP* irp)
{
	wStream* in = irp->input;
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 32))
		return ERROR_INVALID_DATA;
	const UINT32 length = Stream_Get_UINT32(in);
	const UINT64 offset = Stream_Get_UINT64(in);
	Stream_Seek(in, 20); /* Padding */
	if (!Stream_CheckAndLogRequiredLength(TAG, in, length))
		return ERROR_INVALID_DATA;

	jint written = -1;
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jbyteArray data = (*call.env)->NewByteArray(call.env, (jsize)length);
		if (data)
		{
			(*call.env)->SetByteArrayRegion(call.env, data, 0, (jsize)length,
			                                (const jbyte*)Stream_ConstPointer(in));
			written = (*call.env)->CallIntMethod(call.env, call.drives, g_ponte.drive.write,
			                                     (jlong)irp->FileId, (jlong)offset, data);
		}
		call_end(&call);
	}
	irp->IoStatus = (written >= 0) ? STATUS_SUCCESS : STATUS_UNSUCCESSFUL;
	if (!Stream_EnsureRemainingCapacity(irp->output, 5))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, (written >= 0) ? (UINT32)written : 0);
	Stream_Write_UINT8(irp->output, 0); /* Padding */
	return CHANNEL_RC_OK;
}

static BOOL stat_handle(SafDrive* drive, UINT32 fileId, jlong* stat)
{
	BOOL rc = FALSE;
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jlongArray answer =
		    (*call.env)->CallObjectMethod(call.env, call.drives, g_ponte.drive.stat, (jlong)fileId);
		rc = read_longs(call.env, answer, stat, STAT_FIELDS);
		call_end(&call);
	}
	return rc;
}

static void write_times(wStream* out, UINT64 created, UINT64 modified)
{
	Stream_Write_UINT64(out, to_filetime(created));  /* CreationTime */
	Stream_Write_UINT64(out, to_filetime(modified)); /* LastAccessTime */
	Stream_Write_UINT64(out, to_filetime(modified)); /* LastWriteTime */
	Stream_Write_UINT64(out, to_filetime(modified)); /* ChangeTime */
}

static UINT64 allocation_of(UINT64 size)
{
	const UINT64 unit = (UINT64)BYTES_PER_SECTOR * SECTORS_PER_UNIT;
	return ((size + unit - 1) / unit) * unit;
}

/* Writes an information class buffer (preceded by its Length) or returns FALSE if unknown. */
typedef BOOL (*InfoWriter)(wStream* out, const jlong* stat);

static BOOL write_basic(wStream* out, const jlong* stat)
{
	Stream_Write_UINT32(out, 36);
	write_times(out, (UINT64)stat[STAT_CREATED], (UINT64)stat[STAT_MODIFIED]);
	Stream_Write_UINT32(out, attributes_of(stat[STAT_DIRECTORY] != 0));
	return TRUE;
}

static BOOL write_standard(wStream* out, const jlong* stat)
{
	Stream_Write_UINT32(out, 22);
	Stream_Write_UINT64(out, allocation_of((UINT64)stat[STAT_SIZE])); /* AllocationSize */
	Stream_Write_UINT64(out, (UINT64)stat[STAT_SIZE]);                /* EndOfFile */
	Stream_Write_UINT32(out, 1);                                      /* NumberOfLinks */
	Stream_Write_UINT8(out, 0);                                       /* DeletePending */
	Stream_Write_UINT8(out, stat[STAT_DIRECTORY] ? 1 : 0);            /* Directory */
	return TRUE;
}

static BOOL write_attribute_tag(wStream* out, const jlong* stat)
{
	Stream_Write_UINT32(out, 8);
	Stream_Write_UINT32(out, attributes_of(stat[STAT_DIRECTORY] != 0));
	Stream_Write_UINT32(out, 0); /* ReparseTag */
	return TRUE;
}

typedef struct
{
	UINT32 infoClass;
	InfoWriter write;
} InfoClassEntry;

static const InfoClassEntry FILE_INFO_WRITERS[] = {
	{ FileBasicInformation, write_basic },
	{ FileStandardInformation, write_standard },
	{ FileAttributeTagInformation, write_attribute_tag },
};

static InfoWriter find_file_info_writer(UINT32 infoClass)
{
	for (size_t i = 0; i < ARRAYSIZE(FILE_INFO_WRITERS); i++)
	{
		if (FILE_INFO_WRITERS[i].infoClass == infoClass)
			return FILE_INFO_WRITERS[i].write;
	}
	return NULL;
}

static UINT irp_query_information(SafDrive* drive, IRP* irp)
{
	if (!Stream_CheckAndLogRequiredLength(TAG, irp->input, 4))
		return ERROR_INVALID_DATA;
	const UINT32 infoClass = Stream_Get_UINT32(irp->input);
	if (!Stream_EnsureRemainingCapacity(irp->output, 64))
		return CHANNEL_RC_NO_MEMORY;

	jlong stat[STAT_FIELDS] = { 0 };
	const InfoWriter writer = find_file_info_writer(infoClass);
	if (!writer || !stat_handle(drive, irp->FileId, stat))
	{
		irp->IoStatus = writer ? STATUS_UNSUCCESSFUL : STATUS_NOT_SUPPORTED;
		Stream_Write_UINT32(irp->output, 0);
		return CHANNEL_RC_OK;
	}
	irp->IoStatus = STATUS_SUCCESS;
	(void)writer(irp->output, stat);
	return CHANNEL_RC_OK;
}

static jint call_int(SafDrive* drive, jmethodID method, ...)
{
	jint status = STATUS_UNSUCCESSFUL;
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		va_list args;
		va_start(args, method);
		status = (*call.env)->CallIntMethodV(call.env, call.drives, method, args);
		va_end(args);
		if (ponte_check_exception(call.env))
			status = STATUS_UNSUCCESSFUL;
		call_end(&call);
	}
	return status;
}

static NTSTATUS set_end_of_file(SafDrive* drive, IRP* irp, wStream* in)
{
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 8))
		return STATUS_INVALID_PARAMETER;
	const UINT64 size = Stream_Get_UINT64(in);
	return (NTSTATUS)call_int(drive, g_ponte.drive.truncate, (jlong)irp->FileId, (jlong)size);
}

static NTSTATUS set_disposition(SafDrive* drive, IRP* irp, wStream* in)
{
	/* An empty buffer means "delete" too (MS-RDPEFS 2.2.3.3.9). */
	const BOOL remove = (Stream_GetRemainingLength(in) < 1) || (Stream_Get_UINT8(in) != 0);
	if (!remove)
		return STATUS_SUCCESS;
	return (NTSTATUS)call_int(drive, g_ponte.drive.remove, (jlong)irp->FileId);
}

static NTSTATUS set_rename(SafDrive* drive, IRP* irp, wStream* in)
{
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 6))
		return STATUS_INVALID_PARAMETER;
	const BOOL replace = Stream_Get_UINT8(in) != 0;
	Stream_Seek_UINT8(in); /* RootDirectory */
	const UINT32 nameLength = Stream_Get_UINT32(in);
	if (!Stream_CheckAndLogRequiredLength(TAG, in, nameLength))
		return STATUS_INVALID_PARAMETER;

	NTSTATUS status = STATUS_UNSUCCESSFUL;
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jstring name = new_wstring(call.env, Stream_ConstPointer(in), nameLength);
		status = (NTSTATUS)(*call.env)->CallIntMethod(call.env, call.drives, g_ponte.drive.rename,
		                                              (jlong)irp->FileId, name, (jboolean)replace);
		call_end(&call);
	}
	return status;
}

static NTSTATUS set_ignored(SafDrive* drive, IRP* irp, wStream* in)
{
	/* Times and attributes: providers cannot store them, accept and move on. */
	return STATUS_SUCCESS;
}

typedef NTSTATUS (*InfoSetter)(SafDrive* drive, IRP* irp, wStream* in);

typedef struct
{
	UINT32 infoClass;
	InfoSetter set;
} InfoSetterEntry;

static const InfoSetterEntry FILE_INFO_SETTERS[] = {
	{ FileBasicInformation, set_ignored },
	{ FileEndOfFileInformation, set_end_of_file },
	{ FileAllocationInformation, set_ignored },
	{ FileDispositionInformation, set_disposition },
	{ FileRenameInformation, set_rename },
};

static InfoSetter find_file_info_setter(UINT32 infoClass)
{
	for (size_t i = 0; i < ARRAYSIZE(FILE_INFO_SETTERS); i++)
	{
		if (FILE_INFO_SETTERS[i].infoClass == infoClass)
			return FILE_INFO_SETTERS[i].set;
	}
	return NULL;
}

static UINT irp_set_information(SafDrive* drive, IRP* irp)
{
	wStream* in = irp->input;
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 32))
		return ERROR_INVALID_DATA;
	const UINT32 infoClass = Stream_Get_UINT32(in);
	const UINT32 length = Stream_Get_UINT32(in);
	Stream_Seek(in, 24); /* Padding */

	const InfoSetter setter = find_file_info_setter(infoClass);
	irp->IoStatus = setter ? setter(drive, irp, in) : STATUS_NOT_SUPPORTED;
	if (!Stream_EnsureRemainingCapacity(irp->output, 4))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, length);
	return CHANNEL_RC_OK;
}

/* ---- volume information ---- */

static const WCHAR VOLUME_LABEL[] = { 'C', 'a', 'p', 'i', 'v', 'a', 'R', 'D', 'P' };
static const WCHAR FILE_SYSTEM_NAME[] = { 'F', 'A', 'T', '3', '2' };

typedef BOOL (*VolumeWriter)(wStream* out, UINT64 total, UINT64 free);

static BOOL write_fs_volume(wStream* out, UINT64 total, UINT64 free)
{
	Stream_Write_UINT32(out, 18 + sizeof(VOLUME_LABEL));
	Stream_Write_UINT64(out, FILETIME_UNIX_EPOCH);          /* VolumeCreationTime */
	Stream_Write_UINT32(out, 0x504F4E54);                   /* VolumeSerialNumber */
	Stream_Write_UINT32(out, sizeof(VOLUME_LABEL));         /* VolumeLabelLength */
	Stream_Write_UINT8(out, 0);                             /* SupportsObjects */
	Stream_Write_UINT8(out, 0);                             /* Reserved */
	Stream_Write(out, VOLUME_LABEL, sizeof(VOLUME_LABEL)); /* VolumeLabel */
	return TRUE;
}

static UINT64 units_of(UINT64 bytes)
{
	return bytes / ((UINT64)BYTES_PER_SECTOR * SECTORS_PER_UNIT);
}

static BOOL write_fs_size(wStream* out, UINT64 total, UINT64 free)
{
	Stream_Write_UINT32(out, 24);
	Stream_Write_UINT64(out, units_of(total));
	Stream_Write_UINT64(out, units_of(free));
	Stream_Write_UINT32(out, SECTORS_PER_UNIT);
	Stream_Write_UINT32(out, BYTES_PER_SECTOR);
	return TRUE;
}

static BOOL write_fs_full_size(wStream* out, UINT64 total, UINT64 free)
{
	Stream_Write_UINT32(out, 32);
	Stream_Write_UINT64(out, units_of(total));
	Stream_Write_UINT64(out, units_of(free)); /* CallerAvailableAllocationUnits */
	Stream_Write_UINT64(out, units_of(free)); /* ActualAvailableAllocationUnits */
	Stream_Write_UINT32(out, SECTORS_PER_UNIT);
	Stream_Write_UINT32(out, BYTES_PER_SECTOR);
	return TRUE;
}

static BOOL write_fs_attribute(wStream* out, UINT64 total, UINT64 free)
{
	Stream_Write_UINT32(out, 12 + sizeof(FILE_SYSTEM_NAME));
	Stream_Write_UINT32(out, FILE_CASE_PRESERVED_NAMES | FILE_UNICODE_ON_DISK);
	Stream_Write_UINT32(out, 255); /* MaximumComponentNameLength */
	Stream_Write_UINT32(out, sizeof(FILE_SYSTEM_NAME));
	Stream_Write(out, FILE_SYSTEM_NAME, sizeof(FILE_SYSTEM_NAME));
	return TRUE;
}

static BOOL write_fs_device(wStream* out, UINT64 total, UINT64 free)
{
	Stream_Write_UINT32(out, 8);
	Stream_Write_UINT32(out, FILE_DEVICE_DISK);
	Stream_Write_UINT32(out, 0); /* Characteristics */
	return TRUE;
}

typedef struct
{
	UINT32 infoClass;
	VolumeWriter write;
} VolumeClassEntry;

static const VolumeClassEntry VOLUME_WRITERS[] = {
	{ FileFsVolumeInformation, write_fs_volume },
	{ FileFsSizeInformation, write_fs_size },
	{ FileFsFullSizeInformation, write_fs_full_size },
	{ FileFsAttributeInformation, write_fs_attribute },
	{ FileFsDeviceInformation, write_fs_device },
};

static VolumeWriter find_volume_writer(UINT32 infoClass)
{
	for (size_t i = 0; i < ARRAYSIZE(VOLUME_WRITERS); i++)
	{
		if (VOLUME_WRITERS[i].infoClass == infoClass)
			return VOLUME_WRITERS[i].write;
	}
	return NULL;
}

static UINT irp_query_volume_information(SafDrive* drive, IRP* irp)
{
	if (!Stream_CheckAndLogRequiredLength(TAG, irp->input, 4))
		return ERROR_INVALID_DATA;
	const UINT32 infoClass = Stream_Get_UINT32(irp->input);
	if (!Stream_EnsureRemainingCapacity(irp->output, 64))
		return CHANNEL_RC_NO_MEMORY;

	const VolumeWriter writer = find_volume_writer(infoClass);
	if (!writer)
	{
		irp->IoStatus = STATUS_NOT_SUPPORTED;
		Stream_Write_UINT32(irp->output, 0);
		return CHANNEL_RC_OK;
	}

	jlong volume[VOLUME_FIELDS] = { 0 };
	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jlongArray answer = (*call.env)->CallObjectMethod(call.env, call.drives,
		                                                  g_ponte.drive.volume, (jint)drive->index);
		(void)read_longs(call.env, answer, volume, VOLUME_FIELDS);
		call_end(&call);
	}
	irp->IoStatus = STATUS_SUCCESS;
	(void)writer(irp->output, (UINT64)volume[VOLUME_TOTAL], (UINT64)volume[VOLUME_FREE]);
	return CHANNEL_RC_OK;
}

/* ---- directory listing ---- */

/* An entry from the app: "<d|f>|<size>|<modified ms>|<created ms>|<name>". */
static BOOL parse_entry(const char* text, DriveEntry* entry)
{
	char* end = NULL;
	if (!text || ((text[0] != 'd') && (text[0] != 'f')) || (text[1] != '|'))
		return FALSE;
	entry->directory = text[0] == 'd';
	entry->size = strtoull(&text[2], &end, 10);
	if (!end || (*end != '|'))
		return FALSE;
	entry->modified = strtoull(end + 1, &end, 10);
	if (!end || (*end != '|'))
		return FALSE;
	entry->created = strtoull(end + 1, &end, 10);
	if (!end || (*end != '|'))
		return FALSE;
	size_t units = 0;
	entry->name = ConvertUtf8ToWCharAlloc(end + 1, &units);
	entry->nameBytes = units * sizeof(WCHAR);
	return entry->name != NULL;
}

static DriveListing* load_listing(SafDrive* drive, IRP* irp, const WCHAR* path, UINT32 pathLength)
{
	DriveListing* listing = calloc(1, sizeof(DriveListing));
	if (!listing)
		return NULL;

	DriveCall call = { 0 };
	if (call_begin(drive, &call))
	{
		jstring pattern = new_wstring(call.env, path, pathLength);
		jobjectArray names = (*call.env)->CallObjectMethod(call.env, call.drives, g_ponte.drive.list,
		                                                   (jlong)irp->FileId, pattern);
		const jsize count =
		    (!ponte_check_exception(call.env) && names) ? (*call.env)->GetArrayLength(call.env, names) : 0;
		listing->entries = calloc((size_t)count + 1, sizeof(DriveEntry));
		for (jsize i = 0; listing->entries && (i < count); i++)
		{
			jstring item = (*call.env)->GetObjectArrayElement(call.env, names, i);
			char* text = ponte_get_string(call.env, item);
			if (parse_entry(text, &listing->entries[listing->count]))
				listing->count++;
			free(text);
			(*call.env)->DeleteLocalRef(call.env, item);
		}
		call_end(&call);
	}
	return listing;
}

typedef void (*DirectoryWriter)(wStream* out, const DriveEntry* entry);

static void write_directory_common(wStream* out, const DriveEntry* entry)
{
	Stream_Write_UINT32(out, 0); /* NextEntryOffset */
	Stream_Write_UINT32(out, 0); /* FileIndex */
	write_times(out, entry->created, entry->modified);
	Stream_Write_UINT64(out, entry->size);                /* EndOfFile */
	Stream_Write_UINT64(out, allocation_of(entry->size)); /* AllocationSize */
	Stream_Write_UINT32(out, attributes_of(entry->directory));
	Stream_Write_UINT32(out, (UINT32)entry->nameBytes);
}

static void write_directory(wStream* out, const DriveEntry* entry)
{
	Stream_Write_UINT32(out, 64 + (UINT32)entry->nameBytes);
	write_directory_common(out, entry);
	Stream_Write(out, entry->name, entry->nameBytes);
}

static void write_full_directory(wStream* out, const DriveEntry* entry)
{
	Stream_Write_UINT32(out, 68 + (UINT32)entry->nameBytes);
	write_directory_common(out, entry);
	Stream_Write_UINT32(out, 0); /* EaSize */
	Stream_Write(out, entry->name, entry->nameBytes);
}

static void write_both_directory(wStream* out, const DriveEntry* entry)
{
	Stream_Write_UINT32(out, 93 + (UINT32)entry->nameBytes);
	write_directory_common(out, entry);
	Stream_Write_UINT32(out, 0); /* EaSize */
	Stream_Write_UINT8(out, 0);  /* ShortNameLength */
	Stream_Write_UINT8(out, 0);  /* Reserved */
	Stream_Zero(out, 24);        /* ShortName */
	Stream_Write(out, entry->name, entry->nameBytes);
}

static void write_names(wStream* out, const DriveEntry* entry)
{
	Stream_Write_UINT32(out, 12 + (UINT32)entry->nameBytes);
	Stream_Write_UINT32(out, 0); /* NextEntryOffset */
	Stream_Write_UINT32(out, 0); /* FileIndex */
	Stream_Write_UINT32(out, (UINT32)entry->nameBytes);
	Stream_Write(out, entry->name, entry->nameBytes);
}

typedef struct
{
	UINT32 infoClass;
	DirectoryWriter write;
} DirectoryClassEntry;

static const DirectoryClassEntry DIRECTORY_WRITERS[] = {
	{ FileDirectoryInformation, write_directory },
	{ FileFullDirectoryInformation, write_full_directory },
	{ FileBothDirectoryInformation, write_both_directory },
	{ FileNamesInformation, write_names },
};

static DirectoryWriter find_directory_writer(UINT32 infoClass)
{
	for (size_t i = 0; i < ARRAYSIZE(DIRECTORY_WRITERS); i++)
	{
		if (DIRECTORY_WRITERS[i].infoClass == infoClass)
			return DIRECTORY_WRITERS[i].write;
	}
	return NULL;
}

static UINT no_more_files(IRP* irp, NTSTATUS status)
{
	irp->IoStatus = status;
	if (!Stream_EnsureRemainingCapacity(irp->output, 5))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, 0); /* Length */
	Stream_Write_UINT8(irp->output, 0);  /* Padding */
	return CHANNEL_RC_OK;
}

static UINT irp_query_directory(SafDrive* drive, IRP* irp)
{
	wStream* in = irp->input;
	if (!Stream_CheckAndLogRequiredLength(TAG, in, 32))
		return ERROR_INVALID_DATA;
	const UINT32 infoClass = Stream_Get_UINT32(in);
	const BYTE initialQuery = Stream_Get_UINT8(in);
	const UINT32 pathLength = Stream_Get_UINT32(in);
	Stream_Seek(in, 23); /* Padding */
	if (!Stream_CheckAndLogRequiredLength(TAG, in, pathLength))
		return ERROR_INVALID_DATA;

	const DirectoryWriter writer = find_directory_writer(infoClass);
	if (!writer)
		return no_more_files(irp, STATUS_NOT_SUPPORTED);

	void* key = (void*)(size_t)irp->FileId;
	if (initialQuery)
	{
		ListDictionary_Remove(drive->listings, key);
		DriveListing* fresh = load_listing(drive, irp, Stream_ConstPointer(in), pathLength);
		if (!fresh || !ListDictionary_Add(drive->listings, key, fresh))
		{
			free_listing(fresh);
			return no_more_files(irp, STATUS_NO_SUCH_FILE);
		}
	}

	DriveListing* listing = ListDictionary_GetItemValue(drive->listings, key);
	if (!listing || (listing->next >= listing->count))
		return no_more_files(irp, (initialQuery && listing && !listing->count) ? STATUS_NO_SUCH_FILE
		                                                                        : STATUS_NO_MORE_FILES);

	const DriveEntry* entry = &listing->entries[listing->next++];
	if (!Stream_EnsureRemainingCapacity(irp->output, 128 + entry->nameBytes))
		return CHANNEL_RC_NO_MEMORY;
	irp->IoStatus = STATUS_SUCCESS;
	writer(irp->output, entry);
	return CHANNEL_RC_OK;
}

static UINT irp_directory_control(SafDrive* drive, IRP* irp)
{
	if (irp->MinorFunction == IRP_MN_QUERY_DIRECTORY)
		return irp_query_directory(drive, irp);
	/* Change notifications are not watched: Windows refreshes on its own. */
	irp->IoStatus = STATUS_NOT_SUPPORTED;
	if (!Stream_EnsureRemainingCapacity(irp->output, 4))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, 0);
	return CHANNEL_RC_OK;
}

static UINT irp_empty_success(SafDrive* drive, IRP* irp)
{
	irp->IoStatus = STATUS_SUCCESS;
	if (!Stream_EnsureRemainingCapacity(irp->output, 4))
		return CHANNEL_RC_NO_MEMORY;
	Stream_Write_UINT32(irp->output, 0); /* Length / OutputBufferLength */
	return CHANNEL_RC_OK;
}

typedef UINT (*IrpHandler)(SafDrive* drive, IRP* irp);

typedef struct
{
	UINT32 major;
	IrpHandler handle;
} IrpEntry;

static const IrpEntry IRP_HANDLERS[] = {
	{ IRP_MJ_CREATE, irp_create },
	{ IRP_MJ_CLOSE, irp_close },
	{ IRP_MJ_READ, irp_read },
	{ IRP_MJ_WRITE, irp_write },
	{ IRP_MJ_QUERY_INFORMATION, irp_query_information },
	{ IRP_MJ_SET_INFORMATION, irp_set_information },
	{ IRP_MJ_QUERY_VOLUME_INFORMATION, irp_query_volume_information },
	{ IRP_MJ_DIRECTORY_CONTROL, irp_directory_control },
	{ IRP_MJ_DEVICE_CONTROL, irp_empty_success },
	{ IRP_MJ_LOCK_CONTROL, irp_empty_success },
};

static UINT process_irp(SafDrive* drive, IRP* irp)
{
	for (size_t i = 0; i < ARRAYSIZE(IRP_HANDLERS); i++)
	{
		if (IRP_HANDLERS[i].major != irp->MajorFunction)
			continue;
		const UINT rc = IRP_HANDLERS[i].handle(drive, irp);
		if (rc != CHANNEL_RC_OK)
		{
			irp->Discard(irp);
			return rc;
		}
		return irp->Complete(irp);
	}
	irp->IoStatus = STATUS_NOT_SUPPORTED;
	return irp->Complete(irp);
}

static DWORD WINAPI drive_thread(LPVOID arg)
{
	SafDrive* drive = arg;
	wMessage message = { 0 };
	while (MessageQueue_Wait(drive->queue) && MessageQueue_Peek(drive->queue, &message, TRUE))
	{
		if (message.id == WMQ_QUIT)
			break;
		IRP* irp = (IRP*)message.wParam;
		if (irp)
			(void)process_irp(drive, irp);
	}
	return 0;
}

static UINT drive_irp_request(DEVICE* device, IRP* irp)
{
	SafDrive* drive = (SafDrive*)device;
	return MessageQueue_Post(drive->queue, NULL, 0, irp, NULL) ? CHANNEL_RC_OK
	                                                           : ERROR_INTERNAL_ERROR;
}

static UINT drive_free(DEVICE* device)
{
	SafDrive* drive = (SafDrive*)device;
	if (drive->queue)
		(void)MessageQueue_PostQuit(drive->queue, 0);
	if (drive->thread)
	{
		(void)WaitForSingleObject(drive->thread, INFINITE);
		(void)CloseHandle(drive->thread);
	}
	MessageQueue_Free(drive->queue);
	ListDictionary_Free(drive->listings);
	Stream_Free(drive->device.data, TRUE);
	free(drive);
	return CHANNEL_RC_OK;
}

static void free_irp_message(void* obj)
{
	wMessage* message = obj;
	IRP* irp = message ? (IRP*)message->wParam : NULL;
	if (irp)
		irp->Discard(irp);
}

/* DOS names may not hold the characters MS-RDPEFS 2.2.1.3 forbids. */
static BYTE dos_char(char c)
{
	return (strchr(":<>\"/\\| ", c) && c) ? '_' : (BYTE)c;
}

static UINT register_saf_drive(PDEVICE_SERVICE_ENTRY_POINTS entry, const RDPDR_DRIVE* config)
{
	SafDrive* drive = calloc(1, sizeof(SafDrive));
	if (!drive)
		return CHANNEL_RC_NO_MEMORY;

	const char* name = config->device.Name;
	const size_t length = strlen(name);
	drive->ctx = (PonteContext*)entry->rdpcontext;
	drive->index = atoi(config->Path + strlen(SAF_PREFIX));
	drive->device.type = RDPDR_DTYP_FILESYSTEM;
	drive->device.IRPRequest = drive_irp_request;
	drive->device.Free = drive_free;
	drive->device.data = Stream_New(NULL, length + 1);
	drive->listings = ListDictionary_New(TRUE);
	drive->queue = MessageQueue_New(NULL);
	if (!drive->device.data || !drive->listings || !drive->queue)
	{
		(void)drive_free(&drive->device);
		return CHANNEL_RC_NO_MEMORY;
	}
	ListDictionary_ValueObject(drive->listings)->fnObjectFree = free_listing;
	MessageQueue_Object(drive->queue)->fnObjectFree = free_irp_message;

	for (size_t i = 0; i < length; i++)
		Stream_Write_UINT8(drive->device.data, dos_char(name[i]));
	Stream_Write_UINT8(drive->device.data, 0);
	drive->device.name = Stream_BufferAs(drive->device.data, char);

	UINT rc = entry->RegisterDevice(entry->devman, &drive->device);
	if (rc != CHANNEL_RC_OK)
	{
		(void)drive_free(&drive->device);
		return rc;
	}
	drive->thread = CreateThread(NULL, 0, drive_thread, drive, 0, NULL);
	return drive->thread ? CHANNEL_RC_OK : ERROR_INTERNAL_ERROR;
}

static UINT VCAPITYPE ponte_drive_entry(PDEVICE_SERVICE_ENTRY_POINTS entry)
{
	const RDPDR_DRIVE* config = (const RDPDR_DRIVE*)entry->device;
	if (config && ponte_drive_is_saf(config->Path))
		return register_saf_drive(entry, config);
	return g_static_drive_entry ? g_static_drive_entry(entry) : ERROR_INTERNAL_ERROR;
}

static PVIRTUALCHANNELENTRY ponte_addin_provider(LPCSTR name, LPCSTR subsystem, LPCSTR type,
                                                 DWORD flags)
{
	PVIRTUALCHANNELENTRY found = freerdp_channels_load_static_addin_entry(name, subsystem, type, flags);
	if (!name || (strcmp(name, DRIVE_SERVICE) != 0) || !type ||
	    (strcmp(type, "DeviceServiceEntry") != 0))
		return found;
	g_static_drive_entry = WINPR_FUNC_PTR_CAST(found, PDEVICE_SERVICE_ENTRY);
	PDEVICE_SERVICE_ENTRY ours = ponte_drive_entry;
	return WINPR_FUNC_PTR_CAST(ours, PVIRTUALCHANNELENTRY);
}

void ponte_drive_register_provider(void)
{
	(void)freerdp_register_addin_provider(ponte_addin_provider, 0);
}
