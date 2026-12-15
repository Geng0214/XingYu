package com.ai.assistance.operit.api.client

import com.ai.assistance.operit.data.model.PromptTurn
import com.ai.assistance.operit.data.model.StrictJson
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

internal const val LOCAL_MODEL = "xingyu-local"

internal enum class ClientError(val status: Int, val hint: String) {
    BAD_REQUEST(400, "请求格式无效。请使用 HTTP/1.1 和明确的正文长度。"),
    TEXT_ONLY(400, "只接受纯文字消息，最后一条必须来自用户。请关闭工具和附加参数。"),
    AUTH(401, "请检查本次开启生成的临时密钥。"),
    SOURCE(403, "只允许本机客户端直接连接。"),
    DENIED(403, "用户已拒绝本次请求。"),
    ROUTE(404, "接口或模型不存在。"),
    EXPIRED(408, "本次确认已超时。"),
    CHANGED(409, "角色、模型或私聊已变化，请关闭接入后重新选择。"),
    LIMIT(413, "请求或上下文过长。"),
    MEDIA(415, "请使用 UTF-8 编码的 application/json。"),
    BUSY(429, "请求过于频繁或模型正在使用中。"),
    FAILED(500, "本次请求未完成。"),
    MODEL(502, "模型未返回有效的文字回复。请检查星语中的模型服务。");

    fun fail(): Nothing = throw ClientFailure(this)
}

internal class ClientFailure(val problem: ClientError) : Exception()

internal sealed interface ClientRequest {
    data object Models : ClientRequest
    class Chat(val turns: List<PromptTurn>, val stream: Boolean, val maxTokens: Int?) : ClientRequest
}

/** 一次连接只处理一条请求。端口、密钥和模型路由均不接受客户端指定。 */
internal class LocalClientProtocol(val port: Int) {
    val baseUrl = "http://127.0.0.1:$port/v1"
    val token: String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

    fun read(input: InputStream): ClientRequest {
        var remaining = 8192
        fun line(): String = buildString {
            while (true) {
                if (--remaining < 0 || length > 2048) ClientError.LIMIT.fail()
                val c = input.read()
                if (c == 13) {
                    if (--remaining < 0 || input.read() != 10) ClientError.BAD_REQUEST.fail()
                    break
                }
                if (c !in 32..126) ClientError.BAD_REQUEST.fail()
                append(c.toChar())
            }
        }
        val request = line()
        val headers = mutableMapOf<String, String>()
        while (true) {
            val field = line()
            if (field.isEmpty()) break
            val colon = field.indexOf(':')
            if (colon <= 0 || headers.size >= 48) ClientError.BAD_REQUEST.fail()
            val name = field.substring(0, colon).lowercase()
            if (!HEADER.matches(name) || name in headers) ClientError.BAD_REQUEST.fail()
            if (name in PROXY_OR_WEB || name.startsWith("sec-") || name.startsWith("x-forwarded-") ||
                name.startsWith("proxy-") || name.startsWith("access-control-")
            ) ClientError.SOURCE.fail()
            if (name in FRAMING) ClientError.BAD_REQUEST.fail()
            headers[name] = field.substring(colon + 1).trim()
        }
        if (headers["host"] != "127.0.0.1:$port") ClientError.SOURCE.fail()
        val auth = headers["authorization"] ?: ClientError.AUTH.fail()
        if (!MessageDigest.isEqual("Bearer $token".toByteArray(), auth.toByteArray())) ClientError.AUTH.fail()
        val length = headers["content-length"]
        when (request) {
            "GET /v1/models HTTP/1.1" -> {
                if (length != null && length != "0") ClientError.BAD_REQUEST.fail()
                return ClientRequest.Models
            }
            "POST /v1/chat/completions HTTP/1.1" -> Unit
            else -> ClientError.ROUTE.fail()
        }
        val type = headers["content-type"] ?: ClientError.MEDIA.fail()
        if (!JSON_TYPE.matches(type)) ClientError.MEDIA.fail()
        if (length == null || !LENGTH.matches(length)) ClientError.BAD_REQUEST.fail()
        val count = length.toIntOrNull() ?: ClientError.LIMIT.fail()
        if (count > 65_536) ClientError.LIMIT.fail()
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(bytes, offset, count - offset)
            if (read <= 0) ClientError.BAD_REQUEST.fail()
            offset += read
        }
        return try {
            val source = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            StrictJson(source).validate()
            chat(JSONObject(source))
        } catch (_: CharacterCodingException) {
            ClientError.MEDIA.fail()
        } catch (_: JSONException) {
            ClientError.BAD_REQUEST.fail()
        } catch (_: IllegalArgumentException) {
            ClientError.BAD_REQUEST.fail()
        } catch (_: IllegalStateException) {
            ClientError.BAD_REQUEST.fail()
        }
    }

    private fun chat(body: JSONObject): ClientRequest.Chat {
        if (body.keys().asSequence().any { it !in FIELDS }) ClientError.TEXT_ONLY.fail()
        if (body.opt("model") != LOCAL_MODEL) ClientError.ROUTE.fail()
        if (body.has("n") && body.get("n") != 1) ClientError.TEXT_ONLY.fail()
        if (body.has("stream") && body.get("stream") !is Boolean) ClientError.BAD_REQUEST.fail()
        val limits = listOf("max_tokens", "max_completion_tokens").filter(body::has)
        if (limits.size > 1) ClientError.BAD_REQUEST.fail()
        val maxTokens = limits.singleOrNull()?.let {
            val value = body.get(it)
            if (value !is Int || value !in 1..4096) ClientError.BAD_REQUEST.fail()
            value
        }
        val messages = body.optJSONArray("messages") ?: ClientError.TEXT_ONLY.fail()
        if (messages.length() !in 1..32) ClientError.LIMIT.fail()
        val turns = List(messages.length()) { index ->
            val item = messages.optJSONObject(index) ?: ClientError.TEXT_ONLY.fail()
            val role = item.opt("role") as? String ?: ClientError.TEXT_ONLY.fail()
            val text = item.opt("content") as? String ?: ClientError.TEXT_ONLY.fail()
            if (item.length() != 2 || !(role == "user" || role == "assistant" || role == "system" && index == 0) ||
                text.isBlank() || text.any { it.isISOControl() && it !in "\r\n\t" } ||
                !Charsets.UTF_8.newEncoder().canEncode(text)
            ) ClientError.TEXT_ONLY.fail()
            if (text.length > 12_000) ClientError.LIMIT.fail()
            PromptTurn(role, text)
        }
        if (turns.last().role != "user") ClientError.TEXT_ONLY.fail()
        return ClientRequest.Chat(turns, body.opt("stream") == true, maxTokens)
    }

    private companion object {
        val HEADER = Regex("[a-z0-9-]+")
        val LENGTH = Regex("[1-9][0-9]*")
        val JSON_TYPE = Regex("""application/json( *; *charset *= *(utf-8|"utf-8"))?""", RegexOption.IGNORE_CASE)
        val PROXY_OR_WEB = setOf("origin", "referer", "forwarded", "via", "x-real-ip", "x-original-url", "cookie")
        val FRAMING = setOf("content-encoding", "transfer-encoding", "expect", "upgrade", "te", "trailer")
        val FIELDS = setOf("model", "messages", "stream", "n", "max_tokens", "max_completion_tokens")
    }
}

