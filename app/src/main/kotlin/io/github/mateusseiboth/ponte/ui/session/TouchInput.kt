package io.github.mateusseiboth.ponte.ui.session

import android.os.SystemClock
import android.view.MotionEvent
import io.github.mateusseiboth.ponte.data.TouchMode
import io.github.mateusseiboth.ponte.rdp.MouseFlags
import io.github.mateusseiboth.ponte.rdp.TouchFlags
import kotlin.math.abs
import kotlin.math.hypot

/** What a touch strategy needs from the view that hosts the desktop. */
interface TouchHost {
    val viewport: Viewport
    val touchSlop: Float
    var pointerX: Float
    var pointerY: Float
    fun mouse(flags: Int)
    fun wheel(base: Int, delta: Int)
    fun touch(flags: Int, finger: Int, x: Float, y: Float)
    fun viewportChanged()
    fun haptic()
    fun schedule(delayMs: Long, block: () -> Unit): Runnable
    fun unschedule(task: Runnable)
}

/** Turns finger gestures into remote input; one per touch mode. */
interface TouchStrategy {
    fun onTouch(event: MotionEvent): Boolean
    val drawsPointer: Boolean
}

object TouchStrategies {
    private val FACTORIES: Map<TouchMode, (TouchHost) -> TouchStrategy> = mapOf(
        TouchMode.TOUCHPAD to ::TouchpadTouch,
        TouchMode.DIRECT to ::DirectTouch,
    )

    fun create(mode: TouchMode, host: TouchHost): TouchStrategy = FACTORIES.getValue(mode)(host)
}

/**
 * The screen as a laptop touchpad: one finger moves the pointer, a tap clicks, two fingers
 * scroll (or zoom when they pinch), a two finger tap is a right click, a long press too, and
 * tap then hold drags.
 */
class TouchpadTouch(private val host: TouchHost) : TouchStrategy {
    override val drawsPointer = true

    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var maxFingers = 0
    private var dragging = false
    private var lastTapUp = 0L
    private var startSpan = 0f
    private var lastSpan = 0f
    private var pinching = false
    private var scrollRemainderX = 0f
    private var scrollRemainderY = 0f
    private var longPressDone = false
    private var longPress: Runnable? = null

