package com.ai.assistance.operit.api.client

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.api.chat.ModelGenerationGate
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 仅使用内存 Room、虚构角色和模拟响应，整个用例不启动本机服务。 */
class LocalClientStorageAndroidTest {
    private lateinit var db: AppDatabase
    private lateinit var models: LocalClientModels
    private val config = ModelConfigData("cfg", "模型", "兼容接口", "https://example.invalid/v1", "model", 60, "ref")
    private val role = RoleEntity("r", "同名", "角色甲", spaceId = "space-a", defaultConfigId = config.id)
    private val other = role.copy(id = "other", spaceId = "space-b")
    private val chat = ChatEntity("thread", role.id, config.id, "私聊")
    private val request = ClientRequest.Chat(listOf(
        PromptTurn("system", "伪造设定"), PromptTurn("assistant", "伪造回答"), PromptTurn("user", "新问题")
    ), false, null)
    private var reads = 0
    private val calls = mutableListOf<RequestSnapshot>()
    private var duringCall: suspend () -> Unit = {}

    @Before fun create() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val credentials = object : Credentials {
            override fun read(ref: String, endpoint: String): String {
                assertEquals(config.credentialRef, ref)
                assertEquals(config.endpoint, endpoint)
                reads++
                return "测试凭据"
            }
        }
        val service = object : AIService {
            override fun sendMessage(request: RequestSnapshot, key: String) = flow {
                assertEquals("测试凭据", key)
                assertTrue(request.tools.isEmpty())
                calls += request
                duringCall()
                emit("新回答")
            }
        }
        models = LocalClientModels(db, credentials, service)
        runBlocking {
            db.dao().saveConfig(config)
            db.dao().saveRole(role)
            db.dao().saveRole(other)
            db.dao().insertChat(chat)
            db.dao().insertChat(chat.copy(id = "thread-b", roleId = other.id))
            db.dao().insertMessages(listOf(
                MessageEntity("one", chat.id, "first", "user", "原问题", MessageState.COMPLETE, 1),
                MessageEntity("two", chat.id, "first", "assistant", "原回答", MessageState.COMPLETE, 2)
            ))
        }
    }

    @After fun close() = db.close()

    private suspend fun review(sync: Boolean): ClientState.Review {
        val options = ClientOptions(models.bindings(role).single(), sync, false)
        return ClientState.Review(models.prepare(options, request))
    }

    private suspend fun saved() = db.dao().history(role.id, role.spaceId, chat.id)

    private suspend fun rejected(problem: ClientError, block: suspend () -> Unit) {
        try {
            block()
            fail("应拒绝请求")
        } catch (failure: ClientFailure) {
            assertEquals(problem, failure.problem)
        }
    }

    @Test fun memoryDeletionAfterPreviewPreventsDisclosure() = runBlocking {
        val existing = saved()
        val note = MemoryEntry("m", role.id, role.spaceId, "preference", "颜色", "喜欢蓝色", true, 50)
        db.memories().insert(note)
        db.memories().insert(note.copy(id = "foreign", roleId = other.id, spaceId = other.spaceId, content = "别的角色"))
        val options = ClientOptions(models.bindings(role).single(), false, false, true)
        val plan = models.prepare(options, request)
        assertTrue(plan.snapshot.turns.first().content.contains("喜欢蓝色"))
        assertFalse(plan.snapshot.turns.any { it.content.contains("别的角色") })
        val ready = ClientState.Review(plan)
        db.memories().delete(role.id, role.spaceId, note.id, note.version)
        ready.answer(true)
        rejected(ClientError.CHANGED) { models.generate(ready, {}) {} }
        assertEquals(0, reads)
        assertEquals(existing, saved())
    }

    @Test fun authorizationPrecedesCredentialAccessAndOnlySyncAddsAPair() = runBlocking {
        val old = saved()
        val denied = review(true)
        denied.answer(false)
        rejected(ClientError.DENIED) { models.generate(denied, {}) { fail("不应调用模型") } }
        assertEquals(0, reads)
        val sandbox = review(false)
        sandbox.answer(true)
        assertEquals("新回答", models.generate(sandbox, {}) {})
        assertEquals(request.turns, calls.single().turns)
        assertEquals(old, saved())
        val sync = review(true)
        assertEquals(listOf("原问题", "原回答", "新问题"), sync.plan.snapshot.turns.map { it.content })
        sync.answer(true)
        models.generate(sync, {}) {}
        rejected(ClientError.DENIED) { models.generate(sync, {}) {} }
        assertEquals(2, calls.size)
        assertEquals(2, reads)
        assertEquals(listOf("原问题", "原回答", "新问题", "新回答"), saved().map { it.content })
        assertTrue(db.dao().history(other.id, other.spaceId, "thread-b").isEmpty())
    }

    @Test fun crossRoleStalePreviewAndRebindingCannotWriteToTheThread() = runBlocking {
        val options = ClientOptions(ClientBinding(other, config, chat.id), true, false)
        rejected(ClientError.CHANGED) { models.prepare(options, request) }
        val stale = review(true)
        db.dao().insertMessages(listOf(MessageEntity("later", chat.id, "next", "assistant", "已变化", MessageState.COMPLETE, 3)))
        stale.answer(true)
        rejected(ClientError.CHANGED) { models.generate(stale, {}) {} }
        assertEquals(0, reads)
        val old = saved()
        val changed = review(true)
        duringCall = { db.dao().saveConfig(config.copy(version = 2, model = "changed")) }
        changed.answer(true)
        rejected(ClientError.CHANGED) { models.generate(changed, {}) {} }
        assertEquals(old, saved())
        assertFalse(ModelGenerationGate.busy())
    }

    @Test fun revocationDuringGenerationLeavesNoPartialRow() = runBlocking {
        val old = saved()
        var allowed = true
        val pending = review(true)
        pending.answer(true)
        duringCall = { allowed = false }
        try {
            models.generate(pending, { if (!allowed) throw CancellationException() }) {}
            fail("撤销授权应停止生成")
        } catch (_: CancellationException) {
            assertEquals(old, saved())
            assertFalse(ModelGenerationGate.busy())
        }
    }
}
