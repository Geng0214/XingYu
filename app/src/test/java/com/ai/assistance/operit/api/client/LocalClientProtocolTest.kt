package com.ai.assistance.operit.api.client

import com.ai.assistance.operit.data.model.PromptTurn
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

/** 使用内存字节流，不创建监听端口或发送网络请求。 */
class LocalClientProtocolTest {
    private val protocol = LocalClientProtocol(31001)
    private val get = "GET /v1/models HTTP/1.1"
    private val post = "POST /v1/chat/completions HTTP/1.1"
    private val host = "Host: 127.0.0.1:31001"
    private val auth = "Authorization: Bearer ${protocol.token}"
    private val json = "Content-Type: application/json; charset=utf-8"
    private val body = """{"model":"$LOCAL_MODEL","messages":[{"role":"user","content":"看星星 🌟"}]}"""

    private fun parse(
        line: String, data: ByteArray = byteArrayOf(), fields: List<String> = listOf(host, auth)
    ): ClientRequest {
        val head = (listOf(line) + fields).joinToString("\r\n", postfix = "\r\n\r\n")
        return protocol.read((head.toByteArray() + data).inputStream())
    }

    private fun chat(raw: String): ClientRequest.Chat {
        val data = raw.toByteArray()
        return parse(post, data, listOf(host, auth, json, "Content-Length: ${data.size}")) as ClientRequest.Chat
    }

    private fun rejected(reason: ClientError, read: () -> Unit) {
        val error = assertThrows(ClientFailure::class.java) { read() }
        assertEquals(reason, error.problem)
    }

    private fun wire(reply: ClientReply) = ByteArrayOutputStream().also(reply::write).toString("UTF-8")

    @Test fun sessionsHaveIndependentKeysAndOnlyAdvertiseAnAlias() {
        assertEquals("http://127.0.0.1:31001/v1", protocol.baseUrl)
        val newKey = LocalClientProtocol(31001).token
        assertNotEquals(newKey, protocol.token)
        assertTrue(protocol.token.matches(Regex("[a-zA-Z0-9_-]{43}")))
        rejected(ClientError.AUTH) { parse(get, fields = listOf(host)) }
        rejected(ClientError.AUTH) { parse(get, fields = listOf(host, "Authorization: Bearer $newKey")) }
        rejected(ClientError.AUTH) { parse(post, fields = listOf(host, "Authorization: Basic ${protocol.token}")) }
        assertSame(ClientRequest.Models, parse(get))
        val reply = wire(ClientReply.models())
        val data = JSONObject(reply.substringAfter("\r\n\r\n")).getJSONArray("data")
        assertEquals(1, data.length())
        assertEquals(LOCAL_MODEL, data.getJSONObject(0).getString("id"))
        assertFalse(reply.contains(protocol.token))
        val error = wire(ClientReply.error(ClientError.AUTH))
        assertTrue(error.startsWith("HTTP/1.1 401 "))
        assertTrue(error.contains("WWW-Authenticate: Bearer"))
        assertFalse(error.contains(protocol.token))
    }

    @Test fun browserProxyAndAmbiguousFramingAreRejected() {
        for (bad in listOf("Host: localhost:31001", "Host: 127.0.0.1", "Host: 127.0.0.1:31002", "Host: other.invalid")) {
            rejected(ClientError.SOURCE) { parse(get, fields = listOf(auth, bad)) }
        }
        for (source in listOf("Origin: null", "reFerEr: x", "Sec-Fetch-Site: same-origin", "Via: proxy",
            "X-Forwarded-For: 127.0.0.1", "Forwarded: for=127.0.0.1", "Cookie: test")) {
            rejected(ClientError.SOURCE) { parse(get, fields = listOf(host, auth, source)) }
        }
        for (bad in listOf(auth.lowercase(), host, "Transfer-Encoding: chunked", "Content-Encoding: gzip",
            "Content-Length: 9", "Expect: 100-continue", " leading: value", "Host : x")) {
            rejected(ClientError.BAD_REQUEST) { parse(get, fields = listOf(host, auth, bad)) }
        }
        rejected(ClientError.BAD_REQUEST) {
            parse(post, fields = listOf(host, auth, json, "Content-Length: 1", "Content-Length: 1"))
        }
        rejected(ClientError.ROUTE) { parse("GET /v1/models?token=x HTTP/1.1") }
        rejected(ClientError.ROUTE) { parse("POST /v1/tools HTTP/1.1") }
    }

