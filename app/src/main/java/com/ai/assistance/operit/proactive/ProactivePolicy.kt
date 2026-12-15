package com.ai.assistance.operit.proactive

import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.ProactiveMessages
import com.ai.assistance.operit.data.model.ProactiveRoleSetting
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.StrictJson
import org.json.JSONException
import org.json.JSONObject

internal enum class ContactSurface { FOREGROUND, BACKGROUND }

/** 打开的私聊只保留在内存里。进程结束后，要求留在该聊天的角色没有后台授权。 */
internal data class ContactScreen(
    val visible: Boolean = false,
    val interactive: Boolean = false,
    val scope: RoleAccessScope? = null,
    val chatId: String? = null
) {
    fun permits(surface: ContactSurface) = when (surface) {
        ContactSurface.FOREGROUND -> visible && interactive
        ContactSurface.BACKGROUND -> !visible
    }
}

internal data class ContactOptions(
    val foreground: Boolean = false,
    val background: Boolean = false,
    val stopOnExit: Boolean = false,
    val roleChooses: Boolean = false,
    val foregroundIdleMinutes: Int = 15,
    val backgroundIdleMinutes: Int = 60
) {
    init {
        require(foregroundIdleMinutes in foregroundIntervals)
        require(backgroundIdleMinutes in backgroundIntervals)
    }

    fun permits(
        surface: ContactSurface, screen: ContactScreen, scope: RoleAccessScope, chatId: String
    ): Boolean {
        if (!screen.permits(surface)) return false
        if (stopOnExit && (screen.scope != scope || screen.chatId != chatId)) return false
        return when (surface) {
            ContactSurface.FOREGROUND -> foreground
            ContactSurface.BACKGROUND -> background
        }
    }

    // 新消息会重置空闲计时，但不能提前角色已选的时刻，也不能缩短两次请求之间的限制。
    fun readyAt(setting: ProactiveRoleSetting, surface: ContactSurface, lastMessageAt: Long?): Long {
        val idle = when (surface) {
            ContactSurface.FOREGROUND -> foregroundIdleMinutes
            ContactSurface.BACKGROUND -> backgroundIdleMinutes
        }
        val since = if (lastMessageAt == null) setting.updatedAt else maxOf(setting.updatedAt, lastMessageAt)
        return maxOf(setting.nextEligibleAt, Math.addExact(since, idle * 60_000L))
    }

    companion object {
        val foregroundIntervals = listOf(1, 5, 15, 30, 60, 120)
        val backgroundIntervals = listOf(15, 30, 60, 120, 240, 360)
    }
}

internal data class ContactReply(val message: String, val nextAt: Long)

/** 用一次主动请求同时生成正文和时间。结构化部分在校验前不进入气泡、历史或备份。 */
internal object ContactReplyFormat {
    private const val MAX_MINUTES = 7 * 24 * 60
    private const val MESSAGE = "message"
    private const val MINUTES = "nextMinutes"
    private const val TASK = "请结合已有对话主动发来一条自然、简短、不重复的消息。" +
        "不要提到定时任务，不要声称做过没有发生的事，不要调用工具。"

    fun prompt(roleChooses: Boolean, intervalHours: Int, firstContact: Boolean): String {
        require(intervalHours in ProactiveMessages.intervals)
        val task = if (firstContact) {
            "这段私聊还没有收发记录。请以角色的口吻主动打个招呼，给对方一个容易接话的话题。" +
                "不要假设对方已经说过话，不要重复开场白。"
        } else ""
        if (!roleChooses) return task + TASK
        return task + TASK + "根据聊天内容和你的角色设定，自主决定下次主动联系要间隔多少分钟。" +
            "只输出一个 JSON 对象，恰好包含两个字段。$MESSAGE 是给对方的非空消息字符串，" +
            "$MINUTES 是 ${intervalHours * 60} 至 $MAX_MINUTES 之间的整数（分钟）。" +
            "不要使用代码块，不要在消息中提及这些字段或联系计划。"
    }

    fun parse(text: String, roleChooses: Boolean, intervalHours: Int, startedAt: Long): ContactReply {
        val minimum = ProactiveMessages.nextEligibleAt(startedAt, intervalHours)
        if (!roleChooses) {
            if (text.isBlank()) throw ChatFailure("EMPTY")
            return ContactReply(text, minimum)
        }
        val json = try {
            StrictJson(text).validate()
            JSONObject(text)
        } catch (_: IllegalArgumentException) {
            throw ChatFailure("PROTOCOL")
        } catch (_: JSONException) {
            throw ChatFailure("PROTOCOL")
        }
        val message = json.opt(MESSAGE)
        val minutes = json.opt(MINUTES)
        if (json.length() != 2 || message !is String || message.isBlank() ||
            minutes !is Int || minutes !in intervalHours * 60..MAX_MINUTES) throw ChatFailure("PROTOCOL")
        return ContactReply(message.trim(), Math.addExact(startedAt, minutes * 60_000L))
    }
}
