package com.ai.assistance.operit.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** 导入卡的无损原始数据；拍平 prompt 是运行时接口，这张表是导出与 V3 字段的唯一事实来源。 */
@Entity(tableName="role_card_meta",indices=[Index(value=["roleId","spaceId"])])
data class RoleCardMeta(@PrimaryKey val roleId:String,val spaceId:String,val spec:String,val rawJson:String,val version:Long=1,val importedAt:Long)

data class CharacterCardLore(val title:String,val content:String,val keywords:List<String>,val priority:Int,val extensions:String="{}")

data class CharacterCard(
    val name:String,
    val prompt:String,
    val openingMessage:String,
    val lore:List<CharacterCardLore>,
    val ignoredFields:Int,
    val alternateGreetings:List<String>,
    val spec:String,
    val description:String,
    val personality:String,
    val scenario:String,
    val systemPrompt:String,
    val mesExample:String,
    val postHistory:String,
    val rawJson:String
)

sealed interface CharacterCardResult {
    data class Success(val card:CharacterCard):CharacterCardResult
    data class Rejected(val reason:String):CharacterCardResult
}

/** SillyTavern 角色卡（V1 平铺 / V2 data 节点 / V3 data 节点）。超限一律拒绝，不截断。 */
object CharacterCards {
    const val MAX_BYTES=1024*1024
    const val MAX_NAME=40
    const val MAX_PROMPT=8000
    const val MAX_OPENING=8000
    const val MAX_LORE=64
    const val MAX_LORE_CONTENT=4000
    const val MAX_KEYWORDS=20
    const val MAX_KEYWORD=80
    const val MAX_ALTERNATES=8
    private val rootFields=setOf("spec","spec_version","data","name","description","personality","scenario","first_mes","mes_example","system_prompt","post_history_instructions","alternate_greetings","character_book","avatar","create_date","creator","creator_notes","tags","extensions",
        "nickname","creator_notes_multilingual","source","assets","group_only_greetings","creation_date","modification_date")

    fun read(bytes:ByteArray):CharacterCardResult {
        if(bytes.size>MAX_BYTES)return CharacterCardResult.Rejected("文件超过 1 MB")
        val text=try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch(_:Exception){return CharacterCardResult.Rejected("文件不是 UTF-8 文本")}
        try {StrictJson(text).validate()} catch(_:Exception){return CharacterCardResult.Rejected("JSON 格式不合法")}
        val root=try {JSONObject(text)} catch(_:Exception){return CharacterCardResult.Rejected("JSON 根节点不是对象")}
        val specVersion=when(root.optString("spec")) {
            "chara_card_v3"->"v3"
            "chara_card_v2"->"v2"
            else->if(root.optJSONObject("data")!=null)"v2" else "v1"
        }
        val data=if(specVersion!="v1")root.optJSONObject("data")?:return CharacterCardResult.Rejected("缺少 data 节点") else root
        val name=data.optString("name").trim()
        if(name.isEmpty())return CharacterCardResult.Rejected("缺少角色名")
        if(name.length>MAX_NAME)return CharacterCardResult.Rejected("角色名 ${name.length} 字，超出 $MAX_NAME 字上限")
        val sectionTexts=mapOf(
            "description" to data.optString("description").trim(),
            "personality" to data.optString("personality").trim(),
            "scenario" to data.optString("scenario").trim(),
            "system_prompt" to data.optString("system_prompt").trim(),
            "mes_example" to data.optString("mes_example").trim())
        val sections=buildList {
            fun add(title:String,value:String) {if(value.isNotEmpty())add("【$title】\n$value")}
            add("角色描述",sectionTexts["description"].orEmpty())
            add("性格",sectionTexts["personality"].orEmpty())
            add("场景",sectionTexts["scenario"].orEmpty())
            add("系统提示",sectionTexts["system_prompt"].orEmpty())
            add("对话示例",sectionTexts["mes_example"].orEmpty())
        }
        // 拍平 prompt 是既有运行时接口；post_history_instructions 是「历史之后指令」，不混入系统段。
        val prompt=sections.joinToString("\n\n")
        if(prompt.isBlank())return CharacterCardResult.Rejected("角色卡没有可导入的人设内容")
        if(prompt.length>MAX_PROMPT)return CharacterCardResult.Rejected("人设 ${prompt.length} 字，超出 $MAX_PROMPT 字上限")
        val opening=data.optString("first_mes")
        if(opening.length>MAX_OPENING)return CharacterCardResult.Rejected("开场白 ${opening.length} 字，超出 $MAX_OPENING 字上限")
        val alternateRoot=data.optJSONArray("alternate_greetings")?:JSONArray()
        if(alternateRoot.length()>MAX_ALTERNATES)return CharacterCardResult.Rejected("备选开场白 ${alternateRoot.length()} 条，超出 $MAX_ALTERNATES 条上限")
        val alternates=buildList {
            for(i in 0 until alternateRoot.length()) {
                val value=alternateRoot.optString(i).trim()
                if(value.isNotEmpty()) {
                    if(value.length>MAX_OPENING)return CharacterCardResult.Rejected("备选开场白第 ${i+1} 条超出 $MAX_OPENING 字上限")
                    add(value)
                }
            }
        }
        val entries=data.optJSONObject("character_book")?.optJSONArray("entries")?:JSONArray()
        if(entries.length()>MAX_LORE)return CharacterCardResult.Rejected("世界书 ${entries.length()} 条，超出 $MAX_LORE 条上限")
        val lore=mutableListOf<CharacterCardLore>()
        for(i in 0 until entries.length()) {
            val entry=entries.optJSONObject(i) ?: continue
            val content=entry.optString("content").trim()
            if(content.isEmpty())continue
            if(content.length>MAX_LORE_CONTENT)return CharacterCardResult.Rejected("世界书第 ${i+1} 条 ${content.length} 字，超出 $MAX_LORE_CONTENT 字上限")
            val keys=entry.optJSONArray("keys")
            val keywords=buildList {
                if(keys!=null)for(k in 0 until keys.length()) {
                    val value=keys.optString(k).trim()
                    if(value.isNotEmpty())add(value)
                }
            }
            if(keywords.size>MAX_KEYWORDS)return CharacterCardResult.Rejected("世界书第 ${i+1} 条有 ${keywords.size} 个关键词，超出 $MAX_KEYWORDS 个上限")
            if(keywords.any {it.length>MAX_KEYWORD})return CharacterCardResult.Rejected("世界书第 ${i+1} 条有关键词超过 $MAX_KEYWORD 字")
            val rawTitle=entry.optString("name").trim().ifEmpty {entry.optString("comment").trim()}
            val title=if(rawTitle.length in 1..80)rawTitle else content.take(20)
            // 规则字段统一并入 extensions（V2 在 extensions 内，V3 部分字段在条目级，条目级优先）；超限拒绝不截断。
            val rules=org.json.JSONObject()
            entry.optJSONObject("extensions")?.let {base->base.keys().forEach {k->rules.put(k,base.get(k))}}
            listOf("secondary_keys","selective","use_regex","case_sensitive","constant","position","depth","role","selectiveLogic","probability","useProbability","prevent_recursion","exclude_recursion")
                .forEach {k->if(entry.has(k))rules.put(k,entry.get(k))}
            val extensions=rules.toString()
            if(extensions.toByteArray(Charsets.UTF_8).size>WorldbookRules.MAX_JSON)return CharacterCardResult.Rejected("世界书第 ${i+1} 条规则超出 ${WorldbookRules.MAX_JSON} 字节上限")
            lore+=CharacterCardLore(title,content,keywords,entry.optInt("insertion_order",50).coerceIn(0,100),extensions)
        }
        val ignored=root.keys().asSequence().count {it !in rootFields}
        return CharacterCardResult.Success(CharacterCard(name,prompt,opening,lore,ignored,alternates,specVersion,
            sectionTexts["description"].orEmpty(),sectionTexts["personality"].orEmpty(),sectionTexts["scenario"].orEmpty(),
            sectionTexts["system_prompt"].orEmpty(),sectionTexts["mes_example"].orEmpty(),
            data.optString("post_history_instructions").trim(),data.toString()))
    }
}

