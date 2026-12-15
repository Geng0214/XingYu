package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.AiyuFormat
import com.ai.assistance.operit.data.model.AiyuStickerKey
import com.ai.assistance.operit.data.model.AiyuStickerPack
import com.ai.assistance.operit.data.model.AiyuStickerSelection
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.StickerAsset
import com.ai.assistance.operit.data.model.StickerAssets
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiyuStickerPackTest {
    private val scope = RoleAccessScope("a", "space-a")
    private fun pack(text: String) = AiyuStickerPack.read(text.byteInputStream())
    private fun row(name: String, description: String = "收到") =
        JSONObject().put("fileName", name).put("description", description).toString()

    @Test fun groupsAreOptionalAndExactNamesPreserveManifestOrder() {
        val source = pack("\uFEFF" + """[
            {"fileName":"01.gif","description":" 收到 ","group":" 小猫 "},
            {"fileName":"01.png","description":"收到","group":""},
            {"fileName":"a.png","description":"收到","group":null},
            {"fileName":"早安.png","description":"早安"}
        ]""")
        assertEquals(listOf("【小猫】收到", "收到", "收到", "早安"), source.entries.map { it.suggestedName })
        assertEquals(listOf("小猫", null, null, null), source.entries.map { it.group })
        val result = source.match(listOf("01.png" to 2, "a.PNG" to 3, "01.gif" to 1, "无关.png" to 4))
        assertEquals(2, result.unrelated)
        assertEquals(listOf(listOf(1), listOf(2), emptyList(), emptyList()), result.rows.map { it.matches })
    }

    @Test fun duplicateSelectionsStayAmbiguousAndNamesAreLocalToEachPack() {
        val one = pack("[${row("x.jpg")}]")
        val two = pack("[${row("x.jpg", "另一包")}]")
        val conflict = one.match(listOf("x.jpg" to "first", "x.jpg" to "second"))
        assertEquals(2, conflict.rows.single().matches.size)
        assertEquals(0, conflict.unrelated)
        val other = two.match(listOf("x.jpg" to "third")).rows.single()
        assertEquals("另一包", other.entry.description)
        assertEquals("third", other.matches.single())
        assertThrows(AiyuFormat::class.java) { one.match(emptyList<Pair<String, Int>>()) }
        assertThrows(AiyuFormat::class.java) { one.match(List(AiyuStickerPack.MAX_FILES + 1) { "x.jpg" to it }) }
    }

    @Test fun incompleteMalformedDuplicateAndPathBasedRecordsAreRejected() {
        val invalid = listOf(".", "..", "/abc.jpg", "p/abc.jpg", "..\\abc.jpg", "C:abc.jpg",
            "content://provider/1", "https://site.invalid/a.png", "a\u0000.jpg", " a.png", " ", "x".repeat(256))
        for (name in invalid) assertThrows(AiyuFormat::class.java) { pack("[${row(name)}]") }
        val item = row("a.png")
        for (text in listOf(
            "[]", """{"stickers":[]}""", """[null]""", "[$item,$item]", "[$item]x",
            """[{"fileName":"a.png","description":"x","description":"y"}]""",
            """[{"fileName":123,"description":"描述"}]""",
            """[{"fileName":"a.png","description":true}]""",
            """[{"fileName":"a.png","description":"描述","group":[]}]""",
            """[{"fileName":"a.png"}]""", """[{"description":"只有描述"}]""",
            "[${row("x", " ")}]", "[${row("x", "换\n行")}]"
        )) assertThrows(AiyuFormat::class.java) { pack(text) }
        assertThrows(AiyuFormat::class.java) { AiyuStickerPack.read(byteArrayOf(-1).inputStream()) }
        assertThrows(AiyuFormat::class.java) { AiyuStickerPack.read(ByteArray(AiyuStickerPack.MAX_BYTES + 1).inputStream()) }
    }

    @Test fun largePacksArePreviewableWithoutTruncatingTheDescriptionOrSelectingTheFirst64() {
        fun json(count: Int) = (1..count).joinToString(",", "[", "]") { row("$it.jpg", "长".repeat(45)) }
        for (count in listOf(181, 263, AiyuStickerPack.MAX_FILES)) {
            val source = pack(json(count))
            val match = source.match(listOf("$count.jpg" to 1))
            assertEquals(count, match.rows.size)
            assertEquals(1, match.rows.last().matches.single())
            assertEquals(45, match.rows.last().entry.suggestedName.length)
            assertFalse(AiyuStickerSelection.validName(match.rows.last().entry.suggestedName))
        }
        assertThrows(AiyuFormat::class.java) { pack(json(AiyuStickerPack.MAX_FILES + 1)) }
    }

    @Test fun selectionRespectsExactRemainingCapacityAndChecksBothRoleAndSpace() {
        val data = byteArrayOf(1)
        val sha = StickerAssets.sha256(data)
        val asset = StickerAsset("one", scope.roleId, scope.spaceId, "原有", StickerAssets.MIME_TYPE, 1, 1, sha, data)
        val chosen = List(StickerAssets.MAX_PER_ROLE) { AiyuStickerKey("表情 $it", sha) }
        AiyuStickerSelection.validate(chosen.drop(1), listOf(asset), scope)
        assertThrows(AiyuFormat::class.java) { AiyuStickerSelection.validate(chosen, listOf(asset), scope) }
        assertThrows(AiyuFormat::class.java) { AiyuStickerSelection.validate(emptyList(), emptyList(), scope) }
        for (other in listOf(asset.copy(roleId = "b"), asset.copy(spaceId = "space-b"))) {
            val failure = assertThrows(ChatFailure::class.java) {
                AiyuStickerSelection.validate(chosen.take(1), listOf(other), scope)
            }
            assertEquals("ACCESS", failure.code)
        }
        val same = AiyuStickerKey("原有", sha)
        assertThrows(AiyuFormat::class.java) { AiyuStickerSelection.validate(listOf(same), listOf(asset), scope) }
        assertThrows(AiyuFormat::class.java) { AiyuStickerSelection.validate(listOf(same, same), emptyList(), scope) }
        AiyuStickerSelection.validate(listOf(same.copy(sha256 = StickerAssets.sha256(byteArrayOf(2)))), listOf(asset), scope)
        assertTrue(AiyuStickerSelection.validName("名".repeat(StickerAssets.MAX_NAME)))
        for (name in listOf(" ", "a\nb", "名".repeat(StickerAssets.MAX_NAME + 1))) {
            assertFalse(AiyuStickerSelection.validName(name))
        }
    }
}
