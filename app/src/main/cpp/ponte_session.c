/*
 * CapivaRDP: one remote session. FreeRDP's client context, its connection thread and the callbacks
 * FreeRDP makes while connecting (credentials, certificate, channels).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include <winpr/string.h>
#include <winpr/sysinfo.h>
#include <winpr/thread.h>
#include <freerdp/addin.h>
#include <freerdp/channels/channels.h>
#include <freerdp/client/channels.h>
#include <freerdp/client/cmdline.h>
#include <freerdp/client/rdpgfx.h>
#include <freerdp/gdi/gdi.h>
#include <freerdp/gdi/gfx.h>
#include <freerdp/log.h>
#include <freerdp/settings.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.session")

/* Waits before each automatic reconnect after a network drop; the list is also the limit. */
static const DWORD RECONNECT_DELAYS_MS[] = { 1000, 2000, 4000, 8000 };

/* A session the server closes this soon after it opened was refused, not lost: no reconnect. */
#define EARLY_DROP_MS 5000

/* Answers of the certificate prompt, as FreeRDP's VerifyCertificateEx expects them. */
#define PONTE_CERT_REJECT 0

static PonteContext* ponte_of(freerdp* instance)
{
	return (PonteContext*)instance->context;
}

static void notify(PonteContext* ctx, jmethodID method, ...)
{
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return;
	va_list args;
	va_start(args, method);
	(*env)->CallVoidMethodV(env, ctx->callbacks, method, args);
	va_end(args);
	ponte_check_exception(env);
	ponte_release_env(attached);
}

static void on_channel_connected(void* context, const ChannelConnectedEventArgs* e)
{
	PonteContext* ctx = (PonteContext*)context;
	if (strcmp(e->name, CLIPRDR_SVC_CHANNEL_NAME) == 0)
		ponte_clipboard_init(ctx, (CliprdrClientContext*)e->pInterface);
	else if (strcmp(e->name, DISP_DVC_CHANNEL_NAME) == 0)
		ponte_display_init(ctx, (DispClientContext*)e->pInterface);
	else
		freerdp_client_OnChannelConnectedEventHandler(context, e);
}

static void on_channel_disconnected(void* context, const ChannelDisconnectedEventArgs* e)
{
	PonteContext* ctx = (PonteContext*)context;
	if (strcmp(e->name, CLIPRDR_SVC_CHANNEL_NAME) == 0)
		ponte_clipboard_uninit(ctx, (CliprdrClientContext*)e->pInterface);
	else if (strcmp(e->name, DISP_DVC_CHANNEL_NAME) == 0)
		ponte_display_uninit(ctx, (DispClientContext*)e->pInterface);
	else
		freerdp_client_OnChannelDisconnectedEventHandler(context, e);
}

static BOOL ponte_pre_connect(freerdp* instance)
{
	rdpContext* context = instance->context;
	(void)PubSub_UnsubscribeChannelConnected(context->pubSub, on_channel_connected);
	(void)PubSub_UnsubscribeChannelDisconnected(context->pubSub, on_channel_disconnected);
	if (PubSub_SubscribeChannelConnected(context->pubSub, on_channel_connected) < 0)
		return FALSE;
	if (PubSub_SubscribeChannelDisconnected(context->pubSub, on_channel_disconnected) < 0)
		return FALSE;
	return freerdp_client_load_channels(instance);
}

static BOOL ponte_post_connect(freerdp* instance)
{
	rdpContext* context = instance->context;
	PonteContext* ctx = ponte_of(instance);
	rdpSettings* settings = context->settings;
	const UINT32 width = freerdp_settings_get_uint32(settings, FreeRDP_DesktopWidth);
	const UINT32 height = freerdp_settings_get_uint32(settings, FreeRDP_DesktopHeight);

	if (!context->gdi && !gdi_init(instance, PIXEL_FORMAT_RGBX32))
		return FALSE;
	if (context->gdi && !gdi_resize(context->gdi, width, height))
		return FALSE;
	if (!ponte_pointer_register(context->graphics))
		return FALSE;

	context->update->BeginPaint = ponte_render_begin_paint;
	context->update->EndPaint = ponte_render_end_paint;
	context->update->DesktopResize = ponte_render_desktop_resize;

	ctx->connected = TRUE;
	ctx->reconnectAttempt = 0;
	ctx->openedAt = GetTickCount64();
	ctx->fullRedraw = TRUE;
	ctx->firstFramePending = TRUE;
	notify(ctx, g_ponte.cb.onConnected, (jint)width, (jint)height);
	ponte_display_flush(ctx);
	return TRUE;
}

