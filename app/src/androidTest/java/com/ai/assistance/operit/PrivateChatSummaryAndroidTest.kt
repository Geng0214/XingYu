package com.ai.assistance.operit

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.api.chat.*
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.RoleRepository
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PrivateChatSummaryAndroidTest {
    private val config = ModelConfigData("cfg", "测试模型", "兼容接口", "https://example.invalid/v1", "model", 60, "ref")
    private val credentials = object : Credentials {
        override fun read(ref: String, endpoint: String) = "测试凭据"
    }

    private suspend fun frozen(db: AppDatabase, role: RoleEntity, chatId: String, mode: ChatContextMode): FrozenMemoryExtraction {
        val rows = db.dao().history(role.id, role.spaceId, chatId)
        val user = rows.first { it.kind == "user" }
        val assistant = rows.first { it.requestId == user.requestId && it.kind == "assistant" }
        val source = MemoryExtractionSource(role.scope(), chatId, user.requestId, user.id, assistant.id, user.content,
            assistant.content, assistant.createdAt)
        return FrozenMemoryExtraction(role = role, config = config, source = source, contextMode = mode)
    }

    @Test fun forcedFailurePreservesReplyAndStagingThenManualCommitAdvancesOnce() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            db.dao().saveConfig(config)
            val roles = RoleRepository(db)
            val role = roles.saveRole(null, "角色", "人设", "", config.id, "paragraph")
            val chat = roles.createChat(role.scope(), config.id)
            val store = RoomRequestStore(db)
            val summaries = mutableListOf<RequestSnapshot>()
            val service = object : AIService {
                override fun sendMessage(request: RequestSnapshot, key: String) = flow {
                    if (request.maxOutputTokens == null) emit("对话回复")
                    else {
                        summaries += request
                        emit(if (summaries.size == 1) "格式错误"
                            else """{"schemaVersion":1,"candidates":[{"kind":"current_plan","title":"约定","content":"下周去图书馆"}]}""")
                    }
                }
            }
            val coordinator = ChatCoordinator(store, service, credentials, this)
            val view = coordinator.chatContext(role.scope(), chat.id)
            val settings = ChatContextSettings(keepRounds = 1, maximumEnabled = true, maximumRounds = 2)
            coordinator.saveChatContext(view, settings, emptyList())
            coordinator.sendAndAwait(role.scope(), chat.id, "喜欢凉茶")
            val source = frozen(db, role, chat.id, ChatContextMode.MIXED)
            store.contexts.confirmExtraction(source, listOf(MemoryCandidate("preference", "饮品", "确认偏好")),
                source.source.messageAt)
            assertTrue(db.memories().read(role.id, role.spaceId).isEmpty())
            val completed = coordinator.sendAndAwait(role.scope(), chat.id, "下周去图书馆")
            assertEquals(MessageState.COMPLETE, completed.state)
            assertEquals(MessageState.COMPLETE, db.dao().message(role.id, role.spaceId, chat.id, completed.assistantId)?.state)
            assertEquals(1, summaries.size)
            assertFalse(summaries.single().turns.any { it.content.contains("确认偏好") })
            val saved = coordinator.chatContext(role.scope(), chat.id)
            assertNull(saved.context.through)
            assertEquals(1, saved.context.pending.size)
            assertEquals(2, coordinator.summarizeNow(saved))
            val after = coordinator.chatContext(role.scope(), chat.id)
            assertEquals(0, after.unsummarizedRounds)
            assertTrue(after.context.pending.isEmpty())
            assertEquals(2, db.memories().read(role.id, role.spaceId).size)
            try { coordinator.summarizeNow(saved); fail("旧预览不能重复提交") }
            catch (e: ChatFailure) { assertEquals("MEMORY_SOURCE_CHANGED", e.code) }
            assertEquals(2, summaries.size)
            val next = store.prepare(role.scope(), chat.id, "继续", "new")
            assertTrue(next.turns.first().content.contains("下周去图书馆"))
            assertFalse(next.turns.any { it.content.contains("喜欢凉茶") })
            assertEquals(6, db.dao().history(role.id, role.spaceId, chat.id).size)
        } finally { db.close() }
    }

    @Test fun modelChangeRejectsInFlightCommitAndDoesNotAuthorizeTheNextModel() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            db.dao().saveConfig(config)
            val roles = RoleRepository(db)
            val role = roles.saveRole(null, "甲", "人设", "", config.id, "paragraph")
            val chat = roles.createChat(role.scope(), config.id)
            val store = RoomRequestStore(db)
            val first = store.prepare(role.scope(), chat.id, "第一轮", "r1")
            store.complete(first, "答复", MessageState.COMPLETE, "", 1, 2)
            var attempted = 0
            val service = object : AIService {
                override fun sendMessage(request: RequestSnapshot, key: String) = flow {
                    if (request.maxOutputTokens == null) emit("对话回复")
                    else {
                        attempted++
                        db.dao().saveConfig(config.copy(model = "new-model", version = 2))
                        emit("""{"schemaVersion":1,"candidates":[{"kind":"preference","title":"饮品","content":"喜欢凉茶"}]}""")
                    }
                }
            }
            val coordinator = ChatCoordinator(store, service, credentials, this)
            val view = coordinator.chatContext(role.scope(), chat.id)
            val settings = ChatContextSettings(keepRounds = 1, maximumEnabled = true, maximumRounds = 2)
            val approved = coordinator.saveChatContext(view, settings, emptyList())
            try { coordinator.summarizeNow(approved); fail("模型变化后不得提交旧请求") }
            catch (e: ChatFailure) { assertEquals("MEMORY_SOURCE_CHANGED", e.code) }
            coordinator.sendAndAwait(role.scope(), chat.id, "第二轮")
            val current = coordinator.chatContext(role.scope(), chat.id)
            assertEquals(1, attempted)
            assertEquals(2, current.unsummarizedRounds)
            assertNull(current.context.through)
            assertTrue(db.memories().read(role.id, role.spaceId).isEmpty())
        } finally { db.close() }
    }

    @Test fun deletionModeChangeAndApprovalAreScopedToOnePrivateThread() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            db.dao().saveConfig(config)
            val roles = RoleRepository(db)
            val role = roles.saveRole(null, "同名", "人设甲", "", config.id, "paragraph")
            val other = roles.saveRole(null, "同名", "人设乙", "", config.id, "paragraph")
            val chat = roles.createChat(role.scope(), config.id)
            val store = RoomRequestStore(db)
            val first = store.prepare(role.scope(), chat.id, "第一轮", "r1")
            store.complete(first, "答复", MessageState.COMPLETE, "", 1, 2)
            val mixed = frozen(db, role, chat.id, ChatContextMode.MIXED)
            val candidates = listOf(MemoryCandidate("preference", "饮品", "喜欢凉茶"))
            store.contexts.confirmExtraction(mixed, candidates, mixed.source.messageAt)
            try { store.contexts.read(other.scope(), chat.id); fail("同名角色不能读取队列") }
            catch (e: ChatFailure) { assertEquals("ACCESS", e.code) }
            roles.deleteMessages(role.scope(), chat.id, listOf(first.assistantId))
            val current = store.contexts.view(role.scope(), chat.id)
            assertTrue(current.context.pending.isEmpty())
            val dynamic = store.contexts.save(current, ChatContextSettings(mode = ChatContextMode.DYNAMIC), emptyList()) {}
            try { store.contexts.confirmExtraction(mixed, candidates, mixed.source.messageAt); fail("配置已变化") }
            catch (e: ChatFailure) { assertEquals("MEMORY_SOURCE_CHANGED", e.code) }
            try { store.contexts.confirmExtraction(mixed.copy(contextMode = ChatContextMode.DYNAMIC), candidates, mixed.source.messageAt); fail() }
            catch (e: ChatFailure) { assertEquals("CONTEXT_DYNAMIC_MEMORY", e.code) }
            val rolling = ChatContextSettings(mode = ChatContextMode.ROLLING)
            store.contexts.save(dynamic, rolling, emptyList()) {}
            val second = store.prepare(role.scope(), chat.id, "第二轮", "r2")
            store.complete(second, "完整回复", MessageState.COMPLETE, "", 1, 2)
            val rows = db.dao().history(role.id, role.spaceId, chat.id)
            val user = rows.single { it.requestId == "r2" && it.kind == "user" }
            val reply = rows.single { it.id == second.assistantId }
            val source = MemoryExtractionSource(role.scope(), chat.id, "r2", user.id, reply.id, user.content, reply.content, reply.createdAt)
            val immediate = FrozenMemoryExtraction(role = role, config = config, source = source, contextMode = ChatContextMode.ROLLING)
            store.contexts.confirmExtraction(immediate, candidates, reply.createdAt)
            assertEquals(1, db.memories().read(role.id, role.spaceId).size)
            assertTrue(db.memories().read(other.id, other.spaceId).isEmpty())
        } finally { db.close() }
    }
}
