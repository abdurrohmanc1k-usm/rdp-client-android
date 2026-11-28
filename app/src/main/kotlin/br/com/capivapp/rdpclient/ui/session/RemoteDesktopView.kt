package br.com.capivapp.rdpclient.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import br.com.capivapp.rdpclient.data.ScalingMode
import br.com.capivapp.rdpclient.data.TouchMode
import br.com.capivapp.rdpclient.rdp.MouseFlags
import br.com.capivapp.rdpclient.rdp.RdpSession
import br.com.capivapp.rdpclient.rdp.RemotePointer
import br.com.capivapp.rdpclient.rdp.Scancodes
import br.com.capivapp.rdpclient.rdp.SyncFlags
import kotlin.math.roundToInt

/**
 * The remote desktop: a SurfaceView FreeRDP draws into, placed and scaled by a [Viewport], under a
 * layer that turns keys, mouse, touch and the soft keyboard into remote input.
 */
@SuppressLint("ViewConstructor")
class RemoteDesktopView(context: Context, private val session: RdpSession) : FrameLayout(context), TouchHost, SurfaceHolder.Callback {
    /** Told when the window size changes (dynamic resolution follows it). */
    var onWindowSize: (Int, Int) -> Unit = { _, _ -> }
    var haptics = true

    override val viewport = Viewport()
    override val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    override var pointerX = 0f
    override var pointerY = 0f

