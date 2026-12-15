package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.ConversationCard
import com.ai.assistance.operit.data.model.RoomPet
import com.ai.assistance.operit.data.model.CatBreed
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.MessageState
import com.ai.assistance.operit.data.model.PlannerEntry
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.ui.main.PagePluginSnapshot
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class PagePluginSnapshotTest {
    private val zone=ZoneId.of("Asia/Shanghai")
    // 2026-10-02 12:00 in the device zone.
    private val now=Instant.parse("2026-10-02T04:00:00Z").toEpochMilli()
    private fun role(id:String,name:String)=RoleEntity(id,name,"设定",spaceId="space-$id")
    private fun card(role:RoleEntity,preview:String?)=
        ConversationCard("chat-${role.id}",role.id,role.spaceId,role.name,"标题",preview,now-1_000,now-2_000,false)
    private fun message(id:String,kind:String,content:String,chatId:String="chat-role-a",
                         state:MessageState=MessageState.COMPLETE,createdAt:Long=now)=
        MessageEntity(id,chatId,"request-$id",kind,content,state,createdAt)
    private fun entry(id:String,kind:String,title:String,note:String,start:String,completedAt:Long?=null)=
        PlannerEntry(id,"role-a","space-role-a",kind,title,note,Instant.parse(start).toEpochMilli(),null,
            "Asia/Shanghai",completedAt,null,false)

    @Test fun openConversationProjectsFocusItemsMessagesAndPet() {
        val focus=role("role-a","初见")
        val other=role("role-b","阿澈")
        val data=PagePluginSnapshot.data(now,zone,listOf(focus,other),listOf(card(focus,"在吗")),
            focus.scope(),"chat-role-a",
            listOf(message("m1","user","你好"),message("m2","assistant","在的"),message("m3","system","忽略"),
                message("m4","assistant","未完成",state=MessageState.GENERATING),message("m5","assistant","别的对话",chatId="chat-role-b")),
            listOf(entry("e1","event","散步","带上围巾","2026-10-02T09:00:00Z")),
            RoomPet(name = "团子", adoptedAt = now-1_000, breed = CatBreed.CLOUD))
        val json=JSONObject(PagePluginSnapshot.encode(data))
        assertEquals(2,json.getInt("schema"))
        assertEquals("2026-10-02",json.getString("today"))
        val focusJson=json.getJSONObject("focus")
        assertEquals("role-a",focusJson.getString("roleId"))
        assertEquals("初见",focusJson.getString("roleName"))
        assertEquals("在吗",focusJson.getString("preview"))
        assertEquals(now-1_000,focusJson.getLong("previewAt"))
        val planner=json.getJSONObject("planner")
        val item=planner.getJSONArray("items").getJSONObject(0)
        assertEquals("event",item.getString("kind"))
        assertEquals("散步",item.getString("title"))
        assertEquals("带上围巾",item.getString("note"))
        assertEquals("17:00",item.getString("timeText"))
        assertFalse(item.getBoolean("completed"))
        assertEquals(0,planner.getInt("overdueCount"))
        val roles=json.getJSONArray("roles")
        assertEquals(2,roles.length())
        assertEquals("初",roles.getJSONObject(0).getString("initial"))
        assertTrue(roles.getJSONObject(0).getBoolean("hasChat"))
        assertTrue(roles.getJSONObject(0).getString("accent").matches(Regex("#[0-9A-F]{6}")))
        assertFalse(roles.getJSONObject(1).getBoolean("hasChat"))
        assertEquals("",roles.getJSONObject(1).getString("preview"))
        assertTrue(roles.getJSONObject(1).isNull("previewAt"))
        val messages=json.getJSONArray("messages")
        assertEquals(2,messages.length())
        assertEquals("you",messages.getJSONObject(0).getString("from"))
        assertEquals("them",messages.getJSONObject(1).getString("from"))
        val pet=json.getJSONObject("pet")
        assertEquals("团子",pet.getString("name"))
        assertFalse(pet.has("stage"))
        assertEquals(3,pet.getJSONArray("needs").length())
        assertTrue(pet.isNull("lastCareAt"))
        assertFalse(pet.has("lastCareBy"))
    }

    @Test fun longMessagesAndNotesAreCappedAndMarked() {
        val focus=role("role-a","初见")
        val long="字".repeat(PagePluginSnapshot.MESSAGE_CHARS+50)
        val data=PagePluginSnapshot.data(now,zone,listOf(focus),listOf(card(focus,"在吗")),focus.scope(),"chat-role-a",
            listOf(message("m1","assistant",long)),
            listOf(entry("e1","event","散步","注".repeat(PagePluginSnapshot.NOTE_CHARS+10),"2026-10-02T09:00:00Z")),null)
        val json=JSONObject(PagePluginSnapshot.encode(data))
        val message=json.getJSONArray("messages").getJSONObject(0)
        assertEquals(PagePluginSnapshot.MESSAGE_CHARS,message.getString("text").length)
        assertTrue(message.getBoolean("truncated"))
        val note=json.getJSONObject("planner").getJSONArray("items").getJSONObject(0).getString("note")
        assertEquals(PagePluginSnapshot.NOTE_CHARS+1,note.length)
        assertTrue(note.endsWith("…"))
    }

    @Test fun overdueCountsOnlyUnfinishedTasksStartedBeforeToday() {
        val focus=role("role-a","初见")
        val data=PagePluginSnapshot.data(now,zone,listOf(focus),listOf(card(focus,"在吗")),focus.scope(),"chat-role-a",
            emptyList(),listOf(
                entry("t1","task","昨天没做完","","2026-10-01T04:00:00Z"),
                entry("t2","task","今天要做","","2026-10-02T04:00:00Z"),
                entry("t3","task","昨天已完成","","2026-10-01T04:00:00Z",completedAt=now),
                entry("e1","event","昨天的事件","","2026-10-01T04:00:00Z")),null)
        assertEquals(1,data.overdue)
    }

    @Test fun withoutOpenConversationTheDocumentStaysValidAndEmpty() {
        val data=PagePluginSnapshot.data(now,zone,listOf(role("role-a","初见")),emptyList(),null,null,emptyList(),emptyList(),null)
        val json=JSONObject(PagePluginSnapshot.encode(data))
        assertEquals("2026-10-02",json.getString("today"))
        assertTrue(json.getJSONObject("focus").isNull("roleId"))
        assertEquals(0,json.getJSONObject("planner").getJSONArray("items").length())
        assertEquals(0,json.getJSONObject("planner").getInt("overdueCount"))
        assertEquals(0,json.getJSONArray("messages").length())
        assertTrue(json.isNull("pet"))
        assertEquals(1,json.getJSONArray("roles").length())
    }
}
