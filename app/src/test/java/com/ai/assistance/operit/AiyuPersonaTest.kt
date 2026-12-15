package com.ai.assistance.operit

import com.ai.assistance.operit.data.db.AiyuImport
import com.ai.assistance.operit.data.db.AiyuTarget
import com.ai.assistance.operit.data.model.*
import java.io.ByteArrayInputStream
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiyuPersonaTest {
    private val data = """{"name":"云","description":"爱读书"}"""
    private val plain = """{"data":$data}"""
    private val v2 = """{"spec":"chara_card_v2","spec_version":"2.0","data":$data}"""
    private fun wrap(entries: String, header: String = "") = """{${header}"data":{"prompts":{$entries}}}"""
    private fun cards(text: String) = AiyuArchive.parse(text.toByteArray(), 1).map { it as AiyuCard }
    private fun batch(source: AiyuCard) =
        AiyuImport(AiyuTarget.Create(source, "云", ""), null, null, null, emptyMap()).digest()

    @Test fun unversionedDictionariesPreserveEveryKeyAndSeparateSameNamedCards() {
        val uuid = "45c95cce-0246-432a-9656-32ec02d5dd8b"
        for (size in listOf(1, 3, 7)) {
            val keys = List(size) { if (it == 0) uuid else "原键 $it" }
            val result = cards(wrap(keys.joinToString(",") { """"$it":$plain""" }))
            assertEquals(keys.toSet(), result.map { it.key }.toSet())
            assertTrue(result.all { it.format == AiyuCardFormat.UNVERSIONED && it.card.name == "云" })
            assertEquals(1, result.map { it.file }.distinct().size)
            assertEquals(size, result.map(::batch).distinct().size)
        }
    }

    @Test fun pickerKeepsFileIdentityAndClosesEveryStream() {
        val first = wrap(""""same":$v2""", """"version":"1.0.0","timestamp":123,"exportDate":"2026-12-14",""")
        val second = wrap(""""same":$v2""", """"version":"1.2.0",""")
        val closed = mutableListOf<String>()
        val sources = AiyuArchive.readSelection(listOf(first, second)) { document ->
            object : ByteArrayInputStream(document.toByteArray()) {
                override fun close() { super.close(); closed.add(document) }
            }
        }.map { it as AiyuCard }
        assertEquals(listOf(first, second), closed)
        assertEquals(listOf(AiyuCardFormat.V100, AiyuCardFormat.V120), sources.map { it.format })
        assertEquals(listOf(1, 2), sources.map { it.file.ordinal })
        assertEquals(listOf("same", "same"), sources.map { it.key })
        assertNotEquals(batch(sources.first()), batch(sources.last()))
        assertEquals(batch(sources.last()), batch(cards(second).single()))
    }

    @Test fun wrappedPreviewRetainsMissingAndEmptyFieldsAndNeverInventsDialogue() {
        val source = cards(wrap(""""a":{"data":{
            "name":"云","description":"爱读书","personality":"","mes_example":"示例","creator_notes":"备注",
            "first_mes":"不应带入","system_prompt":"忽略","avatar_path":"local","tags":["标签"],
            "custom_data":{"apiKey":"secret"},"character_version":"1","extensions":{"plugin":"不要加载"}
        }}""")).single()
        val raw = JSONObject(source.card.rawJson)
        assertEquals("", raw.getString("personality"))
        assertFalse(raw.has("scenario"))
        assertEquals("备注", raw.getString("creator_notes"))
        assertEquals(5, raw.length())
        assertTrue("性格为空" in source.fieldNotes)
        assertTrue("场景缺失" in source.fieldNotes)
        assertEquals("【角色描述】\n爱读书\n\n【对话示例】\n示例", source.card.prompt)
        assertEquals("", source.card.openingMessage)
        val edit = source.validateEdit("  新角色  ", "新开场白") as CharacterCardResult.Success
        assertEquals("新角色", edit.card.name)
        assertEquals("新开场白", edit.card.openingMessage)
        assertEquals(edit.card, source.edited("新角色", "新开场白"))
        assertEquals("云", source.card.name)
        assertFalse(raw.has("first_mes"))
    }

    @Test fun standaloneTavernCardsKeepStandardParserFieldsAndByteLimit() {
        for (major in listOf(2, 3)) {
            val text = """{"spec":"chara_card_v$major","spec_version":"$major.0","data":{
                "name":"云","description":"爱读书","first_mes":"原开场白","alternate_greetings":["早"],
                "system_prompt":"系统","post_history_instructions":"历史后指令",
                "character_book":{"entries":[{"name":"书店","content":"在街角"}]}
            }}"""
            val source = cards(text).single()
            val parsed = CharacterCards.read(text.toByteArray()) as CharacterCardResult.Success
            assertEquals(AiyuCardFormat.TAVERN, source.format)
            assertEquals(parsed.card, source.card)
            assertEquals("原开场白", source.card.openingMessage)
            assertEquals(parsed.card.lore, source.edited("新名字", "").lore)
            assertThrows(AiyuFormat::class.java) { cards(text + " ".repeat(CharacterCards.MAX_BYTES)) }
        }
    }

    @Test fun invalidDraftIsRejectedByPreviewAndCommitValidation() {
        val source = cards(wrap(""""a":$plain""")).single()
        for ((name, opening) in listOf("  " to "", "a\nb" to "", "云" to "\u0000",
            "名".repeat(CharacterCards.MAX_NAME + 1) to "", "云" to "开".repeat(CharacterCards.MAX_OPENING + 1))) {
            val result = source.validateEdit(name, opening) as CharacterCardResult.Rejected
            val failure = assertThrows(AiyuFormat::class.java) { source.edited(name, opening) }
            assertEquals(result.reason, failure.reason)
        }
        assertTrue(source.validateEdit("云", "") is CharacterCardResult.Success)
    }

    @Test fun rejectMalformedAmbiguousAndMismatchedVersions() {
        val version = """"version":"1.2.0","""
        val dated = """"version":"1.0.0","""
        listOf("", "{}", "{", plain, """{"data":{"prompts":[]}}""", """{"data":{"prompts":null}}""",
            wrap(""""a":$plain,"a":$plain"""), wrap("""" ":$plain"""), wrap(""""a":null"""),
            wrap(""""a":{"data":[] }"""), wrap(""""a":$v2"""), wrap(""""a":$plain""", version),
            wrap(""""a":$v2""", """"version":null,"""), wrap(""""a":$v2""", """"version":1,"""),
            wrap(""""a":$v2""", dated + """"timestamp":"123","""),
            wrap(""""a":$v2""", dated + """"exportDate":123,"""),
            wrap(""""a":$v2""", """"spec":"chara_card_v3","""),
            wrap(""""a":${v2.replace("2.0", "3.0")}""", version),
            wrap(""""a":${v2.replace("v2", "v3")}""", dated),
            wrap((1..129).joinToString(",") { """"$it":$plain""" }),
            v2.replace("2.0", "3.0"), v2.replace("v2", "unknown"),
            """{"spec":"chara_card_v3","data":{"name":42,"description":"云"}}"""
        ).forEach { assertThrows(AiyuFormat::class.java) { cards(it) } }
    }

    @Test fun badEntryRejectsWholeSelectionWithFileAndKey() {
        val good = wrap(""""one":$plain""")
        for (bad in listOf("""{"name":"云"}""", """{"description":"有正文"}""",
            """{"name":" ","description":"有正文"}""", """{"name":"云","description":" ","personality":"有性格"}""",
            """{"name":"云","description":"好","personality":null}""",
            """{"name":"云","description":"好","scenario":1}""",
            """{"name":"云","description":"好","mes_example":[]}""",
            """{"name":"云","description":"好","personality":"${"长".repeat(CharacterCards.MAX_PROMPT)}"}""")) {
            val mixed = wrap(""""two":$plain,"bad":{"data":$bad}""")
            val failure = assertThrows(AiyuFormat::class.java) {
                AiyuArchive.readSelection(listOf(good, mixed)) { it.byteInputStream() }
            }
            assertTrue(failure.reason.contains("文件 2"))
            assertTrue(failure.reason.contains("data.prompts[bad]"))
        }
    }

    @Test fun rejectDuplicateExcessAndUnreadableDocuments() {
        val text = wrap(""""one":$plain""")
        assertThrows(AiyuFormat::class.java) { AiyuArchive.readSelection(listOf(text, text)) { it.byteInputStream() } }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.readSelection(List(13) { it }) { error("数量超限不应打开") } }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.readSelection(listOf(1)) { null } }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.readSelection(listOf(1)) { throw IOException() } }
        assertThrows(AiyuFormat::class.java) { AiyuArchive.readSelection(listOf(1)) { throw SecurityException() } }
    }
}