    private val surface = SurfaceView(context)
    private var strategy: TouchStrategy = TouchStrategies.create(TouchMode.TOUCHPAD, this)
    private val keyboard = KeyRouter(session)
    private var cursor: Bitmap? = null
    private var cursorHotX = 0
    private var cursorHotY = 0
    private var cursorHidden = false
    private var buttons = 0
    private var wheelRemainderV = 0f
    private var wheelRemainderH = 0f
    private var keyboardShown = false
    private var scaleBeforeKeyboard = 1f
    private var zoomBeforeKeyboard = 1f
    private var focusX = 0f
    private var focusY = 0f

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(false)
        surface.holder.addCallback(this)
        addView(surface, LayoutParams(1, 1))
    }

    fun setTouchMode(mode: TouchMode) {
        strategy = TouchStrategies.create(mode, this)
        invalidate()
    }

    fun setScaling(mode: ScalingMode) {
        viewport.scaling = mode
        viewport.resetZoom()
        viewportChanged()
    }

    fun setDesktop(width: Int, height: Int) {
        val wasEmpty = viewport.desktopWidth == 0
        val resized = width != viewport.desktopWidth || height != viewport.desktopHeight
        viewport.setDesktop(width, height)
        if (wasEmpty || pointerX >= width || pointerY >= height) {
            pointerX = width / 2f
            pointerY = height / 2f
        }
        // The server followed the smaller window: the desktop fits again without zoom.
        if (keyboardShown && resized && !wasEmpty) {
            viewport.setZoom(1f)
            followFocus()
        }
        viewportChanged()
    }

    /**
     * The on-screen keyboard opened or closed. While it is open the window is shorter: the desktop
     * keeps the scale it had and pans to keep the point in use visible, until the server (if it
     * follows the window) sends a desktop of the new size. Closing it brings the zoom back.
     */
    fun setKeyboardVisible(visible: Boolean) {
        if (visible == keyboardShown) return
        keyboardShown = visible
        if (visible) {
            scaleBeforeKeyboard = viewport.scale
            zoomBeforeKeyboard = viewport.zoom
            return
        }
        viewport.setZoom(zoomBeforeKeyboard)
        viewportChanged()
    }

    /** Pans so the last touched point, or the pointer, stays in sight. */
    fun followFocus() {
        if (!viewport.isReady) return
        viewport.follow(focusX, focusY, FOCUS_MARGIN * resources.displayMetrics.density)
        viewportChanged()
    }

    private fun setFocus(x: Float, y: Float) {
        focusX = x
        focusY = y
    }

    fun setPointer(pointer: RemotePointer) {
        cursorHidden = pointer == RemotePointer.Hidden
        cursor = (pointer as? RemotePointer.Image)?.bitmap
        cursorHotX = (pointer as? RemotePointer.Image)?.hotX ?: 0
        cursorHotY = (pointer as? RemotePointer.Image)?.hotY ?: 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) pointerIcon = iconFor(pointer)
        invalidate()
    }

    /** The server moved its pointer (for instance after a drag ended). */
    fun movePointer(x: Int, y: Int) {
        pointerX = x.toFloat()
        pointerY = y.toFloat()
        setFocus(pointerX, pointerY)
        invalidate()
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
    }

    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    fun latch(scancode: Int, on: Boolean) = keyboard.latch(scancode, on)

    val latched: Set<Int> get() = keyboard.latched

    var onLatchChanged: (Set<Int>) -> Unit
        get() = keyboard.onLatchChanged
        set(value) {
            keyboard.onLatchChanged = value
        }

    fun pressKey(scancode: Int) = keyboard.tap(scancode)

    fun releaseKeys() = keyboard.releaseAll()

    private fun iconFor(pointer: RemotePointer): PointerIcon = when (pointer) {
        RemotePointer.Default -> PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
        RemotePointer.Hidden -> PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
        is RemotePointer.Image -> {
            val scale = viewport.scale.takeIf { it > 0f } ?: 1f
            val bitmap = if (scale == 1f) pointer.bitmap else Bitmap.createScaledBitmap(
                pointer.bitmap,
                (pointer.bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (pointer.bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
            PointerIcon.create(bitmap, pointer.hotX * scale, pointer.hotY * scale)
        }
    }

    /** A physical keyboard types into the session as soon as the window shows. */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { requestFocus() }
    }

    // ---- surface ----

    override fun surfaceCreated(holder: SurfaceHolder) = session.setSurface(holder.surface)

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = session.setSurface(holder.surface)

    override fun surfaceDestroyed(holder: SurfaceHolder) = session.setSurface(null)

    // ---- layout ----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewport.setWindow(w, h)
        if (keyboardShown) {
            viewport.keepScale(scaleBeforeKeyboard)
            followFocus()
        }
        onWindowSize(w, h)
        viewportChanged()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        val w = viewport.shownWidth.roundToInt().coerceAtLeast(1)
        val h = viewport.shownHeight.roundToInt().coerceAtLeast(1)
        surface.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val x = viewport.offsetX.roundToInt()
        val y = viewport.offsetY.roundToInt()
        surface.layout(x, y, x + surface.measuredWidth, y + surface.measuredHeight)
    }

    override fun viewportChanged() {
        requestLayout()
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!strategy.drawsPointer || cursorHidden || !viewport.isReady) return
        val bitmap = cursor ?: DefaultCursor.bitmap(context)
        val hotX = if (cursor == null) 0 else cursorHotX
        val hotY = if (cursor == null) 0 else cursorHotY
        val (x, y) = viewport.toWindow(pointerX, pointerY)
        val scale = if (cursor == null) 1f else viewport.scale.coerceAtLeast(MIN_CURSOR_SCALE)
        canvas.save()
        canvas.translate(x - hotX * scale, y - hotY * scale)
        canvas.scale(scale, scale)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        canvas.restore()
    }

    // ---- TouchHost ----

    override fun mouse(flags: Int) {
        session.mouse(flags, pointerX.toInt(), pointerY.toInt())
        if (flags and MouseFlags.MOVE != 0) invalidate()
    }

    override fun wheel(base: Int, delta: Int) = session.mouse(MouseFlags.wheel(base, delta), pointerX.toInt(), pointerY.toInt())

    override fun touch(flags: Int, finger: Int, x: Float, y: Float) = session.touch(flags, finger, x.toInt(), y.toInt())

    override fun haptic() {
        if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    override fun schedule(delayMs: Long, block: () -> Unit): Runnable = Runnable(block).also { postDelayed(it, delayMs) }

    override fun unschedule(task: Runnable) {
        removeCallbacks(task)
    }

    // ---- mouse and touch ----

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!viewport.isReady) return true
        if (isMouse(event)) return onMouse(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        val handled = strategy.onTouch(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) focusOnTouch(event)
        return handled
    }

    /** A mouse clicks where it points, whatever the touch mode (a VM's absolute pointer too). */
    private fun isMouse(event: MotionEvent) =
        event.isFromSource(InputDevice.SOURCE_MOUSE) || event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE

    /** Direct touch: where the finger went down; touchpad: the pointer it moves. */
    private fun focusOnTouch(event: MotionEvent) {
        if (strategy.drawsPointer) {
            setFocus(pointerX, pointerY)
            return
        }
        val (x, y) = viewport.toDesktop(event.x, event.y)
        setFocus(x, y)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!viewport.isReady || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(event)
        return onMouse(event)
    }

    private fun onMouse(event: MotionEvent): Boolean {
        val (x, y) = viewport.toDesktop(event.x, event.y)
        pointerX = x.coerceIn(0f, (viewport.desktopWidth - 1).toFloat())
        pointerY = y.coerceIn(0f, (viewport.desktopHeight - 1).toFloat())
        setFocus(pointerX, pointerY)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> mouse(MouseFlags.MOVE)
            MotionEvent.ACTION_BUTTON_PRESS -> button(event.actionButton, down = true)
            MotionEvent.ACTION_BUTTON_RELEASE -> button(event.actionButton, down = false)
            MotionEvent.ACTION_SCROLL -> scroll(event)
            // Pointers that report no buttons (absolute tablets) never send BUTTON_PRESS.
            MotionEvent.ACTION_DOWN -> if (event.buttonState == 0) button(MotionEvent.BUTTON_PRIMARY, down = true)
            MotionEvent.ACTION_UP -> releaseButtons(event.buttonState)
        }
        return true
    }

    private fun button(button: Int, down: Boolean) {
        requestFocus()
        buttons = if (down) buttons or button else buttons and button.inv()
        BUTTONS[button]?.let { flag -> mouse(if (down) MouseFlags.DOWN or flag else flag) }
        EXTENDED_BUTTONS[button]?.let { flag ->
            session.extendedMouse(if (down) MouseFlags.XDOWN or flag else flag, pointerX.toInt(), pointerY.toInt())
        }
    }

    /** Releases buttons Android stopped reporting without a release event. */
    private fun releaseButtons(state: Int) {
        BUTTONS.keys.filter { buttons and it != 0 && state and it == 0 }.forEach { button(it, down = false) }
    }

    private fun scroll(event: MotionEvent) {
        wheelRemainderV += event.getAxisValue(MotionEvent.AXIS_VSCROLL) * MouseFlags.WHEEL_STEP
        wheelRemainderH += event.getAxisValue(MotionEvent.AXIS_HSCROLL) * MouseFlags.WHEEL_STEP
        val vertical = wheelRemainderV.toInt()
        val horizontal = wheelRemainderH.toInt()
        if (vertical != 0) {
            wheel(MouseFlags.WHEEL, vertical)
            wheelRemainderV -= vertical
        }
        if (horizontal != 0) {
            wheel(MouseFlags.HWHEEL, horizontal)
            wheelRemainderH -= horizontal
        }
    }

    // ---- keyboard ----

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (keyboard.handles(event)) {
            if (keyboardShown && event.action == KeyEvent.ACTION_DOWN) followFocus()
            return keyboard.route(event)
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) keyboard.releaseAll()
        session.onWindowFocus(hasWindowFocus)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return RemoteInputConnection(this, keyboard)
    }

    private companion object {
        /** How far from the edges, in dp, the point in use is kept. */
        const val FOCUS_MARGIN = 64f
        const val MIN_CURSOR_SCALE = 0.75f

        val BUTTONS = mapOf(
            MotionEvent.BUTTON_PRIMARY to MouseFlags.BUTTON1,
            MotionEvent.BUTTON_SECONDARY to MouseFlags.BUTTON2,
            MotionEvent.BUTTON_TERTIARY to MouseFlags.BUTTON3,
        )
        val EXTENDED_BUTTONS = mapOf(
            MotionEvent.BUTTON_BACK to MouseFlags.XBUTTON1,
            MotionEvent.BUTTON_FORWARD to MouseFlags.XBUTTON2,
        )
    }
}

