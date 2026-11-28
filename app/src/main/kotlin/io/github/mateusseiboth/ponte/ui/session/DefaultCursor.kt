package io.github.mateusseiboth.ponte.ui.session

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/** A plain arrow, drawn until the server sends its own cursor. Hot spot at the tip. */
object DefaultCursor {
    private var cached: Bitmap? = null

    fun bitmap(context: Context): Bitmap {
        cached?.let { return it }
        val density = context.resources.displayMetrics.density
        val size = (24 * density).toInt().coerceAtLeast(16)
        val unit = size / 24f
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val arrow = Path().apply {
            moveTo(1f * unit, 1f * unit)
            lineTo(1f * unit, 19f * unit)
            lineTo(6f * unit, 14.5f * unit)
            lineTo(9.5f * unit, 22f * unit)
            lineTo(12.5f * unit, 20.5f * unit)
            lineTo(9f * unit, 13.5f * unit)
            lineTo(15f * unit, 13.5f * unit)
            close()
        }
        val canvas = Canvas(bitmap)
        canvas.drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL })
        canvas.drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.2f * unit })
        cached = bitmap
        return bitmap
    }
}
