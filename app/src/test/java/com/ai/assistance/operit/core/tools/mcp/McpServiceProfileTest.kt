package com.ai.assistance.operit.core.tools.mcp

import com.ai.assistance.operit.api.chat.ModelRoundEvent
import com.ai.assistance.operit.api.chat.ModelRoundService
import com.ai.assistance.operit.api.chat.ModelToolCall
import com.ai.assistance.operit.api.chat.ToolChatService
import com.ai.assistance.operit.core.tools.ToolFailure
import com.ai.assistance.operit.core.tools.ToolPermission
import com.ai.assistance.operit.data.model.McpExtension
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.model.PromptTurn
import com.ai.assistance.operit.data.model.RequestSnapshot
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class McpServiceProfileTest {
    private val profile = McpServiceProfile("天气 · 华东", "weather", McpTransport.HTTP_SSE)
    private val server = McpExtension("east", profile.storedName, "https://example.invalid/sse", "ref", 3000, true, 7)
    private val grant = ToolPermission(server.id, server.version, 1, server.endpoint, server.credentialRef,
        server.timeoutMs, McpToolDefinition("search", "查询天气", """{"type":"object"}"""))
    private val noSecrets = object : Credentials {
        override fun read(ref: String, endpoint: String): String = error("生成模型工具名或拒绝配置时不应读取令牌")
    }

    private fun request(vararg tools: ToolPermission) = RequestSnapshot(
        "request", "chat", "reply", RoleEntity("role", "角色", "设定", spaceId = "space"),
        ModelConfigData("model", "测试", "OpenAI 兼容", "https://model.invalid/chat/completions", "test", 15, "model-ref"),
        listOf(PromptTurn("user", "查询天气")), tools = tools.toList()
    )

    @Test fun transportAndAliasRoundTripInOneHumanReadableField() {
        for (transport in McpTransport.entries) {
            for (alias in listOf(null, "East_2")) {
                val title = "星".repeat(McpServiceProfile.titleLimit(alias, transport))
                val value = McpServiceProfile(title, alias, transport)
                assertEquals(80, value.storedName.length)
                assertEquals(value, McpServiceProfile.parse(value.storedName))
            }
        }
        assertEquals("天气 · 华东 · @weather · HTTP+SSE", profile.storedName)
        assertEquals(profile, McpServiceProfile.parse(profile.storedName))
        val dotted = profile.copy(title = "天气 ·")
        assertEquals(dotted, McpServiceProfile.parse(dotted.storedName))
        assertNull(McpServiceProfile.parse("未选择传输"))
        assertNull(McpServiceProfile.parse("天气 · @weather · HTTP"))
        for (bad in listOf("", "1east", "w__x", "w_", "别名", "x\n", "w".repeat(21))) {
            assertFalse(McpServiceProfile.validAlias(bad))
        }
    }

    @Test fun readableAndEncodedNamesAreDeterministicAndDisjoint() {
        assertEquals("mcp__weather__search", profile.modelName(server.id, "search"))
        val tools = listOf("天气", "weather.today", "weather_today", "weather-today", "a".repeat(128), "x_raw")
        val first = tools.associateWith { profile.modelName(server.id, it) }
        val updated = profile.copy(title = "新名称", transport = McpTransport.STREAMABLE_HTTP)
        assertEquals(first, tools.reversed().associateWith { updated.modelName(server.id, it) })
        assertEquals(tools.size, first.values.toSet().size)
        assertTrue(first.values.all { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) })
        val encoded = first.getValue("天气")
        assertNotEquals(encoded, profile.modelName(server.id, encoded.removePrefix("mcp__weather__")))
        assertNotEquals(encoded, profile.copy(alias = "west").modelName("west", "天气"))
        assertEquals(ToolChatService.alias(grant), profile.copy(alias = null).modelName(server.id, grant.definition.name))
        assertNotEquals(McpServiceProfile.privateName(grant), McpServiceProfile.privateName(grant.copy(extensionId = "west")))
    }

    @Test fun frozenPermissionMustStillMatchBeforeReadingSecretsOrOpeningSession() = runBlocking {
        val service = McpServices({ server }, noSecrets)
        assertEquals("mcp__weather__search", service.modelName(grant))
        assertEquals("search", grant.definition.name)
        for (changed in listOf(server.copy(enabled = false), server.copy(version = 8), server.copy(id = "west"),
            server.copy(endpoint = "https://example.invalid/other"), server.copy(credentialRef = null),
            server.copy(timeoutMs = 4000))) {
            val stale = McpServices({ changed }, noSecrets)
            try {
                stale.open(grant)
                fail("配置已改变")
            } catch (e: ToolFailure) {
                assertEquals("CONFIG_CHANGED", e.code)
            }
        }
        try {
            McpServices.open(server.copy(name = "未确认传输的服务"), noSecrets)
            fail("缺少传输设置")
        } catch (e: McpFailure) {
            assertEquals("MCP_CONFIG", e.code)
        }
    }

    @Test fun nameMapIsFrozenAcrossRoundsAndDispatchesTheExactGrant() = runBlocking {
        val other = server.copy(id = "west", name = profile.copy(alias = "west").storedName)
        val otherGrant = grant.copy(extensionId = other.id)
        var lookups = 0
        val services = McpServices({ id ->
            lookups++
            listOf(server, other).single { it.id == id }
        }, noSecrets)
        var rounds = 0
        var executions = 0
        val provider = object : ModelRoundService {
            override fun streamRound(request: RequestSnapshot, key: String, messages: JSONArray, tools: JSONArray) = flow {
                val names = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString("name") }
                assertEquals(listOf("mcp__weather__search", "mcp__west__search"), names)
                assertFalse(tools.toString().contains(server.endpoint))
                assertFalse(tools.toString().contains(profile.title))
                if (++rounds == 1) {
                    emit(ModelRoundEvent.End(listOf(ModelToolCall("call", names.last(), "{}"))))
                } else {
                    val calls = messages.getJSONObject(messages.length() - 2).getJSONArray("tool_calls")
                    assertEquals(names.last(), calls.getJSONObject(0).getJSONObject("function").getString("name"))
                    emit(ModelRoundEvent.Text("已查询"))
                    emit(ModelRoundEvent.End(emptyList()))
                }
            }
        }
        val service = ToolChatService(provider, services::modelName) { invocation ->
            assertSame(otherGrant, invocation.permission)
            assertEquals("search", invocation.permission.definition.name)
            executions++
            McpToolOutput("{}", false)
        }
        assertEquals(listOf("已查询"), service.sendMessage(request(grant, otherGrant), "key").toList())
        assertEquals(2, lookups)
        assertEquals(2, rounds)
        assertEquals(1, executions)
    }

    @Test fun collisionOrInvalidNameFailsBeforeProviderOrDispatcher() = runBlocking {
        val provider = object : ModelRoundService {
            override fun streamRound(request: RequestSnapshot, key: String, messages: JSONArray, tools: JSONArray): Flow<ModelRoundEvent> =
                error("不能向模型发送歧义或无效的工具名")
        }
        val other = grant.copy(extensionId = "west")
        for (name in listOf("mcp__weather__search", "", "x".repeat(65), "bad.name")) {
            val service = ToolChatService(provider, { name }) { error("不得执行工具") }
            try {
                service.sendMessage(request(grant, other), "key").collect()
                fail(name)
            } catch (e: ToolFailure) {
                assertEquals("MCP_ALIAS", e.code)
            }
        }
    }

    @Test fun originalAndOpaqueNamesDoNotAuthorizeAnAliasedCall() = runBlocking {
        val services = McpServices({ server }, noSecrets)
        for (unbound in listOf(grant.definition.name, ToolChatService.alias(grant))) {
            val provider = object : ModelRoundService {
                override fun streamRound(request: RequestSnapshot, key: String, messages: JSONArray, tools: JSONArray) = flow {
                    emit(ModelRoundEvent.End(listOf(ModelToolCall("call", unbound, "{}"))))
                }
            }
            val service = ToolChatService(provider, services::modelName) { error("不能接受当前映射之外的工具名") }
            try {
                service.sendMessage(request(grant), "key").collect()
                fail(unbound)
            } catch (e: ToolFailure) {
                assertEquals("ACCESS", e.code)
            }
        }
    }
}