/**
 * Keys to the session. Physical keys travel as scancodes; characters from the soft keyboard as
 * Unicode, so they come out right whatever the remote layout is. Modifiers latched from the extra
 * keys row wrap the next key.
 */
class KeyRouter(private val session: RdpSession) {
    private val pressed = mutableSetOf<Int>()
    private var locks = -1
    val latched = mutableSetOf<Int>()
    var onLatchChanged: (Set<Int>) -> Unit = {}

    /** Keys Android keeps (navigation back, volume) are not sent. */
    fun handles(event: KeyEvent): Boolean = event.keyCode !in LOCAL_KEYS

    fun route(event: KeyEvent): Boolean {
        syncLocks(event)
        if (event.action == KeyEvent.ACTION_MULTIPLE) {
            event.characters?.let(::type)
            return true
        }
        if (Scancodes.isPause(event)) {
            if (event.action == KeyEvent.ACTION_DOWN) session.pause()
            return true
        }
        val soft = event.scanCode == 0 || event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0
        val char = event.unicodeChar
        if (soft && char != 0 && !Character.isISOControl(char) && latched.isEmpty()) {
            if (event.action == KeyEvent.ACTION_DOWN) type(String(Character.toChars(char)))
            return true
        }
        val scancode = Scancodes.of(event) ?: return false
        key(scancode, event.action == KeyEvent.ACTION_DOWN, event.repeatCount > 0)
        return true
    }

