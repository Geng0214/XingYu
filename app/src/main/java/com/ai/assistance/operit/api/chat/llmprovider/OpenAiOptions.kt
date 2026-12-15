package com.ai.assistance.operit.api.chat.llmprovider

import com.ai.assistance.operit.data.model.RequestSnapshot
import org.json.JSONArray
import org.json.JSONObject

data class OpenAiOptions(
    val firstSystemAsUser: Boolean = false,
    val otherSystemAsUser: Boolean = false,
    val thinking: Boolean? = null,
    val streaming: Boolean = true,
    val includeUsage: Boolean = false,
    val temperature: Double? = null,
    val topP: Double? = null,
    val headerJson: String = "",
    val parameterJson: String = ""
) {
    init {
        require(temperature == null || temperature in 0.0..2.0)
        require(topP == null || topP in 0.0..1.0)
        RequestExtras.validate(headerJson, parameterJson)
    }

    private fun wireMessages(messages: JSONArray): JSONArray {
        if (!firstSystemAsUser && !otherSystemAsUser) return messages
        return JSONArray().apply {
            for (index in 0 until messages.length()) {
                val message = messages.getJSONObject(index)
                val convert = if (index == 0) firstSystemAsUser else otherSystemAsUser
                // The caller reuses this array across tool rounds. Never change its roles or content in place.
                if (convert && message.getString("role") == "system") {
                    val converted = JSONObject()
                    message.keys().forEach { name -> converted.put(name, message.get(name)) }
                    put(converted.put("role", "user"))
                } else put(message)
            }
        }
    }

    internal fun payload(request: RequestSnapshot, messages: JSONArray, tools: JSONArray): JSONObject {
        val wire = wireMessages(messages)
        OpenAiMessages.checkSize(wire, tools)
        return JSONObject().apply {
            put("model", request.config.model)
            put("stream", streaming)
            put("messages", wire)
            if (streaming && includeUsage) put("stream_options", JSONObject().put("include_usage", true))
            thinking?.let { put("enable_thinking", it) }
            temperature?.let { put("temperature", it) }
            topP?.let { put("top_p", it) }
            RequestExtras.applyParameters(this, parameterJson)
            request.maxOutputTokens?.let { require(it in 1..4096); put("max_tokens", it) }
            if (tools.length() > 0) {
                put("tools", tools)
                put("parallel_tool_calls", false)
            }
        }
    }
}