    @Test fun byteLengthsEncodingAndSizeAreStrict() {
        rejected(ClientError.LIMIT) { parse(post, fields = listOf(host, auth, json, "Content-Length: 65537")) }
        rejected(ClientError.LIMIT) { parse(get, fields = listOf(host, auth, "X-Test: " + "x".repeat(2049))) }
        rejected(ClientError.BAD_REQUEST) { parse(post, fields = listOf(host, auth, json)) }
        rejected(ClientError.BAD_REQUEST) { parse(post, byteArrayOf(0), listOf(host, auth, json, "Content-Length: 2")) }
        rejected(ClientError.MEDIA) { parse(post, byteArrayOf(-1), listOf(host, auth, json, "Content-Length: 1")) }
        rejected(ClientError.MEDIA) { parse(post, fields = listOf(host, auth, "Content-Type: text/plain", "Content-Length: 1")) }
        rejected(ClientError.LIMIT) { chat(body.replace("看星星 🌟", "星".repeat(12_001))) }
        rejected(ClientError.BAD_REQUEST) { chat(body.replaceFirst("{", """{"model":"second",""")) }
        rejected(ClientError.BAD_REQUEST) { chat("$body{}") }
        val parsed = chat(body.dropLast(1) + ""","stream":true,"max_completion_tokens":320,"n":1}""")
        assertEquals(listOf(PromptTurn("user", "看星星 🌟")), parsed.turns)
        assertTrue(parsed.stream)
        assertEquals(320, parsed.maxTokens)
    }

    @Test fun messagesNeverIntroduceToolsFilesOrCustomRoutes() {
        rejected(ClientError.ROUTE) { chat(body.replace(LOCAL_MODEL, "private-model")) }
        rejected(ClientError.BAD_REQUEST) { chat(body.dropLast(1) + ""","stream":"false"}""") }
        rejected(ClientError.BAD_REQUEST) { chat(body.dropLast(1) + ""","max_tokens":4097}""") }
        for (field in listOf("tools", "functions", "tool_choice", "response_format", "api_key", "endpoint", "role_id", "sync")) {
            rejected(ClientError.TEXT_ONLY) { chat(body.dropLast(1) + ""","$field":[]}""") }
        }
        for (message in listOf(
            """{"role":"user","content":[{"type":"image_url"}]}""",
            """{"role":"user","content":null}""",
            """{"role":"user","content":"x","tool_calls":[]}""",
            """{"role":"tool","content":"x"}""",
            """{"role":"assistant","content":"x"}""",
            """{"role":"user","content":"\u0000"}"""
        )) rejected(ClientError.TEXT_ONLY) { chat("""{"model":"$LOCAL_MODEL","messages":[$message]}""") }
    }

    @Test fun completionFramesQuoteUserControlledContentAndUseUtf8ByteCount() {
        val answer = "你好\n\ndata: [DONE]\n\""
        val reply = wire(ClientReply.completion(answer, false))
        val payload = reply.substringAfter("\r\n\r\n")
        assertTrue(reply.contains("Content-Length: ${payload.toByteArray().size}\r\n"))
        assertTrue(reply.contains("Connection: close"))
        assertTrue(reply.contains("Cache-Control: no-store"))
        val result = JSONObject(payload)
        assertEquals("chat.completion", result.getString("object"))
        val choice = result.getJSONArray("choices").getJSONObject(0)
        assertEquals(answer, choice.getJSONObject("message").getString("content"))
        assertEquals("stop", choice.getString("finish_reason"))
        val stream = wire(ClientReply.completion(answer, true))
        val frames = stream.substringAfter("\r\n\r\n").trimEnd().split("\n\n")
        assertEquals(3, frames.size)
        assertEquals("data: [DONE]", frames.last())
        val chunk = JSONObject(frames.first().removePrefix("data: "))
        assertEquals("chat.completion.chunk", chunk.getString("object"))
        assertEquals(answer, chunk.getJSONArray("choices").getJSONObject(0).getJSONObject("delta").getString("content"))
    }

    @Test fun admissionUsesASlidingWindow() {
        val limit = ClientRateLimit()
        repeat(30) { assertTrue(limit.admit(it.toLong())) }
        assertFalse(limit.admit(59_999_999_999L))
        assertTrue(limit.admit(60_000_000_000L))
        assertFalse(limit.admit(60_000_000_000L))
    }
}