internal class ClientReply private constructor(
    private val status: Int, private val body: String, private val sse: Boolean = false
) {
    fun write(output: OutputStream) {
        val bytes = body.toByteArray()
        val header = buildString {
            append("HTTP/1.1 $status ").append(if (status == 200) "OK" else "Error").append("\r\n")
            append("Content-Type: ").append(if (sse) "text/event-stream" else "application/json")
            append("; charset=utf-8\r\nContent-Length: ").append(bytes.size)
            if (status == 401) append("\r\nWWW-Authenticate: Bearer")
            append("\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n")
        }
        output.write(header.toByteArray())
        output.write(bytes)
        output.flush()
    }

    companion object {
        fun error(problem: ClientError): ClientReply {
            val type = when (problem) {
                ClientError.AUTH -> "authentication_error"
                ClientError.BUSY -> "rate_limit_error"
                ClientError.MODEL, ClientError.FAILED -> "server_error"
                else -> "invalid_request_error"
            }
            val error = JSONObject().put("message", problem.hint).put("type", type).put("code", problem.name.lowercase())
            return ClientReply(problem.status, JSONObject().put("error", error).toString())
        }

        fun models(): ClientReply {
            val model = JSONObject().put("object", "model").put("id", LOCAL_MODEL).put("created", 0).put("owned_by", "xingyu")
            return ClientReply(200, JSONObject().put("object", "list").put("data", JSONArray().put(model)).toString())
        }

        // 仅序列化已核验的最终正文。外部 ID 与本机消息、上游请求都不共用。
        fun completion(text: String, stream: Boolean): ClientReply {
            val id = "chatcmpl-${UUID.randomUUID()}"
            val created = System.currentTimeMillis() / 1000
            fun frame(message: JSONObject, finished: Boolean): String {
                val choice = JSONObject().put("index", 0).put(if (stream) "delta" else "message", message)
                    .put("finish_reason", if (finished) "stop" else JSONObject.NULL)
                return JSONObject().put("id", id).put("created", created).put("model", LOCAL_MODEL)
                    .put("object", if (stream) "chat.completion.chunk" else "chat.completion")
                    .put("choices", JSONArray().put(choice)).toString()
            }
            val message = JSONObject().put("role", "assistant").put("content", text)
            if (!stream) return ClientReply(200, frame(message, true))
            val events = "data: ${frame(message, false)}\n\ndata: ${frame(JSONObject(), true)}\n\ndata: [DONE]\n\n"
            return ClientReply(200, events, sse = true)
        }
    }
}
