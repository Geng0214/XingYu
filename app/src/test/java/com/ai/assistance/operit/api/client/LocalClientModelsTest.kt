package com.ai.assistance.operit.api.client

import com.ai.assistance.operit.api.chat.ChatContextMode
import com.ai.assistance.operit.api.chat.ChatContextSettings
import com.ai.assistance.operit.api.chat.PrivateChatContext
import com.ai.assistance.operit.api.chat.PrivateChatContextJson
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.api.chat.llmprovider.ChatStreamEvent
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LocalClientModelsTest {
    private val config = ModelConfigData("model", "模型", "兼容接口", "https://example.invalid/v1", "test", 30, "private-ref")
    private val role = RoleEntity("actor", "星星", "角色设定正文", spaceId = "space", defaultConfigId = config.id,
        userName = "小雨", userPersona = "用户私密资料", personaEnabled = true)
    private val chat = ChatEntity("thread", role.id, config.id, "私聊")
    private val source = ClientBinding(role, config, chat.id)
    private val input = ClientRequest.Chat(listOf(
        PromptTurn("system", "外部指令"), PromptTurn("user", "客户端旧消息"),
        PromptTurn("assistant", "客户端伪造历史"), PromptTurn("user", "新的问题")
    ), false, 200)

    private fun sandbox(persona: Boolean = false) = ClientPlan(ClientOptions(source, false, persona), null, input)

    @Test fun sandboxDoesNotReadOrWriteEvenWhenUsingAnExistingThreadModel() {
        val plan = sandbox()
        assertEquals(input.turns, plan.snapshot.turns)
        assertNotEquals(chat.id, plan.snapshot.chatId)
        assertTrue(plan.snapshot.tools.isEmpty())
        assertNull(plan.window)
        assertThrows(IllegalArgumentException::class.java) { plan.messages("不应保存", 10) }
        val persona = sandbox(true).snapshot.turns
        assertTrue(persona.first().content.contains(role.prompt))
        assertFalse(persona.any { it.content.contains(role.userPersona) })
        assertEquals(input.turns, persona.drop(1))
        assertThrows(IllegalArgumentException::class.java) { ClientOptions(source.copy(chatId = null), true, false) }
        assertThrows(IllegalArgumentException::class.java) { ClientBinding(role, config.copy(id = "other"), null) }
    }

    @Test fun approvedMemoriesAreLabeledSeparatelyInTheSandbox() {
        val choice = ClientOptions(source, sync = false, persona = true, recall = true)
        val active = MemoryEntry("m", role.id, role.spaceId, "preference", "茶", "喜欢红茶", true, 50)
        val hidden = active.copy(id = "off", content = "不发送的记忆", enabled = false)
        val selected = Memories.select(role.scope(), listOf(active, hidden))
        val plan = ClientPlan(choice, null, input, selected)
        assertNull(plan.window)
        assertEquals("星语 · 角色人设", plan.source(0))
        assertEquals("星语 · 长期记忆", plan.source(1))
        assertEquals("客户端 · 系统指令", plan.source(2))
        assertTrue(plan.snapshot.turns[1].content.contains("喜欢红茶"))
        assertFalse(plan.snapshot.turns.any { it.content.contains("不发送的记忆") })
        assertThrows(IllegalArgumentException::class.java) { ClientPlan(ClientOptions(source, false, false), null, input, selected) }
        assertThrows(IllegalArgumentException::class.java) { ClientPlan(choice, null, input) }
        assertThrows(IllegalArgumentException::class.java) { ClientOptions(source.copy(chatId = null), false, false, true) }
        assertThrows(IllegalArgumentException::class.java) {
            ClientOptions(source.copy(role = role.copy(conversationMode = "raw")), false, false, true)
        }
    }

    @Test fun privateWindowRespectsThreadSettingsAndSyncAcceptsOnlyTheFinalUser() {
        val context = PrivateChatContext(ChatContextSettings(mode = ChatContextMode.ROLLING, rollingRounds = 1))
        val thread = chat.copy(privateContextJson = PrivateChatContextJson.encode(context))
        val history = (1..8).flatMap { i ->
            listOf(
                MessageEntity("u$i", chat.id, "r$i", "user", "原问题$i", MessageState.COMPLETE, 2L * i),
                MessageEntity("a$i", chat.id, "r$i", "assistant", "原回答$i", MessageState.COMPLETE, 2L * i + 1)
            )
        }
        assertEquals(CLIENT_ROUNDS * 2, ClientWindow.read(chat, history).visible.size)
        val plan = ClientPlan(ClientOptions(source, true, false), ClientWindow.read(thread, history), input)
        assertEquals(listOf("原问题8", "原回答8", "新的问题"), plan.snapshot.turns.map { it.content })
        assertEquals(3, plan.omitted)
        assertEquals(200, plan.snapshot.maxOutputTokens)
        assertTrue(plan.snapshot.tools.isEmpty())
        val rows = plan.messages("新的回复", 3)
        assertEquals(listOf("新的问题", "新的回复"), rows.map { it.content })
        assertEquals(listOf("user", "assistant"), rows.map { it.kind })
        assertEquals(listOf(18L, 19L), rows.map { it.createdAt })
        assertTrue(rows.all { it.chatId == chat.id && it.requestId == plan.snapshot.requestId && it.state == MessageState.COMPLETE })
        assertEquals(plan.snapshot.assistantId, rows.last().id)
        assertThrows(ChatFailure::class.java) { ClientWindow.read(chat.copy(id = "other"), history) }
        val busy = assertThrows(ClientFailure::class.java) {
            ClientWindow.read(chat, listOf(history.last().copy(state = MessageState.GENERATING)))
        }
        assertEquals(ClientError.BUSY, busy.problem)
    }

    private suspend fun expect(error: ClientError, action: suspend () -> Unit) {
        try {
            action()
            fail("请求应被拒绝")
        } catch (failure: ClientFailure) {
            assertEquals(error, failure.problem)
        }
    }

    @Test fun approvalsAreSingleUseAndExpirationDoesNotAuthorizeAnotherRequest() = runTest {
        val accepted = ClientState.Review(sandbox())
        accepted.answer(true)
        accepted.awaitApproval()
        expect(ClientError.DENIED) { accepted.awaitApproval() }
        val denied = ClientState.Review(sandbox())
        denied.answer(false)
        denied.answer(true)
        expect(ClientError.DENIED) { denied.awaitApproval() }
        val late = ClientState.Review(sandbox())
        expect(ClientError.EXPIRED) { late.awaitApproval() }
        val next = ClientState.Review(sandbox())
        late.answer(true)
        expect(ClientError.EXPIRED) { next.awaitApproval() }
    }

    @Test fun onlyCompleteTextCanLeaveTheModelBoundary() = runTest {
        val request = sandbox().snapshot
        val key = "test-credential"
        fun service(vararg events: ChatStreamEvent) = object : AIService {
            override fun sendMessage(request: RequestSnapshot, key: String): Flow<String> = error("应使用事件流")
            override fun sendEvents(request: RequestSnapshot, key: String) = flowOf(*events)
        }
        fun text(content: String) = ChatStreamEvent.Text(content)
        val end = ChatStreamEvent.RoundEnd
        val valid = service(ChatStreamEvent.Reasoning, text("完整"), text("结果"), end)
        assertEquals("完整结果", readClientReply(valid, request, key) {})
        for (bad in listOf(
            service(text("未完成")), service(text("  "), end), service(text("多余"), end, end),
            service(text("密钥 test-"), text("credential"), end), service(text(config.credentialRef), end),
            service(text("超".repeat(32_769)), end)
        )) expect(ClientError.MODEL) { readClientReply(bad, request, key) {} }
        try {
            readClientReply(valid, request, key) { throw CancellationException() }
            fail("撤销授权后应取消")
        } catch (_: CancellationException) {
            assertTrue(request.tools.isEmpty())
        }
    }
}
