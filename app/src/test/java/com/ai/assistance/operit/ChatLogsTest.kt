package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatLogsTest {
    private fun line(speaker:String,isUser:Boolean,text:String,date:String="2026-11-22T15@04@2396020"):String=
        JSONObject().put("name",speaker).put("is_user",isUser).put("is_system",false)
            .put("send_date",date).put("create_date",date).put("mes",text)
            .put("swipes",JSONArray()).put("swipe_id",0).toString()

    private fun file(vararg lines:String):ByteArray=lines.joinToString("\n").toByteArray()

    private fun meta():String=JSONObject().put("user_name","旅人").put("character_name","图书管理员").toString()

    @Test fun parsesStChatAndKeepsOrder() {
        val result=ChatLogs.parse(file(meta(),line("图书管理员",false,"欢迎。"),line("旅人",true,"有关于雨的诗吗？")))
        assertTrue(result is ChatLogResult.Success)
        val log=(result as ChatLogResult.Success).file
        assertEquals("旅人",log.userName)
        assertEquals("图书管理员",log.characterName)
        assertEquals(2,log.messages.size)
        assertFalse(log.messages[0].isUser)
        assertTrue(log.messages[1].isUser)
        assertEquals("有关于雨的诗吗？",log.messages[1].text)
    }

    @Test fun roundTripsSerializeAndParse() {
        val messages=listOf(
            ChatLogMessage("角色",false,"你好。",1700000000000L,emptyList()),
            ChatLogMessage("我",true,"在吗？",1700000001000L,emptyList()))
        val bytes=ChatLogs.serialize(ChatLogFile("我","角色",messages),1700000000000L)
        val result=ChatLogs.parse(bytes)
        assertTrue(result is ChatLogResult.Success)
        val log=(result as ChatLogResult.Success).file
        assertEquals(2,log.messages.size)
        assertEquals("你好。",log.messages[0].text)
        assertEquals(1700000000000L,log.messages[0].createdAt)
        assertEquals("角色",log.characterName)
    }

    @Test fun rejectsMalformedLinesAndLimits() {
        val noMeta=ChatLogs.parse(file(line("角色",false,"你好。")))
        assertTrue(noMeta is ChatLogResult.Rejected)
        assertTrue((noMeta as ChatLogResult.Rejected).reason.contains("user_name"))
        val systemRow=ChatLogs.parse(file(meta(),
            JSONObject().put("name","系统").put("is_user",false).put("is_system",true)
                .put("create_date","2026-11-22T15@04@2396020").put("mes","系统提示").toString()))
        assertTrue(systemRow is ChatLogResult.Rejected)
        assertTrue((systemRow as ChatLogResult.Rejected).reason.contains("系统消息"))
        val badDate=ChatLogs.parse(file(meta(),line("角色",false,"你好。",date="2026年11月22日")))
        assertTrue(badDate is ChatLogResult.Rejected)
        assertTrue((badDate as ChatLogResult.Rejected).reason.contains("日期"))
        val longText=ChatLogs.parse(file(meta(),line("角色",false,"字".repeat(ChatLogs.MAX_TEXT+1))))
        assertTrue(longText is ChatLogResult.Rejected)
        assertTrue(ChatLogs.parse("".toByteArray()) is ChatLogResult.Rejected)
    }
}
