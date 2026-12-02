package ir.rakatcounter.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.File
import java.util.Locale

internal data class PoseLabEntry(val at: Long, val dwell: Long, val pose: String,
    val source: String, val luma: ByteArray)

internal class PoseLab {
    private val entries = mutableListOf<PoseLabEntry>()
    private var start = -1L
    private var active = false
    private var lastAt = 0L

    fun add(cue: VisualCue, luma: ByteArray): CameraPose? {
        if (start < 0) start = cue.at
        val pose = cue.pose?.takeIf { cue.stableFor >= 350 }
        if (cue.pose != null && pose == null) return null
        val title = pose?.title ?: "نامطمئن"
        val previous = entries.lastOrNull()
        val at = (cue.at - start).coerceAtLeast(0)
        val duration = if (pose == null) 0L else cue.stableFor
        val continued = active && previous?.pose == title && cue.at - lastAt <= 900L
        lastAt = cue.at
        active = true
        if (continued && previous != null) {
            entries[entries.lastIndex] = previous.copy(dwell = maxOf(duration, at - previous.at))
            return null
        }
        entries.add(PoseLabEntry(at, duration, title, cue.model, luma))
        return pose
    }

    fun stop() { active = false }
    fun items(): List<PoseLabEntry> = entries.toList()

    companion object {
        fun writeMosaic(context: Context, entries: List<PoseLabEntry>): List<File> {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val font = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.sahel) ?: Typeface.DEFAULT
            val stamp = System.currentTimeMillis()
            return entries.chunked(36).mapIndexed { index, page ->
                val image = Bitmap.createBitmap(1000, 92 + ((page.size + 1) / 2) * 326, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(0xff11171a.toInt())
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                fun text(message: String, x: Int, y: Int, width: Int, size: Float, color: Int, bold: Boolean = false) {
                    val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = size
                        this.color = color
                        typeface = Typeface.create(font, if (bold) Typeface.BOLD else Typeface.NORMAL)
                    }
                    val layout = StaticLayout.Builder.obtain(message, 0, message.length, ink, width)
                        .setTextDirection(TextDirectionHeuristics.RTL)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
                    canvas.save()
                    canvas.translate(x.toFloat(), y.toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                }
                text("آزمون تصویری رکعت‌شمار · صفحهٔ ${index + 1}", 28, 26, 944, 32f, Color.WHITE, true)
                for ((item, frame) in page.withIndex()) {
                    val x = if (item % 2 == 0) 509 else 22
                    val y = 82 + item / 2 * 326
                    paint.color = 0xff20292e.toInt()
                    canvas.drawRoundRect(RectF(x.toFloat(), y.toFloat(), x + 469f, y + 314f), 16f, 16f, paint)
                    val swatch = Bitmap.createBitmap(frame.luma.map { v ->
                        val l = (v.toInt() and 255)
                        Color.rgb(l, l, l)
                    }.toIntArray(), CameraReplay.width, CameraReplay.height, Bitmap.Config.ARGB_8888)
                    canvas.drawBitmap(swatch, null, RectF(x + 96f, y + 8f, x + 373f, y + 216f), paint)
                    swatch.recycle()
                    text(frame.pose, x + 16, y + 221, 437, 25f, 0xffffd35c.toInt(), true)
                    text("زمان ${seconds(frame.at)} ثانیه · ماندگاری ${seconds(frame.dwell)} ثانیه",
                        x + 16, y + 253, 437, 20f, Color.WHITE)
                    text(frame.source, x + 16, y + 280, 437, 18f, 0xffbdcbcc.toInt())
                }
                File(dir, "pose-test-$stamp-${index + 1}.png").also {
                    it.outputStream().use { out -> check(image.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                    image.recycle()
                }
            }
        }

        fun seconds(ms: Long) = String.format(Locale.ROOT, "%.1f", ms / 1000.0)
    }
}
