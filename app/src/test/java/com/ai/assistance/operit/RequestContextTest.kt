package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.RequestContext
import com.ai.assistance.operit.api.chat.llmprovider.OpenAiMessages
import com.ai.assistance.operit.data.model.*
import java.time.ZoneOffset
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class RequestContextTest {
    @Test fun modelMessagesKeepPresetOrderAndExpandDepthLoreMacros() {
        val role = RoleEntity("role", "星星", "角色是 {{char}}", replyStyle = "paragraph")
        val chat = ChatEntity("chat", role.id, "model", "私聊", createdAt = 0, openingMessage = "{{char}}来了")
        val history = listOf(
            MessageEntity("user", chat.id, "turn", "user", "到了吗", MessageState.COMPLETE, 1),
            MessageEntity("assistant", chat.id, "turn", "assistant", "到了", MessageState.COMPLETE, 2)
        )
        val entries = listOf(
            WorldbookEntry("before", role.id, role.spaceId, null, "出发", "{{user}}先到", "always", "", true, 1,
                extensions = """{"position":0}"""),
            WorldbookEntry("after", role.id, role.spaceId, null, "归来", "{{char}}等候", "always", "", true, 2,
                extensions = """{"position":1}"""),
            WorldbookEntry("depth", role.id, role.spaceId, null, "地点", "{{char}}在车站", "always", "", true, 3,
                extensions = """{"position":4,"depth":1,"role":"system"}""")
        )
        val presets = listOf(
            PresetEntry("start", role.id, role.spaceId, "前置预设", "询问地点", "before", 0, true),
            PresetEntry("end", role.id, role.spaceId, "后置预设", "用一句话", "after", 0, true)
        )
        val resolved = RequestContext.resolve(role.scope(), role, chat, history, "{{char}}在哪儿", entries,
            now = 0, deviceZone = ZoneOffset.UTC, random = Random(1), presets = presets)
        val messages = OpenAiMessages.encode(resolved.turns)
        val actual = (0 until messages.length()).map { index ->
            val message = messages.getJSONObject(index)
            message.getString("role") to message.getString("content")
        }
        val system = "\n\n【前置预设】\n询问地点\n\n【出发】\n我先到\n\n角色是 星星" +
            "\n\n当前角色空间的世界书设定：\n\n【归来】\n星星等候\n\n【后置预设】\n用一句话"
        assertEquals(listOf(
            "system" to system,
            "assistant" to "星星来了",
            "user" to "到了吗",
            "assistant" to "到了",
            "system" to "\n\n当前角色空间的世界书设定：\n\n【地点】\n星星在车站",
            "user" to "星星在哪儿"
        ), actual)
    }

    @Test fun fiftyAlternationsIncludeOnlyOwnCompleteTurnsAndFrozenOpening() {
        val roles=listOf(RoleEntity("A","same","persona-A"),RoleEntity("B","same","persona-B"))
        val chats=roles.map { ChatEntity("chat-"+it.id,it.id,"model","same",openingMessage="opening-"+it.id) }
        val histories=chats.map { chat -> (0..9).flatMap { i -> listOf(
            MessageEntity("u$i",chat.id,"req$i","user",chat.roleId+"-marker-"+i,MessageState.COMPLETE,i*2L),
            MessageEntity("a$i",chat.id,"req$i","assistant",chat.roleId+"-answer-"+i,MessageState.COMPLETE,i*2L+1)) } }
        repeat(50) { i ->
            val n=i%2;val other=1-n
            val role=roles[n].copy(openingMessage="new-opening")
            val incomplete=listOf(MessageEntity("bad-u",chats[n].id,"bad","user","cancelled-input",MessageState.COMPLETE,90),
                MessageEntity("bad-a",chats[n].id,"bad","assistant","cancelled-answer",MessageState.CANCELLED,91))
            val turns=RequestContext.build(role.scope(),role,chats[n],histories[n]+incomplete,"probe")
            assertEquals(23,turns.size)
            assertTrue(turns.first().content.startsWith("persona-"+role.id))
            assertEquals("opening-"+role.id,turns[1].content)
            assertFalse(turns.any { it.content.contains(roles[other].id+"-") || it.content.contains("cancelled") || it.content=="new-opening" })
            repeat(10) { marker -> assertTrue(turns.any { it.content==role.id+"-marker-"+marker }) }
            listOf(
                { RequestContext.build(roles[other].scope(),role,chats[n],histories[n],"probe") },
                { RequestContext.build(role.scope(),role,chats[other],histories[other],"probe") },
                { RequestContext.build(role.scope(),role,chats[n],histories[n]+histories[other],"probe") }
            ).forEach { call -> try { call();fail("Wrong ownership accepted") } catch(e:ChatFailure) { assertEquals("ACCESS",e.code) } }
        }
    }
}