/** PNG 载体解析：只走 chunk 结构取 tEXt 文本块，不解码图像像素，全部有界。 */
object CardPng {
    private val SIGNATURE=byteArrayOf(0x89.toByte(),0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A)
    private const val HEADER=8
    private const val CHUNK_HEADER=8
    private const val CHUNK_TRAILER=4
    private const val MAX_KEYWORD=79
    fun isPng(bytes:ByteArray):Boolean {
        if(bytes.size<HEADER)return false
        for(i in 0 until HEADER) {if(bytes[i]!=SIGNATURE[i])return false}
        return true
    }
    /** 返回 keyword→text（latin-1 原样字节转 ISO-8859-1 字符串），供 chara/ccv3 键取卡 JSON。 */
    fun textChunks(bytes:ByteArray):Map<String,String> {
        val result=mutableMapOf<String,String>()
        var offset=HEADER
        while(offset+CHUNK_HEADER+CHUNK_TRAILER<=bytes.size) {
            var length=0
            for(i in 0 until 4) {length=(length shl 8) or (bytes[offset+i].toInt() and 0xFF)}
            val type=String(bytes,offset+4,4,Charsets.ISO_8859_1)
            val dataStart=offset+CHUNK_HEADER
            if(length<0||dataStart+length+CHUNK_TRAILER>bytes.size)break
            if(type=="tEXt") {
                val data=java.util.Arrays.copyOfRange(bytes,dataStart,dataStart+length)
                val split=data.indexOf(0)
                if(split in 1..MAX_KEYWORD) {
                    val keyword=String(data,0,split,Charsets.ISO_8859_1)
                    val value=String(data,split+1,data.size-split-1,Charsets.ISO_8859_1)
                    if(keyword=="chara"||keyword=="ccv3")result[keyword]=value
                }
            }
            offset=dataStart+length+CHUNK_TRAILER
        }
        return result
    }
    /** PNG 卡入口：chara（V1/V2）或 ccv3（V3）键里的 Base64 JSON；两者都无或都解不开时给出拒绝原因。 */
    fun decodeCard(bytes:ByteArray):CharacterCardResult {
        if(!isPng(bytes))return CharacterCardResult.Rejected("不是 PNG 文件")
        val chunks=textChunks(bytes)
        val preferred=if(chunks.containsKey("ccv3"))"ccv3" else chunks.keys.firstOrNull() ?: return CharacterCardResult.Rejected("PNG 卡没有内嵌角色数据（tEXt 无 chara/ccv3）")
        val json=try {Base64.getDecoder().decode(chunks.getValue(preferred))} catch(_:Exception) {return CharacterCardResult.Rejected("PNG 卡内嵌数据不是合法 Base64")}
        return CharacterCards.read(json)
    }
}

private fun ByteArray.indexOf(value:Byte,start:Int=0):Int {
    for(i in start until size) {if(this[i]==value)return i}
    return -1
}
