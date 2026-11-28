/*
 * CapivaRDP: dynamic resolution. The app asks for the size of its window; once the server offers the
 * display control channel, the latest request is sent as the monitor layout and the server
 * resizes the desktop (ponte_render_desktop_resize follows).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
#include <freerdp/channels/disp.h>
#include <freerdp/log.h>

#include "ponte.h"

#define TAG CLIENT_TAG("ponte.display")

/* MS-RDPEDISP 2.2.2.2.1: even width, both sides 200..8192, scale 100..500 percent. */
#define LAYOUT_MIN 200
#define LAYOUT_MAX 8192
#define SCALE_MIN 100
#define SCALE_MAX 500

static UINT on_caps(DispClientContext* disp, UINT32 maxMonitors, UINT32 factorA, UINT32 factorB)
{
	PonteContext* ctx = (PonteContext*)disp->custom;
	ctx->dispReady = TRUE;
	ponte_display_flush(ctx);
	return CHANNEL_RC_OK;
}

void ponte_display_init(PonteContext* ctx, DispClientContext* disp)
{
	ctx->disp = disp;
	disp->custom = ctx;
	disp->DisplayControlCaps = on_caps;
}

void ponte_display_uninit(PonteContext* ctx, DispClientContext* disp)
{
	ctx->disp = NULL;
	ctx->dispReady = FALSE;
}

static UINT32 clamp(UINT32 value, UINT32 low, UINT32 high)
{
	return MIN(MAX(value, low), high);
}

void ponte_display_request(PonteContext* ctx, UINT32 width, UINT32 height, UINT32 scale)
{
	if (!ctx)
		return;
	EnterCriticalSection(&ctx->layoutLock);
	ctx->layoutWidth = clamp(width, LAYOUT_MIN, LAYOUT_MAX) & ~1u;
	ctx->layoutHeight = clamp(height, LAYOUT_MIN, LAYOUT_MAX);
	ctx->layoutScale = clamp(scale, SCALE_MIN, SCALE_MAX);
	ctx->layoutPending = TRUE;
	LeaveCriticalSection(&ctx->layoutLock);
	ponte_display_flush(ctx);
}

/* Device scale factors the protocol allows, the closest one below the desktop scale wins. */
static UINT32 device_scale(UINT32 scale)
{
	if (scale >= 180)
		return 180;
	if (scale >= 140)
		return 140;
	return 100;
}

void ponte_display_flush(PonteContext* ctx)
{
	if (!ctx || !ctx->connected || !ctx->dispReady || !ctx->disp)
		return;

	EnterCriticalSection(&ctx->layoutLock);
	const BOOL pending = ctx->layoutPending;
	DISPLAY_CONTROL_MONITOR_LAYOUT layout = { 0 };
	layout.Flags = DISPLAY_CONTROL_MONITOR_PRIMARY;
	layout.Width = ctx->layoutWidth;
	layout.Height = ctx->layoutHeight;
	layout.DesktopScaleFactor = ctx->layoutScale;
	layout.DeviceScaleFactor = device_scale(ctx->layoutScale);
	layout.Orientation = ORIENTATION_LANDSCAPE;
	ctx->layoutPending = FALSE;
	LeaveCriticalSection(&ctx->layoutLock);
	if (!pending)
		return;

	rdpSettings* settings = ctx->common.context.settings;
	if ((freerdp_settings_get_uint32(settings, FreeRDP_DesktopWidth) == layout.Width) &&
	    (freerdp_settings_get_uint32(settings, FreeRDP_DesktopHeight) == layout.Height) &&
	    (freerdp_settings_get_uint32(settings, FreeRDP_DesktopScaleFactor) ==
	     layout.DesktopScaleFactor))
		return;

	const UINT rc = ctx->disp->SendMonitorLayout(ctx->disp, 1, &layout);
	if (rc != CHANNEL_RC_OK)
		WLog_WARN(TAG, "monitor layout %" PRIu32 "x%" PRIu32 " not sent: %" PRIu32, layout.Width,
		          layout.Height, rc);
}
