package com.ai.assistance.operit.core.tools.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Pipe
import okio.buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class HttpSseTransportTest {
    @Test fun onlyTheAnnouncedSameOriginPostAndInitialGetAreAllowed() {
        val address = "https://example.invalid:8443/rpc/events".toHttpUrl()
        val target = McpSseDestination(address)
        val post = Request.Builder().url("https://example.invalid:8443/rpc/messages?session_id=abc")
            .post("{}".toRequestBody()).build()
        assertFalse(target.permits(post))
        assertEquals(post.url, target.bind("messages?session_id=abc"))
        assertTrue(target.permits(post))
        assertTrue(target.permits(Request.Builder().url(address).build()))
        assertFalse(target.permits(post.newBuilder().get().build()))
        assertFalse(target.permits(post.newBuilder().url("https://example.invalid:8443/rpc/messages?session_id=other").build()))
        try {
            target.bind("/elsewhere")
            fail("不得更换消息地址")
        } catch (e: McpFailure) {
            assertEquals("DESTINATION", e.code)
        }
        for (url in listOf("http://example.invalid:8443/messages", "https://example.invalid/messages",
            "//other.invalid/path", "https://other.invalid:8443/messages", "https://user@example.invalid:8443/",
            "https://@example.invalid:8443/", "/m#fragment", "file:///tmp/x", "/m\nx", "\\\\bad", "")) {
            try {
                McpSseDestination(address).bind(url)
                fail(url)
            } catch (e: McpFailure) {
                assertEquals("DESTINATION", e.code)
            }
        }
    }

    private fun fixture(block: suspend CoroutineScope.(MockWebServer, OkHttpClient) -> Unit) = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.start()
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            withTimeout(15_000) { block(server, client) }
        }
    }

    @Test fun untrustedEventAndRedirectStopBeforeFirstPost() = fixture { server, client ->
        val responses = listOf(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("event: endpoint\ndata: https://example.invalid/messages?sessionId=secret\n\n") to "DESTINATION",
            MockResponse().setResponseCode(307).setHeader("Location", server.url("/other")) to "REDIRECT",
            MockResponse().setResponseCode(401).setBody("private") to "AUTH",
            MockResponse().setHeader("Content-Type", "application/json").setBody("{}") to "PROTOCOL"
        )
        for ((response, code) in responses) {
            server.enqueue(response)
            val session = RemoteMcpSession(server.url("/events").toString(), "synthetic", 3000, client, McpTransport.HTTP_SSE)
            try {
                session.connect()
                fail("不得尝试其他传输")
            } catch (e: McpFailure) {
                assertEquals(code, e.code)
                assertEquals(code, e.message)
                assertNull(e.cause)
            } finally {
                session.close()
            }
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("GET", request.method)
            assertEquals("/events", request.path)
            assertEquals("Bearer synthetic", request.getHeader("Authorization"))
        }
        assertEquals(responses.size, server.requestCount)
    }

    // MockWebServer 的静态响应体无法预知 SDK 的随机请求 ID。只替换 GET 响应体，
    // 在收到各次真实 HTTPS POST 时把带相同 ID 的事件写回这条流。
    private fun serve(
        server: MockWebServer,
        client: OkHttpClient,
        pipe: Pipe,
        requests: MutableList<RecordedRequest>,
        onTool: (JSONObject) -> MockResponse?
    ): OkHttpClient {
        val stream = pipe.sink.buffer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                if (request.method == "GET") {
                    stream.writeUtf8(": ready\r\nevent: endpoint\r\ndata: messages?session_id=temporary\r\n\r\n").flush()
                    return MockResponse().setHeader("Content-Type", "text/event-stream")
                }
                val rpc = JSONObject(request.body.clone().readUtf8())
                val result = when (rpc.getString("method")) {
                    "initialize" -> JSONObject("""{"protocolVersion":"2024-11-05","capabilities":{"tools":{}},"serverInfo":{"name":"test","version":"1"}}""")
                    "notifications/initialized" -> return MockResponse().setResponseCode(202)
                    "tools/list" -> if (rpc.optJSONObject("params")?.has("cursor") == true)
                        JSONObject("""{"tools":[{"name":"two","inputSchema":{"type":"object"}}]}""")
                    else JSONObject("""{"tools":[{"name":"weather.today","inputSchema":{"type":"object"}}],"nextCursor":"page2"}""")
                    "tools/call" -> {
                        onTool(rpc)?.let { return it }
                        JSONObject("""{"content":[{"type":"text","text":"晴天"}]}""")
                    }
                    else -> return MockResponse().setResponseCode(400)
                }
                val answer = JSONObject().put("jsonrpc", "2.0").put("id", rpc.get("id")).put("result", result)
                stream.writeUtf8("event: message\ndata: $answer\n\n").flush()
                return MockResponse().setResponseCode(202)
            }
        }
        return client.newBuilder().addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (chain.request().method == "GET") {
                response.close()
                response.newBuilder().removeHeader("Content-Length")
                    .body(pipe.source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
            } else response
        }.build()
    }

    @Test fun connectsPaginatesAndCallsOriginalToolOverBoundSession() = fixture { server, client ->
        val pipe = Pipe(65536)
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val peer = serve(server, client, pipe, requests) { null }
        val session = RemoteMcpSession(server.url("/api/sse").toString(), "synthetic", 4000, peer, McpTransport.HTTP_SSE)
        try {
            session.connect()
            val tools = session.listTools()
            assertEquals(listOf("weather.today", "two"), tools.map { it.name })
            val output = session.callTool(tools.first().name, """{"city":"南京"}""")
            assertTrue(output.json.contains("晴天"))
            assertFalse(output.isError)
        } finally {
            session.close()
            pipe.cancel()
        }
        assertEquals(1, requests.count { it.method == "GET" && it.path == "/api/sse" })
        assertTrue(requests.all { it.getHeader("Authorization") == "Bearer synthetic" })
        val posts = requests.filter { it.method == "POST" }
        assertTrue(posts.all { it.path == "/api/messages?session_id=temporary" })
        val calls = posts.map { JSONObject(it.body.clone().readUtf8()) }
        assertEquals(listOf("initialize", "notifications/initialized", "tools/list", "tools/list", "tools/call"),
            calls.map { it.getString("method") })
        val args = calls.last().getJSONObject("params")
        assertEquals("weather.today", args.getString("name"))
        assertEquals("南京", args.getJSONObject("arguments").getString("city"))
    }

    @Test fun cancellationStopsWaitingWithoutResubmitting() = fixture { server, client ->
        val pipe = Pipe(65536)
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val submitted = CompletableDeferred<Unit>()
        val peer = serve(server, client, pipe, requests) {
            submitted.complete(Unit)
            MockResponse().setResponseCode(202)
        }
        val session = RemoteMcpSession(server.url("/api/sse").toString(), null, 4000, peer, McpTransport.HTTP_SSE)
        try {
            session.connect()
            val pending = launch { session.callTool("weather.today", "{}") }
            submitted.await()
            withTimeout(1000) { pending.cancelAndJoin() }
            assertTrue(pending.isCancelled)
            assertTrue(requests.none { it.getHeader("Authorization") != null })
            assertEquals(1, requests.count { it.body.clone().readUtf8().contains("tools/call") })
        } finally {
            session.close()
            pipe.cancel()
        }
    }

    @Test fun retryAfterZeroNeverReplaysApprovedTool() = fixture { server, client ->
        val pipe = Pipe(65536)
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val peer = serve(server, client, pipe, requests) {
            MockResponse().setResponseCode(503).setHeader("Retry-After", "0")
        }
        val session = RemoteMcpSession(server.url("/api/sse").toString(), null, 4000, peer, McpTransport.HTTP_SSE)
        try {
            session.connect()
            session.callTool("weather.today", "{}")
            fail("服务拒绝了工具请求")
        } catch (e: McpFailure) {
            assertEquals("SERVER", e.code)
        } finally {
            session.close()
            pipe.cancel()
        }
        assertEquals(1, requests.count { it.body.clone().readUtf8().contains("tools/call") })
    }
}