static void ponte_post_disconnect(freerdp* instance)
{
	PonteContext* ctx = ponte_of(instance);
	ctx->connected = FALSE;
	gdi_free(instance);
}

static BOOL ponte_authenticate_ex(freerdp* instance, char** username, char** password,
                                  char** domain, rdp_auth_reason reason)
{
	PonteContext* ctx = ponte_of(instance);
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return FALSE;

	if ((*env)->PushLocalFrame(env, 16) != 0)
	{
		ponte_release_env(attached);
		return FALSE;
	}
	jstring juser = ponte_new_string(env, *username);
	jstring jdomain = ponte_new_string(env, *domain);
	jobjectArray answer = (jobjectArray)(*env)->CallObjectMethod(
	    env, ctx->callbacks, g_ponte.cb.onAuthenticate, (jint)reason, juser, jdomain);
	BOOL rc = !ponte_check_exception(env) && answer && ((*env)->GetArrayLength(env, answer) == 3);
	if (rc)
	{
		char** targets[] = { username, domain, password };
		for (jsize i = 0; i < 3; i++)
		{
			jstring value = (jstring)(*env)->GetObjectArrayElement(env, answer, i);
			free(*targets[i]);
			*targets[i] = ponte_get_string(env, value);
			(*env)->DeleteLocalRef(env, value);
		}
	}
	(*env)->PopLocalFrame(env, NULL);
	ponte_release_env(attached);
	return rc;
}

static DWORD ask_certificate(freerdp* instance, const char* host, UINT16 port,
                             const char* common_name, const char* subject, const char* issuer,
                             const char* fingerprint, const char* old_fingerprint, DWORD flags)
{
	PonteContext* ctx = ponte_of(instance);
	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return PONTE_CERT_REJECT;
	if ((*env)->PushLocalFrame(env, 16) != 0)
	{
		ponte_release_env(attached);
		return PONTE_CERT_REJECT;
	}

	const jint answer = (*env)->CallIntMethod(
	    env, ctx->callbacks, g_ponte.cb.onVerifyCertificate, ponte_new_string(env, host),
	    (jint)port, ponte_new_string(env, common_name), ponte_new_string(env, subject),
	    ponte_new_string(env, issuer), ponte_new_string(env, fingerprint),
	    ponte_new_string(env, old_fingerprint), (jint)flags);
	const BOOL failed = ponte_check_exception(env);
	(*env)->PopLocalFrame(env, NULL);
	ponte_release_env(attached);
	return failed ? PONTE_CERT_REJECT : (DWORD)answer;
}

static DWORD ponte_verify_certificate_ex(freerdp* instance, const char* host, UINT16 port,
                                         const char* common_name, const char* subject,
                                         const char* issuer, const char* fingerprint, DWORD flags)
{
	return ask_certificate(instance, host, port, common_name, subject, issuer, fingerprint, NULL,
	                       flags);
}

static DWORD ponte_verify_changed_certificate_ex(freerdp* instance, const char* host,
                                                 UINT16 port, const char* common_name,
                                                 const char* subject, const char* issuer,
                                                 const char* new_fingerprint,
                                                 const char* old_subject, const char* old_issuer,
                                                 const char* old_fingerprint, DWORD flags)
{
	return ask_certificate(instance, host, port, common_name, subject, issuer, new_fingerprint,
	                       old_fingerprint, flags | VERIFY_CERT_FLAG_CHANGED);
}

static int ponte_logon_error_info(freerdp* instance, UINT32 data, UINT32 type)
{
	WLog_INFO(TAG, "logon error info %s [%s]", freerdp_get_logon_error_info_data(data),
	          freerdp_get_logon_error_info_type(type));
	return 1;
}

