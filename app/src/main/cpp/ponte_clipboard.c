/*
 * CapivaRDP: clipboard both ways over cliprdr. Text travels as CF_UNICODETEXT, images as CF_DIB; the
 * app turns DIBs into bitmaps and back (ClipboardBridge.kt).
 *
 * When the server announces new content we fetch it right away and hand it to the app, which
 * puts it on the Android clipboard. Local content is announced as soon as the app sets it and
 * sent when the server asks.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include <winpr/string.h>
#include <winpr/user.h>
#include <freerdp/channels/cliprdr.h>
#include <freerdp/log.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.clipboard")

static const char FILE_LIST_FORMAT[] = "FileGroupDescriptorW";

void ponte_clipboard_create(PonteContext* ctx)
{
	(void)InitializeCriticalSectionAndSpinCount(&ctx->clipboard.lock, 4000);
}

void ponte_clipboard_destroy(PonteContext* ctx)
{
	PonteClipboard* clip = &ctx->clipboard;
	free(clip->text);
	free(clip->dib);
	clip->text = NULL;
	clip->dib = NULL;
	DeleteCriticalSection(&clip->lock);
}

static UINT send_capabilities(CliprdrClientContext* cliprdr)
{
	CLIPRDR_GENERAL_CAPABILITY_SET general = { 0 };
	general.capabilitySetType = CB_CAPSTYPE_GENERAL;
	general.capabilitySetLength = 12;
	general.version = CB_CAPS_VERSION_2;
	general.generalFlags = CB_USE_LONG_FORMAT_NAMES;

	CLIPRDR_CAPABILITIES caps = { 0 };
	caps.cCapabilitiesSets = 1;
	caps.capabilitySets = (CLIPRDR_CAPABILITY_SET*)&general;
	return cliprdr->ClientCapabilities(cliprdr, &caps);
}

/* Announces the formats the local clipboard holds; with clip->lock held. */
static UINT send_format_list(PonteContext* ctx)
{
	PonteClipboard* clip = &ctx->clipboard;
	CLIPRDR_FORMAT formats[2] = { 0 };
	UINT32 count = 0;
	if (clip->text)
		formats[count++].formatId = CF_UNICODETEXT;
	if (clip->dib)
		formats[count++].formatId = CF_DIB;

	CLIPRDR_FORMAT_LIST list = { 0 };
	list.common.msgType = CB_FORMAT_LIST;
	list.numFormats = count;
	list.formats = formats;
	return ctx->cliprdr->ClientFormatList(ctx->cliprdr, &list);
}

static UINT on_monitor_ready(CliprdrClientContext* cliprdr, const CLIPRDR_MONITOR_READY* ready)
{
	PonteContext* ctx = (PonteContext*)cliprdr->custom;
	PonteClipboard* clip = &ctx->clipboard;
	UINT rc = send_capabilities(cliprdr);
	if (rc != CHANNEL_RC_OK)
		return rc;

	EnterCriticalSection(&clip->lock);
	clip->ready = TRUE;
	rc = send_format_list(ctx);
	LeaveCriticalSection(&clip->lock);
	return rc;
}

static UINT on_server_capabilities(CliprdrClientContext* cliprdr,
                                   const CLIPRDR_CAPABILITIES* capabilities)
{
	return CHANNEL_RC_OK;
}

static UINT request_format(PonteContext* ctx, UINT32 formatId)
{
	ctx->clipboard.requestedFormat = formatId;
	CLIPRDR_FORMAT_DATA_REQUEST request = { 0 };
	request.common.msgType = CB_FORMAT_DATA_REQUEST;
	request.requestedFormatId = formatId;
	return ctx->cliprdr->ClientFormatDataRequest(ctx->cliprdr, &request);
}

static void notify(PonteContext* ctx, jmethodID method, jobject value)
{
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return;
	(*env)->CallVoidMethod(env, ctx->callbacks, method, value);
	ponte_check_exception(env);
	if (value)
		(*env)->DeleteLocalRef(env, value);
	ponte_release_env(attached);
}

static UINT on_server_format_list(CliprdrClientContext* cliprdr, const CLIPRDR_FORMAT_LIST* list)
{
	PonteContext* ctx = (PonteContext*)cliprdr->custom;
	PonteClipboard* clip = &ctx->clipboard;

	CLIPRDR_FORMAT_LIST_RESPONSE response = { 0 };
	response.common.msgType = CB_FORMAT_LIST_RESPONSE;
	response.common.msgFlags = CB_RESPONSE_OK;
	const UINT rc = cliprdr->ClientFormatListResponse(cliprdr, &response);
	if (rc != CHANNEL_RC_OK)
		return rc;

	BOOL hasFiles = FALSE;
	clip->remoteHasText = FALSE;
	clip->remoteHasDib = FALSE;
	for (UINT32 i = 0; i < list->numFormats; i++)
	{
		const CLIPRDR_FORMAT* format = &list->formats[i];
		clip->remoteHasText |= format->formatId == CF_UNICODETEXT;
		clip->remoteHasDib |= format->formatId == CF_DIB;
		hasFiles |= format->formatName && (strcmp(format->formatName, FILE_LIST_FORMAT) == 0);
	}

	if (clip->remoteHasText)
		return request_format(ctx, CF_UNICODETEXT);
	if (clip->remoteHasDib)
		return request_format(ctx, CF_DIB);
	if (hasFiles)
		notify(ctx, g_ponte.cb.onRemoteClipboardFiles, NULL);
	return CHANNEL_RC_OK;
}