    private fun syncLocks(event: KeyEvent) {
        val state = (if (event.isCapsLockOn) SyncFlags.CAPS_LOCK else 0) or
            (if (event.isNumLockOn) SyncFlags.NUM_LOCK else 0) or
            (if (event.isScrollLockOn) SyncFlags.SCROLL_LOCK else 0)
        if (state == locks) return
        locks = state
        session.synchronize(state)
    }

    private fun key(scancode: Int, down: Boolean, repeat: Boolean) {
        if (down && latched.isNotEmpty() && scancode !in MODIFIERS) {
            latched.forEach { session.key(it, true) }
            session.key(scancode, true, repeat)
            session.key(scancode, false)
            latched.reversed().forEach { session.key(it, false) }
            clearLatch()
            return
        }
        if (down) pressed += scancode else pressed -= scancode
        session.key(scancode, down, repeat)
    }

    fun type(text: String) {
        if (latched.isEmpty()) {
            session.type(text)
            return
        }
        // Ctrl+C and friends need the key, not the character.
        text.forEach { c -> letterScancode(c)?.let { key(it, down = true, repeat = false) } ?: session.type(c.toString()) }
    }

    fun tap(scancode: Int) {
        val wrapped = latched.isNotEmpty() && scancode !in MODIFIERS
        key(scancode, down = true, repeat = false)
        if (!wrapped) key(scancode, down = false, repeat = false)
    }

    fun latch(scancode: Int, on: Boolean) {
        if (on) latched += scancode else latched -= scancode
        onLatchChanged(latched.toSet())
    }

    private fun clearLatch() {
        latched.clear()
        onLatchChanged(emptySet())
    }

    fun releaseAll() {
        pressed.toList().forEach { session.key(it, false) }
        pressed.clear()
    }

    private fun letterScancode(c: Char): Int? {
        val keyCode = KeyEvent.keyCodeFromString("KEYCODE_${c.uppercaseChar()}")
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return null
        return Scancodes.of(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    }

    private companion object {
        val LOCAL_KEYS = setOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_APP_SWITCH,
        )
        val MODIFIERS = setOf(Scancodes.LEFT_CTRL, Scancodes.LEFT_SHIFT, Scancodes.LEFT_ALT, Scancodes.RIGHT_ALT, Scancodes.LEFT_WIN)
    }
}

/** The soft keyboard's view of the session: committed text is typed, deletions are key presses. */
private class RemoteInputConnection(private val view: RemoteDesktopView, private val keys: KeyRouter) : BaseInputConnection(view, false) {
    private var composing = ""

    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        replaceComposing(text.toString())
        composing = ""
        return true
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
        replaceComposing(text.toString())
        composing = text.toString()
        return true
    }

    override fun finishComposingText(): Boolean {
        composing = ""
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        repeat(beforeLength) { keys.tap(Scancodes.BACKSPACE) }
        repeat(afterLength) { keys.tap(Scancodes.DELETE) }
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean = keys.route(event)

    /** What changed since the last composing text: erase the old part, type the new part. */
    private fun replaceComposing(next: String) {
        view.followFocus()
        val common = composing.commonPrefixWith(next).length
        repeat(composing.length - common) { keys.tap(Scancodes.BACKSPACE) }
        val added = next.substring(common)
        if (added.isNotEmpty()) keys.type(added)
    }
}
