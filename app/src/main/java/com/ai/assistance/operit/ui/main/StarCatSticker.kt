package com.ai.assistance.operit.ui.main

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.PathParser
import com.ai.assistance.operit.data.model.PromptSticker
import com.ai.assistance.operit.data.model.StickerAssets
import java.io.ByteArrayOutputStream

/** 星语小猫共用一个 64 × 64 画布，缩略图和发出的图片使用同一套轮廓。 */
internal enum class StarCatSticker(
    val label: String, private val fur: Int, private val tilt: Float, private val eyes: String
) {
    NUZZLE("蹭蹭", 0xFFFFF0CA.toInt(), -9f, "M18 32q4-6 8 0m12 0q4-6 8 0"),
    GOT_IT("收到啦", 0xFFFFD9BA.toInt(), 4f, "M18 28l7 4-7 3m27-7-7 4 7 3"),
    TEARY("委屈", 0xFFE3DCFB.toInt(), -4f, "M18 30q4 4 8 0m12 0q4 4 8 0"),
    CHEER("好耶", 0xFFF9DFD8.toInt(), 7f, "M21 29v4m21-4v4"),
    SLEEPY("困困", 0xFFDFE8FF.toInt(), -8f, "M19 32h6m13 0h6"),
    WINK("眨眼", 0xFFFFE8AE.toInt(), 5f, "M18 32q4-5 8 0m12-2 5 4"),
    HUG("抱抱", 0xFFFFDBD8.toInt(), 0f, "M21 29v4m21-4v4");

    fun thumbnail(): Bitmap = draw(144, Color.TRANSPARENT)

    fun toPrompt(): PromptSticker {
        // 只有点选时才生成 JPEG，不把内置表情复制到每个角色的素材库。
        val edge = 384
        val picture = draw(edge, Color.WHITE)
        val bytes = ByteArrayOutputStream().use { out ->
            check(picture.compress(Bitmap.CompressFormat.JPEG, 92, out))
            out.toByteArray()
        }
        return PromptSticker(null, label, StickerAssets.MIME_TYPE, edge, edge, StickerAssets.sha256(bytes), bytes)
            .also(PromptSticker::validate)
    }

    private fun draw(edge: Int, background: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        canvas.scale(edge / 64f, edge / 64f)
        canvas.rotate(tilt, 32f, 33f)
        val ink = 0xFF4F3D55.toInt()
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        fun path(data: String, fill: Int? = null, stroke: Int? = ink, width: Float = 2.8f) {
            val shape = requireNotNull(PathParser.createPathFromPathData(data))
            if (fill != null) {
                brush.style = Paint.Style.FILL
                brush.color = fill
                canvas.drawPath(shape, brush)
            }
            if (stroke != null) {
                brush.style = Paint.Style.STROKE
                brush.color = stroke
                brush.strokeWidth = width
                canvas.drawPath(shape, brush)
            }
        }
        path("M8 30Q7 18 10 9Q11 5 24 16Q33 13 40 16Q52 6 54 9Q57 15 56 30C64 47 48 56 32 56S0 48 8 30Z", fur)
        path("M12 23L13 13L20 19ZM44 19L51 13L52 23Z", fill = 0xFFEFB9A3.toInt(), stroke = null)
        path("M14 39h4m28 0h4", stroke = 0xFFEC908A.toInt(), width = 5f)
        path(eyes)
        if (this == GOT_IT || this == CHEER) path("M26 39q6 13 12 0Z", 0xFFE98E8C.toInt())
        else path("M26 38q3 5 6 0 3 5 6 0")
        if (this == TEARY) path("M42 34q3 6 2 10", stroke = 0xFF66AAD3.toInt())
        path("M18 50c-8-9-15 1-6 6s11 0 6-6Zm28 0c8-9 15 1 6 6s-11 0-6-6Z", fur)
        return bitmap
    }
}
