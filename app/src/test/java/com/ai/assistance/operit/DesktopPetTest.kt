package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.ConversationCard
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.security.PrivacyState
import com.ai.assistance.operit.ui.main.CompanionState
import com.ai.assistance.operit.ui.main.DesktopPetDrag
import com.ai.assistance.operit.ui.main.DesktopPetTarget
import com.ai.assistance.operit.ui.main.desktopPetChatId
import com.ai.assistance.operit.ui.main.desktopPetOffset
import org.junit.Assert.*
import org.junit.Test

class DesktopPetTest {
    private val a = RoleEntity("a", "小星", "", spaceId = "space-a")
    private val b = RoleEntity("b", "小星", "", spaceId = "space-b")
    private val chat = ConversationCard("chat-a", a.id, a.spaceId, a.name, "", null, null, 0L, false)
    private val other = chat.copy(chatId = "chat-b", roleId = b.id, spaceId = b.spaceId)
    private val state = CompanionState(
        ready = true, roles = listOf(b, a), inbox = listOf(other, chat), scope = b.scope(), chatId = other.chatId
    )
    private val access = PrivacyState(loaded = true, foreground = true, epoch = 7L)
    private val target = DesktopPetTarget(a.scope(), chat.chatId, access.epoch)

    @Test fun explicitRoleIgnoresNamesInboxOrderAndCurrentlyOpenChat() {
        assertEquals(chat.chatId, state.desktopPetChatId(a.scope()))
        assertTrue(target.valid(access, state))
        assertFalse(target.valid(access, state.copy(roles = listOf(b))))
        assertFalse(target.valid(access, state.copy(roles = listOf(a.copy(spaceId = "new")))))
        assertNull(state.copy(inbox = listOf(chat.copy(spaceId = b.spaceId))).desktopPetChatId(a.scope()))
    }

    @Test fun deletionReplacementAndAmbiguityInvalidateTheOriginalTap() {
        val replacement = chat.copy(chatId = "new")
        assertFalse(target.valid(access, state.copy(inbox = listOf(other))))
        assertFalse(target.valid(access, state.copy(inbox = listOf(replacement))))
        assertFalse(target.valid(access, state.copy(inbox = listOf(chat, replacement))))
        assertFalse(target.valid(access, state.copy(fatal = true)))
        assertFalse(target.valid(access, state.copy(ready = false)))
    }

    @Test fun onlyAnUnlockedSessionWithTheOriginalEpochMayKeepTheWindow() {
        assertTrue(target.valid(access.copy(foreground = false), state))
        val secured = access.copy(enabled = true, unlocked = true, deviceSecure = true)
        assertTrue(target.valid(secured, state))
        assertFalse(target.valid(secured.copy(foreground = false), state))
        assertFalse(target.valid(secured.copy(unlocked = false), state))
        assertFalse(target.valid(secured.copy(epoch = 8L), state))
        assertFalse(target.valid(access.copy(saving = true), state))
    }

    @Test fun tremorIsOneTapButReturningToTheOriginAfterDraggingIsNot() {
        val drag = DesktopPetDrag(8)
        val positions = mutableListOf<Pair<Int, Int>>()
        drag.begin(100f, 30f, 10, 20)
        drag.move(103f, 34f) { _, _ -> fail("轻点不应移动桌宠") }
        assertTrue(drag.release())
        assertFalse(drag.release())
        drag.begin(100f, 30f, 10, 20)
        drag.move(108f, 38f) { x, y -> positions.add(x to y) }
        drag.move(100f, 30f) { x, y -> positions.add(x to y) }
        assertEquals(listOf(18 to 28, 10 to 20), positions)
        assertFalse(drag.release())
    }

    @Test fun cancelledGesturesAndSmallDisplaysKeepCloseReachable() {
        val drag = DesktopPetDrag(4)
        drag.begin(0f, 0f, 0, 0)
        drag.cancel()
        drag.move(10f, 10f) { _, _ -> fail("取消后不应再拖动") }
        assertFalse(drag.release())
        assertEquals(0, desktopPetOffset(-8, 400, 88))
        assertEquals(312, desktopPetOffset(350, 400, 88))
        assertEquals(20, desktopPetOffset(20, 400, 88))
        assertEquals(0, desktopPetOffset(20, 60, 88))
    }
}
