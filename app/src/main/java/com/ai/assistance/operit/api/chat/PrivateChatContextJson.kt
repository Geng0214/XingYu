package com.ai.assistance.operit.api.chat

import com.ai.assistance.operit.data.model.Memories
import com.ai.assistance.operit.data.model.MemoryRecall
import com.ai.assistance.operit.data.model.StrictJson
import org.json.JSONArray
import org.json.JSONObject

/** 只存游标、用户设置和确认过的待添加项。原文、服务地址和凭据不写进这段会话数据。 */
object PrivateChatContextJson {
    private const val MAX_BYTES = 1024 * 1024

    fun encode(context: PrivateChatContext): String {
        val s = context.settings
        require(s.automatic == (context.authorizedModel != null))
        val settings = JSONObject()
            .put("mode", s.mode.name)
            .put("keepRounds", s.keepRounds)
            .put("triggerEnabled", s.triggerEnabled)
            .put("triggerRounds", s.triggerRounds)
            .put("maximumEnabled", s.maximumEnabled)
            .put("maximumRounds", s.maximumRounds)
            .put("mixedScope", s.mixedScope.name)
            .put("rollingRounds", s.rollingRounds)
            .put("rollingAuto", s.rollingAuto)
            .put("followWindow", s.followWindow)
            .put("rollingInterval", s.rollingInterval)
            .put("summaryPrompt", s.summaryPrompt)
            .put("memoryDays", s.memoryRecall.days)
            .put("memoryMatchPercent", s.memoryRecall.matchPercent)
        val pending = JSONArray()
        context.pending.forEach { row ->
            pending.put(JSONObject()
                .put("kind", row.candidate.kind).put("title", row.candidate.title).put("content", row.candidate.content)
                .put("requestId", row.requestId).put("userId", row.userId).put("assistantId", row.assistantId)
                .put("messageAt", row.messageAt).put("model", row.model).put("configVersion", row.configVersion)
                .put("extractedAt", row.extractedAt))
        }
        val root = JSONObject().put("schemaVersion", 1).put("settings", settings).put("pending", pending)
        context.through?.let { root.put("through", JSONObject().put("createdAt", it.createdAt).put("userId", it.userId)) }
        context.authorizedModel?.let { root.put("authorizedModel", JSONObject().put("id", it.id).put("version", it.version)) }
        return root.toString().also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    fun decode(json: String): PrivateChatContext {
        // 空字符串是新会话的未配置状态。非空记录必须完整通过当前格式校验。
        if (json.isEmpty()) return PrivateChatContext()
        require(json.toByteArray().size <= MAX_BYTES)
        StrictJson(json).validate()
        val root = JSONObject(json)
        require(root.get("schemaVersion") == 1)
        require(root.keys().asSequence().all { it in setOf("schemaVersion", "settings", "through", "pending", "authorizedModel") })
        val settings = with(root.getJSONObject("settings")) {
            require(length() == 14)
            ChatContextSettings(
                mode = ChatContextMode.valueOf(text("mode")),
                keepRounds = integer("keepRounds"),
                triggerEnabled = flag("triggerEnabled"),
                triggerRounds = integer("triggerRounds"),
                maximumEnabled = flag("maximumEnabled"),
                maximumRounds = integer("maximumRounds"),
                mixedScope = MixedSummaryScope.valueOf(text("mixedScope")),
                rollingRounds = integer("rollingRounds"),
                rollingAuto = flag("rollingAuto"),
                followWindow = flag("followWindow"),
                rollingInterval = integer("rollingInterval"),
                summaryPrompt = text("summaryPrompt"),
                memoryRecall = MemoryRecall(integer("memoryDays"), integer("memoryMatchPercent"))
            )
        }
        val pending = root.getJSONArray("pending")
        require(pending.length() <= Memories.MAX_ENTRIES)
        val queue = List(pending.length()) { i ->
            with(pending.getJSONObject(i)) {
                require(length() == 10)
                PendingChatMemory(MemoryCandidate(text("kind"), text("title"), text("content")),
                    text("requestId"), text("userId"), text("assistantId"), number("messageAt"),
                    text("model"), number("configVersion"), number("extractedAt"))
            }
        }
        val through = if (root.has("through")) with(root.getJSONObject("through")) {
            require(length() == 2)
            SummaryPosition(number("createdAt"), text("userId"))
        } else null
        require(root.has("authorizedModel") == settings.automatic)
        val model = if (settings.automatic) with(root.getJSONObject("authorizedModel")) {
            require(length() == 2)
            SummaryModel(text("id"), number("version"))
        } else null
        return PrivateChatContext(settings, through, queue, model)
    }

    private fun JSONObject.integer(key: String): Int = get(key).also { require(it is Int) } as Int
    private fun JSONObject.flag(key: String): Boolean = get(key).also { require(it is Boolean) } as Boolean
    private fun JSONObject.text(key: String): String = get(key).also { require(it is String) } as String
    private fun JSONObject.number(key: String): Long {
        val value = get(key)
        require(value is Int || value is Long)
        return (value as Number).toLong()
    }
}