static SSIZE_T ponte_retry_dialog(freerdp* instance, const char* what, size_t current,
                                  void* userarg)
{
	PonteContext* ctx = ponte_of(instance);
	const SSIZE_T delay = client_common_retry_dialog(instance, what, current, userarg);
	if (delay >= 0)
	{
		ctx->reconnectAttempt = (UINT32)current + 1;
		notify(ctx, g_ponte.cb.onReconnecting, (jint)ctx->reconnectAttempt,
		       (jint)freerdp_settings_get_uint32(instance->context->settings,
		                                         FreeRDP_AutoReconnectMaxRetries));
	}
	return delay;
}

static BOOL ponte_client_new(freerdp* instance, rdpContext* context)
{
	PonteContext* ctx = (PonteContext*)context;
	instance->PreConnect = ponte_pre_connect;
	instance->PostConnect = ponte_post_connect;
	instance->PostDisconnect = ponte_post_disconnect;
	instance->AuthenticateEx = ponte_authenticate_ex;
	instance->VerifyCertificateEx = ponte_verify_certificate_ex;
	instance->VerifyChangedCertificateEx = ponte_verify_changed_certificate_ex;
	instance->LogonErrorInfo = ponte_logon_error_info;
	instance->RetryDialog = ponte_retry_dialog;

	if (!InitializeCriticalSectionAndSpinCount(&ctx->layoutLock, 4000))
		return FALSE;
	ctx->stopEvent = CreateEventA(NULL, TRUE, FALSE, NULL);
	if (!ctx->stopEvent)
		return FALSE;
	ponte_render_init(ctx);
	ponte_clipboard_create(ctx);
	return TRUE;
}

static void ponte_client_free(freerdp* instance, rdpContext* context)
{
	PonteContext* ctx = (PonteContext*)context;
	ponte_clipboard_destroy(ctx);
	ponte_render_uninit(ctx);
	DeleteCriticalSection(&ctx->layoutLock);
	if (ctx->stopEvent)
		(void)CloseHandle(ctx->stopEvent);
}

PonteContext* ponte_session_new(JNIEnv* env, jobject callbacks)
{
	RDP_CLIENT_ENTRY_POINTS entry = { 0 };
	entry.Version = RDP_CLIENT_INTERFACE_VERSION;
	entry.Size = sizeof(RDP_CLIENT_ENTRY_POINTS_V1);
	entry.ContextSize = sizeof(PonteContext);
	entry.ClientNew = ponte_client_new;
	entry.ClientFree = ponte_client_free;

	rdpContext* context = freerdp_client_context_new(&entry);
	if (!context)
		return NULL;

	/* Each new client context resets the addin provider; put ours (SAF drives) back on top. */
	ponte_drive_register_provider();

	PonteContext* ctx = (PonteContext*)context;
	ctx->callbacks = (*env)->NewGlobalRef(env, callbacks);
	return ctx;
}

void ponte_session_free(PonteContext* ctx)
{
	if (!ctx)
		return;
	ponte_session_stop(ctx);

	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	jobject callbacks = ctx->callbacks;
	jobject drives = ctx->drives;
	freerdp_client_context_free(&ctx->common.context);
	if (env)
	{
		(*env)->DeleteGlobalRef(env, callbacks);
		if (drives)
			(*env)->DeleteGlobalRef(env, drives);
	}
	ponte_release_env(attached);
}

BOOL ponte_session_apply(PonteContext* ctx, const char* name, const char* value)
{
	if (!ctx)
		return FALSE;
	const BOOL rc = freerdp_settings_set_value_for_name(ctx->common.context.settings, name, value);
	if (!rc)
		WLog_WARN(TAG, "setting %s was not accepted", name);
	return rc;
}

BOOL ponte_session_add_drive(PonteContext* ctx, const char* name, const char* path)
{
	if (!ctx)
		return FALSE;
	rdpSettings* settings = ctx->common.context.settings;
	const char* args[] = { name, path };
	RDPDR_DEVICE* device = freerdp_device_new(RDPDR_DTYP_FILESYSTEM, ARRAYSIZE(args), args);
	if (!device)
		return FALSE;
	if (!freerdp_device_collection_add(settings, device))
	{
		freerdp_device_free(device);
		return FALSE;
	}
	return freerdp_settings_set_bool(settings, FreeRDP_DeviceRedirection, TRUE) &&
	       freerdp_settings_set_bool(settings, FreeRDP_RedirectDrives, TRUE);
}

