package br.com.capivapp.rdpclient.rdp

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Surface
import br.com.capivapp.rdpclient.data.Connection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SessionState {
    data object Idle : SessionState
    data object Connecting : SessionState
    data object Connected : SessionState
    data class Reconnecting(val attempt: Int, val max: Int) : SessionState
    data class Ended(val error: Int) : SessionState
}

/** The cursor the server shows; the app draws it (pointer icon or overlay). */
sealed interface RemotePointer {
    data object Default : RemotePointer
    data object Hidden : RemotePointer
    data class Image(val bitmap: Bitmap, val hotX: Int, val hotY: Int) : RemotePointer
}

data class DesktopSize(val width: Int, val height: Int) {
    val isEmpty get() = width <= 0 || height <= 0
}

/** A question the connection waits on; the UI answers through [respond]. */
sealed class SessionPrompt<T>(private val fallback: T) {
    private val answer = CompletableFuture<T>()

    fun respond(value: T) {
        answer.complete(value)
    }

    fun cancel() = respond(fallback)

    internal fun await(): T = answer.get()

    class Credentials(val gateway: Boolean, val user: String, val domain: String) :
        SessionPrompt<CredentialsAnswer?>(null)

    class Certificate(
        val host: String,
        val port: Int,
        val commonName: String,
        val subject: String,
        val issuer: String,
        val fingerprint: String,
        val oldFingerprint: String?,
        val gateway: Boolean,
    ) : SessionPrompt<Int>(CertAnswer.REJECT) {
        val changed get() = oldFingerprint != null
    }
}

data class CredentialsAnswer(val user: String, val domain: String, val password: String, val save: Boolean)

/** One second of the session, for the information overlay. */
data class SessionStats(
    val width: Int,
    val height: Int,
    val bytesIn: Long,
    val bytesOut: Long,
    val frames: Int,
    val graphicsPipeline: Boolean,
    val h264: Boolean,
    val avc444: Boolean,
    val colorDepth: Int,
) {
    companion object {
        fun from(values: LongArray): SessionStats? {
            if (values.size < 10) return null
            return SessionStats(
                width = values[0].toInt(),
                height = values[1].toInt(),
                bytesIn = values[2],
                bytesOut = values[3],
                frames = values[4].toInt(),
                graphicsPipeline = values[5] != 0L,
                h264 = values[6] != 0L,
                avc444 = values[7] != 0L,
                colorDepth = values[9].toInt(),
            )
        }
    }
}

/**
 * One remote session. FreeRDP runs it on its own thread; input, clipboard and teardown go
 * through this object's single worker thread so the UI never waits on the network.
 */
