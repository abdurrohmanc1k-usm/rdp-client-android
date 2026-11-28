/*
 * CapivaRDP: copies what FreeRDP's GDI drew into the app's Surface. The Surface's buffer has the
 * remote desktop's size; the view scales it, so the copy is a plain row by row memcpy of the
 * changed area.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <string.h>

#include <android/native_window.h>

#include <freerdp/gdi/gdi.h>
#include <freerdp/log.h>
#include <freerdp/update.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.render")

void ponte_render_init(PonteContext* ctx)
{
	(void)InitializeCriticalSectionAndSpinCount(&ctx->windowLock, 4000);
}

void ponte_render_uninit(PonteContext* ctx)
{
	/* The session thread is gone and FreeRDP may have freed the update object already. */
	if (ctx->window)
		ANativeWindow_release(ctx->window);
	ctx->window = NULL;
	DeleteCriticalSection(&ctx->windowLock);
}

/* Matches the window's buffers to the desktop size; with windowLock held. */
static void fit_window(PonteContext* ctx, const rdpGdi* gdi)
{
	if (!ctx->window || !gdi)
		return;
	if ((ctx->windowWidth == gdi->width) && (ctx->windowHeight == gdi->height))
		return;
	(void)ANativeWindow_setBuffersGeometry(ctx->window, gdi->width, gdi->height,
	                                       WINDOW_FORMAT_RGBX_8888);
	ctx->windowWidth = gdi->width;
	ctx->windowHeight = gdi->height;
	ctx->fullRedraw = TRUE;
}

static void copy_rows(const rdpGdi* gdi, const ANativeWindow_Buffer* buffer, const ARect* area)
{
	const INT32 left = MAX(area->left, 0);
	const INT32 top = MAX(area->top, 0);
	const INT32 right = MIN(area->right, MIN(gdi->width, buffer->width));
	const INT32 bottom = MIN(area->bottom, MIN(gdi->height, buffer->height));
	if ((right <= left) || (bottom <= top))
		return;

	const size_t bytes = (size_t)(right - left) * 4;
	const size_t dstStride = (size_t)buffer->stride * 4;
	for (INT32 y = top; y < bottom; y++)
	{
		const BYTE* src = gdi->primary_buffer + (size_t)y * gdi->stride + (size_t)left * 4;
		BYTE* dst = (BYTE*)buffer->bits + (size_t)y * dstStride + (size_t)left * 4;
		memcpy(dst, src, bytes);
	}
}

/* Copies `area` (or everything after a resize or a new window); with windowLock held. */
static void blit(PonteContext* ctx, const rdpGdi* gdi, ARect area)
{
	if (!ctx->window || !gdi || !gdi->primary_buffer)
		return;
	fit_window(ctx, gdi);
	if (ctx->fullRedraw)
	{
		area.left = 0;
		area.top = 0;
		area.right = gdi->width;
		area.bottom = gdi->height;
	}

	ANativeWindow_Buffer buffer = { 0 };
	/* lock widens `area` when the buffer it hands out does not hold the previous frame */
	if (ANativeWindow_lock(ctx->window, &buffer, &area) != 0)
		return;
	copy_rows(gdi, &buffer, &area);
	(void)ANativeWindow_unlockAndPost(ctx->window);
	ctx->fullRedraw = FALSE;
}

static ARect invalid_bounds(const HGDI_WND hwnd)
{
	ARect area = { INT32_MAX, INT32_MAX, 0, 0 };
	for (INT32 i = 0; i < hwnd->ninvalid; i++)
	{
		const GDI_RGN* rect = &hwnd->cinvalid[i];
		area.left = MIN(area.left, rect->x);
		area.top = MIN(area.top, rect->y);
		area.right = MAX(area.right, rect->x + rect->w);
		area.bottom = MAX(area.bottom, rect->y + rect->h);
	}
	return area;
}

BOOL ponte_render_begin_paint(rdpContext* context)
{
	return TRUE;
}

BOOL ponte_render_end_paint(rdpContext* context)
{
	PonteContext* ctx = (PonteContext*)context;
	rdpGdi* gdi = context->gdi;
	if (!gdi || !gdi->primary || !gdi->primary->hdc || !gdi->primary->hdc->hwnd)
		return TRUE;

	HGDI_WND hwnd = gdi->primary->hdc->hwnd;
	if ((hwnd->ninvalid < 1) && !ctx->fullRedraw)
		return TRUE;

	EnterCriticalSection(&ctx->windowLock);
	blit(ctx, gdi, invalid_bounds(hwnd));
	LeaveCriticalSection(&ctx->windowLock);

	hwnd->invalid->null = TRUE;
	hwnd->ninvalid = 0;
	(void)InterlockedIncrement(&ctx->frames);
	if (ctx->firstFramePending)
	{
		ctx->firstFramePending = FALSE;
		BOOL attached = FALSE;
		JNIEnv* env = ponte_env(&attached);
		if (env)
		{
			(*env)->CallVoidMethod(env, ctx->callbacks, g_ponte.cb.onFrame);
			ponte_check_exception(env);
		}
		ponte_release_env(attached);
	}
	return TRUE;
}

BOOL ponte_render_desktop_resize(rdpContext* context)
{
	PonteContext* ctx = (PonteContext*)context;
	rdpSettings* settings = context->settings;
	const UINT32 width = freerdp_settings_get_uint32(settings, FreeRDP_DesktopWidth);
	const UINT32 height = freerdp_settings_get_uint32(settings, FreeRDP_DesktopHeight);
	if (context->gdi && !gdi_resize(context->gdi, width, height))
		return FALSE;

	EnterCriticalSection(&ctx->windowLock);
	fit_window(ctx, context->gdi);
	LeaveCriticalSection(&ctx->windowLock);

	BOOL attached = FALSE;
	JNIEnv* env = ponte_env(&attached);
	if (env)
	{
		(*env)->CallVoidMethod(env, ctx->callbacks, g_ponte.cb.onResized, (jint)width,
		                       (jint)height);
		ponte_check_exception(env);
	}
	ponte_release_env(attached);
	return TRUE;
}

void ponte_render_set_window(PonteContext* ctx, ANativeWindow* window)
{
	if (!ctx)
	{
		if (window)
			ANativeWindow_release(window);
		return;
	}

	rdpContext* context = &ctx->common.context;
	/* Same lock order as painting: the update lock, then the window lock. */
	rdp_update_lock(context->update);
	EnterCriticalSection(&ctx->windowLock);
	if (ctx->window)
		ANativeWindow_release(ctx->window);
	ctx->window = window;
	ctx->windowWidth = 0;
	ctx->windowHeight = 0;
	ctx->fullRedraw = TRUE;
	if (ctx->connected && context->gdi)
	{
		const ARect all = { 0, 0, context->gdi->width, context->gdi->height };
		blit(ctx, context->gdi, all);
	}
	LeaveCriticalSection(&ctx->windowLock);
	rdp_update_unlock(context->update);
}
