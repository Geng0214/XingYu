package com.ai.assistance.operit.api.chat

import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.Memories
import com.ai.assistance.operit.data.model.MemoryRecall
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.MessageState
import com.ai.assistance.operit.data.model.ModelConfigData

enum class ChatContextMode { DYNAMIC, MIXED, ROLLING }
enum class MixedSummaryScope { FOREGROUND, BACKGROUND_OLDER, BACKGROUND_ALL }

data class ChatContextSettings(
    val mode: ChatContextMode = ChatContextMode.MIXED,
    val keepRounds: Int = 10,
    val triggerEnabled: Boolean = false,
    val triggerRounds: Int = 30,
    val maximumEnabled: Boolean = false,
    val maximumRounds: Int = 50,
    val mixedScope: MixedSummaryScope = MixedSummaryScope.BACKGROUND_OLDER,
    val rollingRounds: Int = 20,
    val rollingAuto: Boolean = false,
    val followWindow: Boolean = true,
    val rollingInterval: Int = 20,
    val summaryPrompt: String = DEFAULT_PROMPT,
    val memoryRecall: MemoryRecall = MemoryRecall()
) {
    val automatic: Boolean get() = when (mode) {
        ChatContextMode.DYNAMIC -> triggerEnabled
        ChatContextMode.MIXED -> triggerEnabled || maximumEnabled
        ChatContextMode.ROLLING -> rollingAuto
    }

    fun validCounts() = listOf(keepRounds, triggerRounds, maximumRounds, rollingRounds, rollingInterval)
        .all { it in 1..MAX_ROUNDS }

    fun problem(): String? = when {
        !validCounts() -> "轮数应为 1 到 $MAX_ROUNDS 之间的整数。"
        triggerEnabled && triggerRounds <= keepRounds -> "总结触发轮数要大于最近保留轮数。"
        maximumEnabled && maximumRounds <= keepRounds -> "最大轮数要大于最近保留轮数。"
        triggerEnabled && maximumEnabled && maximumRounds < triggerRounds -> "最大轮数不能小于总结触发轮数。"
        summaryPrompt.isBlank() || summaryPrompt.length > PROMPT_LIMIT || '\u0000' in summaryPrompt ||
            !Charsets.UTF_8.newEncoder().canEncode(summaryPrompt) -> "请填写 1 到 $PROMPT_LIMIT 字的有效总结提示词。"
        else -> null
    }

    companion object {
        const val MAX_ROUNDS = 1000
        const val PROMPT_LIMIT = 4000
        const val DEFAULT_PROMPT = "概括影响后续对话的偏好、经历、计划和剧情进展，保留时间和未完成的约定。区分现实与虚构，合并重复信息，忽略寒暄和没有依据的猜测。"
    }
}

// 与会话的 createdAt、id 排序一致。删除边界消息后，之前的轮次也不会重新参加总结。
data class SummaryPosition(val createdAt: Long, val userId: String) {
    init { require(createdAt >= 0 && userId.isNotBlank() && userId.length <= 128) }

    fun precedes(user: MessageEntity): Boolean =
        user.createdAt > createdAt || user.createdAt == createdAt && user.id > userId
}

data class PendingChatMemory(
    val candidate: MemoryCandidate,
    val requestId: String,
    val userId: String,
    val assistantId: String,
    val messageAt: Long,
    val model: String,
    val configVersion: Long,
    val extractedAt: Long
) {
    init {
        candidate.validate()
        require(listOf(requestId, userId, assistantId).all { it.isNotBlank() && it.length <= 128 })
        require(messageAt >= 0 && extractedAt >= messageAt && configVersion > 0)
        require(model.isNotBlank() && model.length <= 300 && model.none(Char::isISOControl))
    }
}

data class SummaryModel(val id: String, val version: Long) {
    init { require(id.isNotBlank() && id.length <= 128 && version > 0) }
    constructor(config: ModelConfigData) : this(config.id, config.version)
}

data class PrivateChatContext(
    val settings: ChatContextSettings = ChatContextSettings(),
    val through: SummaryPosition? = null,
    val pending: List<PendingChatMemory> = emptyList(),
    val authorizedModel: SummaryModel? = null
) {
    init {
        require(settings.problem() == null)
        require(pending.isEmpty() || settings.mode == ChatContextMode.MIXED)
        require(pending.size <= Memories.MAX_ENTRIES)
        require(pending.distinctBy { it.candidate.kind to it.candidate.content }.size == pending.size)
    }
}

