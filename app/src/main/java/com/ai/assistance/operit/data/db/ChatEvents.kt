package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ai.assistance.operit.data.model.AiyuEvent
import com.ai.assistance.operit.data.model.ChatEntity
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.RoleAccessScope
import java.util.UUID

@Entity(
    tableName = "chat_events",
    indices = [Index(value = ["chatId", "createdAt"]), Index(value = ["messageId"])],
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE)
    ]
)
data class ChatEvent(
    @PrimaryKey val id: String, val chatId: String, val messageId: String?, val kind: String, val createdAt: Long
) {
    init {
        require(kind in setOf("picture", "voice", "video", "call"))
        require(kind != "call" || messageId == null)
        require(createdAt >= 0)
    }
}

@Dao
interface ChatEventDao {
    @Insert suspend fun insert(events: List<ChatEvent>)
    @Query("SELECT * FROM chat_events WHERE chatId=:chatId")
    suspend fun forChat(chatId: String): List<ChatEvent>
}

internal fun migrateChatEvents(db: SupportSQLiteDatabase) {
    db.execSQL("""
        CREATE TABLE chat_events (
            id TEXT NOT NULL PRIMARY KEY, chatId TEXT NOT NULL, messageId TEXT, kind TEXT NOT NULL, createdAt INTEGER NOT NULL,
            FOREIGN KEY(chatId) REFERENCES chats(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(messageId) REFERENCES messages(id) ON UPDATE NO ACTION ON DELETE CASCADE
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX index_chat_events_chatId_createdAt ON chat_events(chatId, createdAt)")
    db.execSQL("CREATE INDEX index_chat_events_messageId ON chat_events(messageId)")
}

internal suspend fun AppDatabase.recordCall(scope: RoleAccessScope, chatId: String, callId: String, at: Long) = withTransaction {
    if (dao().chat(scope.roleId, scope.spaceId, chatId) != null) {
        chatEvents().insert(listOf(ChatEvent(callId, chatId, null, "call", at)))
    }
}

internal fun missingEvents(
    chatId: String, existing: List<ChatEvent>, incoming: List<AiyuEvent>, messageIds: Map<Int, String>
): List<ChatEvent> {
    val available = existing.groupingBy { Triple(it.messageId, it.kind, it.createdAt) }.eachCount().toMutableMap()
    return buildList {
        for (event in incoming) {
            val id = event.line?.let(messageIds::getValue)
            val key = Triple(id, event.kind, event.time)
            val copies = available[key]
            if (copies != null && copies > 0) available[key] = copies - 1
            else add(ChatEvent(UUID.randomUUID().toString(), chatId, id, event.kind, event.time))
        }
    }
}
