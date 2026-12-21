package com.offnote.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.offnote.shared.InkPage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Renders ink strokes (captured in shared-ui) into a PNG in the app's
 * private `ink/` folder, using exactly the colors the writer saw. The
 * returned relative path goes into the note row's `data` field; delivery
 * copies the file into destination folders.
 */
object InkRenderer {
    fun render(context: Context, page: InkPage): String {
        val width = page.widthPx.toInt().coerceAtLeast(1)
        val height = page.heightPx.toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(page.backgroundArgb.toInt())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        for (stroke in page.strokes) {
            paint.color = stroke.colorArgb.toInt()
            for (i in 0 until stroke.points.size - 1) {
                paint.strokeWidth = (stroke.widths[i] + stroke.widths[i + 1]) / 2f
                canvas.drawLine(
                    stroke.points[i].x, stroke.points[i].y,
                    stroke.points[i + 1].x, stroke.points[i + 1].y,
                    paint,
                )
            }
        }

        val dir = File(context.filesDir, "ink")
        dir.mkdirs()
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        val file = File(dir, "offnote-${fmt.format(Date())}-${UUID.randomUUID()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.relativeTo(context.filesDir).invariantSeparatorsPath
    }
}
