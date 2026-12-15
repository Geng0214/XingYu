package com.ai.assistance.operit

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.db.*
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.CredentialVault
import com.ai.assistance.operit.ui.main.CompanionViewModel
import com.ai.assistance.operit.ui.main.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** 仅在独立 USB 验收包里运行。保留模拟会话给界面走查，不能写进开发者日常使用的调试库。 */
class UsbArchiveSmokeTest {
    @Test fun cancelPersonaPreviewLeavesNoRoleOrBatch() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "cn.localfirst.companion.usbcheck")
        val document = File.createTempFile("preview", ".json", context.cacheDir)
        val name = "预览-${UUID.randomUUID().toString().take(8)}"
        try {
            document.writeText("""{"data":{"prompts":{"local":{"data":{"name":"$name","description":"仅预览"}}}}}""")
            val plan = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: CompanionViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[CompanionViewModel::class.java] }
                withTimeout(10_000) { vm.state.first { it.ready && !it.working } }
                scenario.onActivity {
                    vm.receiveExternalResult { vm.readAiyu(listOf(Uri.fromFile(document))) }
                }
                val state = withTimeout(10_000) { vm.state.first { it.aiyuPreview != null && !it.working } }
                val source = requireNotNull(state.aiyuPreview).cards.single()
                assertEquals(name, source.card.name)
                scenario.onActivity { vm.closeAiyu() }
                assertNull(vm.state.value.aiyuPreview)
                assertNull(vm.state.value.aiyuReceipt)
                AiyuImport(AiyuTarget.Create(source, name, ""), null, null, null, emptyMap())
            }
            val db = AppDatabase.open(context, CredentialVault(context))
            try {
                assertNull(db.aiyu().batch(plan.digest()))
                assertTrue(db.dao().allRoles().none { it.name == name })
            } finally {
                db.close()
            }
        } finally {
            document.delete()
        }
    }

    @Test fun importAndReopenEncryptedConversation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "cn.localfirst.companion.usbcheck")
        val vault = CredentialVault(context)
        val card = AiyuArchive.parse(
            """{"version":"1.2.0","data":{"prompts":{"rain":{
                "spec":"chara_card_v2","spec_version":"2.0","data":{"name":"雨禾","description":"爱读书的朋友"}
            }}}}""".toByteArray(), 1
        ).single() as AiyuCard
        val chat = AiyuArchive.parse("""[
            {"role":"user","content":"周末一起去看海吗？","timestamp":1796601600000},
            {"role":"assistant","content":"好呀，记得带上相机。","timestamp":1796601600000},
            {"role":"user","content":"海边的日落","imagePath":"mock.jpg","timestamp":1796601720000},
            {"role":"assistant","content":"好漂亮的晚霞。","timestamp":1796601780000},
            {"role":"system","content":"{system:语音通话已结束}","timestamp":1796601880000}
        ]""".toByteArray(), 2).single() as AiyuChat
        val notes = AiyuArchive.parse("""["[PINNED]周末去海边","喜欢拍照"]""".toByteArray(), 3).single() as AiyuMemories
        val first = AppDatabase.open(context, vault)
        val role: RoleEntity
        val plan: AiyuImport
        try {
            val endpoint = "https://example.invalid/v1"
            if (first.dao().config("fixture") == null) {
                val fakeRef = vault.save(UUID.randomUUID().toString(), endpoint)
                first.dao().saveConfig(ModelConfigData("fixture", "离线走查", "兼容接口",
                    endpoint, "offline-fixture", 60, fakeRef, visionEnabled = true))
            }
            val model = requireNotNull(first.dao().config("fixture"))
            check(model.endpoint == endpoint)
            plan = AiyuImport(AiyuTarget.Create(card, "雨禾", "你好"), model, chat, notes,
                mapOf(0 to "current_plan", 1 to "preference"))
            val receipt = AiyuImporter(first).commit(plan) {}
            assertEquals(4, receipt.batch.messages)
            assertEquals(2, receipt.batch.events)
            assertEquals(2, receipt.batch.notes)
            role = receipt.role
        } finally {
            first.close()
        }
        val second = AppDatabase.open(context, CredentialVault(context))
        try {
            assertTrue(AiyuImporter(second).commit(plan) {}.repeated)
            val thread = requireNotNull(second.dao().privateChat(role.id, role.spaceId))
            val history = second.dao().history(role.id, role.spaceId, thread.id)
            assertEquals(chat.lines.map { it.text }, history.map { it.content })
            assertEquals(setOf("picture", "call"), second.chatEvents().forChat(thread.id).map { it.kind }.toSet())
            val saved = second.memories().read(role.id, role.spaceId)
            assertEquals(2, saved.size)
            assertTrue(saved.none { it.enabled })
            assertEquals(100, saved.single { it.content == "周末去海边" }.priority)
        } finally {
            second.close()
        }
    }
}
