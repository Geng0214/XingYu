package com.ai.assistance.operit

import android.graphics.BitmapFactory
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ai.assistance.operit.data.model.StickerAssets
import com.ai.assistance.operit.ui.main.CompanionIconAppearance
import com.ai.assistance.operit.ui.main.StarCatSticker
import com.ai.assistance.operit.ui.main.eraseChatCharacter
import com.ai.assistance.operit.ui.main.insertChatEmoji
import com.ai.assistance.operit.ui.main.withAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ChatComposerAndroidTest {
    @Test fun builtInStickersProduceValidIndependentChatSnapshots() {
        for (cat in StarCatSticker.entries) {
            val sticker = cat.toPrompt()
            sticker.validate()
            assertNull(sticker.sourceAssetId)
            assertEquals(cat.label, sticker.displayName)
            val image = requireNotNull(BitmapFactory.decodeByteArray(sticker.data, 0, sticker.data.size))
            assertEquals(sticker.width, image.width)
            assertEquals(sticker.height, image.height)
        }
    }

    @Test fun emojiReplacesSelectionAndLeavesCursorBeforeTheSuffix() {
        val value = TextFieldValue("周末出去吗", TextRange(4, 2)).insertChatEmoji("🌸")
        assertEquals("周末🌸吗", value.text)
        assertEquals(TextRange(4), value.selection)
        assertEquals(TextFieldValue("周末吗", TextRange(2)), value.eraseChatCharacter())
    }

    @Test fun eraseRemovesTheSelectedTextOrOneCompleteCharacter() {
        val start = TextFieldValue("明天", TextRange(0))
        assertSame(start, start.eraseChatCharacter())
        assertEquals(TextFieldValue("天"), TextFieldValue("明天", TextRange(0, 1)).eraseChatCharacter())
        for (emoji in StickerAssets.EMOJI + listOf("👍🏽", "👩‍💻")) {
            assertEquals(start, start.insertChatEmoji(emoji).eraseChatCharacter())
        }
    }

    @Test fun emojiLimitCountsTheReplacedTextWithoutSplittingSurrogates() {
        val value = TextFieldValue("a".repeat(11999), TextRange(11999))
        assertSame(value, value.insertChatEmoji("🌙"))
        val edited = value.copy(selection = TextRange(11998, 11999)).insertChatEmoji("🌙")
        assertEquals(12000, edited.text.length)
        assertEquals(TextRange(12000), edited.selection)
    }

    @Test fun composerAndSettingsIconsResolveForEveryAppearance() {
        val icons = listOf(
            Icons.Default.FindReplace to Icons.Outlined.FindReplace,
            Icons.Default.Notes to Icons.Outlined.Notes,
            Icons.Default.Keyboard to Icons.Outlined.Keyboard,
            Icons.Default.Mic to Icons.Outlined.Mic,
            Icons.Default.EmojiEmotions to Icons.Outlined.EmojiEmotions,
            Icons.Default.AddCircleOutline to Icons.Outlined.AddCircleOutline,
            Icons.AutoMirrored.Filled.Backspace to Icons.AutoMirrored.Outlined.Backspace
        )
        for ((filled, outlined) in icons) {
            assertSame(filled, filled.withAppearance(CompanionIconAppearance.FILLED))
            assertSame(outlined, filled.withAppearance(CompanionIconAppearance.OUTLINED))
            assertSame(filled, filled.withAppearance(CompanionIconAppearance.TONAL))
        }
    }
}
