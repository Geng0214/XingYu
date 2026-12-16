package com.ai.assistance.operit

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.api.chat.RoomRequestStore
import com.ai.assistance.operit.api.chat.ChatCoordinator
import com.ai.assistance.operit.api.chat.ChatContextSettings
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.flow.flow
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.RoleRepository
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import java.util.UUID

class CoreNotesAndroidTest {
    @Test fun successfulAutoSummaryAdvancesTheVisiblePrefix() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(app.cacheDir, "summary-${UUID.randomUUID()}")
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        try {
            val config = ModelConfigData("cfg","test","兼容接口","https://example.invalid/v1","test",60,"ref")
            db.dao().saveConfig(config)
            val roles = RoleRepository(db)
            val scope = roles.saveRole(null, "角色", "人设", "", config.id, "paragraph").scope()
            val chat = roles.createChat(scope, config.id)
            val notes = CoreNotes(dir)
            val store = RoomRequestStore(db, notes = notes)
            val service = object : AIService {
                override fun sendMessage(request: RequestSnapshot, key: String) = flow {
                    if (request.maxOutputTokens == null) emit("好的")
                    else emit("""{"schemaVersion":1,"candidates":[{"kind":"current_plan","title":"安排","content":"明天去公园"}]}""")
                }
            }
            val secrets = object : Credentials { override fun read(ref: String, endpoint: String) = "测试" }
            val coordinator = ChatCoordinator(store, service, secrets, this)
            coordinator.saveChatContext(coordinator.chatContext(scope, chat.id),
                ChatContextSettings(keepRounds = 1, maximumEnabled = true, maximumRounds = 2), emptyList())
            coordinator.sendAndAwait(scope, chat.id, "明天去公园")
            notes.save(notes.open(scope, NoteKind.MEMORY), "新的常驻笔记")
            assertTrue(notes.snapshot(scope, chat.id).notes.getValue(NoteKind.MEMORY).isEmpty())
            coordinator.sendAndAwait(scope, chat.id, "好啊")
            assertNotNull(coordinator.chatContext(scope, chat.id).context.through)
            val next = store.prepare(scope, chat.id, "继续", "after-summary")
            assertTrue(next.turns.first().content.contains("新的常驻笔记"))
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test fun privateRequestsFreezeAcrossReopenButClearImmediately() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        System.loadLibrary("sqlcipher")
        val name = "core-${UUID.randomUUID()}"
        val dir = File(context.cacheDir, name)
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(key)).build()
        try {
            db.dao().saveConfig(ModelConfigData("cfg","test","OpenAI 兼容","https://example.invalid/v1/chat/completions","test",60,"ref"))
            val roles = RoleRepository(db)
            val owner = roles.saveRole(null,"同名","A","","cfg").scope()
            val other = roles.saveRole(null,"同名","B","","cfg").scope()
            val store = CoreNotes(dir)
            val legacy = List(Memories.MAX_ENTRIES) { index ->
                MemoryEntry("original-$index", owner.roleId, owner.spaceId, "preference", "原始记录 $index",
                    "旧事实".repeat(600), enabled = index % 2 == 0, priority = index,
                    createdAt = index.toLong() + 1, updatedAt = 100L,
                    forgottenAt = if (index == 1) 100L else null, expiresAt = if (index == 2) 101L else null)
            }
            legacy.forEach { db.memories().insert(it) }
            suspend fun system(scope: RoleAccessScope): String {
                val chat = roles.createChat(scope, "cfg")
                val requests = RoomRequestStore(db, notes = CoreNotes(dir))
                val request = requests.prepare(scope, chat.id, "早上好", UUID.randomUUID().toString())
                requests.update(request, "收到", MessageState.COMPLETE, "", 1, 2)
                return request.turns.first { it.role == "system" }.content
            }
            store.save(store.open(owner, NoteKind.MEMORY), "这是第一份笔记")
            assertTrue(system(owner).contains("这是第一份笔记"))
            assertFalse(system(other).contains("这是第一份笔记"))
            store.save(store.open(owner, NoteKind.MEMORY), "这是第一份笔记\n\n新增段落")
            val before = system(owner)
            assertTrue(before.contains("这是第一份笔记"))
            assertFalse(before.contains("新增段落"))
            store.reset(owner, roles.createChat(owner, "cfg").id)
            assertTrue(system(owner).contains("新增段落"))
            store.save(store.open(owner, NoteKind.MEMORY), "已修改笔记")
            val replaced = system(owner)
            assertTrue(replaced.contains("已修改笔记"))
            assertFalse(replaced.contains("这是第一份笔记"))
            assertFalse(dir.walkTopDown().any { it.isFile && "这是第一份笔记" in it.readText() })
            store.save(store.open(owner, NoteKind.MEMORY), "")
            assertFalse(system(owner).contains("已修改笔记"))
            assertEquals(legacy, db.memories().read(owner.roleId, owner.spaceId).sortedBy { it.priority })
            assertFalse(dir.walkTopDown().any { it.isFile && "旧事实" in it.readText() })
        } finally {
            db.close()
            context.deleteDatabase(name)
            dir.deleteRecursively()
        }
    }
}
