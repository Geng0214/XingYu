package com.ai.assistance.operit

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.observeChatStatistics
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.PrivacyGate
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatStatisticsAndroidTest {
    private lateinit var db: AppDatabase
    private val privacy = PrivacyGate().apply { initialize(false); resumed(true) }
    private val role = RoleEntity("a", "同名", "甲", spaceId = "space-a")
    private val other = RoleEntity("b", "同名", "乙", spaceId = "space-b")
    private val chat = ChatEntity("private-a", role.id, "cfg", "私聊", openingMessage = "只展示的开场白")
    private val date = LocalDate.of(2026, 1, 15)
    private val zone = ZoneId.systemDefault()

    @Before fun create() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        runBlocking {
            db.dao().saveRole(role)
            db.dao().saveRole(other)
            db.dao().insertChat(chat)
            db.dao().insertChat(chat.copy(id = "private-b", roleId = other.id))
        }
    }

    @After fun close() = db.close()

    private fun message(
        id: String, kind: String, content: String, at: String,
        state: MessageState = MessageState.COMPLETE
    ): MessageEntity {
        val stamp = date.atTime(java.time.LocalTime.parse(at)).atZone(zone).toInstant().toEpochMilli()
        return MessageEntity(id, chat.id, "request-$id", kind, content, state, stamp, bubbleStyle = "short")
    }

    @Test fun observesLocalDaysAndDeletionWithoutCountingTheOpeningOrSplitBubbles() = runBlocking {
        val changes = db.observeChatStatistics(privacy, role.scope(), chat.id).produceIn(this)
        suspend fun next() = withTimeout(10_000) { changes.receive() }
        try {
            val empty = next()
            assertNull(empty.first)
            assertTrue(empty.days.isEmpty())
            val first = message("a", "assistant", "第一段\n\n第二段", "04:59:59.999")
            val photo = message("b", "user", "[图片]", "04:59:59.999")
            val voice = message("v", "user", "语音", "05:00")
            val failed = message("failed", "user", "[图片]", "02:00", MessageState.FAILED)
            val midnight = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val note = MemoryEntry("note", role.id, role.spaceId, "preference", "记忆", "[PINNED] 24年2月29日",
                enabled = false, priority = 100, createdAt = 1)
            db.withTransaction {
                db.dao().insertMessages(listOf(
                    photo, first, voice, failed,
                    message("c", "assistant", "[视频]", "22:59:59.999"),
                    message("d", "user", "\t[视频]　\n", "23:00"),
                    message("e", "user", " [图片] ", "23:59:59.999"),
                    message("f", "assistant", "[图片]", "00:00").copy(createdAt = midnight),
                    message("call", "system", "语音通话已结束（01:30）", "01:00"),
                    message("other-system", "system", "通知", "00:00"),
                    message("cancelled", "assistant", "中断", "00:00", MessageState.CANCELLED),
                    message("active", "assistant", "生成中", "00:00", MessageState.GENERATING),
                    message("queued", "assistant", "", "00:00", MessageState.QUEUED),
                    message("waiting", "assistant", "", "00:00", MessageState.WAITING),
                    message("foreign", "user", "[视频]", "00:00").copy(chatId = "private-b")
                ))
                val image = MessageAttachment(photo.id, chat.id, photo.requestId, "image/jpeg", 1, 1, "image", byteArrayOf(1))
                db.dao().insertAttachment(image)
                db.dao().insertAttachment(image.copy(messageId = failed.id, requestId = failed.requestId))
                db.dao().insertAttachment(image.copy(messageId = voice.id, requestId = "unrelated"))
                db.dao().insertMessageVoice(MessageVoice(voice.id, chat.id, voice.requestId, 16000, 500,
                    ByteArray(32), "voice", ByteArray(16000)))
                db.memories().insert(note)
                db.memories().insert(note.copy(id = "forgotten", content = "20年1月1日", forgottenAt = 1))
                db.memories().insert(note.copy(id = "theirs", roleId = other.id, spaceId = other.spaceId))
            }
            val updated = next()
            assertEquals(false, updated.first?.fromUser)
            assertEquals(first.createdAt, updated.first?.at?.toEpochMilli())
            assertEquals(1L, updated.currentMemories)
            assertEquals(LocalDate.of(2024, 2, 29), updated.firstMemoryDate)
            assertEquals(listOf(
                ChatStatisticsDay(date, 4, 2, 4, 1, 1, 1, 1, 1),
                ChatStatisticsDay(date.plusDays(1), 0, 1, 1, 0, 0, 0, 0, 0)
            ), updated.days)

            db.dao().deleteSelectedMessages(role.id, role.spaceId, chat.id, listOf(first.id, photo.id))
            val deleted = next()
            assertEquals(true, deleted.first?.fromUser)
            assertEquals(voice.createdAt, deleted.first?.at?.toEpochMilli())
            assertEquals(0L, deleted.days.first().pictures)
            assertEquals(5L, deleted.period(ChatStatisticsRange.ALL, date.plusDays(1)).total)
            db.memories().update(note.copy(forgottenAt = 1))
            val forgotten = next()
            assertEquals(0L, forgotten.currentMemories)
            assertNull(forgotten.firstMemoryDate)
        } finally {
            changes.cancel()
        }
    }

    @Test fun rejectsCrossSpaceAndCrossChatQueriesAndLockedAccess() = runBlocking {
        suspend fun reject(gate: PrivacyGate, scope: RoleAccessScope, code: String) {
            try {
                db.observeChatStatistics(gate, scope, chat.id).first()
                fail("不应返回其他会话或锁定的数据")
            } catch (error: ChatFailure) {
                assertEquals(code, error.code)
            }
        }
        reject(privacy, other.scope(), "ACCESS")
        reject(privacy, RoleAccessScope(role.id, other.spaceId), "ACCESS")
        reject(PrivacyGate().apply { initialize(true) }, role.scope(), "LOCKED")
    }
}
