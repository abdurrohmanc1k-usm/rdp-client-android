/*
 * CapivaRDP: the remote cursor. FreeRDP decodes each cursor once (New); the app gets its pixels as
 * ARGB ints when the server shows it (Set) and draws it itself, as a pointer icon or an overlay.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <winpr/sysinfo.h>
#include <freerdp/codec/color.h>
#include <freerdp/gdi/gdi.h>
#include <freerdp/graphics.h>

#include "ponte.h"

typedef struct
{
	rdpPointer pointer; /* must stay first */
	UINT32* argb;
} PontePointer;

static void call(rdpContext* context, jmethodID method, ...)
{
	PonteContext* ctx = (PonteContext*)context;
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

static BOOL pointer_new(rdpContext* context, rdpPointer* pointer)
{
	PontePointer* p = (PontePointer*)pointer;
	const size_t pixels = (size_t)pointer->width * pointer->height;
	if (pixels == 0)
		return TRUE;
	p->argb = winpr_aligned_malloc(pixels * 4, 16);
	if (!p->argb)
		return FALSE;
	/* BGRA in memory is ARGB as a little endian int, what Bitmap.createBitmap reads. */
	if (!freerdp_image_copy_from_pointer_data((BYTE*)p->argb, PIXEL_FORMAT_BGRA32, 0, 0, 0,
	                                          pointer->width, pointer->height,
	                                          pointer->xorMaskData, pointer->lengthXorMask,
	                                          pointer->andMaskData, pointer->lengthAndMask,
	                                          pointer->xorBpp, &context->gdi->palette))
	{
		winpr_aligned_free(p->argb);
		p->argb = NULL;
		return FALSE;
	}
	return TRUE;
}

static void pointer_free(rdpContext* context, rdpPointer* pointer)
{
	PontePointer* p = (PontePointer*)pointer;
	winpr_aligned_free(p->argb);
	p->argb = NULL;
}

static BOOL pointer_set(rdpContext* context, rdpPointer* pointer)
{
	PontePointer* p = (PontePointer*)pointer;
	PonteContext* ctx = (PonteContext*)context;
	if (!p->argb)
	{
		call(context, g_ponte.cb.onPointerHidden);
		return TRUE;
	}

	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (!env)
		return TRUE;
	const jsize count = (jsize)(pointer->width * pointer->height);
	jintArray pixels = (*env)->NewIntArray(env, count);
	if (pixels)
	{
		(*env)->SetIntArrayRegion(env, pixels, 0, count, (const jint*)p->argb);
		(*env)->CallVoidMethod(env, ctx->callbacks, g_ponte.cb.onPointer, pixels,
		                       (jint)pointer->width, (jint)pointer->height, (jint)pointer->xPos,
		                       (jint)pointer->yPos);
		ponte_check_exception(env);
		(*env)->DeleteLocalRef(env, pixels);
	}
	ponte_release_env(attached);
	return TRUE;
}

static BOOL pointer_set_null(rdpContext* context)
{
	call(context, g_ponte.cb.onPointerHidden);
	return TRUE;
}

static BOOL pointer_set_default(rdpContext* context)
{
	call(context, g_ponte.cb.onPointerDefault);
	return TRUE;
}

static BOOL pointer_set_position(rdpContext* context, UINT32 x, UINT32 y)
{
	call(context, g_ponte.cb.onPointerPosition, (jint)x, (jint)y);
	return TRUE;
}

BOOL ponte_pointer_register(rdpGraphics* graphics)
{
	rdpPointer pointer = { 0 };
	pointer.size = sizeof(PontePointer);
	pointer.New = pointer_new;
	pointer.Free = pointer_free;
	pointer.Set = pointer_set;
	pointer.SetNull = pointer_set_null;
	pointer.SetDefault = pointer_set_default;
	pointer.SetPosition = pointer_set_position;
	graphics_register_pointer(graphics, &pointer);
	return TRUE;
}
