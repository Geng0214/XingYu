package com.ai.assistance.operit

import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.api.chat.*
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom
import java.util.UUID

class RoleMomentInteractionsAndroidTest {
    private val owner = RoleAccessScope("a", "room-a")
    private val actor = RoleEntity("b", "同名", "喜欢看星星", spaceId = "room-b", defaultConfigId = "model")
    private val config = ModelConfigData("model", "本地测试", "测试", "https://example.com/v1", "model", 60, "ref")
    private val epoch = 7L

    private fun withMigratedDatabase(body: suspend (AppDatabase) -> Unit) = runBlocking {
        System.loadLibrary("sqlcipher")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "moment-interactions-${UUID.randomUUID()}.db"
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val schema = instrumentation.context.assets.open("com.ai.assistance.operit.data.db.AppDatabase/40.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val callback = object : SupportSQLiteOpenHelper.Callback(40) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                val entities = schema.getJSONArray("entities")
                for (index in 0 until entities.length()) {
                    val table = entities.getJSONObject(index)
                    fun create(entry: JSONObject) = db.execSQL(
                        entry.getString("createSql").replace("\u0024{TABLE_NAME}", table.getString("tableName"))
                    )
                    create(table)
                    val indices = table.optJSONArray("indices")
                    if (indices != null) for (i in 0 until indices.length()) create(indices.getJSONObject(i))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (index in 0 until setup.length()) db.execSQL(setup.getString(index))
                db.execSQL("INSERT INTO roles(id,name,prompt,version,spaceId) VALUES('a','同名','爱看月亮',1,'room-a')")
                db.execSQL("INSERT INTO role_moments VALUES('p','a','room-a','ROLE','今晚有星星',1,10)")
                db.execSQL("INSERT INTO role_moment_comments VALUES('root','p','去哪里看？',11)")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("意外的版本变化")
        }
        try {
            val legacy = SupportOpenHelperFactory(key.copyOf()).create(
                SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(callback).build()
            )
            legacy.use { it.writableDatabase }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(key.copyOf()))
                .addMigrations(*AppDatabase.schemaMigrations.toTypedArray()).build()
            try {
                db.dao().saveConfig(config)
                db.dao().saveRole(actor)
                body(db)
            } finally {
                db.close()
            }
        } finally {
            key.fill(0)
            context.deleteDatabase(name)
        }
    }

    private suspend fun rejected(code: String, block: suspend () -> Unit) {
        try {
            block()
            fail("预期拒绝过期或越权的互动")
        } catch (failure: ChatFailure) {
            assertEquals(code, failure.code)
        }
    }

    @Test fun migrationKeepsUserLikeAndCommentAndSharingIsExplicit() = withMigratedDatabase { db ->
        val dao = db.moments()
        val before = dao.observe(owner.roleId, owner.spaceId).first().single()
        assertTrue(before.moment.liked)
        assertEquals(setOf(owner), before.audience())
        assertFalse(before.participants.single().liked)
        assertEquals(RoleMomentComment("root", "p", "去哪里看？", 11), before.comments.single())
        assertTrue(dao.observe(actor.id, actor.spaceId).first().isEmpty())
        assertEquals(0, dao.setRoleLiked(owner.roleId, owner.spaceId, "p", actor.id, actor.spaceId, true))

        val shared = setOf(owner, actor.scope())
        db.applyMomentChange(RoleMomentChange.Visibility(owner, "p", before.audience(), shared), epoch)
        assertNull(dao.thread(actor.id, owner.spaceId, "p"))
        assertEquals(0, dao.delete(actor.id, actor.spaceId, "p"))
        rejected("MOMENT_CHANGED") {
            db.applyMomentChange(RoleMomentChange.Visibility(actor.scope(), "p", shared, emptySet()), epoch)
        }
        db.applyMomentChange(RoleMomentChange.RoleLike(owner, "p", actor.scope(), true), epoch)
        assertEquals(1, dao.setLiked(actor.id, actor.spaceId, "p", false))
        val after = requireNotNull(dao.thread(actor.id, actor.spaceId, "p"))
        assertFalse(after.moment.liked)
        assertEquals(actor.scope(), after.participants.single { it.liked }.scope())
        db.applyMomentChange(RoleMomentChange.RoleLike(owner, "p", actor.scope(), false), epoch)
        assertTrue(requireNotNull(dao.thread(actor.id, actor.spaceId, "p")).participants.none { it.liked })
        db.applyMomentChange(RoleMomentChange.Post(owner, emptySet(), "仅自己看的记录"), epoch)
        val privatePost = dao.observe(owner.roleId, owner.spaceId).first().single { it.moment.id != "p" }
        assertTrue(privatePost.audience().isEmpty())
        assertNull(dao.thread(actor.id, actor.spaceId, privatePost.moment.id))
        rejected("MOMENT_CHANGED") {
            db.applyMomentChange(RoleMomentChange.Comment(owner, privatePost.moment.id, "root", "跨帖回复"), epoch)
        }
    }

    @Test fun publishedReplyKeepsItsParentButStaleDraftCannotBeSentOrCommitted() = withMigratedDatabase { db ->
        val dao = db.moments()
        suspend fun read() = requireNotNull(dao.thread(owner.roleId, owner.spaceId, "p"))
        val shared = setOf(owner, actor.scope())
        db.applyMomentChange(RoleMomentChange.Visibility(owner, "p", setOf(owner), shared), epoch)
        val thread = read()
        val response = MomentResponse(
            owner, thread.moment, shared, "同名", MomentTrigger.Comment(thread.comments.single(), null)
        )
        val request = RoleMomentDraftRequest(RoleMomentDraftSource(actor, config, epoch), response)
        db.withTransaction { db.requireCurrentMomentDraft(request) }
        assertEquals(1, read().comments.size)
        val publish = RoleMomentChange.Respond(request, "  去山顶吧  ")
        rejected("LOCKED") { db.applyMomentChange(publish, epoch + 1) }
        db.applyMomentChange(publish, epoch)
        val reply = read().comments.single { it.parentCommentId == "root" }
        assertEquals("去山顶吧", reply.content)
        assertEquals(actor.scope(), reply.authorScope())
        db.applyMomentChange(RoleMomentChange.Comment(owner, "p", reply.id, "好"), epoch)
        db.applyMomentChange(RoleMomentChange.Visibility(owner, "p", shared, setOf(owner)), epoch)
        assertNull(dao.thread(actor.id, actor.spaceId, "p"))
        rejected("MOMENT_CHANGED") { db.withTransaction { db.requireCurrentMomentDraft(request) } }
        rejected("MOMENT_CHANGED") { db.applyMomentChange(publish, epoch) }
        rejected("MOMENT_CHANGED") { db.applyMomentChange(RoleMomentChange.RoleLike(owner, "p", actor.scope(), true), epoch) }
        assertEquals(3, read().comments.size)
        db.applyMomentChange(RoleMomentChange.Visibility(owner, "p", setOf(owner), shared), epoch)
        assertEquals(1, dao.deleteComment(owner.roleId, owner.spaceId, "p", "root"))
        assertTrue(read().comments.isEmpty())
        rejected("MOMENT_CHANGED") { db.applyMomentChange(publish, epoch) }
    }
}
