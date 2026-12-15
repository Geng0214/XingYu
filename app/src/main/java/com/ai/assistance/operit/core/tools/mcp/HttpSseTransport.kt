package com.ai.assistance.operit.core.tools.mcp

import com.ai.assistance.operit.api.ServiceEndpoint
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.TransportSendOptions
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCMessage
import io.modelcontextprotocol.kotlin.sdk.types.McpJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 入口只接受 GET。消息地址由同一条事件流声明一次，查询串仅存活于该会话。 */
internal class McpSseDestination(val entry: HttpUrl) {
    @Volatile private var messages: HttpUrl? = null

    fun bind(value: String): HttpUrl {
        if (messages != null || value.isBlank() || value.length > ServiceEndpoint.MAX_LENGTH ||
            value.startsWith("//") || value.any { it.isISOControl() || it == '\\' }
        ) throw McpFailure("DESTINATION")
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            throw McpFailure("DESTINATION")
        }
        if (uri.isOpaque || uri.rawFragment != null || uri.rawAuthority?.contains('@') == true ||
            (uri.isAbsolute && (!uri.scheme.equals("https", true) || uri.rawAuthority.isNullOrEmpty()))
        ) throw McpFailure("DESTINATION")
        val url = entry.resolve(value) ?: throw McpFailure("DESTINATION")
        if (!url.isHttps || url.host != entry.host || url.port != entry.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
            url.toString().length > ServiceEndpoint.MAX_LENGTH
        ) throw McpFailure("DESTINATION")
        messages = url
        return url
    }

    fun permits(request: Request): Boolean = when (request.method) {
        "GET" -> request.url == entry
        "POST" -> request.url == messages
        else -> false
    }
}

/**
 * 由 SDK 处理初始化、请求 ID、工具和通知。传输层负责在发送鉴权信息前验证 endpoint
 * 事件，并在断流时结束 SDK 正在等待的请求。每次连接只打开一条流，不重放 POST。
 */
internal class HttpSseTransport(
    private val client: OkHttpClient,
    private val destination: McpSseDestination
) : AbstractTransport() {
    private val target = CompletableDeferred<HttpUrl>()
    private val events = Channel<Pair<String?, String>>(32)
    private var source: EventSource? = null
    private var reader: Job? = null
    @Volatile var failure: McpFailure? = null
        private set

    override suspend fun start() {
        check(source == null)
        val request = Request.Builder().url(destination.entry).header("Accept", "text/event-stream").build()
        val stream = EventSources.createFactory(client).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (events.trySend(type to data).isFailure) {
                    events.close(McpFailure("LIMIT"))
                    eventSource.cancel()
                }
            }

            override fun onClosed(eventSource: EventSource) {
                events.close(McpFailure("SESSION_EXPIRED"))
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                events.close(t ?: McpFailure("PROTOCOL"))
            }
        })
        source = stream
        // 生命周期跨越 connect、listTools 和 callTool，close 负责取消读取并等待它退出。
        reader = CoroutineScope(Dispatchers.IO).launch {
            try {
                for ((type, data) in events) {
                    ensureActive()
                    when (type) {
                        "endpoint" -> target.complete(destination.bind(data))
                        "message", null, "" -> {
                            if (!target.isCompleted) throw McpFailure("PROTOCOL")
                            // endpoint 里的引号、方括号及注释不能影响下一条 JSON 的深度检查。
                            val depth = McpJsonDepthGuard(false)
                            data.forEach { depth.accept(it.code) }
                            _onMessage(McpJson.decodeFromString<JSONRPCMessage>(data))
                        }
                        "error" -> throw McpFailure("PROTOCOL")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                val error = mcpFailure(e)
                failure = error
                target.completeExceptionally(error)
                _onError(error)
            } finally {
                stream.cancel()
                invokeOnCloseCallback()
            }
        }
        target.await()
    }

    override suspend fun send(message: JSONRPCMessage, options: TransportSendOptions?) {
        currentCoroutineContext().ensureActive()
        failure?.let { throw it }
        val body = McpJson.encodeToString(message).toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(target.await()).post(body).build()
        suspendCancellableCoroutine<Unit> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    // POST 只确认收件，JSON-RPC 结果必须从已建立的 GET 事件流返回。
                    val accepted = response.use { it.isSuccessful }
                    if (accepted) continuation.resume(Unit)
                    else continuation.resumeWithException(McpFailure("PROTOCOL"))
                }
            })
        }
    }

    override suspend fun close() {
        // 先停止消费，主动取消 GET 引起的网络异常不能覆盖触发关闭的 POST 错误。
        reader?.cancel()
        target.cancel()
        source?.cancel()
        events.cancel()
        invokeOnCloseCallback()
        reader?.join()
    }
}
