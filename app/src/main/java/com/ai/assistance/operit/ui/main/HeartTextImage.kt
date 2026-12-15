package com.ai.assistance.operit.ui.main

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.icu.text.BreakIterator
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.security.LocalWallpaper
import com.ai.assistance.operit.data.security.PreparedMessageImage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class HeartTextImage private constructor(
    private val letters: List<String>,
    private val ink: Int
) {
    companion object {
        private const val EDGE = 768
        const val MAX_LETTERS = 12
        val colorPattern = Regex("#?[0-9A-Fa-f]{6}")
        private val invalidText = Regex("""[\p{Cc}\p{Cs}\p{Zl}\p{Zp}]""")
        private val visibleText = Regex("""[\p{L}\p{N}\p{P}\p{S}]""")

        fun create(text: String, color: String): HeartTextImage? {
            if (text.length > 128 || !colorPattern.matches(color) || invalidText.containsMatchIn(text)) return null
            val line = text.trim()
            if (!visibleText.containsMatchIn(line)) return null
            // 按字素排版，避免把组合音标、肤色或连写表情拆到心形的不同位置。
            val breaks = BreakIterator.getCharacterInstance().apply { setText(line) }
            val letters = mutableListOf<String>()
            var start = breaks.first()
            while (start < line.length) {
                if (letters.size == MAX_LETTERS) return null
                val end = breaks.next()
                letters.add(line.substring(start, end))
                start = end
            }
            return HeartTextImage(letters, color.removePrefix("#").toInt(16) or Color.BLACK)
        }
    }

    fun draw(canvas: Canvas, edge: Float) {
        val saved = canvas.save()
        canvas.scale(edge / EDGE, edge / EDGE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            color = if (Color.luminance(ink) > 0.18f) 0xFF10121D.toInt() else Color.WHITE
        }
        canvas.drawRect(0f, 0f, EDGE.toFloat(), EDGE.toFloat(), paint)
        val heart = Path().apply {
            moveTo(384f, 196f)
            cubicTo(518f, 32f, 718f, 87f, 718f, 292f)
            cubicTo(718f, 455f, 539f, 553f, 384f, 681f)
            cubicTo(229f, 553f, 50f, 455f, 50f, 292f)
            cubicTo(50f, 87f, 250f, 32f, 384f, 196f)
            close()
        }
        paint.color = ink
        paint.alpha = 14
        canvas.drawPath(heart, paint)
        paint.alpha = 255
        paint.textSize = 36f
        val outline = letters.filter { visibleText.containsMatchIn(it) }
        val measure = PathMeasure(heart, true)
        val point = FloatArray(2)
        // 只沿曲线取字心，底部的文字也保持正向。
        val shift = (paint.ascent() + paint.descent()) / 2
        repeat(36) { index ->
            measure.getPosTan(measure.length * index / 36f, point, null)
            canvas.drawText(outline[index % outline.size], point[0], point[1] - shift, paint)
        }

        paint.textSize = 72f
        val caption = letters.joinToString("")
        val lines = if (paint.measureText(caption) <= 448f) listOf(caption)
            else letters.chunked((letters.size + 1) / 2).map { it.joinToString("").trim() }
        val widest = lines.maxOf { paint.measureText(it) }
        paint.textSize = minOf(if (lines.size == 1) 108f else 76f, 72f * 448f / widest)
        val baseline = 354f - (paint.ascent() + paint.descent()) / 2
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, 384f, baseline + (i - (lines.size - 1) / 2f) * 88f, paint)
        }

        fun star(x: Float, y: Float, radius: Float) {
            val shape = Path().apply {
                moveTo(x, y - radius)
                quadTo(x, y, x + radius, y)
                quadTo(x, y, x, y + radius)
                quadTo(x, y, x - radius, y)
                quadTo(x, y, x, y - radius)
            }
            canvas.drawPath(shape, paint)
        }
        star(384f, 518f, 30f)
        star(416f, 495f, 11f)
        star(102f, 566f, 18f)
        star(653f, 587f, 23f)
        canvas.restoreToCount(saved)
    }

    /** 确认后才编码，交给普通图片入口统一校验和生成摘要。 */
    suspend fun prepare(): PreparedMessageImage = withContext(Dispatchers.Default) {
        val output = ByteArrayOutputStream()
        try {
            val bitmap = Bitmap.createBitmap(EDGE, EDGE, Bitmap.Config.ARGB_8888)
            try {
                draw(Canvas(bitmap), EDGE.toFloat())
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw ChatFailure("IMAGE")
            } finally {
                bitmap.recycle()
            }
            ensureActive()
            LocalWallpaper.message(output.toByteArray().inputStream())
        } catch (_: OutOfMemoryError) {
            throw ChatFailure("IMAGE")
        }
    }
}
