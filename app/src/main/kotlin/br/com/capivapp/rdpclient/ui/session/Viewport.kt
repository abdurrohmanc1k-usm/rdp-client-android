package br.com.capivapp.rdpclient.ui.session

import br.com.capivapp.rdpclient.data.ScalingMode
import kotlin.math.min

/**
 * Where the remote desktop sits in the window: its scale (fit or one to one, times the user's
 * zoom) and its offset. Converts window coordinates to desktop coordinates and back.
 */
class Viewport {
    var windowWidth = 0
        private set
    var windowHeight = 0
        private set
    var desktopWidth = 0
        private set
    var desktopHeight = 0
        private set
    var scaling = ScalingMode.FIT
    var zoom = 1f
        private set
    var offsetX = 0f
        private set
    var offsetY = 0f
        private set

    val scale: Float get() = baseScale() * zoom
    val shownWidth: Float get() = desktopWidth * scale
    val shownHeight: Float get() = desktopHeight * scale
    val isReady: Boolean get() = windowWidth > 0 && windowHeight > 0 && desktopWidth > 0 && desktopHeight > 0

    private fun baseScale(): Float {
        if (desktopWidth == 0 || desktopHeight == 0) return 1f
        val fit = min(windowWidth.toFloat() / desktopWidth, windowHeight.toFloat() / desktopHeight)
        return if (scaling == ScalingMode.FIT) fit else 1f
    }

    fun setWindow(width: Int, height: Int) {
        windowWidth = width
        windowHeight = height
        clamp()
    }

    fun setDesktop(width: Int, height: Int) {
        desktopWidth = width
        desktopHeight = height
        clamp()
    }

    /** Zooms by `factor` keeping the window point (`focusX`, `focusY`) over the same desktop point. */
    fun zoomBy(factor: Float, focusX: Float, focusY: Float) {
        val before = toDesktop(focusX, focusY)
        zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        offsetX = focusX - before.first * scale
        offsetY = focusY - before.second * scale
        clamp()
    }

    fun panBy(dx: Float, dy: Float) {
        offsetX += dx
        offsetY += dy
        clamp()
    }

    fun setZoom(value: Float) {
        zoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        clamp()
    }

    /** Keeps `scale` in a window that changed size, by zooming; never smaller than fitting. */
    fun keepScale(scale: Float) {
        val base = baseScale()
        if (base > 0f) setZoom(scale / base)
    }

    fun resetZoom() {
        zoom = 1f
        clamp()
    }

    /** Pans just enough to keep a desktop point inside the window, with a margin. */
    fun follow(desktopX: Float, desktopY: Float, margin: Float) {
        val (x, y) = toWindow(desktopX, desktopY)
        if (x < margin) offsetX += margin - x
        if (x > windowWidth - margin) offsetX -= x - (windowWidth - margin)
        if (y < margin) offsetY += margin - y
        if (y > windowHeight - margin) offsetY -= y - (windowHeight - margin)
        clamp()
    }

    fun toDesktop(x: Float, y: Float): Pair<Float, Float> {
        val s = scale
        return ((x - offsetX) / s) to ((y - offsetY) / s)
    }

    fun toWindow(desktopX: Float, desktopY: Float): Pair<Float, Float> {
        val s = scale
        return (desktopX * s + offsetX) to (desktopY * s + offsetY)
    }

    /** Centered when smaller than the window, otherwise never showing past the desktop's edges. */
    private fun clamp() {
        offsetX = clampAxis(offsetX, shownWidth, windowWidth.toFloat())
        offsetY = clampAxis(offsetY, shownHeight, windowHeight.toFloat())
    }

    private fun clampAxis(offset: Float, shown: Float, window: Float): Float {
        if (shown <= window) return (window - shown) / 2f
        return offset.coerceIn(window - shown, 0f)
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 5f
    }
}