static UINT on_server_format_list_response(CliprdrClientContext* cliprdr,
                                           const CLIPRDR_FORMAT_LIST_RESPONSE* response)
{
	return CHANNEL_RC_OK;
}

static void deliver_text(PonteContext* ctx, const BYTE* data, UINT32 length)
{
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return;
	/* UTF-16 code units straight into a Java string, without the terminating NUL. */
	size_t units = length / sizeof(WCHAR);
	const jchar* chars = (const jchar*)data;
	while ((units > 0) && (chars[units - 1] == 0))
		units--;
	jstring text = (*env)->NewString(env, chars, (jsize)units);
	ponte_release_env(attached);
	notify(ctx, g_ponte.cb.onRemoteClipboardText, text);
}

static void deliver_dib(PonteContext* ctx, const BYTE* data, UINT32 length)
{
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return;
	jbyteArray bytes = (*env)->NewByteArray(env, (jsize)length);
	if (bytes)
		(*env)->SetByteArrayRegion(env, bytes, 0, (jsize)length, (const jbyte*)data);
	ponte_release_env(attached);
	notify(ctx, g_ponte.cb.onRemoteClipboardImage, bytes);
}

static UINT on_server_format_data_response(CliprdrClientContext* cliprdr,
                                           const CLIPRDR_FORMAT_DATA_RESPONSE* response)
{
	PonteContext* ctx = (PonteContext*)cliprdr->custom;
	const UINT32 format = ctx->clipboard.requestedFormat;
	ctx->clipboard.requestedFormat = 0;
	if ((response->common.msgFlags & CB_RESPONSE_FAIL) || !response->requestedFormatData)
		return CHANNEL_RC_OK;

	const UINT32 length = response->common.dataLen;
	if (format == CF_UNICODETEXT)
		deliver_text(ctx, response->requestedFormatData, length);
	else if (format == CF_DIB)
		deliver_dib(ctx, response->requestedFormatData, length);
	return CHANNEL_RC_OK;
}

static UINT on_server_format_data_request(CliprdrClientContext* cliprdr,
                                          const CLIPRDR_FORMAT_DATA_REQUEST* request)
{
	PonteContext* ctx = (PonteContext*)cliprdr->custom;
	PonteClipboard* clip = &ctx->clipboard;

	EnterCriticalSection(&clip->lock);
	const BYTE* data = NULL;
	size_t length = 0;
	if (request->requestedFormatId == CF_UNICODETEXT)
	{
		data = (const BYTE*)clip->text;
		length = clip->textBytes;
	}
	else if (request->requestedFormatId == CF_DIB)
	{
		data = clip->dib;
		length = clip->dibBytes;
	}

	CLIPRDR_FORMAT_DATA_RESPONSE response = { 0 };
	response.common.msgType = CB_FORMAT_DATA_RESPONSE;
	response.common.msgFlags = data ? CB_RESPONSE_OK : CB_RESPONSE_FAIL;
	response.common.dataLen = (UINT32)length;
	response.requestedFormatData = data;
	const UINT rc = cliprdr->ClientFormatDataResponse(cliprdr, &response);
	LeaveCriticalSection(&clip->lock);
	return rc;
}

void ponte_clipboard_init(PonteContext* ctx, CliprdrClientContext* cliprdr)
{
	ctx->cliprdr = cliprdr;
	cliprdr->custom = ctx;
	cliprdr->MonitorReady = on_monitor_ready;
	cliprdr->ServerCapabilities = on_server_capabilities;
	cliprdr->ServerFormatList = on_server_format_list;
	cliprdr->ServerFormatListResponse = on_server_format_list_response;
	cliprdr->ServerFormatDataRequest = on_server_format_data_request;
	cliprdr->ServerFormatDataResponse = on_server_format_data_response;
}

void ponte_clipboard_uninit(PonteContext* ctx, CliprdrClientContext* cliprdr)
{
	EnterCriticalSection(&ctx->clipboard.lock);
	ctx->clipboard.ready = FALSE;
	ctx->cliprdr = NULL;
	LeaveCriticalSection(&ctx->clipboard.lock);
	cliprdr->custom = NULL;
}

static BYTE* copy_of(const void* data, size_t length)
{
	if (!data || (length == 0))
		return NULL;
	BYTE* copy = malloc(length);
	if (copy)
		memcpy(copy, data, length);
	return copy;
}

void ponte_clipboard_set_local(PonteContext* ctx, const WCHAR* text, size_t textBytes,
                               const BYTE* dib, size_t dibBytes)
{
	PonteClipboard* clip = &ctx->clipboard;
	EnterCriticalSection(&clip->lock);
	free(clip->text);
	free(clip->dib);
	clip->text = (WCHAR*)copy_of(text, textBytes);
	clip->textBytes = clip->text ? textBytes : 0;
	clip->dib = copy_of(dib, dibBytes);
	clip->dibBytes = clip->dib ? dibBytes : 0;
	if (clip->ready && ctx->cliprdr)
		(void)send_format_list(ctx);
	LeaveCriticalSection(&clip->lock);
}
