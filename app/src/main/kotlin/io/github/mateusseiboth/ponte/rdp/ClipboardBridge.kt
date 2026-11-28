package io.github.mateusseiboth.ponte.rdp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Moves clipboard content between Android and a session. Text goes as is; images become CF_DIB
 * (a BITMAPINFOHEADER and bottom-up BGRA rows) on the way out and PNG files shared through the
 * app's FileProvider on the way in.
 *
 * What the session puts on the Android clipboard is remembered, so the change it causes is not
 * sent straight back.
 */
class ClipboardBridge(private val context: Context, private val send: (text: String?, dib: ByteArray?) -> Unit) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private var lastFromRemote: String? = null
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { pushLocal() }

    fun start() {
        clipboard?.addPrimaryClipChangedListener(listener)
        pushLocal()
    }

    fun stop() {
        clipboard?.removePrimaryClipChangedListener(listener)
    }

    /** Sends what the Android clipboard holds now (Android only lets a focused app read it). */
    fun pushLocal() {
        val clip = runCatching { clipboard?.primaryClip }.getOrNull() ?: return
        val description = clip.description
        val item = clip.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return
        val marker = markerOf(clip)
        if (marker != null && marker == lastFromRemote) return

        val image = item.uri?.takeIf { description.hasMimeType("image/*") }?.let(::loadDib)
        val text = if (image == null) item.coerceToText(context)?.toString() else null
        if (text == null && image == null) return
        send(text, image)
    }

    fun onRemoteText(text: String) {
        lastFromRemote = text
        clipboard?.setPrimaryClip(ClipData.newPlainText(LABEL, text))
    }

    fun onRemoteImage(dib: ByteArray) {
        val bitmap = decodeDib(dib) ?: return
        val dir = File(context.cacheDir, "clipboard").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "image-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        lastFromRemote = uri.toString()
        clipboard?.setPrimaryClip(ClipData.newUri(context.contentResolver, LABEL, uri))
    }

    private fun markerOf(clip: ClipData): String? {
        val item = clip.getItemAt(0)
        return item.uri?.toString() ?: item.text?.toString()
    }

    private fun loadDib(uri: android.net.Uri): ByteArray? = runCatching {
        val bitmap = context.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream) ?: return null
        encodeDib(bitmap)
    }.getOrNull()

    companion object {
        private const val LABEL = "Ponte"
        private const val FILE_HEADER = 14
        private const val INFO_HEADER = 40
        private const val BI_BITFIELDS = 3

        /** CF_DIB: a 32-bit BI_RGB DIB, rows bottom-up, pixels as B, G, R, A. */
        fun encodeDib(bitmap: Bitmap): ByteArray {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val buffer = ByteBuffer.allocate(INFO_HEADER + pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(INFO_HEADER).putInt(width).putInt(height).putShort(1).putShort(32)
                .putInt(0).putInt(pixels.size * 4).putInt(2835).putInt(2835).putInt(0).putInt(0)
            for (y in height - 1 downTo 0) {
                for (x in 0 until width) buffer.putInt(pixels[y * width + x])
            }
            return buffer.array()
        }

        /** A DIB plus the file header BitmapFactory needs to read it as a BMP. */
        fun decodeDib(dib: ByteArray): Bitmap? {
            if (dib.size < INFO_HEADER) return null
            val info = ByteBuffer.wrap(dib).order(ByteOrder.LITTLE_ENDIAN)
            val headerSize = info.getInt(0)
            val bitCount = info.getShort(14).toInt()
            val compression = info.getInt(16)
            val colorsUsed = info.getInt(32)
            val palette = if (colorsUsed > 0) colorsUsed else if (bitCount <= 8) 1 shl bitCount else 0
            val masks = if (compression == BI_BITFIELDS && headerSize == INFO_HEADER) 12 else 0
            val offset = FILE_HEADER + headerSize + palette * 4 + masks
            val file = ByteBuffer.allocate(FILE_HEADER + dib.size).order(ByteOrder.LITTLE_ENDIAN)
            file.put('B'.code.toByte()).put('M'.code.toByte()).putInt(FILE_HEADER + dib.size).putInt(0).putInt(offset)
            file.put(dib)
            return BitmapFactory.decodeByteArray(file.array(), 0, file.capacity())
        }
    }
}