void ponte_session_set_drive_callbacks(JNIEnv* env, PonteContext* ctx, jobject drives)
{
	if (!ctx)
		return;
	if (ctx->drives)
		(*env)->DeleteGlobalRef(env, ctx->drives);
	ctx->drives = drives ? (*env)->NewGlobalRef(env, drives) : NULL;
}

static BOOL is_stopped(const PonteContext* ctx)
{
	return WaitForSingleObject(ctx->stopEvent, 0) == WAIT_OBJECT_0;
}

/* The server gave no reason (or blamed its graphics): the network, as FreeRDP sees it too. */
static BOOL is_network_drop(freerdp* instance)
{
	const UINT32 info = freerdp_error_info(instance);
	return (info == ERRINFO_SUCCESS) || (info == ERRINFO_GRAPHICS_SUBSYSTEM_FAILED);
}

/* Credentials that stopped working or a cancel: trying again cannot help (and retrying a
 * rejected password only locks the account sooner). */
static const UINT32 FINAL_ERRORS[] = {
	FREERDP_ERROR_CONNECT_CANCELLED,          FREERDP_ERROR_CONNECT_LOGON_FAILURE,
	FREERDP_ERROR_CONNECT_CLIENT_REVOKED,     FREERDP_ERROR_CONNECT_WRONG_PASSWORD,
	FREERDP_ERROR_CONNECT_ACCESS_DENIED,      FREERDP_ERROR_CONNECT_ACCOUNT_RESTRICTION,
	FREERDP_ERROR_CONNECT_ACCOUNT_LOCKED_OUT, FREERDP_ERROR_CONNECT_ACCOUNT_EXPIRED,
	FREERDP_ERROR_CONNECT_NO_OR_MISSING_CREDENTIALS,
};

static BOOL is_final_error(UINT32 error)
{
	for (size_t x = 0; x < ARRAYSIZE(FINAL_ERRORS); x++)
	{
		if (FINAL_ERRORS[x] == error)
			return TRUE;
	}
	return FALSE;
}

/* Reconnects after a network drop, waiting longer each time; FALSE when it gave up or the app
 * stopped the session. */
static BOOL reconnect(PonteContext* ctx)
{
	freerdp* instance = ctx->common.context.instance;
	for (size_t x = 0; x < ARRAYSIZE(RECONNECT_DELAYS_MS); x++)
	{
		ctx->reconnectAttempt = (UINT32)x + 1;
		notify(ctx, g_ponte.cb.onReconnecting, (jint)ctx->reconnectAttempt,
		       (jint)ARRAYSIZE(RECONNECT_DELAYS_MS));
		if (WaitForSingleObject(ctx->stopEvent, RECONNECT_DELAYS_MS[x]) != WAIT_TIMEOUT)
			return FALSE;
		WLog_INFO(TAG, "reconnect attempt %" PRIu32, ctx->reconnectAttempt);
		if (freerdp_reconnect(instance))
		{
			ctx->openedAt = GetTickCount64();
			return TRUE;
		}
		if (is_stopped(ctx) || is_final_error(freerdp_get_last_error(&ctx->common.context)))
			return FALSE;
	}
	WLog_WARN(TAG, "no reconnect after %" PRIuz " attempts", ARRAYSIZE(RECONNECT_DELAYS_MS));
	return FALSE;
}

/* The connection broke: reconnect after a network drop, report anything else. */
static BOOL on_connection_lost(PonteContext* ctx)
{
	freerdp* instance = ctx->common.context.instance;
	if (is_stopped(ctx) || !is_network_drop(instance) ||
	    is_final_error(freerdp_get_last_error(&ctx->common.context)))
		return FALSE;
	if (GetTickCount64() - ctx->openedAt < EARLY_DROP_MS)
	{
		WLog_WARN(TAG, "the server closed the session right after it opened");
		ctx->endError = PONTE_ERROR_ENDED_AFTER_LOGIN;
		return FALSE;
	}
	return reconnect(ctx);
}

