package com.ai.assistance.operit.data.db

import androidx.room.withTransaction
import com.ai.assistance.operit.api.chat.RequestContext
import com.ai.assistance.operit.api.chat.RoomRequestStore
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.proactive.ContactOptions
import com.ai.assistance.operit.proactive.ContactReplyFormat
import com.ai.assistance.operit.proactive.ContactSurface
import java.time.ZoneId
import java.util.UUID

class ProactiveRepository(private val db:AppDatabase) {
    // null 只表示用户确认新建私聊。过期或跨角色的现有 ID 必须拒绝，不能改变授权目标。
    suspend fun save(scope:RoleAccessScope,enabled:Boolean,chatId:String?,configId:String,quietStart:Int,quietEnd:Int,
        intervalHours:Int,dailyLimit:Int,expectedVersion:Long?):ProactiveRoleSetting=db.withTransaction {
        val role=db.dao().role(scope.roleId)?.takeIf {it.spaceId==scope.spaceId}?:throw ChatFailure("ACCESS")
        if(role.isRaw())throw ChatFailure("PROACTIVE_CONFIG")
        val config=db.dao().config(configId)?:throw ChatFailure("PROACTIVE_CONFIG")
        val old=db.proactive().setting(scope.roleId,scope.spaceId)
        if(expectedVersion!=old?.version)throw ChatFailure("PROACTIVE_CONFIG")
        val chat = if (chatId == null) {
            if (!enabled || old != null || db.dao().privateChat(scope.roleId, scope.spaceId) != null)
                throw ChatFailure("PROACTIVE_CONFIG")
            RoleRepository(db).createChat(scope, config.id)
        } else {
            db.dao().chat(scope.roleId,scope.spaceId,chatId) ?: throw ChatFailure("ACCESS")
        }
        val now=System.currentTimeMillis()
        // 重新开启不能抹掉已消耗的联系间隔。提高间隔时也要约束上一次已发起的请求。
        val lastAttempt = db.openHelper.readableDatabase.query(
            "SELECT MAX(createdAt) FROM proactive_requests WHERE roleId=? AND spaceId=?",
            arrayOf(scope.roleId, scope.spaceId)
        ).use { cursor ->
            check(cursor.moveToFirst())
            if (cursor.isNull(0)) null else cursor.getLong(0)
        }
        if (intervalHours !in ProactiveMessages.intervals) throw ChatFailure("PROACTIVE_CONFIG")
        val next = maxOf(now, old?.nextEligibleAt ?: 0L,
            if (lastAttempt == null) 0L else ProactiveMessages.nextEligibleAt(lastAttempt, intervalHours))
        val setting=ProactiveRoleSetting(role.id,role.spaceId,enabled,chat.id,config.id,quietStart,quietEnd,intervalHours,dailyLimit,
            nextEligibleAt=next,
            version=(old?.version?:0)+1,updatedAt=now)
        try {ProactiveMessages.validate(setting)}catch(_:IllegalArgumentException){throw ChatFailure("PROACTIVE_CONFIG")}
        db.proactive().saveSetting(setting)
        setting
    }

    suspend fun setEnabled(scope:RoleAccessScope,enabled:Boolean):ProactiveRoleSetting=db.withTransaction {
        val old=db.proactive().setting(scope.roleId,scope.spaceId)?:throw ChatFailure("PROACTIVE_CONFIG")
        save(scope,enabled,old.chatId,old.configId,old.quietStartMinute,old.quietEndMinute,old.minIntervalHours,old.dailyLimit,old.version)
    }

    internal data class Prepared(
        val snapshot: RequestSnapshot,
        val request: ProactiveRequestEntity,
        val setting: ProactiveRoleSetting,
        val reserved: ProactiveRoleSetting,
        val options: ContactOptions
    )

