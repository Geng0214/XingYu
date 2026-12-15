package com.ai.assistance.operit

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.db.*
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AiyuImportAndroidTest {
    private lateinit var db: AppDatabase
    private val config = ModelConfigData("cfg", "模型", "兼容接口", "https://example.invalid/v1", "model", 60, "ref")

    @Before fun open() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        runBlocking { db.dao().saveConfig(config) }
    }

    @After fun close() = db.close()

    private fun plan(key: String): AiyuImport {
        val card = AiyuArchive.parse(
            """{"data":{"prompts":{"$key":{"data":{"name":"云","description":"喜欢读书"}}}}}""".toByteArray(), 1
        ).single() as AiyuCard
        val chat = AiyuArchive.parse("""[
            {"role":"user","content":"第一句","timestamp":20,"imagePath":"local"},
            {"role":"assistant","content":"第二句","timestamp":20},
            {"role":"system","content":"{system:语音通话已结束}","timestamp":30}
        ]""".toByteArray(), 2).single() as AiyuChat
        val notes = AiyuArchive.parse("""["[PINNED]蓝色"]""".toByteArray(), 3).single() as AiyuMemories
        return AiyuImport(AiyuTarget.Create(card, "云", "你好"), config, chat, notes, mapOf(0 to "preference"))
    }

    @Test fun sameNameAndSameTimestampRemainIsolated() = runBlocking {
        val importer = AiyuImporter(db)
        val original = plan("one")
        val a = importer.commit(original) {}
        val b = importer.commit(plan("two")) {}
        assertTrue(importer.commit(original) {}.repeated)
        assertNotEquals(a.role.spaceId, b.role.spaceId)
        assertEquals(2, db.dao().allRoles().size)
        for (role in listOf(a.role, b.role)) {
            val chat = requireNotNull(db.dao().privateChat(role.id, role.spaceId))
            val history = db.dao().history(role.id, role.spaceId, chat.id)
            assertEquals(listOf("第一句", "第二句"), history.map { it.content })
            val events = db.chatEvents().forChat(chat.id)
            assertEquals(2, events.size)
            assertEquals(history.first().id, events.single { it.kind == "picture" }.messageId)
            val item = db.memories().read(role.id, role.spaceId).single()
            assertEquals(100, item.priority)
            assertFalse(item.enabled)
            val merge = original.copy(target = AiyuTarget.Merge(role.scope(), role.version), config = null)
            val receipt = importer.commit(merge) {}
            assertEquals(0, receipt.batch.events + receipt.batch.messages + receipt.batch.notes)
            RoleRepository(db).deleteMessages(role.scope(), chat.id, listOf(history.first().id))
            assertEquals("call", db.chatEvents().forChat(chat.id).single().kind)
        }
    }

    @Test fun rejectedMemoryLeavesNoPartialChatOrBatch() = runBlocking {
        val original = plan("transaction")
        val importer = AiyuImporter(db)
        try {
            importer.commit(original.copy(categories = emptyMap())) {}
            fail("记忆尚未选择，不能写入角色和私聊")
        } catch (_: AiyuFormat) {
            assertTrue(db.dao().allRoles().isEmpty())
            assertNull(db.aiyu().batch(original.copy(categories = emptyMap()).digest()))
        }
        assertFalse(importer.commit(original) {}.repeated)
    }

    @Test fun memoryOnlyMergeUsesSelectedSpaceAndRechecksCapacityInsideTransaction() = runBlocking {
        val importer = AiyuImporter(db)
        suspend fun create(key: String): RoleEntity {
            val source = plan(key)
            return importer.commit(AiyuImport(source.target, null, null, null, emptyMap())) {}.role
        }
        val left = create("left")
        val right = create("right")
        val source = plan("memory")
        val target = AiyuTarget.Merge(right.scope(), right.version)
        val memoryOnly = source.copy(target = target, config = null, chat = null)
        val notes = requireNotNull(memoryOnly.memories)
        assertTrue(notes.selection(memoryOnly.categories, emptyList()).fits)
        val existing = List(Memories.MAX_ENTRIES) { index ->
            MemoryEntry("existing-$index", right.id, right.spaceId, "preference", "旧记忆", "原文$index", false, 50)
        }
        existing.forEach { db.memories().insert(it) }
        try {
            importer.commit(memoryOnly) {}
            fail("预览后额度已用完，应拒绝本批次")
        } catch (_: AiyuFormat) {
            assertNull(db.aiyu().batch(memoryOnly.digest()))
            assertEquals(Memories.MAX_ENTRIES, db.memories().read(right.id, right.spaceId).size)
        }
        val removed = existing.first()
        assertEquals(1, db.memories().delete(right.id, right.spaceId, removed.id, removed.version))
        val receipt = importer.commit(memoryOnly) {}
        assertEquals(1, receipt.batch.notes)
        assertEquals(right.id, receipt.role.id)
        assertTrue(db.memories().read(left.id, left.spaceId).isEmpty())
        assertNull(db.dao().privateChat(right.id, right.spaceId))
        val fresh = db.memories().read(right.id, right.spaceId).single { it.content == "蓝色" }
        assertEquals(100, fresh.priority)
        assertFalse(fresh.enabled)
    }
}
