package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import org.junit.Assert.*
import org.junit.Test

class PersonalProfileTest {
    private val profile = ProfileText("小禾", "喜欢星空")
    private val role = RoleEntity("one", "阿星", "朋友", userName = "草稿", userPersona = "未开启")

    @Test fun sharedTextDoesNotChangeStoredRole() {
        val identity = profile.forChat(role)
        assertEquals("小禾", identity.selfName())
        assertTrue(UserPersona.instruction(identity).contains("喜欢星空"))
        assertFalse(role.personaEnabled)
        assertEquals("草稿", role.userName)
    }

    @Test fun masksAndRawModelsDoNotReceiveSharedIdentity() {
        val masked = role.copy(personaEnabled = true)
        val raw = role.copy(conversationMode = "raw")
        assertSame(masked, profile.forChat(masked))
        assertSame(raw, profile.forChat(raw))
    }
}
