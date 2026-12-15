package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.data.model.ConversationCard
import com.ai.assistance.operit.data.model.RoomPet
import com.ai.assistance.operit.data.model.PetCare
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.MessageState
import com.ai.assistance.operit.data.model.PlannerCalendar
import com.ai.assistance.operit.data.model.PlannerEntry
import com.ai.assistance.operit.data.model.PlannerRecords
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.RoleEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class PagePluginFocus(val roleId:String?, val roleName:String, val preview:String, val previewAt:Long?)
internal data class PagePluginRole(val id:String, val name:String, val initial:String, val accent:String,
    val hasChat:Boolean, val preview:String, val previewAt:Long?)
internal data class PagePluginItem(val kind:String, val title:String, val note:String, val timeText:String,
    val startsAt:Long, val completed:Boolean)
internal data class PagePluginNeed(val label:String, val value:Int)
internal data class PagePluginPet(val name:String, val needs:List<PagePluginNeed>, val lastCareAt:Long?)
internal data class PagePluginMessage(val from:String, val text:String, val at:Long, val truncated:Boolean)
internal data class PagePluginData(val today:LocalDate, val focus:PagePluginFocus, val roles:List<PagePluginRole>,
    val items:List<PagePluginItem>, val overdue:Int, val messages:List<PagePluginMessage>, val pet:PagePluginPet?)

/**
 * Builds the single JSON document every page plugin renders. Pages read these fields directly and never
 * guess missing data, so an empty list or a null pet is a real state the page must design for.
 */
internal object PagePluginSnapshot {
    const val SCHEMA=2
    const val MESSAGE_LIMIT=20
    const val MESSAGE_CHARS=500
    const val NOTE_CHARS=120
    private val CLOCK=DateTimeFormatter.ofPattern("HH:mm")

    fun data(now:Long, zone:ZoneId, roles:List<RoleEntity>, inbox:List<ConversationCard>,
             scope:RoleAccessScope?, chatId:String?, messages:List<MessageEntity>,
             planner:List<PlannerEntry>, pet:RoomPet?):PagePluginData {
        planner.forEach(PlannerRecords::validatePlanner)
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val cards=inbox.associateBy { it.roleId to it.spaceId }
        val roleList=roles.map { role ->
            val card=cards[role.id to role.spaceId]
            PagePluginRole(role.id, role.name, roleInitial(role.name), "#%06X".format(roleAvatarArgb(role.id) and 0xFFFFFF),
                card!=null, card?.preview.orEmpty(), card?.updatedAt)
        }
        // Focus means the conversation the user currently has open; without one the pages show their empty state.
        val focusRole=if(scope!=null&&chatId!=null) roles.firstOrNull { it.scope()==scope } else null
        val focus=if(focusRole==null) PagePluginFocus(null,"","",null) else {
            val card=cards[focusRole.id to focusRole.spaceId]
            PagePluginFocus(focusRole.id, focusRole.name, card?.preview.orEmpty(), card?.updatedAt)
        }
        val items=if(focusRole==null) emptyList() else PlannerCalendar.onDay(planner,today,zone).map { occurrence ->
            val entry=occurrence.entry
            val note=entry.note.trim()
            PagePluginItem(entry.kind, entry.title,
                if(note.length>NOTE_CHARS) note.take(NOTE_CHARS)+"…" else note,
                Instant.ofEpochMilli(occurrence.startsAt).atZone(ZoneId.of(entry.zoneId)).format(CLOCK),
                occurrence.startsAt, entry.completedAt!=null)
        }
        val overdue=if(focusRole==null) 0 else planner.count { entry ->
            val entryZone=ZoneId.of(entry.zoneId)
            entry.kind=="task"&&entry.completedAt==null&&
                Instant.ofEpochMilli(entry.startsAt).atZone(entryZone).toLocalDate()
                    .isBefore(Instant.ofEpochMilli(now).atZone(entryZone).toLocalDate())
        }
        val conversation=if(focusRole==null) emptyList() else messages.filter {
            it.chatId==chatId&&it.state==MessageState.COMPLETE&&it.content.isNotBlank()&&(it.kind=="user"||it.kind=="assistant")
        }
        val recent=conversation.takeLast(MESSAGE_LIMIT).map { message ->
            val text=message.content.trim()
            PagePluginMessage(if(message.kind=="user") "you" else "them", text.take(MESSAGE_CHARS), message.createdAt, text.length>MESSAGE_CHARS)
        }
        val petData=pet?.let { stored ->
            PagePluginPet(stored.name, PetCare.entries.map { PagePluginNeed(it.need,stored.value(it,now)) },
                maxOf(stored.fedAt,stored.bathedAt,stored.restedAt).takeIf { it>0L })
        }
        return PagePluginData(today,focus,roleList,items,overdue,recent,petData)
    }

    fun encode(data:PagePluginData):String {
        val root=JSONObject()
        root.put("schema",SCHEMA)
        root.put("today",data.today.toString())
        root.put("focus",JSONObject()
            .putNullable("roleId",data.focus.roleId)
            .put("roleName",data.focus.roleName)
            .put("preview",data.focus.preview)
            .putNullable("previewAt",data.focus.previewAt))
        root.put("planner",JSONObject()
            .put("items",JSONArray(data.items.map { item ->
                JSONObject().put("kind",item.kind).put("title",item.title).put("note",item.note)
                    .put("timeText",item.timeText).put("startsAt",item.startsAt).put("completed",item.completed)
            }))
            .put("overdueCount",data.overdue))
        root.put("roles",JSONArray(data.roles.map { role ->
            JSONObject().put("id",role.id).put("name",role.name).put("initial",role.initial).put("accent",role.accent)
                .put("hasChat",role.hasChat).put("preview",role.preview).putNullable("previewAt",role.previewAt)
        }))
        root.put("messages",JSONArray(data.messages.map { message ->
            JSONObject().put("from",message.from).put("text",message.text).put("at",message.at).put("truncated",message.truncated)
        }))
        root.put("pet",data.pet?.let { pet ->
            JSONObject().put("name",pet.name)
                .put("needs",JSONArray(pet.needs.map { need -> JSONObject().put("label",need.label).put("value",need.value) }))
                .putNullable("lastCareAt",pet.lastCareAt)
        } ?: JSONObject.NULL)
        return root.toString()
    }

    // 保留快照协议要求的字段，否则 JSONObject.put 会在接收 Kotlin null 时省略该键。
    private fun JSONObject.putNullable(key:String,value:Any?):JSONObject = if(value==null) put(key,JSONObject.NULL) else put(key,value)
}
