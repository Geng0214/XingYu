package com.ai.assistance.operit.api.chat

import com.ai.assistance.operit.api.chat.llmprovider.*
import com.ai.assistance.operit.core.tools.*
import com.ai.assistance.operit.core.tools.mcp.McpServiceProfile
import com.ai.assistance.operit.core.tools.mcp.McpToolOutput
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

data class ModelToolCall(val id:String,val name:String,val arguments:String) {
    fun json()=JSONObject().put("id",id).put("type","function").put("function",JSONObject().put("name",name).put("arguments",arguments))
}
sealed interface ModelRoundEvent {
    data class Text(val value:String):ModelRoundEvent
    data object Reasoning:ModelRoundEvent
    data class End(val calls:List<ModelToolCall>,val reasoning:String?=null):ModelRoundEvent
}
interface ModelRoundService {
    fun streamRound(request:RequestSnapshot,key:String,messages:JSONArray,tools:JSONArray):Flow<ModelRoundEvent>
}

/** Extends the existing text protocol only when the request holds explicitly granted tools. */
class ToolChatService(
    private val provider: ModelRoundService,
    private val modelName: suspend (ToolPermission) -> String,
    private val execute: suspend (ToolInvocation) -> McpToolOutput
) : AIService {
    /** 不公开服务别名的调用方使用固定编号。 */
    constructor(provider: ModelRoundService, execute: suspend (ToolInvocation) -> McpToolOutput) :
        this(provider, { alias(it) }, execute)

    companion object {
        private val FUNCTION_NAME = Regex("[A-Za-z0-9_-]{1,64}")
        fun alias(permission: ToolPermission): String = McpServiceProfile.privateName(permission)
    }

    private suspend fun bindTools(permissions: List<ToolPermission>): Map<String, ToolPermission> {
        val allowed = linkedMapOf<String, ToolPermission>()
        val originals = mutableSetOf<Pair<String, String>>()
        for (permission in permissions) {
            currentCoroutineContext().ensureActive()
            val name = modelName(permission)
            // 必须在发送第一轮之前拒绝歧义，避免同名工具覆盖其他服务已经冻结的授权。
            if (!FUNCTION_NAME.matches(name) || name in allowed ||
                !originals.add(permission.extensionId to permission.definition.name)
            ) throw ToolFailure("MCP_ALIAS")
            allowed[name] = permission
        }
        return allowed
    }

    override fun sendMessage(request:RequestSnapshot,key:String):Flow<String> =flow {
        sendEvents(request,key).collect {if(it is ChatStreamEvent.Text)emit(it.value)}
    }
    override fun sendEvents(request:RequestSnapshot,key:String):Flow<ChatStreamEvent> =flow {
        if(request.role.isRaw()&&request.tools.isNotEmpty())throw ChatFailure("ACCESS")
        // Private role grants do not authorize group or game/story tool calls.
        if((request.group!=null||request.play!=null)&&request.tools.isNotEmpty())throw ChatFailure("ACCESS")
        val owner=ToolRequestOwner(request.scope,request.chatId,request.requestId,request.assistantId)
        // 同一次请求的所有模型轮次共用一份映射，审批和执行只使用最初的权限对象。
        val allowed = bindTools(request.tools)
        val tools=JSONArray().apply {allowed.forEach { (name,p)->put(JSONObject().put("type","function").put("function",
            JSONObject().put("name",name).put("description",p.definition.name+"\n"+p.definition.description).put("parameters",JSONObject(p.definition.inputSchema))))}}
        val messages=OpenAiMessages.encode(request.turns)
        val used=mutableSetOf<String>()
        var totalText=0
        while(true) {
            currentCoroutineContext().ensureActive()
            OpenAiMessages.checkSize(messages,tools)
            val text=StringBuilder()
            var terminal:ModelRoundEvent.End?=null
            provider.streamRound(request,key,messages,tools).collect {event->
                currentCoroutineContext().ensureActive()
                if(terminal!=null)throw ChatFailure("PROTOCOL")
                when(event) {
                    is ModelRoundEvent.Text->{totalText+=event.value.length;if(totalText>131072)throw ChatFailure("OUTPUT_LIMIT");text.append(event.value);emit(ChatStreamEvent.Text(event.value))}
                    is ModelRoundEvent.Reasoning->emit(ChatStreamEvent.Reasoning)
                    is ModelRoundEvent.End->terminal=event
                }
            }
            val end=terminal?:throw ChatFailure("TRUNCATED")
            emit(ChatStreamEvent.RoundEnd)
            if(end.calls.isEmpty()){if(text.isEmpty())throw ChatFailure("EMPTY");return@flow}
            if(allowed.isEmpty())throw ChatFailure("TOOLS_DISABLED")
            if(used.size+end.calls.size>ToolDispatcher.MAX_CALLS)throw ToolFailure("CALL_LIMIT")
            // Validate the entire batch before any external action, including duplicated IDs across rounds.
            val batch=mutableSetOf<String>()
            end.calls.forEach {call->
                if(call.id.isBlank()||call.id.length>128||call.id.any {it.isISOControl()}||call.id in used||!batch.add(call.id))throw ToolFailure("DUPLICATE")
                if(call.name !in allowed)throw ToolFailure("ACCESS")
                try {require(call.arguments.toByteArray().size<=65536);StrictJson(call.arguments).validate();JSONObject(call.arguments)}
                catch(_:Exception){throw ToolFailure("ARGUMENTS")}
            }
            messages.put(JSONObject().put("role","assistant").put("content",if(text.isEmpty())JSONObject.NULL else text.toString())
                .put("tool_calls",JSONArray().apply {end.calls.forEach {put(it.json())}})
                .apply {end.reasoning?.let {put("reasoning_content",it)}})
            for(call in end.calls) {
                currentCoroutineContext().ensureActive()
                used+=call.id
                val output=execute(ToolInvocation(owner,allowed.getValue(call.name),call.id,call.arguments))
                currentCoroutineContext().ensureActive()
                messages.put(JSONObject().put("role","tool").put("tool_call_id",call.id).put("content",output.json))
            }
            if(text.isNotEmpty()) {totalText+=2;if(totalText>131072)throw ChatFailure("OUTPUT_LIMIT");emit(ChatStreamEvent.Text("\n\n"))}
        }
    }
}
