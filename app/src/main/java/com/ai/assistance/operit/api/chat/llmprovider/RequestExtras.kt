package com.ai.assistance.operit.api.chat.llmprovider

import com.ai.assistance.operit.data.model.StrictJson
import org.json.JSONException
import org.json.JSONObject

internal object RequestExtras {
    const val LIMIT = 4096
    private val name = Regex("[A-Za-z][A-Za-z0-9_-]{0,62}")
    private val reserved = setOf("messages", "model", "stream", "stream_options", "enable_thinking",
        "tools", "tool_choice", "parallel_tool_calls", "functions", "function_call", "temperature",
        "top_p", "max_tokens", "max_completion_tokens", "n", "input", "store", "api_key", "authorization")
    private val privateHeader = Regex("(?i)auth|token|cookie|key|secret|forwarded|proxy|real-ip|original-url|rewrite|override|host")

    fun problem(headers: String, parameters: String): String? {
        return try {
            validate(headers, parameters)
            null
        } catch (error: IllegalArgumentException) {
            error.message
        }
    }

    private fun parse(source: String): JSONObject {
        if (source.isBlank()) return JSONObject()
        require(source.length <= LIMIT) { "单个 JSON 对象最多 $LIMIT 字。" }
        try {
            StrictJson(source).validate()
            return JSONObject(source)
        } catch (_: JSONException) {
            throw IllegalArgumentException("请输入 JSON 对象。")
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("请检查 JSON 格式、层级及重复键。")
        } catch (_: IllegalStateException) {
            throw IllegalArgumentException("请补全 JSON 字符串。")
        }
    }

    fun validate(headers: String, parameters: String) {
        val names = mutableSetOf<String>()
        val customHeaders = parse(headers)
        customHeaders.keys().forEach { field ->
            require(name.matches(field) && names.add(field.lowercase()) &&
                (field.startsWith("X-", true) || field.equals("HTTP-Referer", true)) &&
                !privateHeader.containsMatchIn(field)) {
                "仅接受不重复的 X- 元数据头或 HTTP-Referer，不能改写鉴权和路由。"
            }
            val value = customHeaders.get(field)
            require(value is String && value.isNotBlank() && value.all { it.code in 32..126 }) {
                "请求头需要使用非空、可打印的 ASCII 文本。"
            }
        }
        parse(parameters).keys().forEach { field ->
            require(name.matches(field) && field.lowercase() !in reserved) { "附加参数不能覆盖星语管理的字段或使用无效名称。" }
        }
    }

    fun headers(source: String): Map<String,String> {
        val headers = parse(source)
        return headers.keys().asSequence().associateWith { headers.getString(it) }
    }

    fun applyParameters(target: JSONObject, source: String) {
        val arguments = parse(source)
        arguments.keys().forEach { key ->
            require(!target.has(key))
            target.put(key, arguments.get(key))
        }
    }
}
