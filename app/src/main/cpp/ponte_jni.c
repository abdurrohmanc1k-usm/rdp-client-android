/*
 * Ponte: the JNI surface. RdpNative's static methods land here and forward to the session.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include <android/native_window_jni.h>
#include <media/NdkMediaCodec.h>

#include <winpr/string.h>
#include <freerdp/input.h>
#include <freerdp/version.h>
#include <freerdp/log.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.jni")

#define PACKAGE "io/github/mateusseiboth/ponte/rdp/"

PonteJni g_ponte = { 0 };

JNIEnv* ponte_env(BOOL* attached)
{
	JNIEnv* env = NULL;
	*attached = FALSE;
	if ((*g_ponte.vm)->GetEnv(g_ponte.vm, (void**)&env, JNI_VERSION_1_6) == JNI_OK)
		return env;
	if ((*g_ponte.vm)->AttachCurrentThread(g_ponte.vm, &env, NULL) != JNI_OK)
		return NULL;
	*attached = TRUE;
	return env;
}

void ponte_release_env(BOOL attached)
{
	if (attached)
		(*g_ponte.vm)->DetachCurrentThread(g_ponte.vm);
}

jstring ponte_new_string(JNIEnv* env, const char* utf8)
{
	if (!utf8)
		return NULL;
	return (*env)->NewStringUTF(env, utf8);
}

char* ponte_get_string(JNIEnv* env, jstring value)
{
	if (!value)
		return NULL;
	const char* chars = (*env)->GetStringUTFChars(env, value, NULL);
	if (!chars)
		return NULL;
	char* copy = _strdup(chars);
	(*env)->ReleaseStringUTFChars(env, value, chars);
	return copy;
}

BOOL ponte_check_exception(JNIEnv* env)
{
	if (!(*env)->ExceptionCheck(env))
		return FALSE;
	(*env)->ExceptionDescribe(env);
	(*env)->ExceptionClear(env);
	return TRUE;
}

static PonteContext* session_of(jlong handle)
{
	return (PonteContext*)(intptr_t)handle;
}

static rdpInput* input_of(jlong handle)
{
	PonteContext* ctx = session_of(handle);
	if (!ctx || !ctx->connected)
		return NULL;
	return ctx->common.context.input;
}

static jlong jni_create(JNIEnv* env, jclass cls, jobject callbacks)
{
	return (jlong)(intptr_t)ponte_session_new(env, callbacks);
}

static void jni_destroy(JNIEnv* env, jclass cls, jlong handle)
{
	ponte_session_free(session_of(handle));
}

static jboolean jni_apply(JNIEnv* env, jclass cls, jlong handle, jstring name, jstring value)
{
	char* cname = ponte_get_string(env, name);
	char* cvalue = ponte_get_string(env, value);
	const BOOL rc = cname && cvalue && ponte_session_apply(session_of(handle), cname, cvalue);
	free(cname);
	free(cvalue);
	return rc ? JNI_TRUE : JNI_FALSE;
}

static jboolean jni_add_drive(JNIEnv* env, jclass cls, jlong handle, jstring name, jstring path)
{
	char* cname = ponte_get_string(env, name);
	char* cpath = ponte_get_string(env, path);
	const BOOL rc = cname && cpath && ponte_session_add_drive(session_of(handle), cname, cpath);
	free(cname);
	free(cpath);
	return rc ? JNI_TRUE : JNI_FALSE;
}

static void jni_set_drive_callbacks(JNIEnv* env, jclass cls, jlong handle, jobject drives)
{
	ponte_session_set_drive_callbacks(env, session_of(handle), drives);
}

static jboolean jni_connect(JNIEnv* env, jclass cls, jlong handle)
{
	return ponte_session_start(session_of(handle)) ? JNI_TRUE : JNI_FALSE;
}

static void jni_disconnect(JNIEnv* env, jclass cls, jlong handle)
{
	ponte_session_stop(session_of(handle));
}

static void jni_set_surface(JNIEnv* env, jclass cls, jlong handle, jobject surface)
{
	ANativeWindow* window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
	ponte_render_set_window(session_of(handle), window);
}

static void jni_send_key(JNIEnv* env, jclass cls, jlong handle, jint scancode, jboolean down,
                         jboolean repeat)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_keyboard_event_ex(input, down, repeat, (UINT32)scancode);
}

static void jni_send_unicode(JNIEnv* env, jclass cls, jlong handle, jint code, jboolean down)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_unicode_keyboard_event(input, down ? 0 : KBD_FLAGS_RELEASE,
		                                                (UINT16)code);
}

static void jni_send_mouse(JNIEnv* env, jclass cls, jlong handle, jint flags, jint x, jint y)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_mouse_event(input, (UINT16)flags, (UINT16)x, (UINT16)y);
}

static void jni_send_extended_mouse(JNIEnv* env, jclass cls, jlong handle, jint flags, jint x,
                                    jint y)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_extended_mouse_event(input, (UINT16)flags, (UINT16)x, (UINT16)y);
}

static void jni_send_touch(JNIEnv* env, jclass cls, jlong handle, jint flags, jint finger,
                           jint pressure, jint x, jint y)
{
	PonteContext* ctx = session_of(handle);
	if (ctx && ctx->connected)
		(void)freerdp_client_handle_touch(&ctx->common, (UINT32)flags, finger, (UINT32)pressure, x,
		                                  y);
}

static void jni_send_synchronize(JNIEnv* env, jclass cls, jlong handle, jint flags)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_synchronize_event(input, (UINT32)flags);
}

static void jni_send_pause(JNIEnv* env, jclass cls, jlong handle)
{
	rdpInput* input = input_of(handle);
	if (input)
		(void)freerdp_input_send_keyboard_pause_event(input);
}

static void jni_request_layout(JNIEnv* env, jclass cls, jlong handle, jint width, jint height,
                               jint scale)
{
	ponte_display_request(session_of(handle), (UINT32)width, (UINT32)height, (UINT32)scale);
}

static void jni_set_local_clipboard(JNIEnv* env, jclass cls, jlong handle, jstring text,
                                    jbyteArray dib)
{
	PonteContext* ctx = session_of(handle);
	if (!ctx)
		return;

	WCHAR* wtext = NULL;
	size_t textBytes = 0;
	if (text)
	{
		const jsize len = (*env)->GetStringLength(env, text);
		wtext = calloc((size_t)len + 1, sizeof(WCHAR));
		if (wtext)
		{
			(*env)->GetStringRegion(env, text, 0, len, (jchar*)wtext);
			textBytes = ((size_t)len + 1) * sizeof(WCHAR);
		}
	}

	BYTE* bytes = NULL;
	size_t dibBytes = 0;
	if (dib)
	{
		const jsize len = (*env)->GetArrayLength(env, dib);
		bytes = malloc((size_t)len);
		if (bytes)
		{
			(*env)->GetByteArrayRegion(env, dib, 0, len, (jbyte*)bytes);
			dibBytes = (size_t)len;
		}
	}

	ponte_clipboard_set_local(ctx, wtext, textBytes, bytes, dibBytes);
	free(wtext);
	free(bytes);
}

static jlongArray jni_stats(JNIEnv* env, jclass cls, jlong handle)
{
	return ponte_session_stats(env, session_of(handle));
}

static jboolean jni_has_h264_decoder(JNIEnv* env, jclass cls)
{
	AMediaCodec* codec = AMediaCodec_createDecoderByType("video/avc");
	if (!codec)
		return JNI_FALSE;
	AMediaCodec_delete(codec);
	return JNI_TRUE;
}

static jstring jni_version(JNIEnv* env, jclass cls)
{
	return ponte_new_string(env, freerdp_get_version_string());
}

static const JNINativeMethod NATIVE_METHODS[] = {
	{ "create", "(L" PACKAGE "NativeCallbacks;)J", (void*)jni_create },
	{ "destroy", "(J)V", (void*)jni_destroy },
	{ "apply", "(JLjava/lang/String;Ljava/lang/String;)Z", (void*)jni_apply },
	{ "addDrive", "(JLjava/lang/String;Ljava/lang/String;)Z", (void*)jni_add_drive },
	{ "setDriveCallbacks", "(JL" PACKAGE "DriveCallbacks;)V", (void*)jni_set_drive_callbacks },
	{ "connect", "(J)Z", (void*)jni_connect },
	{ "disconnect", "(J)V", (void*)jni_disconnect },
	{ "setSurface", "(JLandroid/view/Surface;)V", (void*)jni_set_surface },
	{ "sendKey", "(JIZZ)V", (void*)jni_send_key },
	{ "sendUnicode", "(JIZ)V", (void*)jni_send_unicode },
	{ "sendMouse", "(JIII)V", (void*)jni_send_mouse },
	{ "sendExtendedMouse", "(JIII)V", (void*)jni_send_extended_mouse },
	{ "sendTouch", "(JIIIII)V", (void*)jni_send_touch },
	{ "sendSynchronize", "(JI)V", (void*)jni_send_synchronize },
	{ "sendPause", "(J)V", (void*)jni_send_pause },
	{ "requestLayout", "(JIII)V", (void*)jni_request_layout },
	{ "setLocalClipboard", "(JLjava/lang/String;[B)V", (void*)jni_set_local_clipboard },
	{ "stats", "(J)[J", (void*)jni_stats },
	{ "hasH264Decoder", "()Z", (void*)jni_has_h264_decoder },
	{ "version", "()Ljava/lang/String;", (void*)jni_version },
};

typedef struct
{
	jmethodID* id;
	const char* name;
	const char* signature;
} MethodSpec;

static BOOL find_methods(JNIEnv* env, const char* className, const MethodSpec* specs, size_t count)
{
	jclass cls = (*env)->FindClass(env, className);
	if (!cls)
		return FALSE;
	for (size_t i = 0; i < count; i++)
	{
		*specs[i].id = (*env)->GetMethodID(env, cls, specs[i].name, specs[i].signature);
		if (!*specs[i].id)
			return FALSE;
	}
	(*env)->DeleteLocalRef(env, cls);
	return TRUE;
}

static BOOL find_callbacks(JNIEnv* env)
{
	PonteCallbackIds* c = &g_ponte.cb;
	const MethodSpec specs[] = {
		{ &c->onConnected, "onConnected", "(II)V" },
		{ &c->onResized, "onResized", "(II)V" },
		{ &c->onDisconnected, "onDisconnected", "(I)V" },
		{ &c->onReconnecting, "onReconnecting", "(I)V" },
		{ &c->onAuthenticate, "onAuthenticate",
		  "(ILjava/lang/String;Ljava/lang/String;)[Ljava/lang/String;" },
		{ &c->onVerifyCertificate, "onVerifyCertificate",
		  "(Ljava/lang/String;ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;"
		  "Ljava/lang/String;Ljava/lang/String;I)I" },
		{ &c->onPointer, "onPointer", "([IIIII)V" },
		{ &c->onPointerHidden, "onPointerHidden", "()V" },
		{ &c->onPointerDefault, "onPointerDefault", "()V" },
		{ &c->onPointerPosition, "onPointerPosition", "(II)V" },
		{ &c->onRemoteClipboardText, "onRemoteClipboardText", "(Ljava/lang/String;)V" },
		{ &c->onRemoteClipboardImage, "onRemoteClipboardImage", "([B)V" },
		{ &c->onRemoteClipboardFiles, "onRemoteClipboardFiles", "()V" },
		{ &c->onFrame, "onFrame", "()V" },
	};
	return find_methods(env, PACKAGE "NativeCallbacks", specs, ARRAYSIZE(specs));
}

static BOOL find_drive_callbacks(JNIEnv* env)
{
	PonteDriveIds* d = &g_ponte.drive;
	const MethodSpec specs[] = {
		{ &d->open, "open", "(ILjava/lang/String;IIII)[J" },
		{ &d->close, "close", "(J)V" },
		{ &d->read, "read", "(JJI)[B" },
		{ &d->write, "write", "(JJ[B)I" },
		{ &d->stat, "stat", "(J)[J" },
		{ &d->list, "list", "(JLjava/lang/String;)[Ljava/lang/String;" },
		{ &d->truncate, "truncate", "(JJ)I" },
		{ &d->remove, "remove", "(J)I" },
		{ &d->rename, "rename", "(JLjava/lang/String;Z)I" },
		{ &d->volume, "volume", "(I)[J" },
	};
	return find_methods(env, PACKAGE "DriveCallbacks", specs, ARRAYSIZE(specs));
}

/* WinPR keeps its own JavaVM pointer (time zone lookup); its JNI_OnLoad is not exported here. */
extern JavaVM* jniVm;

/*
 * Called once by RdpNative's initializer, right after the library loads. WinPR already defines
 * JNI_OnLoad, so the setup happens in this explicit entry point instead.
 */
JNIEXPORT jboolean JNICALL Java_io_github_mateusseiboth_ponte_rdp_RdpNative_init(JNIEnv* env,
                                                                               jclass native)
{
	if ((*env)->GetJavaVM(env, &g_ponte.vm) != JNI_OK)
		return JNI_FALSE;
	jniVm = g_ponte.vm;

	if (!find_callbacks(env) || !find_drive_callbacks(env))
		return JNI_FALSE;
	if ((*env)->RegisterNatives(env, native, NATIVE_METHODS, ARRAYSIZE(NATIVE_METHODS)) != 0)
		return JNI_FALSE;

	ponte_drive_register_provider();
	return JNI_TRUE;
}
