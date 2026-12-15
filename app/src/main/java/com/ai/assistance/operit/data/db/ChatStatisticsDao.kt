package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.withTransaction
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.ChatStatistics
import com.ai.assistance.operit.data.model.ChatStatisticsDay
import com.ai.assistance.operit.data.model.FirstChatMessage
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.chatMemoryDate
import com.ai.assistance.operit.data.security.PrivacyGate
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

data class ChatStatisticsHeader(val firstAt: Long?, val firstKind: String?, val currentMemories: Long)

data class ChatStatisticsDayRow(
    val localDay: String,
    val userCount: Long,
    val assistantCount: Long,
    val nightCount: Long,
    val pictures: Long,
    val pictureMarkers: Long,
    val voices: Long,
    val videos: Long,
    val calls: Long
) {
    fun day() = ChatStatisticsDay(
        LocalDate.parse(localDay), userCount, assistantCount, nightCount,
        pictures, pictureMarkers, voices, videos, calls
    )
}

@Dao
interface ChatStatisticsDao {
    // 与私聊时间线使用相同的稳定顺序，同毫秒的两条消息仍各自计数。
    @Query("""
        SELECT f.createdAt AS firstAt, f.kind AS firstKind,
               (SELECT COUNT(*) FROM memory_entries e
                WHERE e.roleId = r.id AND e.spaceId = r.spaceId AND e.forgottenAt IS NULL) AS currentMemories
        FROM roles r JOIN chats c ON c.roleId = r.id
        LEFT JOIN messages f ON f.id = (
            SELECT m.id FROM messages m
            WHERE m.chatId = c.id AND m.state = 'COMPLETE' AND m.kind IN ('user', 'assistant')
            ORDER BY m.createdAt, m.id LIMIT 1
        )
        WHERE r.id = :roleId AND r.spaceId = :spaceId AND c.id = :chatId
    """)
    suspend fun header(roleId: String, spaceId: String, chatId: String): ChatStatisticsHeader?

    @Query("""
        SELECT e.content FROM memory_entries e
        JOIN roles r ON r.id = e.roleId AND r.spaceId = e.spaceId
        JOIN chats c ON c.roleId = r.id
        WHERE r.id = :roleId AND r.spaceId = :spaceId AND c.id = :chatId
          AND e.forgottenAt IS NULL AND e.content LIKE '%年%月%日%'
    """)
    suspend fun datedMemories(roleId: String, spaceId: String, chatId: String): List<String>

    // 先按消息身份核对附件，再在库内按设备当地日期分组。两张附件表均以 messageId 为主键。
    // 标记与真实图片分列，附图的同一条消息即使正文恰好为 [图片] 也只计一次。
    @Query("""
        SELECT date(m.createdAt / 1000, 'unixepoch', 'localtime') AS localDay,
               COUNT(CASE WHEN m.kind = 'user' THEN 1 END) AS userCount,
               COUNT(CASE WHEN m.kind = 'assistant' THEN 1 END) AS assistantCount,
               COUNT(CASE WHEN m.kind IN ('user', 'assistant')
                         AND strftime('%H', m.createdAt / 1000, 'unixepoch', 'localtime')
                             IN ('23', '00', '01', '02', '03', '04') THEN 1 END) AS nightCount,
               COUNT(a.messageId) AS pictures,
               COUNT(CASE WHEN m.kind = 'user' AND a.messageId IS NULL
                         AND trim(m.content, :whitespace) = '[图片]' THEN 1 END) AS pictureMarkers,
               COUNT(v.messageId) AS voices,
               COUNT(CASE WHEN m.kind = 'user'
                         AND trim(m.content, :whitespace) = '[视频]' THEN 1 END) AS videos,
               COUNT(CASE WHEN m.kind = 'system' THEN 1 END) AS calls
        FROM roles r JOIN chats c ON c.roleId = r.id JOIN messages m ON m.chatId = c.id
        LEFT JOIN message_attachments a ON m.kind = 'user' AND a.messageId = m.id
            AND a.chatId = m.chatId AND a.requestId = m.requestId
        LEFT JOIN message_voices v ON m.kind = 'user' AND v.messageId = m.id
            AND v.chatId = m.chatId AND v.requestId = m.requestId
        WHERE r.id = :roleId AND r.spaceId = :spaceId AND c.id = :chatId AND m.state = 'COMPLETE'
          AND (m.kind IN ('user', 'assistant')
               OR (m.kind = 'system' AND instr(m.content, '语音通话已结束') > 0))
        GROUP BY localDay ORDER BY localDay
    """)
    suspend fun daily(roleId: String, spaceId: String, chatId: String, whitespace: String): List<ChatStatisticsDayRow>