class RdpSession(
    val id: Int,
    val connection: Connection,
    private val context: Context,
    private val listener: Listener,
) : NativeCallbacks {
    interface Listener {
        fun onSessionEnded(session: RdpSession)
        fun onCredentialsSaved(session: RdpSession, answer: CredentialsAnswer, gateway: Boolean)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "ponte-session-$id") }
    private val drive = connection.redirection.folders.takeIf { it.isNotEmpty() }?.let { SafDrive(context.contentResolver, it) }
    private val clipboard = ClipboardBridge(context) { text, dib -> post { RdpNative.setLocalClipboard(handle, text, dib) } }

    @Volatile private var handle: Long = 0
    @Volatile private var pendingPrompt: SessionPrompt<*>? = null
    @Volatile private var surface: Surface? = null
    private var environment: SessionEnvironment? = null
    private var lastStats: SessionStats? = null

    private val stateFlow = MutableStateFlow<SessionState>(SessionState.Idle)
    private val desktopFlow = MutableStateFlow(DesktopSize(0, 0))
    private val pointerFlow = MutableStateFlow<RemotePointer>(RemotePointer.Default)
    private val pointerPositionFlow = MutableStateFlow(0 to 0)
    private val promptFlow = MutableStateFlow<SessionPrompt<*>?>(null)
    private val firstFrameFlow = MutableStateFlow(false)

    val state: StateFlow<SessionState> = stateFlow.asStateFlow()
    val desktop: StateFlow<DesktopSize> = desktopFlow.asStateFlow()
    val pointer: StateFlow<RemotePointer> = pointerFlow.asStateFlow()
    val pointerPosition: StateFlow<Pair<Int, Int>> = pointerPositionFlow.asStateFlow()
    val prompt: StateFlow<SessionPrompt<*>?> = promptFlow.asStateFlow()
    val hasFrame: StateFlow<Boolean> = firstFrameFlow.asStateFlow()

    val isActive: Boolean get() = stateFlow.value !is SessionState.Ended && stateFlow.value != SessionState.Idle

    /** Connects with the window's size; later calls reuse it for a reconnect. */
    fun start(env: SessionEnvironment) {
        environment = env
        stateFlow.value = SessionState.Connecting
        firstFrameFlow.value = false
        worker.execute {
            releaseNative()
            val created = RdpNative.create(this)
            SettingsMapper.build(connection, env).filter { it.second.isNotEmpty() }.forEach { (name, value) ->
                RdpNative.apply(created, "FreeRDP_$name", value)
            }
            drive?.let { d ->
                RdpNative.setDriveCallbacks(created, d)
                d.devices().forEach { (name, path) -> RdpNative.addDrive(created, name, path) }
            }
            handle = created
            surface?.let { RdpNative.setSurface(created, it) }
            if (!RdpNative.connect(created)) stateFlow.value = SessionState.Ended(RdpErrors.CONNECT_FAILED)
        }
    }

    fun reconnect() {
        environment?.let(::start)
    }

    /** Ends the session; [Listener.onSessionEnded] follows once FreeRDP has stopped. */
    fun disconnect() {
        pendingPrompt?.cancel()
        worker.execute { if (handle != 0L) RdpNative.disconnect(handle) }
    }

    /** Frees everything; the object cannot be started again. */
    fun close() {
        pendingPrompt?.cancel()
        main.post { clipboard.stop() }
        worker.execute { releaseNative() }
        worker.shutdown()
    }

    private fun releaseNative() {
        val old = handle
        handle = 0
        if (old != 0L) RdpNative.destroy(old)
    }

    private fun post(block: () -> Unit) {
        if (worker.isShutdown) return
        worker.execute { if (handle != 0L && stateFlow.value == SessionState.Connected) block() }
    }

    fun setSurface(surface: Surface?) {
        this.surface = surface
        val h = handle
        if (h != 0L) RdpNative.setSurface(h, surface)
    }

    fun key(scancode: Int, down: Boolean, repeat: Boolean = false) = post { RdpNative.sendKey(handle, scancode, down, repeat) }

    fun unicode(code: Int, down: Boolean) = post { RdpNative.sendUnicode(handle, code, down) }

    fun type(text: CharSequence) = post {
        text.forEach { c ->
            RdpNative.sendUnicode(handle, c.code, true)
            RdpNative.sendUnicode(handle, c.code, false)
        }
    }

    fun mouse(flags: Int, x: Int, y: Int) = post { RdpNative.sendMouse(handle, flags, x.clampX(), y.clampY()) }

    fun extendedMouse(flags: Int, x: Int, y: Int) = post { RdpNative.sendExtendedMouse(handle, flags, x.clampX(), y.clampY()) }

    fun touch(flags: Int, finger: Int, x: Int, y: Int) = post { RdpNative.sendTouch(handle, flags, finger, 0, x.clampX(), y.clampY()) }

    fun synchronize(flags: Int) = post { RdpNative.sendSynchronize(handle, flags) }

    fun pause() = post { RdpNative.sendPause(handle) }

    /** Presses the keys in order and lets them go in reverse, like holding a chord. */
    fun chord(vararg scancodes: Int) = post {
        scancodes.forEach { RdpNative.sendKey(handle, it, true, false) }
        scancodes.reversed().forEach { RdpNative.sendKey(handle, it, false, false) }
    }

    fun requestLayout(width: Int, height: Int, scale: Int) {
        val h = handle
        if (h != 0L) worker.execute { RdpNative.requestLayout(h, width, height, scale) }
    }

    fun onWindowFocus(focused: Boolean) {
        if (focused && connection.redirection.clipboard) clipboard.pushLocal()
    }

    /** Polled by the information overlay, about once a second. */
    fun stats(): SessionStats? {
        val h = handle
        if (h == 0L) return lastStats
        return RdpNative.stats(h)?.let(SessionStats::from)?.also { lastStats = it }
    }

    private fun Int.clampX() = coerceIn(0, (desktopFlow.value.width - 1).coerceAtLeast(0))
    private fun Int.clampY() = coerceIn(0, (desktopFlow.value.height - 1).coerceAtLeast(0))

    // ---- NativeCallbacks (FreeRDP threads) ----

    override fun onConnected(width: Int, height: Int) {
        desktopFlow.value = DesktopSize(width, height)
        stateFlow.value = SessionState.Connected
        if (connection.redirection.clipboard) main.post { clipboard.start() }
    }

    override fun onResized(width: Int, height: Int) {
        desktopFlow.value = DesktopSize(width, height)
    }

    override fun onDisconnected(error: Int) {
        stateFlow.value = SessionState.Ended(error)
        main.post {
            clipboard.stop()
            listener.onSessionEnded(this)
        }
    }

    override fun onReconnecting(attempt: Int, max: Int) {
        stateFlow.value = SessionState.Reconnecting(attempt, max)
    }

    override fun onAuthenticate(reason: Int, user: String?, domain: String?): Array<String>? {
        val gateway = AuthReason.isGateway(reason)
        val answer = ask(SessionPrompt.Credentials(gateway, user.orEmpty(), domain.orEmpty())) ?: return null
        if (answer.save) main.post { listener.onCredentialsSaved(this, answer, gateway) }
        return arrayOf(answer.user, answer.domain, answer.password)
    }

    override fun onVerifyCertificate(
        host: String?,
        port: Int,
        commonName: String?,
        subject: String?,
        issuer: String?,
        fingerprint: String?,
        oldFingerprint: String?,
        flags: Int,
    ): Int {
        val prompt = SessionPrompt.Certificate(
            host = host.orEmpty(),
            port = port,
            commonName = commonName.orEmpty(),
            subject = subject.orEmpty(),
            issuer = issuer.orEmpty(),
            fingerprint = fingerprint.orEmpty(),
            oldFingerprint = oldFingerprint?.takeIf { flags and CertFlags.CHANGED != 0 },
            gateway = flags and CertFlags.GATEWAY != 0,
        )
        return ask(prompt)
    }

    private fun <T> ask(prompt: SessionPrompt<T>): T {
        pendingPrompt = prompt
        promptFlow.value = prompt
        val answer = prompt.await()
        promptFlow.value = null
        pendingPrompt = null
        return answer
    }

    override fun onPointer(pixels: IntArray, width: Int, height: Int, hotX: Int, hotY: Int) {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        pointerFlow.value = RemotePointer.Image(bitmap, hotX, hotY)
    }

    override fun onPointerHidden() {
        pointerFlow.value = RemotePointer.Hidden
    }

    override fun onPointerDefault() {
        pointerFlow.value = RemotePointer.Default
    }

    override fun onPointerPosition(x: Int, y: Int) {
        pointerPositionFlow.value = x to y
    }

    override fun onRemoteClipboardText(text: String) {
        main.post { clipboard.onRemoteText(text) }
    }

    override fun onRemoteClipboardImage(dib: ByteArray) {
        main.post { clipboard.onRemoteImage(dib) }
    }

    override fun onRemoteClipboardFiles() = Unit

    override fun onFrame() {
        firstFrameFlow.value = true
    }
}
