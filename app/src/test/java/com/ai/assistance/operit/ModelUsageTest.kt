package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.ModelRoundEvent
import com.ai.assistance.operit.api.chat.ModelToolCall
import com.ai.assistance.operit.api.chat.llmprovider.*
import com.ai.assistance.operit.data.model.*
import java.math.BigDecimal
import java.time.LocalDateTime
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelUsageTest {
    private val config = ModelConfigData("private-id", "private-name", "OpenAI 兼容",
        "https://example.invalid/v1/chat/completions", "model-a", 30, "private-ref")
    private val request = RequestSnapshot("private-request", "private-chat", "private-reply",
        RoleEntity("private-role", "A", "private-persona"), config,
        listOf(PromptTurn("system", "first"), PromptTurn("user", "private-text"), PromptTurn("system", "later")))
    private val usageJson = """{"prompt_tokens":100,"completion_tokens":20,"total_tokens":123,"prompt_tokens_details":{"cached_tokens":40}}"""
    private val usage = TokenUsage(100, 20, 123, 40)
    private val time = LocalDateTime.of(2026, 12, 12, 18, 30)

    private fun client(type: String, body: String, sent: MutableList<JSONObject>) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val call = chain.request()
            val buffer = Buffer()
            checkNotNull(call.body).writeTo(buffer)
            sent.add(JSONObject(buffer.readUtf8()))
            Response.Builder().request(call).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(type.toMediaType())).build()
        }.build()

    @Test fun providerRequestsUsageOnlyWhenEnabledAndRecordsFinalCountersOnce() = runBlocking {
        val body = """data: {"choices":[{"delta":{"content":"好"}}],"usage":null}

data: {"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":2,"total_tokens":102}}

data: {"choices":[],"usage":$usageJson}

data: {"usage":$usageJson}

data: [DONE]

"""
        val sent = mutableListOf<JSONObject>()
        val records = mutableListOf<TokenUsage>()
        val options = OpenAiOptions(otherSystemAsUser = true, thinking = false, includeUsage = true,
            temperature = 0.3, topP = 0.9)
        val provider = OpenAIProvider(client("text/event-stream", body, sent), options) { records.add(it) }
        assertEquals(listOf("好"), provider.sendMessage(request, "synthetic-key").toList())
        assertEquals(listOf(usage), records)
        val payload = sent.single()
        assertTrue(payload.getJSONObject("stream_options").getBoolean("include_usage"))
        assertFalse(payload.getBoolean("enable_thinking"))
        assertEquals(0.3, payload.getDouble("temperature"), 0.0)
        assertEquals(0.9, payload.getDouble("top_p"), 0.0)
        assertFalse(payload.toString().contains("synthetic-key"))
        val messages = payload.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(2).getString("role"))
    }

    @Test fun fullResponsesKeepToolArgumentsAndReasoningOutOfTextAndBillEachRound() = runBlocking {
        val body = """{"choices":[{"message":{"role":"assistant","content":null,"reasoning_content":"private-thought",
            "tool_calls":[{"id":"tool-1","type":"function","function":{"name":"lookup","arguments":"{}"}}]},
            "finish_reason":"tool_calls"}],"usage":$usageJson}"""
        val sent = mutableListOf<JSONObject>()
        val records = mutableListOf<TokenUsage>()
        val options = OpenAiOptions(streaming = false, includeUsage = true, firstSystemAsUser = true, thinking = true)
        val provider = OpenAIProvider(client("application/json; charset=utf-8", body, sent), options) { records.add(it) }
        val messages = OpenAiMessages.encode(request.turns)
        val events = provider.streamRound(request, "key", messages, JSONArray().put(JSONObject())).toList()
        assertEquals(listOf(
            ModelRoundEvent.Reasoning,
            ModelRoundEvent.End(listOf(ModelToolCall("tool-1", "lookup", "{}")), "private-thought")
        ), events)
        val payload = sent.single()
        assertFalse(payload.getBoolean("stream"))
        assertFalse(payload.has("stream_options"))
        assertTrue(payload.getBoolean("enable_thinking"))
        assertEquals("user", payload.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("system", payload.getJSONArray("messages").getJSONObject(2).getString("role"))
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        val reply = """{"choices":[{"message":{"role":"assistant","content":"完成"},"finish_reason":"stop"}],"usage":$usageJson}"""
        val text = OpenAIProvider(client("application/json", reply, sent), options) { records.add(it) }
        assertEquals(listOf("完成"), text.sendMessage(request, "key").toList())
        assertEquals(listOf(usage, usage), records)
    }

    @Test fun malformedOrAbsentCountsAreNeverEstimatedFromTextOrCoercedToZero() {
        val payload = OpenAiOptions().payload(request, OpenAiMessages.encode(request.turns), JSONArray())
        assertTrue(payload.getBoolean("stream"))
        for (name in listOf("stream_options", "enable_thinking", "temperature", "top_p")) assertFalse(payload.has(name))
        assertNull(TokenUsage.fromResponse(JSONObject()))
        for (bad in listOf(-1, 0.5, "2", JSONObject.NULL, Int.MAX_VALUE.toLong() + 1)) {
            val fields = JSONObject(usageJson).put("total_tokens", bad)
            assertNull(TokenUsage.fromResponse(JSONObject().put("usage", fields)))
        }
        val fields = JSONObject(usageJson).put("cached_tokens", 20)
        fun parsed() = TokenUsage.fromResponse(JSONObject().put("usage", fields))
        assertEquals(usage, parsed())
        fields.getJSONObject("prompt_tokens_details").put("cached_tokens", 0)
        assertEquals(usage.copy(cached = 20), parsed())
        fields.remove("prompt_tokens_details")
        assertEquals(usage.copy(cached = 20), parsed())
        fields.put("cached_tokens", 101)
        assertNull(parsed())
        fields.remove("cached_tokens")
        assertEquals(usage.copy(cached = null), parsed())
    }

    @Test fun requestExtrasAreScopedAndCannotReplaceTransportOrConversation() {
        val options = OpenAiOptions(headerJson = """{"X-Title":"Xingyu"}""", parameterJson = """{"frequency_penalty":0.3}""")
        assertEquals("Xingyu", RequestExtras.headers(options.headerJson)["X-Title"])
        val payload = options.payload(request, OpenAiMessages.encode(request.turns), JSONArray())
        assertEquals(0.3, payload.getDouble("frequency_penalty"), 0.00001)
        assertFalse(payload.has("X-Title"))
        for (value in listOf("""{"Authorization":"x"}""", """{"X-Test":"a\nb"}""",
            """{"X-Forwarded-Host":"host"}""", """{"X-Test":"a","x-Test":"b"}""")) {
            assertNotNull(RequestExtras.problem(value, ""))
        }
        for (value in listOf("""{"messages":[]}""", """{"stream":false}""", """{"tools":[]}""",
            """{"seed":32,"seed":33}""", "[1]", "bad")) assertNotNull(RequestExtras.problem("", value))
    }

    @Test fun truncatedResponsesCountOnlyReportedUsageAndRetainFailure() {
        for (reported in listOf("null", usageJson)) {
            val stream = "data: {\"choices\":[{\"delta\":{\"content\":\"部分\"}}],\"usage\":$reported}\n\n"
            val records = mutableListOf<TokenUsage>()
            try {
                SseDecoder.decodeRound(stream.byteInputStream(), false, onUsage = { records.add(it) }) {}
                fail("Expected a truncated stream")
            } catch (error: ChatFailure) {
                assertEquals("TRUNCATED", error.code)
            }
            assertEquals(if (reported == "null") emptyList() else listOf(usage), records)
        }
    }

    @Test fun finalUsageAfterLengthLimitDoesNotTurnItIntoASuccess() {
        val stream = "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n" +
            "data: {\"choices\":[],\"usage\":$usageJson}\n\ndata: [DONE]\n\n"
        val records = mutableListOf<TokenUsage>()
        try {
            SseDecoder.decodeRound(stream.byteInputStream(), false, onUsage = { records.add(it) }) {}
            fail("Expected output limit")
        } catch (error: ChatFailure) {
            assertEquals("OUTPUT_LIMIT", error.code)
        }
        assertEquals(listOf(usage), records)
    }

    @Test fun feeSnapshotsDoNotDoubleBillCacheOrConfuseUnknownAndFree() {
        val rates = ModelRate(BigDecimal("2"), BigDecimal("5"), BigDecimal("0.5"))
        assertEquals(0, BigDecimal("0.00024").compareTo(checkNotNull(rates.cost(usage))))
        assertNull(rates.cost(usage.copy(cached = null)))
        val uniform = rates.copy(cached = null)
        assertEquals(0, BigDecimal("0.0003").compareTo(checkNotNull(uniform.cost(usage.copy(cached = null)))))
        val model = UsageModel.of(config)
        val first = UsageRecord(model, time, usage, rates.cost(usage))
        val ledger = UsageLedger().record(first)
            .record(first.copy(tokens = usage.copy(cached = null), cost = null))
            .record(first.copy(cost = BigDecimal.ZERO))
            .withProfile(model, ModelProfile(rate = uniform))
        val totals = ledger.daily().getValue(first.day)
        assertEquals(3L, totals.calls)
        assertEquals(369L, totals.total)
        assertEquals(2L, totals.priced)
        assertEquals(2L, totals.cacheReports)
        assertEquals(200L, totals.cacheInput)
        assertEquals(80L, totals.cached)
        assertEquals(first.cost, totals.cost)
    }

    @Test fun archiveBoundaryCodecAndClearKeepOnlyScopedSettingsAndNumericHistory() {
        val model = UsageModel.of(config)
        assertNotEquals(model, UsageModel.of(config.copy(model = "model-b")))
        assertNotEquals(model, UsageModel.of(config.copy(endpoint = "https://other.invalid/v1")))
        assertNotEquals(model, UsageModel.of(config.copy(id = "different-id")))
        assertEquals(model, UsageModel.of(config.copy(credentialRef = "new-ref", version = 2)))
        val profile = ModelProfile(OpenAiOptions(true, true, false, false, true, 0.4, 0.7),
            ModelRate(BigDecimal("1.20"), BigDecimal.ZERO, BigDecimal("0.1")), 128)
        val first = UsageRecord(model, time.minusDays(31), usage, profile.rate?.cost(usage))
        val ledger = UsageLedger().withProfile(model, profile)
            .record(first).record(first.copy(cost = null))
            .record(first.copy(time = time.minusDays(30))).record(first.copy(time = time))
        assertEquals(2, ledger.recent.size)
        assertEquals(2L, ledger.archive.getValue(first.day).calls)
        val encoded = UsageCodec.encode(ledger)
        val raw = encoded.toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("private-"))
        assertFalse(raw.contains("example.invalid"))
        val decoded = UsageCodec.decode(encoded)
        assertEquals(ledger, decoded)
        assertEquals(4L, decoded.daily().values.sumOf { it.calls })
        assertEquals(UsageLedger(profiles = mapOf(model to profile)), decoded.clearUsage())
    }
}
