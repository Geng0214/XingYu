package com.ai.assistance.operit

import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.model.CoreNotes
import com.ai.assistance.operit.data.model.NoteKind
import com.ai.assistance.operit.ui.main.CompanionViewModel
import com.ai.assistance.operit.ui.main.MainActivity
import com.ai.assistance.operit.ui.main.MemoryDialog
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CoreNotesUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun nodes(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(nodes(it)) }
    }
    private fun find(label: String, condition: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val until = SystemClock.elapsedRealtime() + 12000
        do {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root != null && root.packageName == context.packageName) {
                nodes(root).firstOrNull(condition)?.let { return it }
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < until)
        error("未找到控件 $label")
    }
    private fun button(label: String): AccessibilityNodeInfo {
        var node = find(label) { it.text?.toString() == label }
        while (!node.isClickable) node = requireNotNull(node.parent)
        return node
    }
    private fun click(label: String) {
        // 输入框和按钮的无障碍状态可能分两次发布，等按钮本身可点击再提交。
        val node = find(label) { candidate ->
            candidate.isClickable && candidate.isEnabled && nodes(candidate).any { it.text?.toString() == label }
        }
        assertTrue(label, node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }
    private fun edit(text: String) {
        val field = find("笔记输入") { it.isEditable }
        val bundle = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle))
        instrumentation.waitForIdleSync()
        find("字数变化") { it.text?.toString()?.startsWith("${text.length} / ") == true }
    }

    @Test fun confirmOrCancelReplacementAndCheckSharingConsent() {
        check(context.packageName == "cn.localfirst.companion.debug")
        val root = File(context.filesDir, "XingYu")
        check(!root.exists()) { "只允许在全新调试应用中执行" }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            lateinit var vm: CompanionViewModel
            activity.onActivity { page ->
                vm = ViewModelProvider(page)[CompanionViewModel::class.java]
                page.setContent {
                    val state = vm.state.collectAsState().value
                    MaterialTheme {
                        if (state.ready && state.roles.size == 1) MemoryDialog(state.roles.single(), state, vm) {}
                    }
                }
            }
            click("角色长期笔记")
            edit("长".repeat(2201))
            assertFalse(button("保存笔记").isEnabled)
            edit("保留这句话")
            click("保存笔记")
            find("保存完成") { it.text?.toString() == "笔记已保存" }
            val scope = vm.state.value.roles.single().scope()
            val store = CoreNotes(root)
            click("角色长期笔记")
            edit("替换后的内容")
            click("保存笔记")
            click("继续编辑")
            assertEquals("保留这句话", store.open(scope, NoteKind.MEMORY).text)
            click("保存笔记")
            click("确认替换")
            click("角色长期笔记")
            assertEquals("替换后的内容", store.open(scope, NoteKind.MEMORY).text)
            edit("")
            click("保存笔记")
            click("永久清空")
            click("共享用户档案")
            assertTrue(store.open(scope, NoteKind.MEMORY).text.isEmpty())
            edit("测试称呼")
            assertFalse(button("保存笔记").isEnabled)
            val consent = find("共享许可") { it.isCheckable }
            assertTrue(consent.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            find("已同意") { it.isChecked }
            click("保存笔记")
            click("容量与费用")
            assertEquals("测试称呼", store.open(scope, NoteKind.SHARED).text)
            for ((old, next) in listOf("2200" to "2300", "600" to "450")) {
                val field = find("预算 $old") { it.isEditable && it.text?.toString() == old }
                val change = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next) }
                assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, change))
                find("新预算 $next") { it.isEditable && it.text?.toString() == next }
            }
            click("保存设置")
            find("容量保存完成") { it.text?.toString() == "容量与预算已保存" }
            assertEquals(2300, store.limits(scope).memory)
            assertEquals(450, store.limits(scope).daily)
        }
    }
}
