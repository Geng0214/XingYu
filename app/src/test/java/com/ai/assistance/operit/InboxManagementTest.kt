package com.ai.assistance.operit

import androidx.compose.ui.unit.LayoutDirection
import com.ai.assistance.operit.ui.main.CompanionDockDestination
import com.ai.assistance.operit.ui.main.CompanionIconAppearance
import com.ai.assistance.operit.ui.main.InboxDepth
import com.ai.assistance.operit.ui.main.ManagementPanel
import com.ai.assistance.operit.ui.main.managementSections
import com.ai.assistance.operit.ui.main.reverseInboxPages
import com.ai.assistance.operit.ui.main.withAppearance
import com.ai.assistance.operit.ui.main.navigationIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxManagementTest {
    @Test fun managementStaysOnThePhysicalLeftInBothLayoutDirections() {
        assertTrue(reverseInboxPages(LayoutDirection.Ltr))
        assertFalse(reverseInboxPages(LayoutDirection.Rtl))
    }

    @Test fun chatAndDockMoveLessThanTheFrontLayerAndCrossTheMidpointContinuously() {
        val before = InboxDepth(0, 0.5f, false)
        val after = InboxDepth(1, -0.5f, false)
        assertEquals(0.91f, before.scale, 0.0001f)
        assertEquals(0.08f, 0.5f + before.translationFraction, 0.0001f)
        assertEquals(1f, before.edge, 0f)
        assertEquals(before.depth, after.depth, 0f)
        assertEquals(before.scale, after.scale, 0f)
        assertEquals(before.translationFraction, after.translationFraction, 0f)
        assertEquals(before.edge, after.edge, 0f)
    }

    @Test fun dragReversesToTheOriginalInboxAndLosesItsShadowWhenSettled() {
        val opened = InboxDepth(1, 0f, false)
        assertEquals(0.88f, opened.scale, 0.0001f)
        assertEquals(0f, opened.edge, 0f)
        var previous = opened
        for (step in 99 downTo 0) {
            val page = if (step > 50) 1 else 0
            val frame = InboxDepth(page, step / 100f - page, false)
            assertTrue(frame.scale >= previous.scale)
            assertTrue(frame.depth <= previous.depth)
            assertTrue(frame.translationFraction >= previous.translationFraction)
            assertTrue(frame.edge in 0f..1f)
            previous = frame
        }
        assertEquals(1f, previous.scale, 0f)
        assertEquals(0f, previous.depth, 0f)
        assertEquals(0f, previous.translationFraction, 0f)
        assertEquals(0f, previous.edge, 0f)
    }

    @Test fun reducedMotionDoesNotZoomDimOrShiftTheInbox() {
        for (page in 0..1) {
            val frame = InboxDepth(page, if (page == 0) 0.3f else -0.25f, true)
            assertEquals(1f, frame.scale, 0f)
            assertEquals(0f, frame.depth, 0f)
            assertEquals(0f, frame.translationFraction, 0f)
            assertEquals(0f, frame.edge, 0f)
        }
    }

    @Test fun managementStaysOutsideTheDockAndListsEveryTopLevelPanelOnce() {
        assertEquals(listOf("聊天", "动态", "家园", "生活", "我的"), CompanionDockDestination.entries.map { it.title })
        for (appearance in CompanionIconAppearance.entries) {
            val icons = CompanionDockDestination.entries.map { appearance.navigationIcon(it).withAppearance(appearance).name }
            assertEquals(5, icons.distinct().size)
        }
        val rows = managementSections.values.flatMap { it.keys }
        val nested = setOf(ManagementPanel.MENU, ManagementPanel.IMAGES, ManagementPanel.SPEECH,
            ManagementPanel.THEMES, ManagementPanel.PAGES, ManagementPanel.APPEARANCE)
        assertEquals(ManagementPanel.entries.toSet() - nested, rows.toSet())
        assertEquals(rows.size, rows.distinct().size)
        assertEquals(listOf("更新说明", "检查新版本"), managementSections.getValue("版本").keys.map { it.title })
        assertEquals(listOf("关于星语", "开发团队", "特别鸣谢", "联系我们", "用户协议", "开源声明与许可"),
            managementSections.getValue("关于与帮助").keys.map { it.title })
    }

    @Test fun everyManagementIconResolvesInAllAppAppearances() {
        for (icon in managementSections.values.flatMap { it.values }) {
            for (appearance in CompanionIconAppearance.entries) {
                val resolved = icon.withAppearance(appearance)
                assertEquals(icon.name.substringAfterLast('.'), resolved.name.substringAfterLast('.'))
            }
        }
    }
}
