package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.*
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PrivateChatContextTest {
    private val role = RoleEntity("r", "星星", "人设", spaceId = "s", replyStyle = "paragraph")
    private val chat = ChatEntity("chat", role.id, "cfg", "私聊")
    private val config = ModelConfigData("cfg", "私聊模型", "兼容接口", "https://example.invalid/v1", "model", 60, "ref")
    private val settings = ChatContextSettings(keepRounds = 1, triggerEnabled = true, triggerRounds = 3,
        maximumEnabled = true, maximumRounds = 4)

    private fun pair(n: Int, stamp: Long = n * 10L, text: String = "问题$n", answer: String = "回复$n") = listOf(
        MessageEntity("u$n", chat.id, "req$n", "user", text, MessageState.COMPLETE, stamp),
        MessageEntity("a$n", chat.id, "req$n", "assistant", answer, MessageState.COMPLETE, stamp + 1)
    )
    private fun timeline(s: ChatContextSettings, count: Int) =
        PrivateTimeline(chat.id, (1..count).flatMap { pair(it) }, PrivateChatContext(s))

    @Test fun defaultsAndStoredSettingsControlResolveAndBuildWithoutAnExplicitOverride() {
        val defaults = PrivateChatContextJson.decode("")
        assertEquals(ChatContextMode.MIXED, defaults.settings.mode)
        assertEquals(listOf(10, 30, 50, 20, 20), with(defaults.settings) {
            listOf(keepRounds, triggerRounds, maximumRounds, rollingRounds, rollingInterval)
        })
        assertFalse(defaults.settings.automatic)
        val rolling = ChatContextSettings(mode = ChatContextMode.ROLLING, rollingRounds = 1)
        val configured = chat.copy(privateContextJson = PrivateChatContextJson.encode(PrivateChatContext(rolling)))
        val history = pair(1) + pair(2) +
            MessageEntity("b2", chat.id, "req2", "assistant", "第二个气泡", MessageState.COMPLETE, 22) +
            MessageEntity("p", chat.id, "proactive", "assistant", "主动消息", MessageState.COMPLETE, 23) +
            pair(3).map { if (it.kind == "assistant") it.copy(state = MessageState.CANCELLED) else it }
        val result = RequestContext.resolve(role.scope(), role, configured, history, "继续", emptyList())
        assertEquals(1, result.historyRounds)
        assertEquals(listOf("人设", "问题2", "回复2", "第二个气泡", "主动消息", "继续"), result.turns.map { it.content })
        assertEquals(result.turns, RequestContext.build(role.scope(), role, configured, history, "继续"))
        assertEquals(8, history.size)
    }

    @Test fun dynamicClipsOnlyTheRequestAndProtectsNewestWholeRounds() {
        val dynamic = settings.copy(mode = ChatContextMode.DYNAMIC)
        assertNull(timeline(dynamic, 2).plan())
        val atTrigger = requireNotNull(timeline(dynamic, 3).plan())
        assertFalse(atTrigger.foreground)
        assertEquals(listOf("u1", "u2"), atTrigger.rounds.map { it.user?.id })
        val late = timeline(dynamic.copy(triggerEnabled = false), 6)
        assertNull(late.plan())
        assertEquals(listOf("u3", "u4", "u5", "u6"), late.window.map { it.user?.id })
        assertEquals(6, late.unsummarized.size)
        assertEquals("u5", requireNotNull(late.plan(manual = true)).through.userId)
        assertEquals(6, timeline(dynamic.copy(maximumEnabled = false), 6).window.size)
    }

    @Test fun quotedOldReplyKeepsItsOwnTextAndTheFullCurrentInput() {
        val quoted = "旧".repeat(12000)
        val input = "新".repeat(12000)
        val context = PrivateChatContext(ChatContextSettings(mode = ChatContextMode.ROLLING, rollingRounds = 1))
        val history = pair(1, answer = quoted) + pair(2)
        val quote = MessageQuoteSnapshot("a1", role.name, quoted)
        val result = RequestContext.resolve(role.scope(), role, chat, history, input, emptyList(), context = context, currentQuote = quote)
        assertEquals(1, result.historyRounds)
        assertTrue(result.turns.last().content.endsWith(input))
        assertTrue(result.turns.last().content.contains(quoted))
        assertFalse(result.turns.dropLast(1).any { it.content.contains(quoted) })
        try {
            RequestContext.resolve(role.scope(), role, chat, history, input, emptyList(), context = context, currentQuote = quote.copy(preview = "伪造"))
            fail("不能注入被篡改的引用")
        } catch (e: ChatFailure) { assertEquals("QUOTE_SOURCE", e.code) }
    }

    @Test fun mixedThresholdsDistinguishBackgroundScopesAndMaximumNeverClips() {
        val older = requireNotNull(timeline(settings, 3).plan())
        assertFalse(older.foreground)
        assertEquals(2, older.rounds.size)
        val all = requireNotNull(timeline(settings.copy(mixedScope = MixedSummaryScope.BACKGROUND_ALL), 3).plan())
        assertFalse(all.foreground)
        assertEquals(3, all.rounds.size)
        val foreground = requireNotNull(timeline(settings.copy(mixedScope = MixedSummaryScope.FOREGROUND), 3).plan())
        assertTrue(foreground.foreground)
        assertEquals(3, foreground.rounds.size)
        val forced = timeline(settings.copy(triggerEnabled = false), 5)
        assertEquals(5, forced.window.size)
        val work = requireNotNull(forced.plan())
        assertEquals(SummaryTrigger.MAXIMUM, work.trigger)
        assertTrue(work.foreground)
        assertEquals(5, work.rounds.size)
        val after = PrivateTimeline(chat.id, (1..5).flatMap { pair(it) }, PrivateChatContext(settings, work.through))
        assertEquals(listOf("u5"), after.window.map { it.user?.id })
        assertNull(after.plan())
    }

    @Test fun rollingSummariesHaveTheirOwnClockAndSameMillisecondCursor() {
        val rolling = settings.copy(mode = ChatContextMode.ROLLING, rollingRounds = 2, rollingInterval = 3)
        assertNull(timeline(rolling, 4).plan())
        assertEquals(2, requireNotNull(timeline(rolling.copy(rollingAuto = true), 2).plan()).rounds.size)
        val independent = rolling.copy(rollingAuto = true, followWindow = false)
        val boundary = SummaryPosition(1, "u1")
        val rows = (1..4).flatMap { pair(it, 1) }
        val t = PrivateTimeline(chat.id, rows, PrivateChatContext(independent, boundary))
        assertEquals(listOf("u3", "u4"), t.window.map { it.user?.id })
        assertEquals(listOf("u2", "u3", "u4"), requireNotNull(t.plan()).rounds.map { it.user?.id })
        assertNull(PrivateTimeline(chat.id, rows.dropLast(2), PrivateChatContext(independent, boundary)).plan())
    }

    @Test fun oldKeywordAndMaterialLeaveTogetherBeforeChargingProtectedHistory() {
        val context = PrivateChatContext(settings.copy(triggerEnabled = false))
        val history = pair(1, text = "旧关键词") + pair(2, answer = "新".repeat(62_000))
        val material = MessageMaterial("u1", chat.id, "req1", "file", "文档", null, "text/plain",
            "旧资料", 3, false, TextMaterials.sha256("旧资料"))
        val lore = WorldbookEntry("w", role.id, role.spaceId, null, "条目", "x".repeat(3500), "keywords", "旧关键词", true, 10)
        val result = RequestContext.resolve(role.scope(), role, chat, history, "继续", listOf(lore),
            materials = listOf(material), context = context)
        assertEquals(1, result.historyRounds)
        assertEquals("no_match", result.worldbook.decisions.single().reason)
        assertFalse(result.turns.any { it.materials.isNotEmpty() || it.content.contains("旧") })
        assertEquals("继续", result.turns.last().content)
        try {
            RequestContext.resolve(role.scope(), role, chat, pair(1, answer = "大".repeat(RequestContext.TEXT_LIMIT)),
                "当前", emptyList(), context = context)
            fail("不可拆开受保护的轮次")
        } catch (e: ChatFailure) { assertEquals("CONTEXT_LIMIT", e.code) }
        try {
            RequestContext.resolve(role.scope(), role, chat, history, "继续", emptyList(),
                materials = listOf(material.copy(chatId = "foreign")), context = context)
            fail("被裁剪的附件也必须验证归属")
        } catch (e: ChatFailure) { assertEquals("ACCESS", e.code) }
    }

    @Test fun pendingAndUnfinishedTurnsNeverReachRecallOrSummary() {
        val pending = PendingChatMemory(MemoryCandidate("preference", "饮品", "待添加的茶"),
            "req1", "u1", "a1", 11, "兼容接口 · model", 1, 12)
        val context = PrivateChatContext(settings, pending = listOf(pending), authorizedModel = SummaryModel(config))
        val saved = PrivateChatContextJson.encode(context)
        assertEquals(context, PrivateChatContextJson.decode(saved))
        val rows = (1..3).flatMap { pair(it) } + pair(4, text = "失败输入")
            .map { if (it.kind == "assistant") it.copy(state = MessageState.FAILED) else it }
        val memory = MemoryEntry("m", role.id, role.spaceId, "preference", "失败输入", "失败输入", true, 50, recallMode = "auto")
        val result = RequestContext.resolve(role.scope(), role, chat.copy(privateContextJson = saved), rows, "继续", emptyList(),
            memories = listOf(memory))
        assertEquals("no_match", result.memories.decisions.single().reason)
        assertFalse(result.turns.any { it.content.contains("待添加") || it.content.contains("失败输入") })
        val plan = requireNotNull(PrivateTimeline(chat.id, rows, context).plan())
        val work = SummaryWork(ChatContextView(role, chat.id, config, context, 3, 3), plan)
        val request = ChatSummary.batches(work).single().request
        assertTrue(request.tools.isEmpty() && request.turns.all { it.images.isEmpty() && it.materials.isEmpty() })
        assertTrue(request.turns.first().content.contains(settings.summaryPrompt))
        assertFalse(request.turns.last().content.contains("问题3"))
        assertFalse(request.turns.last().content.contains("失败输入"))
        assertFalse(request.turns.last().content.contains("待添加的茶"))
    }

    @Test fun invalidSettingsAndNonCanonicalRecordsAreRejected() {
        assertNotNull(settings.copy(keepRounds = 3).problem())
        assertNotNull(settings.copy(maximumRounds = 2).problem())
        assertNotNull(settings.copy(summaryPrompt = " ").problem())
        assertNotNull(settings.copy(rollingRounds = 0).problem())
        val json = PrivateChatContextJson.encode(PrivateChatContext())
        val invalidRounds = org.json.JSONObject(json).apply { getJSONObject("settings").put("keepRounds", 0) }.toString()
        for (invalid in listOf(json.replace("MIXED", "UNKNOWN"), invalidRounds, """{"schemaVersion":1}""")) {
            try { PrivateChatContextJson.decode(invalid); fail("不应接受损坏的设置") }
            catch (_: IllegalArgumentException) { }
            catch (_: org.json.JSONException) { }
        }
    }

    @Test fun batchedSummaryChecksPermissionBetweenRequestsAndRetainsEveryBubble() = runTest {
        val rows = (1..2).flatMap { pair(it, answer = "答".repeat(34_000)) } +
            MessageEntity("b", chat.id, "req2", "assistant", "末尾气泡", MessageState.COMPLETE, 30)
        val context = PrivateChatContext()
        val plan = requireNotNull(PrivateTimeline(chat.id, rows, context).plan(manual = true))
        val work = SummaryWork(ChatContextView(role, chat.id, config, context, 2, 2), plan)
        val requests = ChatSummary.batches(work).map { it.request }
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.turns.sumOf { turn -> turn.modelText().length } <= RequestContext.TEXT_LIMIT })
        assertTrue(requests.last().turns.last().content.contains("末尾气泡"))
        var sent = 0
        var verified = 0
        val service = object : AIService {
            override fun sendMessage(request: RequestSnapshot, key: String) = flow {
                sent++
                emit("""{"schemaVersion":1,"candidates":[]}""")
            }
        }
        val vault = object : Credentials { override fun read(ref: String, endpoint: String) = "测试" }
        try {
            ChatSummary.generate(work, service, vault, { if (verified > 1) throw ChatFailure("LOCKED") }) { verified++ }
            fail("第二批发出前必须重新核对授权")
        } catch (e: ChatFailure) { assertEquals("LOCKED", e.code) }
        assertEquals(1, sent)
    }
}
