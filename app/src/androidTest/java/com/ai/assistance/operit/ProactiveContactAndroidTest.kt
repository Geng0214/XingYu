package com.ai.assistance.operit

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.ProactiveRepository
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.proactive.*
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProactiveContactAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-12T15:59:30Z").toEpochMilli()
    private val config = ModelConfigData("cfg", "模型", "OpenAI 兼容", "https://example.invalid/v1/chat/completions", "m", 60, "ref")
    private val options = ContactOptions(foreground = true, background = true, roleChooses = true)
    private lateinit var db: AppDatabase
    private lateinit var repository: ProactiveRepository

    @Before fun create() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repository = ProactiveRepository(db)
        runBlocking { db.dao().saveConfig(config) }
    }

    @After fun close() = db.close()

    private suspend fun addRole(): ProactiveRoleSetting {
        val role = RoleEntity(UUID.randomUUID().toString(), "小星", "陪伴", replyStyle = "paragraph")
        val chat = ChatEntity(UUID.randomUUID().toString(), role.id, config.id, "私聊", 1)
        db.dao().saveRole(role)
        db.dao().insertChat(chat)
        val setting = ProactiveRoleSetting(role.id, role.spaceId, true, chat.id, config.id, 0, 0, 6, 2, now - 7_200_000, 1, now - 7_200_000)
        db.proactive().saveSetting(setting)
        return setting
    }

    private suspend fun reserve(setting: ProactiveRoleSetting, surface: ContactSurface) =
        repository.prepare(setting, 1, now, zone, surface, options) { it == config }

    @Test fun localConsentIsBoundToRoleChatAndConfirmedModelVersion() = runBlocking {
        val file = "proactive-contact-test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                baseContext.getSharedPreferences(file, mode)
        }
        try {
            val a = addRole()
            val scope = RoleAccessScope(a.roleId, a.spaceId)
            val preferences = ProactivePreferences(isolated)
            assertFalse(preferences.enabled())
            assertFalse(preferences.timeAwarenessEnabled(scope))
            preferences.setTimeAwareness(scope, true)
            assertFalse(preferences.timeAwarenessEnabled(scope.copy(spaceId = "other")))
            assertFalse(preferences.authorized(a, config))
            preferences.saveContact(scope, true, a.chatId, config, options)
            val saved = ProactivePreferences(isolated)
            assertEquals(options, saved.contact(scope))
            assertTrue(saved.hasContacts(ContactSurface.BACKGROUND))
            assertTrue(saved.authorized(a, config))
            assertFalse(saved.authorized(a.copy(chatId = "other"), config))
            assertFalse(saved.authorized(a, config.copy(version = 2)))
            saved.clearContact(scope)
            assertFalse(saved.hasContacts(ContactSurface.FOREGROUND))
            assertFalse(saved.authorized(a, config))
            assertTrue(saved.timeAwarenessEnabled(scope))
            saved.clearRole(scope)
            assertFalse(saved.timeAwarenessEnabled(scope))
        } finally {
            context.deleteSharedPreferences(file)
        }
    }

    @Test fun newRoleCanStartAnEmptyChatAfterTheIdleWindow() = runBlocking {
        val role = RoleEntity("first", "小星", "温柔的朋友")
        db.dao().saveRole(role)
        val setting = repository.save(role.scope(), true, null, config.id, 0, 0, 6, 2, null)
        assertEquals(setting.chatId, db.dao().privateChat(role.id, role.spaceId)?.id)
        assertTrue(db.dao().history(role.id, role.spaceId, setting.chatId).isEmpty())
        val contact = ContactOptions(foreground = true, foregroundIdleMinutes = 1)
        val due = setting.updatedAt + 60_000L
        try {
            repository.prepare(setting, 1, due - 1, zone, ContactSurface.FOREGROUND, contact) { it == config }
            fail("首次联系也必须等待")
        } catch (failure: ChatFailure) {
            assertEquals("PROACTIVE_LIMIT", failure.code)
        }
        val prepared = repository.prepare(setting, 1, due, zone, ContactSurface.FOREGROUND, contact) { it == config }
        assertTrue(prepared.snapshot.turns.any { "主动打个招呼" in it.content })
        repository.finish(prepared, "今天过得怎么样？", MessageState.COMPLETE, "", 8, 50)
        val first = db.dao().history(role.id, role.spaceId, setting.chatId).single()
        assertEquals("assistant", first.kind)
        assertEquals("今天过得怎么样？", first.content)
        assertEquals(first.createdAt, db.proactive().lastContactMessage(role.id, role.spaceId, setting.chatId))
        assertNull(db.proactive().lastContactMessage(role.id, "other", setting.chatId))
    }

    @Test fun invalidOrStaleSetupCannotLeaveOrAdoptAChat() = runBlocking {
        val role = RoleEntity("new", "小星", "陪伴")
        db.dao().saveRole(role)
        try {
            repository.save(role.scope(), true, null, config.id, 0, 0, 6, 0, null)
            fail("无效次数上限必须撤销本次创建的私聊")
        } catch (failure: ChatFailure) {
            assertEquals("PROACTIVE_CONFIG", failure.code)
        }
        assertNull(db.dao().privateChat(role.id, role.spaceId))
        db.dao().insertChat(ChatEntity("other", role.id, config.id, "其他操作创建的私聊"))
        try {
            repository.save(role.scope(), true, null, config.id, 0, 0, 6, 1, null)
            fail("不能自动授权给新出现的会话")
        } catch (failure: ChatFailure) {
            assertEquals("PROACTIVE_CONFIG", failure.code)
        }
        assertNull(db.proactive().setting(role.id, role.spaceId))
    }

    @Test fun oneReservationBlocksOtherSurfaceAndCrossingMidnightReleasesIt() = runBlocking {
        val a = addRole()
        val b = addRole()
        val day = ProactiveMessages.dayKey(now, zone)
        val prepared = reserve(a, ContactSurface.FOREGROUND)
        assertTrue(repository.canStart(prepared, 1, now, zone))
        assertFalse(repository.canStart(prepared, 1, now + 30_000, zone))
        try {
            reserve(b, ContactSurface.BACKGROUND)
            fail("前后台必须共用每日上限")
        } catch (failure: ChatFailure) {
            assertEquals("PROACTIVE_LIMIT", failure.code)
        }
        repository.discardBeforeNetwork(prepared)
        assertEquals(0L, db.proactive().globalDayCount(day))
        assertEquals(a.nextEligibleAt, db.proactive().setting(a.roleId, a.spaceId)?.nextEligibleAt)
        assertTrue(db.dao().history(a.roleId, a.spaceId, a.chatId).isEmpty())
        val second = reserve(b, ContactSurface.BACKGROUND)
        repository.finish(second, """{"message":"未完成""", MessageState.CANCELLED, "", -1, 200)
        assertEquals(1L, db.proactive().globalDayCount(day))
        assertEquals("", db.dao().history(b.roleId, b.spaceId, b.chatId).single().content)
    }

    @Test fun textOnlyContactPersistsExactlyOneValidatedSchedule() = runBlocking {
        val a = addRole()
        val previous = now - 4_000_000
        db.dao().insertMessages(listOf(
            MessageEntity("u", a.chatId, "old", "user", "读过了吗", MessageState.COMPLETE, previous),
            MessageEntity("r", a.chatId, "old", "assistant", "读过了", MessageState.COMPLETE, previous + 1)
        ))
        val secret = "仅限原请求的文件正文"
        db.dao().insertMaterial(MessageMaterial("u", a.chatId, "old", TextMaterials.KIND_FILE, "例.txt", null,
            TextMaterials.MIME_TEXT, secret, secret.length, false, TextMaterials.sha256(secret)))
        val prepared = reserve(a, ContactSurface.BACKGROUND)
        assertFalse(prepared.snapshot.turns.any { "主动打个招呼" in it.content })
        assertTrue(prepared.snapshot.tools.isEmpty())
        assertTrue(prepared.snapshot.turns.all { it.materials.isEmpty() && it.images.isEmpty() && secret !in it.modelText() })
        val text = """{"message":"明天聊聊那本书吧","nextMinutes":530}"""
        repository.finish(prepared, text, MessageState.COMPLETE, "", 20, 100)
        val saved = requireNotNull(db.proactive().setting(a.roleId, a.spaceId))
        assertEquals(now + 530 * 60_000L, saved.nextEligibleAt)
        val message = db.dao().history(a.roleId, a.spaceId, a.chatId).single { it.requestId == prepared.request.requestId }
        assertEquals("明天聊聊那本书吧", message.content)
        assertEquals(MessageState.COMPLETE, message.state)
    }

    @Test fun modelChangeInvalidatesPendingRequestAndCannotReplaceANewSchedule() = runBlocking {
        val a = addRole()
        val prepared = reserve(a, ContactSurface.FOREGROUND)
        db.dao().saveConfig(config.copy(version = 2))
        assertFalse(repository.canStart(prepared, 1, now, zone))
        val newer = prepared.reserved.copy(version = 3, nextEligibleAt = now + 6 * 86_400_000L)
        db.proactive().saveSetting(newer)
        repository.discardBeforeNetwork(prepared)
        assertEquals(newer, db.proactive().setting(a.roleId, a.spaceId))
    }
}
