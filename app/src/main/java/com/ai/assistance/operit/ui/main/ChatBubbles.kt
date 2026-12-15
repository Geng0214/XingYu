package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.data.model.MessageParagraphs

/** While a short reply is streaming, reveal complete paragraphs as bubbles. */
object ChatBubbles {
    internal fun <T> orderTimeline(events: MutableList<Pair<Long, T>>, opening: Pair<Long, T>?) {
        // Room 已按时间和消息 ID 排序。同毫秒再按气泡键排序会把开场白插进对话，工具卡片也会改变回复的位置。
        events.sortBy { it.first }
        if (opening != null) {
            // 追加的历史可能早于本机会话。开场白始终放在首组之前，仅使用该组的显示时间，不改存档。
            val at = if (events.isEmpty()) opening.first else minOf(opening.first, events.first().first)
            events.add(0, at to opening.second)
        }
    }

    fun split(text:String):List<String> = MessageParagraphs.split(text)
    fun visible(text:String,short:Boolean,generating:Boolean):List<String> = when {
        text.isBlank()->emptyList()
        !short->listOf(text)
        else->MessageParagraphs.visible(text,generating)
    }
}
