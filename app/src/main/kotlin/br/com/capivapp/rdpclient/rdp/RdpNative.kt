package br.com.capivapp.rdpclient.rdp

import android.view.Surface

/**
 * The native bridge (app/src/main/cpp). A session is a handle from [create]; every other call
 * takes it. Calls that send input or change the clipboard may block on the network and run on
 * the session's input thread, never on the main thread.
 */
object RdpNative {
    init {
        System.loadLibrary("ponte")
        check(init()) { "native bridge did not start" }
    }

    @JvmStatic private external fun init(): Boolean

    @JvmStatic external fun create(callbacks: NativeCallbacks): Long

    @JvmStatic external fun destroy(handle: Long)

    /** Sets a FreeRDP setting by name (without the "FreeRDP_" prefix the caller adds). */
    @JvmStatic external fun apply(handle: Long, name: String, value: String): Boolean

    @JvmStatic external fun addDrive(handle: Long, name: String, path: String): Boolean

    @JvmStatic external fun setDriveCallbacks(handle: Long, drives: DriveCallbacks?)

    @JvmStatic external fun connect(handle: Long): Boolean

    /** Ends the session and waits for its thread; do not call it on the main thread. */
    @JvmStatic external fun disconnect(handle: Long)

    @JvmStatic external fun setSurface(handle: Long, surface: Surface?)

    @JvmStatic external fun sendKey(handle: Long, scancode: Int, down: Boolean, repeat: Boolean)

    @JvmStatic external fun sendUnicode(handle: Long, code: Int, down: Boolean)

    @JvmStatic external fun sendMouse(handle: Long, flags: Int, x: Int, y: Int)

    @JvmStatic external fun sendExtendedMouse(handle: Long, flags: Int, x: Int, y: Int)

    @JvmStatic external fun sendTouch(handle: Long, flags: Int, finger: Int, pressure: Int, x: Int, y: Int)

    @JvmStatic external fun sendSynchronize(handle: Long, flags: Int)

    @JvmStatic external fun sendPause(handle: Long)

    @JvmStatic external fun requestLayout(handle: Long, width: Int, height: Int, scale: Int)

    @JvmStatic external fun setLocalClipboard(handle: Long, text: String?, dib: ByteArray?)

    /** See [SessionStats.from] for the order. */
    @JvmStatic external fun stats(handle: Long): LongArray?

    @JvmStatic external fun hasH264Decoder(): Boolean

    @JvmStatic external fun version(): String
}

/**
 * What the native side tells a session. Called on FreeRDP's threads; the blocking prompts
 * ([onAuthenticate], [onVerifyCertificate]) wait for the user's answer.
 */
interface NativeCallbacks {
    fun onConnected(width: Int, height: Int)
    fun onResized(width: Int, height: Int)
    fun onDisconnected(error: Int)
    fun onReconnecting(attempt: Int, max: Int)

    /** Returns user, domain and password, or null to give up. */
    fun onAuthenticate(reason: Int, user: String?, domain: String?): Array<String>?

    /** Returns 0 to refuse, 1 to trust and remember, 2 to trust this time only. */
    fun onVerifyCertificate(
        host: String?,
        port: Int,
        commonName: String?,
        subject: String?,
        issuer: String?,
        fingerprint: String?,
        oldFingerprint: String?,
        flags: Int,
    ): Int

    fun onPointer(pixels: IntArray, width: Int, height: Int, hotX: Int, hotY: Int)
    fun onPointerHidden()
    fun onPointerDefault()
    fun onPointerPosition(x: Int, y: Int)
    fun onRemoteClipboardText(text: String)
    fun onRemoteClipboardImage(dib: ByteArray)
    fun onRemoteClipboardFiles()
    fun onFrame()
}

/**
 * The file system behind a redirected folder ("saf:<index>" drives). Handles are small positive
 * numbers; statuses are NTSTATUS codes ([NtStatus]).
 */
interface DriveCallbacks {
    /** Returns [status, handle, information]. */
    fun open(drive: Int, path: String, desiredAccess: Int, disposition: Int, options: Int, attributes: Int): LongArray
    fun close(handle: Long)
    fun read(handle: Long, offset: Long, length: Int): ByteArray?

    /** Returns the bytes written, or -1. */
    fun write(handle: Long, offset: Long, data: ByteArray): Int

    /** Returns [size, modified ms, created ms, directory 0/1]. */
    fun stat(handle: Long): LongArray?

    /** Entries matching `pattern` as "d|size|modified|created|name" or "f|...". */
    fun list(handle: Long, pattern: String): Array<String>?
    fun truncate(handle: Long, size: Long): Int
    fun remove(handle: Long): Int
    fun rename(handle: Long, newPath: String, replace: Boolean): Int

    /** Returns [total bytes, free bytes]. */
    fun volume(drive: Int): LongArray
}