    override fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(event)
            MotionEvent.ACTION_POINTER_DOWN -> secondFinger(event)
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_POINTER_UP -> resetAnchor(event, skipping = event.actionIndex)
            MotionEvent.ACTION_UP -> up(event)
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun centroid(event: MotionEvent, skipping: Int = -1): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var n = 0
        for (i in 0 until event.pointerCount) {
            if (i == skipping) continue
            x += event.getX(i)
            y += event.getY(i)
            n++
        }
        return if (n == 0) lastX to lastY else (x / n) to (y / n)
    }

    private fun span(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        return hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
    }

    private fun down(event: MotionEvent) {
        lastX = event.x
        lastY = event.y
        downTime = event.eventTime
        moved = false
        maxFingers = 1
        pinching = false
        longPressDone = false
        longPress = host.schedule(LONG_PRESS_MS, ::longPressed)
        // A second tap right after a tap starts a drag.
        if (event.eventTime - lastTapUp < DOUBLE_TAP_MS) {
            dragging = true
            host.mouse(MouseFlags.DOWN or MouseFlags.BUTTON1)
        }
    }

    private fun secondFinger(event: MotionEvent) {
        stopLongPress()
        maxFingers = maxOf(maxFingers, event.pointerCount)
        resetAnchor(event)
        startSpan = span(event)
        lastSpan = startSpan
        scrollRemainderX = 0f
        scrollRemainderY = 0f
    }

    private fun resetAnchor(event: MotionEvent, skipping: Int = -1) {
        val (x, y) = centroid(event, skipping)
        lastX = x
        lastY = y
    }

    private fun move(event: MotionEvent) {
        val (x, y) = centroid(event)
        val dx = x - lastX
        val dy = y - lastY
        if (!moved && hypot(x - lastX, y - lastY) < host.touchSlop && event.pointerCount == 1) return
        if (!moved) stopLongPress()
        moved = true
        lastX = x
        lastY = y
        when {
            event.pointerCount >= 2 -> twoFingers(event, dx, dy, x, y)
            else -> movePointer(dx, dy)
        }
    }

    /** A finger held still on its own is a right click. */
    private fun longPressed() {
        longPress = null
        if (moved || dragging || maxFingers > 1) return
        longPressDone = true
        host.haptic()
        click(MouseFlags.BUTTON2)
    }

    private fun stopLongPress() {
        longPress?.let(host::unschedule)
        longPress = null
    }

    private fun movePointer(dx: Float, dy: Float) {
        val viewport = host.viewport
        host.pointerX = (host.pointerX + dx / viewport.scale).coerceIn(0f, (viewport.desktopWidth - 1).toFloat())
        host.pointerY = (host.pointerY + dy / viewport.scale).coerceIn(0f, (viewport.desktopHeight - 1).toFloat())
        host.mouse(MouseFlags.MOVE)
        viewport.follow(host.pointerX, host.pointerY, FOLLOW_MARGIN)
        host.viewportChanged()
    }

    private fun twoFingers(event: MotionEvent, dx: Float, dy: Float, x: Float, y: Float) {
        val current = span(event)
        if (!pinching && abs(current - startSpan) > host.touchSlop * PINCH_SLOP) pinching = true
        if (pinching && lastSpan > 0f) {
            host.viewport.zoomBy(current / lastSpan, x, y)
            host.viewportChanged()
        }
        lastSpan = current
        if (pinching) return
        scrollRemainderY += dy
        scrollRemainderX += dx
        val notchesY = (scrollRemainderY / SCROLL_STEP_PX).toInt()
        val notchesX = (scrollRemainderX / SCROLL_STEP_PX).toInt()
        if (notchesY != 0) {
            host.wheel(MouseFlags.WHEEL, notchesY * MouseFlags.WHEEL_STEP / 4)
            scrollRemainderY -= notchesY * SCROLL_STEP_PX
        }
        if (notchesX != 0) {
            host.wheel(MouseFlags.HWHEEL, -notchesX * MouseFlags.WHEEL_STEP / 4)
            scrollRemainderX -= notchesX * SCROLL_STEP_PX
        }
    }

    private fun up(event: MotionEvent) {
        stopLongPress()
        val quick = event.eventTime - downTime < TAP_MS
        when {
            dragging -> {
                host.mouse(MouseFlags.BUTTON1)
                dragging = false
            }
            !moved && !longPressDone && quick && maxFingers == 2 -> click(MouseFlags.BUTTON2)
            !moved && !longPressDone && quick && maxFingers >= 3 -> click(MouseFlags.BUTTON3)
            !moved && !longPressDone && quick && maxFingers == 1 -> {
                click(MouseFlags.BUTTON1)
                lastTapUp = SystemClock.uptimeMillis()
                return
            }
        }
        lastTapUp = 0
    }

    private fun cancel() {
        stopLongPress()
        if (dragging) host.mouse(MouseFlags.BUTTON1)
        dragging = false
    }

    private fun click(button: Int) {
        host.mouse(MouseFlags.DOWN or button)
        host.mouse(button)
    }

    private companion object {
        const val TAP_MS = 220L
        const val DOUBLE_TAP_MS = 280L
        const val LONG_PRESS_MS = 550L
        const val SCROLL_STEP_PX = 12f
        const val PINCH_SLOP = 2.5f
        const val FOLLOW_MARGIN = 48f
    }
}

/** Fingers act on the remote screen where they are; with touch input on the server, as real touches. */
class DirectTouch(private val host: TouchHost) : TouchStrategy {
    override val drawsPointer = false

    override fun onTouch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val index = event.actionIndex
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> send(TouchFlags.DOWN, event, index)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> send(TouchFlags.UP, event, index)
            MotionEvent.ACTION_CANCEL -> (0 until event.pointerCount).forEach { send(TouchFlags.CANCEL, event, it) }
            MotionEvent.ACTION_MOVE -> (0 until event.pointerCount).forEach { send(TouchFlags.MOTION, event, it) }
        }
        return true
    }

    private fun send(flags: Int, event: MotionEvent, index: Int) {
        val (x, y) = host.viewport.toDesktop(event.getX(index), event.getY(index))
        host.touch(flags, event.getPointerId(index), x, y)
    }
}
