package com.ai.assistance.operit

import android.graphics.Bitmap
import android.graphics.Color
import com.ai.assistance.operit.ui.main.DesktopPetShape
import com.ai.assistance.operit.ui.main.decodeDesktopPetArtwork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DesktopPetArtworkAndroidTest {
    @Test fun transparentPngRetainsItsSilhouetteAndFitsThePreviewBudget() = runBlocking {
        val source = Bitmap.createBitmap(512, 1024, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.TRANSPARENT)
        for (x in 248..264) for (y in 504..520) source.setPixel(x, y, Color.RED)
        val bytes = ByteArrayOutputStream()
        assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        val result = bytes.toByteArray().inputStream().use { decodeDesktopPetArtwork(it) }
        assertEquals(DesktopPetShape.ILLUSTRATION, result.shape)
        assertEquals(256, result.bitmap.width)
        assertEquals(512, result.bitmap.height)
        assertEquals(0, Color.alpha(result.bitmap.getPixel(0, 0)))
        assertEquals(Color.RED, result.bitmap.getPixel(128, 256))
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonImageCannotBecomeAPreview() {
        runBlocking { "普通文本".byteInputStream().use { decodeDesktopPetArtwork(it) } }
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedFileIsRejectedBeforeDecoding() {
        runBlocking { ByteArray(8 * 1024 * 1024 + 1).inputStream().use { decodeDesktopPetArtwork(it) } }
    }
}
