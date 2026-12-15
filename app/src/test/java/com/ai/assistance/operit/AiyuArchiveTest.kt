package com.ai.assistance.operit

import com.ai.assistance.operit.data.db.AiyuImport
import com.ai.assistance.operit.data.db.AiyuImporter
import com.ai.assistance.operit.data.db.AiyuTarget
import com.ai.assistance.operit.data.model.*
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiyuArchiveTest {
    private val role = RoleEntity("role", "星", "角色描述")
    private val chat = ChatEntity("chat", role.id, "model", "私聊")

    private fun parse(text: String) = AiyuArchive.parse(text.toByteArray(), 1)

    @Test fun multipleCardsAndEditedExportRetainFieldsWithoutConnectionSettings() {
        val cards = """{"data":{"prompts":{
            "first":{"data":{"name":"甲","description":"性格温和","mes_example":"你好","avatar_path":"x","apiKey":"secret"}},
            "second":{"data":{"name":"甲","description":"爱读书","personality":"内向","scenario":"图书馆"}}
        }}}"""
        for (version in listOf("", "1.0.0", "1.2.0")) {
            val source = JSONObject(cards)
            if (version.isNotEmpty()) {
                source.put("version", version)
                val prompts = source.getJSONObject("data").getJSONObject("prompts")
                prompts.keys().forEach { key ->
                    prompts.getJSONObject(key).put("spec", "chara_card_v2").put("spec_version", "2.0")
                }
            }
            if (version == "1.0.0") source.put("timestamp", 1234L).put("exportDate", "2026-12-14")
            val result = parse(source.toString()).filterIsInstance<AiyuCard>().associateBy { it.key }
            assertEquals(2, result.size)
            val first = result.getValue("first")
            assertEquals("", first.card.openingMessage)
            val edited = first.edited("新名字", "早上好")
            assertEquals("早上好", edited.openingMessage)
            assertEquals("新名字", JSONObject(edited.rawJson).getString("name"))
            assertEquals("你好", edited.mesExample)
            assertFalse(edited.rawJson.contains("secret"))
            assertFalse(edited.rawJson.contains("avatar_path"))
            assertEquals("内向", result.getValue("second").card.personality)
        }
    }

    @Test fun tavernV3KeepsAlternativeGreetings() {
        val source = parse("""{"spec":"chara_card_v3","data":{"name":"甲","description":"测试","alternate_greetings":["早"]}}""")
        val edited = (source.single() as AiyuCard).edited("晚", "好")
        assertEquals("v3", edited.spec)
        assertEquals(listOf("早"), edited.alternateGreetings)
    }

    @Test fun originalOrderAndDuplicateMultiplicitySurviveTiedMilliseconds() {
        val archive = parse("""[
            {"role":"system","content":"skip","timestamp":5},
            {"role":"user","timestamp":6,"content":"在吗","imagePath":"path"},
            {"role":"assistant","timestamp":6,"content":"在\n这里","reasoning":"无需导入"},
            {"role":"assistant","timestamp":6,"content":"在\n这里"},
            {"role":"assistant","timestamp":6,"content":"","audioPath":"local"}
        ]""").single() as AiyuChat
        assertEquals(1, archive.otherRoles)
        assertEquals(1, archive.empty)
        assertEquals(2, archive.withMedia)
        assertEquals(1, archive.withExtras)
        val rows = AiyuImporter.messages(role, chat, archive.lines, emptyList())
        assertEquals(3, rows.map { it.id }.distinct().size)
        assertEquals(6L, rows.last().createdAt)
        assertEquals(rows, rows.sortedBy { it.id })
        assertEquals(rows[0].requestId, rows[1].requestId)
        assertNotEquals(rows[1].requestId, rows[2].requestId)
        assertEquals(1, AiyuImporter.messages(role, chat, archive.lines, rows.take(2)).size)
        assertTrue(AiyuImporter.messages(role, chat, archive.lines, rows).isEmpty())
        val decoded = AiyuArchive.parse(AiyuArchive.exportChat(rows), 1).single() as AiyuChat
        assertEquals(archive.lines, decoded.lines)
    }

    @Test fun pinnedAndMultilineMemoryRoundTripAndBatchBindsToActualSelection() {
        val entries = parse("""["[PINNED]26年12月1日 出游\n记得带伞","第二条"]""").single() as AiyuMemories
        val first = entries.entries.first()
        assertTrue(first.pinned)
        assertEquals("26年12月1日", first.dateLabel)
        assertTrue(first.content.contains('\n'))
        val plan = AiyuImport(AiyuTarget.Merge(role.scope(), 1), null, null, entries, mapOf(0 to "preference"))
        assertEquals(plan.digest(), plan.copy(target = AiyuTarget.Merge(role.scope(), 2)).digest())
        assertNotEquals(plan.digest(), plan.copy(categories = mapOf(1 to "preference")).digest())
        assertNotEquals(plan.digest(), plan.copy(target = AiyuTarget.Merge(role.copy(id = "other").scope(), 1)).digest())
        val memory = MemoryEntry("m", role.id, role.spaceId, "preference", first.title, first.content, false, 100)
        Memories.validateStored(memory)
        val bytes = AiyuArchive.exportMemories(listOf(memory, memory.copy(id = "n", forgottenAt = memory.createdAt)))
        assertEquals(listOf(first), (AiyuArchive.parse(bytes, 2).single() as AiyuMemories).entries)
    }

    @Test fun rejectUnknownSourcesAndAmbiguousOrMalformedRecords() {
        listOf("""{"history":[]}""", """{"data":{"prompts":{}}}""", """["a",{}]""",
            """["__STAGING__:待添加"]""", """["  "]""", """[{"role":"user","content":"a","timestamp":"2"}]""",
            """[{"role":"user","role":"assistant","timestamp":2,"content":"x"}]""",
            """[{"role":"user","timestamp":2,"content":"x"},{"role":"assistant","timestamp":1,"content":"y"}]""",
            """{"version":"9","data":{"prompts":{"a":{"data":{"name":"x","description":"y"}}}}}"""
        ).forEach { data -> assertThrows(AiyuFormat::class.java) { parse(data) } }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.parse(byteArrayOf(-1), 1) }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.read(byteArrayOf(1,2,3).inputStream(), 2) }
    }

    @Test fun mediaPathsAndCallMarkersDoNotBecomeSyntheticDialogue() {
        val source = parse("""[
            {"role":"user","timestamp":12,"videoPath":"private","content":"看看这个"},
            {"role":"user","timestamp":12,"imagePath":"file","content":""},
            {"role":"system","timestamp":13,"content":"{system:语音通话已结束}"},
            {"role":"system","timestamp":14,"content":"说明中提到语音通话已结束"}
        ]""").single() as AiyuChat
        assertEquals(listOf("看看这个"),source.lines.map { it.text })
        assertEquals(listOf("video","picture","call"),source.events.map { it.kind })
        val events = com.ai.assistance.operit.data.db.missingEvents(chat.id, emptyList(), source.events, mapOf(0 to "video-message"))
        assertEquals("video-message", events.first().messageId)
        assertNull(events.last().messageId)
        assertTrue(com.ai.assistance.operit.data.db.missingEvents(chat.id, events, source.events, mapOf(0 to "video-message")).isEmpty())
    }

    @Test fun previewSeparatesSourceRowsFromTextAndDoesNotRetainExtraPayloads() {
        val source = parse("""[
            {"role":"system","content":"不带入系统信息","timestamp":10},
            {"role":"user","content":"一\n二","timestamp":11,"replyContent":"引用原文","forwardedContent":"转发原文",
             "videoPath":"附件路径","imageDesc":"图片描述","videoDesc":"视频描述","audioPath":null},
            {"role":"assistant","content":"答","timestamp":11,"reasoningDuration":0,"toolCalls":"工具原文"},
            {"role":"tool","timestamp":12,"toolCallId":"调用编号","content":"工具返回"},
            {"role":"user","timestamp":12,"audioPath":"录音路径"},
            {"role":"system","timestamp":13,"content":"略过"}
        ]""").single() as AiyuChat
        assertEquals(10L, source.firstTime)
        assertEquals(11L, source.firstImportedTime)
        assertEquals(13L, source.lastTime)
        assertEquals(2, source.repeatedTimes)
        assertEquals(3, source.otherRoles)
        assertEquals(1, source.empty)
        assertEquals(1, source.userLines)
        assertEquals(listOf(null, 0, 1, null, null, null), source.records.map { it.line })
        assertEquals(listOf("一\n二", "答"), source.lines.map { it.text })
        assertEquals(mapOf(AiyuPart.REPLY to 1, AiyuPart.FORWARD to 1, AiyuPart.MEDIA to 2,
            AiyuPart.REASONING to 1, AiyuPart.TOOL to 2), source.omissionCounts)
        assertEquals(listOf(AiyuEvent("video", 11, 0), AiyuEvent("voice", 12, null)), source.events)
        listOf("系统信息", "附件路径", "引用原文", "工具原文", "工具返回", "录音路径").forEach {
            assertFalse(source.toString().contains(it))
        }
    }

    @Test fun declaredReasoningAliasesAreOnlyCountedAsOmissions() {
        for (field in listOf("reasoningContent", "reasoning_content", "reasoning", "thinking", "reasoning_text")) {
            val chat = parse("""[{"role":"assistant","timestamp":1,"content":"正文","$field":"隐藏","reasoningDuration":5}]""")
                .single() as AiyuChat
            assertEquals(mapOf(AiyuPart.REASONING to 1), chat.omissionCounts)
            assertEquals("正文", chat.lines.single().text)
        }
    }

    @Test fun mixedAndUnknownMessageFieldsFailEvenOnSkippedRecords() {
        val good = """{"role":"user","timestamp":100,"content":"正文"}"""
        for (bad in listOf(
            """{"role":"system","content":false,"timestamp":101}""",
            """{"role":"tool","toolCalls":[],"timestamp":101}""",
            """{"role":"assistant","timestamp":101,"content":"答","reasoningDuration":2147483648}""",
            """{"role":"assistant","timestamp":101,"content":"答","reasoningDuration":"1"}""",
            """{"role":"assistant","timestamp":101,"content":"答","replyContent":{}}""",
            """{"role":"user","timestamp":101,"imagePath":12}""",
            """{"role":"user","timestamp":101,"content":"答","personaId":"未知"}""",
            """{"role":"assistant","timestamp":101,"content":"答","recalled":true}""",
            """{"role":"user","timestamp":101,"content":null,"videoPath":""}""",
            """{"role":"user","timestamp":99,"imagePath":"路径"}""",
            """{"role":"system","timestamp":99,"content":"旧时间"}"""
        )) {
            val failure = assertThrows(AiyuFormat::class.java) { parse("[$good,$bad]") }
            assertTrue(failure.reason.contains("文件 1"))
            assertTrue(failure.reason.contains("私聊第 2 条"))
        }
    }

    @Test fun exportArrayCrossesShardThresholdsWithoutSplittingOrDroppingTies() {
        val rows = JSONArray()
        for (index in 0..2000) {
            rows.put(JSONObject().put("role", "user").put("timestamp", (index + 1) / 2).put("content", "第$index"))
        }
        val source = parse(rows.toString()).single() as AiyuChat
        assertEquals(2001, source.lines.size)
        assertEquals(1000, source.repeatedTimes)
        for (index in listOf(998, 999, 1000, 1998, 1999, 2000)) {
            assertEquals(AiyuLine("user", "第$index", (index + 1L) / 2), source.lines[index])
        }
    }

    @Test fun onlyValidLeadingDatesCountAndMemoryBoundariesArePreserved() {
        val notes = parse("""["[PINNED] 24年2月29日 旅行\n晴","2026年1月1日 计划","2025年2月29日 错误日期",
            "回忆 20年1月1日","26年13月1日 原文"]""").single() as AiyuMemories
        assertEquals(1, notes.pinned)
        assertEquals(2, notes.dated)
        assertEquals(LocalDate.of(2024, 2, 29), notes.firstDate)
        assertEquals(LocalDate.of(2026, 1, 1), notes.lastDate)
        assertEquals(" 24年2月29日 旅行\n晴", notes.entries.first().content)
        assertTrue(notes.entries.drop(2).all { it.dateLabel == null })
        for (marker in listOf("__STAGING__:", "__PINNED_HEADER__:", "__PINNED_COLLAPSED__:",
            "__STAGING_HEADER__:", "__STAGING_COLLAPSED__:")) {
            assertThrows(AiyuFormat::class.java) { parse("""["正常","[PINNED]内容\n  ${marker}1"]""") }
        }
        assertThrows(AiyuFormat::class.java) { parse("""["[PINNED]  "]""") }
    }

    @Test fun memorySelectionChecksCategoriesBeforeDeduplicationAndCalculatesCapacity() {
        val notes = parse("""["[PINNED]甲","乙","甲","丙"]""").single() as AiyuMemories
        val existing = List(Memories.MAX_ENTRIES - 1) { index ->
            val content = if (index == 0) "乙" else "旧$index"
            MemoryEntry("m$index", role.id, role.spaceId, "preference", content, content, false, 50)
        }
        val selected = mapOf(2 to "real_experience", 1 to "preference", 0 to "current_plan")
        val review = notes.selection(selected, existing)
        assertEquals(1, review.remaining)
        assertEquals(2, review.duplicates)
        assertTrue(review.fits)
        assertTrue(review.fresh.single().pinned)
        assertFalse(notes.selection(selected + (3 to "preference"), existing).fits)
        assertThrows(AiyuFormat::class.java) { notes.selection(mapOf(1 to "unknown"), existing) }
        assertThrows(AiyuFormat::class.java) { notes.selection(mapOf(4 to "preference"), existing) }
    }
}