internal data class PrivateRound(val user: MessageEntity?, val messages: List<MessageEntity>)
internal enum class SummaryTrigger { MANUAL, INTERVAL, MAXIMUM }
internal data class SummaryPlan(
    val trigger: SummaryTrigger,
    val foreground: Boolean,
    val rounds: List<PrivateRound>
) {
    val through: SummaryPosition get() {
        val user = requireNotNull(rounds.last().user)
        return SummaryPosition(user.createdAt, user.id)
    }
}

internal class PrivateTimeline(
    chatId: String,
    history: List<MessageEntity>,
    context: PrivateChatContext
) {
    private val settings = context.settings
    private val hasPending = context.pending.isNotEmpty()
    val window: List<PrivateRound>
    val protectedRounds: Int
    val unsummarized: List<PrivateRound>

    init {
        if (history.any { it.chatId != chatId } || history.distinctBy { it.id }.size != history.size) {
            throw ChatFailure("ACCESS")
        }
        // 一次请求可能产生多个短气泡。独立主动消息可保留在聊天中，但不能推进用户轮数。
        val completed = history.groupBy { it.requestId }.values.mapNotNull { rows ->
            if (rows.any { it.state != MessageState.COMPLETE } || rows.none { it.kind == "assistant" }) {
                return@mapNotNull null
            }
            val users = rows.filter { it.kind == "user" }
            if (users.size > 1 || rows.any { it.kind != "user" && it.kind != "assistant" }) throw ChatFailure("ACCESS")
            val user = users.singleOrNull()
            PrivateRound(user, users + rows.filter { it.kind == "assistant" })
        }.sortedWith(compareBy<PrivateRound> { it.messages.first().createdAt }.thenBy { it.messages.first().id })

        val rounds = completed.filter { it.user != null }
        unsummarized = rounds.filter { context.through == null || context.through.precedes(requireNotNull(it.user)) }
        val protectedWindow = minOf(rounds.size, maxOf(unsummarized.size, settings.keepRounds))
        val visibleCount = when (settings.mode) {
            ChatContextMode.ROLLING -> minOf(settings.rollingRounds, rounds.size)
            ChatContextMode.DYNAMIC -> if (settings.maximumEnabled) minOf(protectedWindow, settings.maximumRounds)
                else protectedWindow
            ChatContextMode.MIXED -> protectedWindow
        }
        protectedRounds = minOf(visibleCount, if (settings.mode == ChatContextMode.ROLLING) 1 else settings.keepRounds)
        val omitted = rounds.size - visibleCount
        // 截取后从保留区的第一条用户消息起算，不能把上一轮后面的独立回复带入。
        window = if (omitted == 0) completed else {
            val first = rounds[omitted]
            completed.dropWhile { it !== first }
        }
    }

    val manualRounds: Int get() = summaryRounds(foreground = true).size

    private fun summaryRounds(foreground: Boolean): List<PrivateRound> = when {
        unsummarized.isEmpty() && !hasPending -> emptyList()
        settings.mode == ChatContextMode.DYNAMIC -> unsummarized.dropLast(settings.keepRounds)
        settings.mode == ChatContextMode.ROLLING -> unsummarized
        !foreground && settings.mixedScope == MixedSummaryScope.BACKGROUND_OLDER -> unsummarized.dropLast(settings.keepRounds)
        else -> window.filter { it.user != null }
    }

    fun plan(manual: Boolean = false): SummaryPlan? {
        val count = unsummarized.size
        val trigger = when {
            manual -> SummaryTrigger.MANUAL
            settings.mode == ChatContextMode.ROLLING -> {
                val interval = if (settings.followWindow) settings.rollingRounds else settings.rollingInterval
                if (!settings.rollingAuto || count < interval) return null
                SummaryTrigger.INTERVAL
            }
            settings.mode == ChatContextMode.MIXED && settings.maximumEnabled && count >= settings.maximumRounds ->
                SummaryTrigger.MAXIMUM
            settings.triggerEnabled && count >= settings.triggerRounds -> SummaryTrigger.INTERVAL
            else -> return null
        }
        val foreground = manual || trigger == SummaryTrigger.MAXIMUM ||
            settings.mode == ChatContextMode.MIXED && settings.mixedScope == MixedSummaryScope.FOREGROUND
        val source = summaryRounds(foreground)
        if (source.isEmpty()) return null
        return SummaryPlan(trigger, foreground, source)
    }
}