    internal suspend fun prepare(
        setting: ProactiveRoleSetting, globalDailyLimit: Int, now: Long, zone: ZoneId,
        surface: ContactSurface, options: ContactOptions,
        core: CoreSnapshot? = null, authorized: (ModelConfigData) -> Boolean
    ): Prepared = db.withTransaction {
        val current=db.proactive().setting(setting.roleId,setting.spaceId)?:throw ChatFailure("PROACTIVE_CONFIG")
        if(current!=setting)throw ChatFailure("PROACTIVE_CONFIG")
        val dayKey=ProactiveMessages.dayKey(now,zone)
        val counts=ProactiveCounts(db.proactive().roleDayCount(setting.roleId,setting.spaceId,dayKey))
        if(!ProactiveMessages.eligible(setting,counts,db.proactive().globalDayCount(dayKey),globalDailyLimit,now,zone))throw ChatFailure("PROACTIVE_LIMIT")
        val role=db.dao().role(setting.roleId)?.takeIf {it.spaceId==setting.spaceId&&!it.isRaw()}?:throw ChatFailure("PROACTIVE_CONFIG")
        val chat=db.dao().chat(setting.roleId,setting.spaceId,setting.chatId)?:throw ChatFailure("PROACTIVE_CONFIG")
        val config=db.dao().config(setting.configId)?:throw ChatFailure("PROACTIVE_CONFIG")
        if (!authorized(config)) throw ChatFailure("PROACTIVE_DISABLED")
        // 前台检查只读最近活动时间。达到空闲时长以后才装载聊天历史。
        val lastMessageAt = db.proactive().lastContactMessage(role.id, role.spaceId, chat.id)
        if (now < options.readyAt(setting, surface, lastMessageAt)) throw ChatFailure("PROACTIVE_LIMIT")
        val history=db.dao().history(setting.roleId,setting.spaceId,setting.chatId)
        val trigger = ContactReplyFormat.prompt(options.roleChooses, setting.minIntervalHours, firstContact = lastMessageAt == null)
        val scope=role.scope()
        // includeVisuals 单独使用仍会带上历史文件正文。主动联系只读取文字记录，不读附件表。
        val resolved=RequestContext.resolve(scope,db.chatIdentity(role),chat,history,trigger,db.worldbook().read(scope.roleId,scope.spaceId),
            db.relationships().read(scope.roleId,scope.spaceId), includeVisuals=false,
            memories=db.memories().read(scope.roleId,scope.spaceId),environmentProfile=db.environment().profile(scope.roleId,scope.spaceId),now=now,deviceZone=zone,
            plannerEntries=db.planner().readPlanner(scope.roleId,scope.spaceId),cycleRecords=db.planner().readCycles(scope.roleId,scope.spaceId),coreSnapshot=core)
        val requestId=UUID.randomUUID().toString();val assistantId=UUID.randomUUID().toString()
        val snapshot=RequestSnapshot(requestId,chat.id,assistantId,role.copy(),config.copy(),resolved.turns.toList(),scope,emptyList(),resolved.worldbook,
            resolved.relationships,resolved.memories,resolved.environment,resolved.planner,ProactiveMessages.MAX_OUTPUT_TOKENS)
        val dueAt=setting.nextEligibleAt
        val nextAt=ProactiveMessages.nextEligibleAt(now,setting.minIntervalHours)
        if(db.proactive().reserveWindow(scope.roleId,scope.spaceId,setting.version,nextAt,now)!=1)throw ChatFailure("PROACTIVE_CONFIG")
        val createdAt=maxOf(now,(history.maxOfOrNull {it.createdAt}?:0L)+1)
        db.dao().insertMessages(listOf(MessageEntity(assistantId,chat.id,requestId,"assistant","",MessageState.QUEUED,createdAt,bubbleStyle=role.effectiveReplyStyle())))
        val request=ProactiveRequestEntity(requestId,scope.roleId,scope.spaceId,chat.id,assistantId,config.id,config.version,dueAt,dayKey,createdAt=createdAt)
        db.proactive().insertRequest(request)
        Prepared(snapshot, request, setting, setting.copy(version=setting.version+1,nextEligibleAt=nextAt,updatedAt=now), options)
    }

    internal suspend fun canStart(prepared: Prepared, globalDailyLimit: Int, now: Long, zone: ZoneId): Boolean = db.withTransaction {
        val request = prepared.request
        val day = ProactiveMessages.dayKey(now, zone)
        val setting = prepared.setting
        // 本次占位已经计入当天次数。跨日或改限额时必须在联网前撤销占位。
        day == request.dayKey && now >= setting.nextEligibleAt &&
            !ProactiveMessages.quiet(now, zone, setting.quietStartMinute, setting.quietEndMinute) &&
            db.proactive().setting(request.roleId, request.spaceId) == prepared.reserved &&
            db.dao().config(request.configId) == prepared.snapshot.config &&
            db.proactive().globalDayCount(day) <= globalDailyLimit &&
            db.proactive().roleDayCount(request.roleId, request.spaceId, day) <= setting.dailyLimit
    }

    internal suspend fun discardBeforeNetwork(prepared:Prepared)=db.withTransaction {
        val request=prepared.request
        val removed=db.proactive().deletePendingRequest(request.requestId,request.roleId,request.spaceId,request.chatId,request.assistantId)
        if(removed==0)return@withTransaction
        if(db.dao().deleteActive(request.roleId,request.spaceId,request.chatId,request.requestId,request.assistantId)!=1)throw ChatFailure("STORAGE")
        db.proactive().releaseWindow(request.roleId,request.spaceId,prepared.reserved.version,prepared.reserved.nextEligibleAt,request.dueAt,prepared.setting.updatedAt)
    }

    internal suspend fun finish(
        prepared: Prepared, text: String, state: MessageState, error: String, first: Long, elapsed: Long
    ) = db.withTransaction {
        val request = prepared.request
        val finishedAt = maxOf(System.currentTimeMillis(), request.createdAt)
        val message = if (state == MessageState.COMPLETE) {
            val setting = prepared.reserved
            if (db.proactive().setting(request.roleId, request.spaceId) != setting ||
                db.dao().config(request.configId) != prepared.snapshot.config) throw ChatFailure("PROACTIVE_DISABLED")
            val reply = ContactReplyFormat.parse(text, prepared.options.roleChooses, setting.minIntervalHours, setting.updatedAt)
            if (prepared.options.roleChooses) {
                // 正文和下次时刻必须一起提交。旧回复不得覆盖用户在生成途中修改的设置。
                if (db.proactive().reserveWindow(request.roleId, request.spaceId, setting.version, reply.nextAt, finishedAt) != 1)
                    throw ChatFailure("PROACTIVE_CONFIG")
            }
            reply.message
        } else {
            require(state == MessageState.FAILED || state == MessageState.CANCELLED)
            if (prepared.options.roleChooses) "" else text
        }
        RoomRequestStore(db).complete(prepared.snapshot,message,state,error,first,elapsed)
        if(db.proactive().finish(request.requestId,request.roleId,request.spaceId,request.chatId,request.assistantId,state.name,error,false,finishedAt)!=1)throw ChatFailure("STORAGE")
        return@withTransaction message
    }
}
