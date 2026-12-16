package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.api.chat.RequestContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreNotesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val a = RoleAccessScope("alice", "space")
    private val b = RoleAccessScope("alice", "other")
    private val c = RoleAccessScope("bob", "space")

    @Test fun failedEncodingDoesNotReplaceFileOrLeaveTemporaryCopy() {
        val store = CoreNotes(tmp.root)
        store.save(store.open(a, NoteKind.MEMORY), "仍然有效")
        val expected = store.open(a, NoteKind.MEMORY)
        assertThrows(java.nio.charset.CharacterCodingException::class.java) {
            store.save(expected, "不能写入的孤立代理字符\uD800")
        }
        assertEquals(expected, store.open(a, NoteKind.MEMORY))
        assertFalse(tmp.root.walkTopDown().any { it.extension == "tmp" })
    }

    @Test fun noteKeywordsCannotTriggerWorldbookOrEnterRawRequests() {
        val store = CoreNotes(tmp.root)
        store.save(store.open(a, NoteKind.MEMORY), "触发词咖啡")
        val role = RoleEntity(a.roleId, "角色", "基础人设", spaceId = a.spaceId, replyStyle = "paragraph")
        val chat = ChatEntity("chat", a.roleId, "model", "会话")
        val lore = WorldbookEntry("item", a.roleId, a.spaceId, null, "设定", "世界书内容", "keywords", "咖啡", true, 50)
        fun request(mode: String, text: String) = RequestContext.resolve(a, role.copy(conversationMode = mode),
            chat, emptyList(), text, listOf(lore), coreSnapshot = store.snapshot(a, chat.id))
        val ordinary = request("character", "你好")
        assertTrue(ordinary.systemInstruction.contains("触发词咖啡"))
        assertFalse(ordinary.systemInstruction.contains("世界书内容"))
        assertTrue(request("character", "咖啡").systemInstruction.contains("世界书内容"))
        assertEquals("", request("raw", "咖啡").systemInstruction)
    }

    @Test fun competingEditsNeverProduceAMixedNote() {
        val notes = CoreNotes(tmp.root)
        val initial = notes.open(a, NoteKind.USER)
        val gate = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val edits = listOf("甲", "乙").map { marker ->
                pool.submit<String> {
                    gate.await()
                    try {
                        CoreNotes(tmp.root).save(initial, marker.repeat(1000))
                        marker
                    } catch (failure: ChatFailure) {
                        assertEquals("MEMORY_CHANGED", failure.code)
                        ""
                    }
                }
            }
            gate.countDown()
            val winner = edits.map { it.get() }.single { it.isNotBlank() }
            assertEquals(winner.repeat(1000), notes.open(a, NoteKind.USER).text)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun snapshotSurvivesRestartAndOnlyResetPicksUpChanges() {
        val store = CoreNotes(tmp.root)
        store.save(store.open(a, NoteKind.MEMORY), "旧笔记")
        val old = store.snapshot(a, "chat")
        store.save(store.open(a, NoteKind.MEMORY), "旧笔记\n\n新笔记")
        assertEquals(old, CoreNotes(tmp.root).snapshot(a, "chat"))
        assertTrue(store.snapshot(a, "second").prompt(a, "second", 600).contains("新笔记"))
        store.reset(a, "chat")
        assertTrue(store.snapshot(a, "chat").prompt(a, "chat", 600).contains("新笔记"))
        store.save(store.open(a, NoteKind.MEMORY), "")
        assertEquals("", store.snapshot(a, "chat").prompt(a, "chat", 600))
    }

    @Test fun replacementLeavesNoOldBodyInFilesOrSessionMarkers() {
        val store = CoreNotes(tmp.root)
        for (kind in NoteKind.entries) {
            val old = "需要永久删除的标记-${kind.name}-🌙"
            store.save(store.open(a, kind), old)
            store.snapshot(a, "chat")
            store.snapshot(b, "chat")
            assertEquals(1, tmp.root.walkTopDown().count { it.isFile && old in it.readText() })
            store.save(store.open(a, kind), "替换内容")
            assertEquals("替换内容", CoreNotes(tmp.root).snapshot(a, "chat").notes.getValue(kind))
            if (kind == NoteKind.SHARED) assertEquals("替换内容", store.snapshot(b, "chat").notes.getValue(kind))
            assertFalse(tmp.root.walkTopDown().any { it.isFile && old in it.readText() })
        }
    }

    @Test fun sharingIsExplicitAndRevocationInvalidatesEverySpace() {
        val store = CoreNotes(tmp.root)
        store.save(store.open(a, NoteKind.USER), "私密")
        store.save(store.open(a, NoteKind.SHARED), "公开")
        for (scope in listOf(a,b,c)) {
            val snap = store.snapshot(scope, "chat")
            assertEquals(scope == a, snap.prompt(scope, "chat", 600).contains("私密"))
            assertTrue(snap.prompt(scope, "chat", 600).contains("公开"))
            assertThrows(ChatFailure::class.java) { snap.prompt(scope, "wrong", 600) }
        }
        assertThrows(ChatFailure::class.java) { store.snapshot(a, "chat").prompt(b, "chat", 600) }
        store.save(store.open(a, NoteKind.SHARED), "")
        for (scope in listOf(a,b,c)) assertFalse(store.snapshot(scope, "chat").prompt(scope, "chat", 600).contains("公开"))
        store.removeRole(a)
        assertEquals("", store.open(a, NoteKind.USER).text)
    }

    @Test fun unicodeLimitsStaleEditAndTraversalCannotOverwriteSavedFile() {
        val store = CoreNotes(tmp.root)
        for (kind in NoteKind.entries) {
            val original = store.open(a, kind)
            val full = "🌙".repeat(kind.limit)
            store.save(original, full)
            assertEquals("MEMORY_CHANGED", assertThrows(ChatFailure::class.java) { store.save(original, "旧编辑") }.code)
            assertEquals("CORE_NOTE_LIMIT", assertThrows(ChatFailure::class.java) { store.save(store.open(a,kind), full+"字") }.code)
            assertEquals(full, store.open(a,kind).text)
        }
        assertThrows(IllegalArgumentException::class.java) { store.open(a.copy(roleId = ".."), NoteKind.USER) }
        assertThrows(IllegalArgumentException::class.java) { store.snapshot(a, "../other") }
    }

    @Test fun capacityChangeNeverDiscardsNotesOrChangesOtherRoles() {
        val store = CoreNotes(tmp.root)
        val before = store.limits(a)
        val next = before.copy(memory = 3000, daily = 80)
        store.changeLimits(a, before, next)
        store.save(store.open(a, NoteKind.MEMORY), "雪".repeat(2500))
        assertEquals("CORE_NOTE_LIMIT", assertThrows(ChatFailure::class.java) { store.changeLimits(a, next, before) }.code)
        assertEquals(next, CoreNotes(tmp.root).snapshot(a, "chat").limits)
        assertEquals(2500, store.open(a, NoteKind.MEMORY).text.length)
        assertEquals(before, store.limits(b))
    }

    @Test fun previewDoesNotFreezeAndLargeParagraphIsNeverTruncated() {
        val store = CoreNotes(tmp.root)
        store.snapshot(a, "chat", preview = true)
        store.save(store.open(a, NoteKind.MEMORY), "长".repeat(900)+"\n\n完整的小段")
        val text = store.snapshot(a, "chat").prompt(a, "chat", 600)
        assertTrue(text.contains("完整的小段"))
        assertFalse(text.contains("长长"))
        assertTrue(CoreSnapshot.estimate(text) <= 600)
    }
}