static BOOL run_events(PonteContext* ctx)
{
	rdpContext* context = &ctx->common.context;
	HANDLE handles[MAXIMUM_WAIT_OBJECTS] = { 0 };
	const DWORD count = freerdp_get_event_handles(context, handles, ARRAYSIZE(handles));
	if (count == 0)
		return FALSE;
	if (WaitForMultipleObjects(count, handles, FALSE, INFINITE) == WAIT_FAILED)
		return FALSE;
	if (freerdp_check_event_handles(context))
		return TRUE;
	return on_connection_lost(ctx);
}

/* What the app hears when the session ends. */
static UINT32 get_end_error(PonteContext* ctx)
{
	/* Stopped by the app: nothing to report, whatever the connection said before. */
	if (is_stopped(ctx))
		return FREERDP_ERROR_CONNECT_CANCELLED;
	if (ctx->endError)
		return ctx->endError;
	return freerdp_get_last_error(&ctx->common.context);
}

static DWORD WINAPI session_thread(LPVOID arg)
{
	PonteContext* ctx = (PonteContext*)arg;
	rdpContext* context = &ctx->common.context;
	freerdp* instance = context->instance;

	/* Stay attached for the whole session: callbacks come often from this thread. */
	JNIEnv* env = NULL;
	const BOOL attached =
	    (*g_ponte.vm)->AttachCurrentThread(g_ponte.vm, &env, NULL) == JNI_OK;

	if (freerdp_connect(instance))
	{
		while (!freerdp_shall_disconnect_context(context) && run_events(ctx))
			;
	}

	const UINT32 error = get_end_error(ctx);
	WLog_INFO(TAG, "session ended: 0x%08" PRIx32, error);
	freerdp_disconnect(instance);
	notify(ctx, g_ponte.cb.onDisconnected, (jint)error);
	ponte_release_env(attached);
	return 0;
}

BOOL ponte_session_start(PonteContext* ctx)
{
	if (!ctx || ctx->common.thread)
		return FALSE;
	ctx->common.thread = CreateThread(NULL, 0, session_thread, ctx, 0, NULL);
	return ctx->common.thread != NULL;
}

void ponte_session_stop(PonteContext* ctx)
{
	if (!ctx || !ctx->common.thread)
		return;
	(void)SetEvent(ctx->stopEvent);
	freerdp_abort_connect_context(&ctx->common.context);
	(void)WaitForSingleObject(ctx->common.thread, INFINITE);
	(void)CloseHandle(ctx->common.thread);
	ctx->common.thread = NULL;
}

jlongArray ponte_session_stats(JNIEnv* env, PonteContext* ctx)
{
	if (!ctx)
		return NULL;
	rdpContext* context = &ctx->common.context;
	rdpSettings* settings = context->settings;
	UINT64 inBytes = 0;
	UINT64 outBytes = 0;
	UINT64 inPackets = 0;
	UINT64 outPackets = 0;
	if (ctx->connected)
		(void)freerdp_get_stats(context->rdp, &inBytes, &outBytes, &inPackets, &outPackets);

	const jlong values[] = {
		freerdp_settings_get_uint32(settings, FreeRDP_DesktopWidth),
		freerdp_settings_get_uint32(settings, FreeRDP_DesktopHeight),
		(jlong)inBytes,
		(jlong)outBytes,
		InterlockedExchange(&ctx->frames, 0),
		freerdp_settings_get_bool(settings, FreeRDP_SupportGraphicsPipeline),
		freerdp_settings_get_bool(settings, FreeRDP_GfxH264),
		freerdp_settings_get_bool(settings, FreeRDP_GfxAVC444v2),
		ctx->reconnectAttempt,
		freerdp_settings_get_uint32(settings, FreeRDP_ColorDepth),
	};
	jlongArray array = (*env)->NewLongArray(env, ARRAYSIZE(values));
	if (array)
		(*env)->SetLongArrayRegion(env, array, 0, ARRAYSIZE(values), values);
	return array;
}
