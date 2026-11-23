package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.RequestContext
import com.ai.assistance.operit.data.model.*
import org.junit.Assert.*
import org.junit.Test

class PresetEntriesTest {
    private val role=RoleEntity("a","角色","基础人设",spaceId="space-a",replyStyle="paragraph")
    private val chat=ChatEntity("chat-a",role.id,"model","会话",0)
    private fun entry(id:String,title:String="预设 $id",content:String="内容 $id",position:String="after",sort:Int=0,enabled:Boolean=true)=
        PresetEntry(id,role.id,role.spaceId,title,content,position,sort,enabled)

    private fun resolve(entries:List<PresetEntry>,text:String="你好")=
        RequestContext.resolve(role.scope(),role,chat,emptyList(),text,emptyList(),presets=entries)

    @Test fun validateRejectsBlankOversizeAndBadPosition() {
        fun invalid(block:()->Unit){try{block();fail("invalid preset accepted")}catch(_:IllegalArgumentException){}}
        invalid{PresetEntries.validate("","内容","after",0)}
        invalid{PresetEntries.validate("标题","文".repeat(PresetEntries.CONTENT_LIMIT+1),"after",0)}
        invalid{PresetEntries.validate("标题","内容","middle",0)}
        invalid{PresetEntries.validate("标题","内容","after",PresetEntries.SORT_LIMIT+1)}
        invalid{PresetEntries.validate("标题","\u0000","after",0)}
        PresetEntries.validate("标题","内容","before",1000)
    }

    @Test fun presetsInjectBeforeAndAfterCharacterPromptInSortOrder() {
        val entries=listOf(entry("late",position="after",sort=9),entry("early",position="before",sort=1),
            entry("first",position="before",sort=0),entry("off",content="不注入",enabled=false))
        val result=resolve(entries);val system=result.systemInstruction
        assertTrue(system.contains("【预设 first】")&&system.contains("【预设 early】")&&system.contains("【预设 late】"))
        assertFalse(system.contains("不注入"))
        val first=system.indexOf("【预设 first】");val early=system.indexOf("【预设 early】")
        val base=system.indexOf("基础人设");val late=system.indexOf("【预设 late】")
        assertTrue(first<early&&early<base&&base<late)
    }

    @Test fun macrosInPresetContentResolveAtRequestTime() {
        val result=resolve(listOf(entry("macro",content="{{user}} 的称呼约定")))
        // role 未启用面具，{{user}} 解析为「我」；宏不在结果里残留。
        assertTrue(result.systemInstruction.contains("的称呼约定"))
        assertFalse(result.systemInstruction.contains("{{user}}"))
    }

    @Test fun rawModeSkipsPresetsAndDisabledEntries() {
        val raw=role.copy(conversationMode="raw")
        val result=RequestContext.resolve(raw.scope(),raw,chat,emptyList(),"你好",entries=emptyList(),presets=listOf(entry("p",content="不应出现")))
        assertFalse(result.systemInstruction.contains("不应出现"))
    }
}