    @Query("""
        SELECT date(e.createdAt / 1000, 'unixepoch', 'localtime') AS localDay,
               0 AS userCount, 0 AS assistantCount, 0 AS nightCount, 0 AS pictures,
               COUNT(CASE WHEN e.kind='picture' AND a.messageId IS NULL THEN 1 END) AS pictureMarkers,
               COUNT(CASE WHEN e.kind='voice' AND v.messageId IS NULL THEN 1 END) AS voices,
               COUNT(CASE WHEN e.kind='video' THEN 1 END) AS videos,
               COUNT(CASE WHEN e.kind='call' THEN 1 END) AS calls
        FROM roles r JOIN chats c ON c.roleId=r.id JOIN chat_events e ON e.chatId=c.id
        LEFT JOIN message_attachments a ON a.chatId=c.id AND a.messageId=e.messageId
        LEFT JOIN message_voices v ON v.chatId=c.id AND v.messageId=e.messageId
        WHERE r.id=:roleId AND r.spaceId=:spaceId AND c.id=:chatId
        GROUP BY localDay ORDER BY localDay
    """)
    suspend fun events(roleId: String, spaceId: String, chatId: String): List<ChatStatisticsDayRow>
}

// SQLite 的单参数 trim 只去掉半角空格，导出的独立媒体标记还可能带换行、制表符或全角空格。
private const val markerWhitespace = "\t\n\u000B\u000C\r\u001C\u001D\u001E\u001F \u00A0\u1680" +
    "\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u2028\u2029\u202F\u205F\u3000"

internal fun AppDatabase.observeChatStatistics(
    privacy: PrivacyGate,
    scope: RoleAccessScope,
    chatId: String
): Flow<ChatStatistics> = flow {
    val permit = privacy.permit()
    val stats = chatStatistics()
    invalidationTracker.createFlow(
        "roles", "chats", "messages", "message_attachments", "message_voices", "memory_entries", "chat_events"
    ).conflate().collect {
        privacy.requirePermit(permit)
        // 删除、撤回或合并存档时，首聊、趋势和记忆必须来自同一个数据库快照。
        val snapshot = withTransaction {
            val header = stats.header(scope.roleId, scope.spaceId, chatId) ?: throw ChatFailure("ACCESS")
            val first = header.firstAt?.let {
                FirstChatMessage(Instant.ofEpochMilli(it), header.firstKind == "user")
            }
            val memory = stats.datedMemories(scope.roleId, scope.spaceId, chatId)
                .mapNotNull(::chatMemoryDate).minOrNull()
            val rows = stats.daily(scope.roleId, scope.spaceId, chatId, markerWhitespace)
            val dates = rows.associateBy { it.localDay }.toMutableMap()
            for (event in stats.events(scope.roleId, scope.spaceId, chatId)) {
                val day = dates[event.localDay]
                dates[event.localDay] = if (day == null) event else day.copy(
                    pictureMarkers = day.pictureMarkers + event.pictureMarkers,
                    videos = day.videos + event.videos, voices = day.voices + event.voices, calls = day.calls + event.calls
                )
            }
            ChatStatistics(first, header.currentMemories, memory, dates.values.sortedBy { it.localDay }.map { it.day() })
        }
        privacy.requirePermit(permit)
        emit(snapshot)
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)
