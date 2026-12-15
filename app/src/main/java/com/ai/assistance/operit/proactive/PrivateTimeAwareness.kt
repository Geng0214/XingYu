package com.ai.assistance.operit.proactive

import com.ai.assistance.operit.data.model.ChatEntity
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.MessageState
import com.ai.assistance.operit.data.model.RoleEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 只在组装本次私聊的系统提示时使用，不能拼入用户消息或保存到历史中。 */
object PrivateTimeAwareness {
    private const val THRESHOLD_MS = 3 * 60_000L
    private val clock = DateTimeFormatter.ofPattern("uuuu年M月d日 EEEE HH:mm", Locale.CHINA)

    fun instruction(
        enabled: Boolean,
        role: RoleEntity,
        chat: ChatEntity,
        history: List<MessageEntity>,
        now: Long,
        zone: ZoneId
    ): String {
        if (!enabled || role.isRaw()) return ""
        if (chat.roleId != role.id || history.any { it.chatId != chat.id }) throw ChatFailure("ACCESS")
        val previous = history.asSequence()
            .filter { it.state == MessageState.COMPLETE && (it.kind == "user" || it.kind == "assistant") }
            .maxOfOrNull { it.createdAt } ?: return ""
        if (previous < 0 || now < previous || now - previous < THRESHOLD_MS) return ""

        val minutes = (now - previous) / 60_000L
        val gap = buildString {
            if (minutes >= 1440) append("${minutes / 1440}天")
            if (minutes / 60 % 24 != 0L) append("${minutes / 60 % 24}小时")
            if (minutes % 60 != 0L) append("${minutes % 60}分钟")
        }
        val local = clock.format(Instant.ofEpochMilli(now).atZone(zone))
        return "\n\n时间感知（本次私聊）：当地时间为$local，距上一条消息已过$gap。" +
            "请自然地考虑这段间隔，不要照读时间提示或猜测对方离开的原因。"
    }
}
