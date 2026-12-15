package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.RequestContext
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.proactive.*
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ProactiveContactTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-12T16:01:00Z").toEpochMilli()
    private val role = RoleEntity("role", "小星", "你是小星", spaceId = "one")
    private val chat = ChatEntity("chat", role.id, "cfg", "私聊", createdAt = 1L)
    private val reply = MessageEntity("m", chat.id, "r", "assistant", "晚安", MessageState.COMPLETE, now - 180_000)
    private val front = ContactScreen(true, true, role.scope(), chat.id)

    @Test fun threeMinutesIsInclusiveAndTimeBelongsOnlyToTheSystemPrompt() {
        fun resolve(at: Long, enabled: Boolean) = RequestContext.resolve(
            role.scope(), role, chat, listOf(reply), "你好", emptyList(),
            now = at, deviceZone = zone, timeAware = enabled
        )
        assertFalse(resolve(now, false).systemInstruction.contains("时间感知"))
        assertFalse(resolve(now - 1, true).systemInstruction.contains("时间感知"))
        val result = resolve(now, true)
        assertTrue(result.systemInstruction.contains("3分钟"))
        assertTrue(result.systemInstruction.contains("2026年12月13日"))
        assertTrue(result.systemInstruction.contains("00:01"))
        assertEquals("你好", result.turns.last().content)
        assertEquals(1, result.turns.count { it.content.contains("时间感知") })
    }

    @Test fun awarenessRequiresTheSameChatAndIgnoresFailedOrFutureActivity() {
        fun prompt(vararg rows: MessageEntity) = PrivateTimeAwareness.instruction(true, role, chat, rows.toList(), now, zone)
        assertEquals("", prompt())
        assertEquals("", prompt(reply.copy(createdAt = now + 1)))
        assertEquals("", PrivateTimeAwareness.instruction(true, role.copy(conversationMode = "raw"), chat, listOf(reply), now, zone))
        val failed = reply.copy(id = "fail", state = MessageState.FAILED, createdAt = now)
        assertTrue(prompt(failed, reply).contains("3分钟"))
        assertEquals("", prompt(reply.copy(id = "new", kind = "user", createdAt = now - 1), reply))
        assertTrue(prompt(reply.copy(createdAt = now - 90_120_000L)).contains("1天1小时2分钟"))
        val failure = assertThrows(ChatFailure::class.java) { prompt(reply.copy(chatId = "other")) }
        assertEquals("ACCESS", failure.code)
    }

    @Test fun foregroundBackgroundAndExitAreSeparateGates() {
        val app = ContactSurface.FOREGROUND
        val job = ContactSurface.BACKGROUND
        val cold = ContactScreen()
        val options = ContactOptions(foreground = true)
        fun allowed(o: ContactOptions, surface: ContactSurface, screen: ContactScreen) =
            o.permits(surface, screen, role.scope(), chat.id)
        assertFalse(allowed(ContactOptions(), app, front))
        assertTrue(allowed(options, app, front))
        assertFalse(allowed(options, job, cold))
        assertFalse(allowed(options, app, front.copy(interactive = false)))
        val both = options.copy(background = true)
        assertTrue(allowed(both, job, cold))
        assertFalse(allowed(both, job, front))
        assertFalse(allowed(both, app, cold))
        val limited = both.copy(stopOnExit = true)
        assertTrue(allowed(limited, app, front))
        assertTrue(allowed(limited, job, front.copy(visible = false, interactive = false)))
        assertFalse(allowed(limited, job, cold))
        assertFalse(allowed(limited, app, front.copy(chatId = "other")))
        assertFalse(allowed(limited, app, front.copy(scope = role.scope().copy(spaceId = "other"))))
    }

    @Test fun recentChatDelaysBothSurfacesWithoutAdvancingTheChosenTime() {
        val options = ContactOptions(foreground = true, background = true, foregroundIdleMinutes = 5, backgroundIdleMinutes = 60)
        val setting = ProactiveRoleSetting(role.id, role.spaceId, true, chat.id, chat.configId, updatedAt = now)
        assertEquals(now + 300_000, options.readyAt(setting, ContactSurface.FOREGROUND, null))
        assertEquals(now + 310_000, options.readyAt(setting, ContactSurface.FOREGROUND, now + 10_000))
        assertEquals(now + 3_610_000, options.readyAt(setting, ContactSurface.BACKGROUND, now + 10_000))
        val chosen = setting.copy(nextEligibleAt = now + 86_400_000L)
        assertEquals(chosen.nextEligibleAt, options.readyAt(chosen, ContactSurface.FOREGROUND, now))
        assertEquals(chosen.nextEligibleAt, options.readyAt(chosen, ContactSurface.BACKGROUND, now))
    }

    @Test fun roleChoosesOneBoundedDelayAndOnlyMessageIsVisible() {
        val picked = ContactReplyFormat.parse("""{"message":"晚安","nextMinutes":481}""", true, 6, now)
        assertEquals("晚安", picked.message)
        assertEquals(now + 481 * 60_000L, picked.nextAt)
        val fixed = ContactReplyFormat.parse("晚安", false, 12, now)
        assertEquals(now + 12 * 3_600_000L, fixed.nextAt)
        assertEquals("晚安", fixed.message)
    }

    @Test fun malformedOrUnauthorizedTimingIsRejectedAsAWhole() {
        listOf(
            "晚安", """{"message":"晚安"}""", """{"message":" ","nextMinutes":600}""",
            """{"message":"晚安","nextMinutes":359}""", """{"message":"晚安","nextMinutes":10081}""",
            """{"message":"晚安","nextMinutes":"480"}""", """{"message":"晚安","nextMinutes":480.5}""",
            """{"message":"晚安","nextMinutes":480,"chatId":"other"}""",
            """{"message":"晚安","nextMinutes":480,"nextMinutes":600}"""
        ).forEach { text ->
            val failure = assertThrows(ChatFailure::class.java) { ContactReplyFormat.parse(text, true, 6, now) }
            assertEquals("PROTOCOL", failure.code)
        }
    }
}
