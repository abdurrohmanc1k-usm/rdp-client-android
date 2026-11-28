/*
 * CapivaRDP: JNI bridge between the Android app and FreeRDP's client library.
 *
 * One PonteContext per remote session. FreeRDP runs each session on its own thread
 * (ponte_session.c); the app talks to it through RdpNative's static methods (ponte_jni.c) and
 * hears back through a NativeCallbacks object (the jmethodIDs in PonteJni).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#ifndef PONTE_H
#define PONTE_H

#include <jni.h>
#include <android/native_window.h>

#include <winpr/interlocked.h>
#include <winpr/synch.h>
#include <freerdp/freerdp.h>
#include <freerdp/client.h>
#include <freerdp/client/cliprdr.h>
#include <freerdp/client/disp.h>

#define PONTE_TAG "Ponte"

/* The server closed the session right after it opened (RdpErrors.ENDED_AFTER_LOGIN in Kotlin). */
#define PONTE_ERROR_ENDED_AFTER_LOGIN 0x00500001

/* What the app is told when a blocking prompt is answered (certificate, credentials). */
typedef struct
{
	jmethodID onConnected;
	jmethodID onResized;
	jmethodID onDisconnected;
	jmethodID onReconnecting;
	jmethodID onAuthenticate;
	jmethodID onVerifyCertificate;
	jmethodID onPointer;
	jmethodID onPointerHidden;
	jmethodID onPointerDefault;
	jmethodID onPointerPosition;
	jmethodID onRemoteClipboardText;
	jmethodID onRemoteClipboardImage;
	jmethodID onRemoteClipboardFiles;
	jmethodID onFrame;
} PonteCallbackIds;

/* The SAF backed file system the app gives each redirected drive (DriveCallbacks in Kotlin). */
typedef struct
{
	jmethodID open;
	jmethodID close;
	jmethodID read;
	jmethodID write;
	jmethodID stat;
	jmethodID list;
	jmethodID truncate;
	jmethodID remove;
	jmethodID rename;
	jmethodID volume;
} PonteDriveIds;

typedef struct
{
	JavaVM* vm;
	PonteCallbackIds cb;
	PonteDriveIds drive;
} PonteJni;

extern PonteJni g_ponte;

/* Local clipboard content offered to the server, in the formats announced. */
typedef struct
{
	CRITICAL_SECTION lock;
	WCHAR* text; /* UTF-16LE with terminating NUL */
	size_t textBytes;
	BYTE* dib; /* CF_DIB: BITMAPINFOHEADER + pixels */
	size_t dibBytes;
	UINT32 requestedFormat; /* the server format we asked for, 0 when idle */
	BOOL remoteHasText;
	BOOL remoteHasDib;
	BOOL ready; /* the server sent Monitor Ready */
} PonteClipboard;

typedef struct
{
	rdpClientContext common; /* must stay first: FreeRDP allocates ContextSize and casts */

	jobject callbacks; /* global ref, NativeCallbacks */
	jobject drives;    /* global ref, DriveCallbacks or NULL */

	CRITICAL_SECTION windowLock;
	ANativeWindow* window;
	INT32 windowWidth;
	INT32 windowHeight;
	BOOL fullRedraw;
	BOOL firstFramePending;

	DispClientContext* disp;
	BOOL dispReady;
	BOOL connected;
	CRITICAL_SECTION layoutLock;
	UINT32 layoutWidth;
	UINT32 layoutHeight;
	UINT32 layoutScale;
	BOOL layoutPending;

	CliprdrClientContext* cliprdr;
	PonteClipboard clipboard;

	UINT32 reconnectAttempt;
	UINT64 openedAt;  /* tick of the last (re)connection, for telling a refusal from a drop */
	UINT32 endError;  /* reported instead of FreeRDP's last error when set */
	HANDLE stopEvent; /* the app ended the session: no reconnect wait outlives it */
	volatile LONG frames;
} PonteContext;

/* JNI helpers (ponte_jni.c). */
JNIEnv* ponte_env(BOOL* attached);
void ponte_release_env(BOOL attached);
jstring ponte_new_string(JNIEnv* env, const char* utf8);
char* ponte_get_string(JNIEnv* env, jstring value);
BOOL ponte_check_exception(JNIEnv* env);

/* Session (ponte_session.c). */
PonteContext* ponte_session_new(JNIEnv* env, jobject callbacks);
void ponte_session_free(PonteContext* ctx);
BOOL ponte_session_apply(PonteContext* ctx, const char* name, const char* value);
BOOL ponte_session_add_drive(PonteContext* ctx, const char* name, const char* path);
void ponte_session_set_drive_callbacks(JNIEnv* env, PonteContext* ctx, jobject drives);
BOOL ponte_session_start(PonteContext* ctx);
void ponte_session_stop(PonteContext* ctx);
jlongArray ponte_session_stats(JNIEnv* env, PonteContext* ctx);

/* Drawing into the app's Surface (ponte_render.c). */
void ponte_render_set_window(PonteContext* ctx, ANativeWindow* window);
BOOL ponte_render_begin_paint(rdpContext* context);
BOOL ponte_render_end_paint(rdpContext* context);
BOOL ponte_render_desktop_resize(rdpContext* context);
void ponte_render_init(PonteContext* ctx);
void ponte_render_uninit(PonteContext* ctx);

/* Remote cursor (ponte_pointer.c). */
BOOL ponte_pointer_register(rdpGraphics* graphics);

/* Display control channel (ponte_display.c). */
void ponte_display_init(PonteContext* ctx, DispClientContext* disp);
void ponte_display_uninit(PonteContext* ctx, DispClientContext* disp);
void ponte_display_request(PonteContext* ctx, UINT32 width, UINT32 height, UINT32 scale);
void ponte_display_flush(PonteContext* ctx);

/* Clipboard channel (ponte_clipboard.c). */
void ponte_clipboard_create(PonteContext* ctx);
void ponte_clipboard_destroy(PonteContext* ctx);
void ponte_clipboard_init(PonteContext* ctx, CliprdrClientContext* cliprdr);
void ponte_clipboard_uninit(PonteContext* ctx, CliprdrClientContext* cliprdr);
void ponte_clipboard_set_local(PonteContext* ctx, const WCHAR* text, size_t textBytes,
                               const BYTE* dib, size_t dibBytes);

/* Drive redirection through the app's storage access (ponte_drive.c). */
void ponte_drive_register_provider(void);
BOOL ponte_drive_is_saf(const char* path);

#endif /* PONTE_H */
