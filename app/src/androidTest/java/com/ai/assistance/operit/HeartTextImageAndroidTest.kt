package com.ai.assistance.operit

import android.graphics.BitmapFactory
import android.graphics.Color
import com.ai.assistance.operit.data.model.MessageImages
import com.ai.assistance.operit.data.model.PromptImage
import com.ai.assistance.operit.data.security.PreparedMessageImage
import com.ai.assistance.operit.ui.main.HeartTextImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HeartTextImageAndroidTest {
    @Test fun countsGraphemesAndRejectsEmptyMultilineAndInvalidColors() {
        val text = "星".repeat(HeartTextImage.MAX_LETTERS - 1) + "👍🏽"
        assertNotNull(HeartTextImage.create(text, "ad365C"))
        assertNull(HeartTextImage.create(text + "月", "#AD365C"))
        for (invalid in listOf("", "   ", "\u200B", "星\n月", "星\u2028月")) {
            assertNull(HeartTextImage.create(invalid, "#AD365C"))
        }
        for (invalid in listOf("", "#ABC", "#ABCDEG", "#00FFFFFF", "##123456")) {
            assertNull(HeartTextImage.create("星月", invalid))
        }
    }

    @Test fun confirmedPictureIsAnOrdinaryValidatedJpeg() = runBlocking {
        val picture = requireNotNull(HeartTextImage.create("愿你每一天都能遇到小惊喜", "#AD365C"))
        val prepare: suspend () -> PreparedMessageImage = picture::prepare
        val image = prepare()
        try {
            PromptImage(MessageImages.MIME_TYPE, image.width, image.height, image.sha256, image.bytes).validate()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, bounds)
            assertEquals(MessageImages.MIME_TYPE, bounds.outMimeType)
            assertEquals(image.width, bounds.outWidth)
            assertEquals(image.height, bounds.outHeight)
            assertEquals(image.width, image.height)
        } finally {
            image.bitmap.recycle()
        }
    }

    @Test fun textAndInkChangeThePictureAndPaleInkGetsADarkBackground() = runBlocking {
        suspend fun render(text: String, color: String): String {
            val image = requireNotNull(HeartTextImage.create(text, color)).prepare()
            try {
                assertEquals(color == "#FFFFFF", Color.luminance(image.bitmap.getPixel(0, 0)) < 0.5f)
                return image.sha256
            } finally {
                image.bitmap.recycle()
            }
        }
        val original = render("晚安", "#000000")
        assertNotEquals(original, render("早安", "#000000"))
        assertNotEquals(original, render("晚安", "#AD365C"))
        assertNotEquals(original, render("晚安", "#FFFFFF"))
    }
}
