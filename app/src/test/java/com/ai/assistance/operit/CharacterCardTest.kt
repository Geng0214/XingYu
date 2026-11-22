package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import java.io.ByteArrayOutputStream
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CharacterCardTest {
    private fun v2(name:String="阿岚",description:String="安静的图书管理员。",firstMes:String="你来啦。",lore:JSONArray=JSONArray()):ByteArray {
        val data=JSONObject().put("name",name).put("description",description).put("personality","慢热")
            .put("scenario","小镇图书馆").put("first_mes",firstMes).put("mes_example","<START>")
            .put("character_book",JSONObject().put("entries",lore))
        return JSONObject().put("spec","chara_card_v2").put("spec_version","2.0").put("data",data).toString().toByteArray()
    }

    private fun v1():ByteArray=JSONObject().put("name","旧卡").put("description","平铺字段")
        .put("personality","温和").put("first_mes","你好。").toString().toByteArray()

    private fun v3():ByteArray {
        val data=JSONObject().put("name","薇拉").put("description","V3 卡。").put("personality","沉稳")
            .put("first_mes","你好。").put("post_history_instructions","保持简短。")
            .put("alternate_greetings",JSONArray().put("备选一").put("备选二"))
            .put("nickname","小薇").put("assets",JSONArray().put(JSONObject().put("type","icon").put("uri","ccv3-assets/icon.png")))
        return JSONObject().put("spec","chara_card_v3").put("spec_version","3.0").put("data",data).toString().toByteArray()
    }

    private fun entry(content:String="设定",keys:List<String> = listOf("图书馆")):JSONObject {
        val array=JSONArray();keys.forEach(array::put)
        return JSONObject().put("keys",array).put("content",content).put("name","条目").put("insertion_order",30)
    }

    private fun chunk(type:String,data:ByteArray):ByteArray {
        val out=ByteArrayOutputStream()
        fun be(value:Int) {out.write(byteArrayOf((value ushr 24).toByte(),(value ushr 16).toByte(),(value ushr 8).toByte(),value.toByte()))}
        be(data.size);out.write(type.toByteArray(Charsets.ISO_8859_1));out.write(data);be(0)
        return out.toByteArray()
    }

    private fun png(vararg textChunks:Pair<String,ByteArray>):ByteArray {
        val signature=byteArrayOf(0x89.toByte(),0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A)
        var out=signature
        textChunks.forEach {(keyword,payload)->out+=chunk("tEXt",keyword.toByteArray(Charsets.ISO_8859_1)+0+Base64.getEncoder().encode(payload))}
        return out+chunk("IEND",ByteArray(0))
    }

    @Test fun readsV2CardWithLore() {
        val lore=JSONArray().put(entry())
        val result=CharacterCards.read(v2(lore=lore))
        assertTrue(result is CharacterCardResult.Success)
        val card=(result as CharacterCardResult.Success).card
        assertEquals("阿岚",card.name)
        assertEquals("你来啦。",card.openingMessage)
        assertTrue(card.prompt.contains("安静的图书管理员。"))
        assertTrue(card.prompt.contains("【性格】"))
        assertEquals(1,card.lore.size)
        assertEquals(listOf("图书馆"),card.lore.first().keywords)
        assertEquals(30,card.lore.first().priority)
        assertEquals("v2",card.spec)
    }

    @Test fun readsV1FlatCard() {
        val result=CharacterCards.read(v1())
        assertTrue(result is CharacterCardResult.Success)
        val card=(result as CharacterCardResult.Success).card
        assertEquals("旧卡",card.name)
        assertTrue(card.prompt.contains("平铺字段"))
        assertTrue(card.lore.isEmpty())
        assertEquals("v1",card.spec)
    }

    @Test fun readsV3CardWithStructuredFields() {
        val result=CharacterCards.read(v3())
        assertTrue(result is CharacterCardResult.Success)
        val card=(result as CharacterCardResult.Success).card
        assertEquals("v3",card.spec)
        assertEquals(listOf("备选一","备选二"),card.alternateGreetings)
        assertEquals("保持简短。",card.postHistory)
        // post_history_instructions 是「历史之后指令」，不拍平进系统段 prompt。
        assertFalse(card.prompt.contains("保持简短"))
        assertTrue(card.prompt.contains("V3 卡。"))
        // V3 新增字段已在白名单内，不算未知字段。
        assertEquals(0,card.ignoredFields)
    }

    @Test fun rejectsTooManyAlternateGreetings() {
        val data=JSONObject().put("name","多开场白").put("description","x")
        val array=JSONArray();repeat(CharacterCards.MAX_ALTERNATES+1){array.put("第 $it 条")}
        data.put("alternate_greetings",array)
        val root=JSONObject().put("spec","chara_card_v3").put("data",data)
        val result=CharacterCards.read(root.toString().toByteArray())
        assertTrue(result is CharacterCardResult.Rejected)
        assertTrue((result as CharacterCardResult.Rejected).reason.contains("备选开场白"))
    }

    @Test fun readsPngEmbeddedV2Card() {
        val result=CardPng.decodeCard(png("chara" to v2()))
        assertTrue(result is CharacterCardResult.Success)
        assertEquals("阿岚",(result as CharacterCardResult.Success).card.name)
    }

    @Test fun prefersCcv3OverChara() {
        val result=CardPng.decodeCard(png("chara" to v2(),"ccv3" to v3()))
        assertTrue(result is CharacterCardResult.Success)
        assertEquals("v3",(result as CharacterCardResult.Success).card.spec)
    }

    @Test fun rejectsPngWithoutCardOrWithBrokenBase64() {
        val noCard=CardPng.decodeCard(png("Title" to "hello".toByteArray()))
        assertTrue(noCard is CharacterCardResult.Rejected)
        assertTrue((noCard as CharacterCardResult.Rejected).reason.contains("chara"))
        val broken=CardPng.decodeCard(chunk("tEXt","chara".toByteArray(Charsets.ISO_8859_1)+0+"!!!not base64!!!".toByteArray()))
        assertTrue(broken is CharacterCardResult.Rejected)
        assertTrue(CardPng.decodeCard("plain json".toByteArray()) is CharacterCardResult.Rejected)
    }

    @Test fun rejectsOversizedPromptInsteadOfTruncating() {
        val result=CharacterCards.read(v2(description="字".repeat(CharacterCards.MAX_PROMPT+1)))
        assertTrue(result is CharacterCardResult.Rejected)
        assertTrue((result as CharacterCardResult.Rejected).reason.contains("8000"))
    }

    @Test fun rejectsTooManyLoreEntries() {
        val lore=JSONArray()
        repeat(CharacterCards.MAX_LORE+1){lore.put(entry("第 $it 条"))}
        val result=CharacterCards.read(v2(lore=lore))
        assertTrue(result is CharacterCardResult.Rejected)
        assertTrue((result as CharacterCardResult.Rejected).reason.contains("64"))
    }

    @Test fun rejectsOversizedLoreContentAndTooManyKeywords() {
        val longEntry=CharacterCards.read(v2(lore=JSONArray().put(entry("字".repeat(CharacterCards.MAX_LORE_CONTENT+1)))))
        assertTrue(longEntry is CharacterCardResult.Rejected)
        val manyKeys=(1..CharacterCards.MAX_KEYWORDS+1).map {"k$it"}
        val keyEntry=CharacterCards.read(v2(lore=JSONArray().put(entry(keys=manyKeys))))
        assertTrue(keyEntry is CharacterCardResult.Rejected)
    }

    @Test fun rejectsMalformedAndEmptyCards() {
        assertTrue(CharacterCards.read("not json".toByteArray()) is CharacterCardResult.Rejected)
        assertTrue(CharacterCards.read(JSONObject().put("name","").toString().toByteArray()) is CharacterCardResult.Rejected)
        assertTrue(CharacterCards.read(JSONObject().put("name","空卡").toString().toByteArray()) is CharacterCardResult.Rejected)
        assertTrue(CharacterCards.read(ByteArray(CharacterCards.MAX_BYTES+1)) is CharacterCardResult.Rejected)
    }

    @Test fun rejectsInvalidUtf8() {
        val broken=byteArrayOf(0x7B,0xC3.toByte(),0x28,0x7D)
        assertTrue(CharacterCards.read(broken) is CharacterCardResult.Rejected)
    }
}
