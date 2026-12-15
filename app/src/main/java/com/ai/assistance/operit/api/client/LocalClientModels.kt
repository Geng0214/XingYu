package com.ai.assistance.operit.api.client

import androidx.room.withTransaction
import com.ai.assistance.operit.api.chat.ModelGenerationGate
import com.ai.assistance.operit.api.chat.PrivateChatContextJson
import com.ai.assistance.operit.api.chat.PrivateTimeline
import com.ai.assistance.operit.api.chat.RequestContext
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.api.chat.llmprovider.ChatStreamEvent
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.ChatEntity
import com.ai.assistance.operit.data.model.Memories
import com.ai.assistance.operit.data.model.MemorySelection
import com.ai.assistance.operit.data.model.MessageEntity
import com.ai.assistance.operit.data.model.MessageState
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.model.PromptTurn
import com.ai.assistance.operit.data.model.RequestSnapshot
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.activeStates
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

/** chatId 仅标识模型绑定来源。即使选了私聊模型，沙盒也不查询消息。 */
internal data class ClientBinding(val role: RoleEntity, val config: ModelConfigData, val chatId: String?) {
    init {
        require(chatId != null || role.defaultConfigId == config.id)
    }
}

internal class ClientOptions(
    val binding: ClientBinding, val sync: Boolean, val persona: Boolean, val recall: Boolean = false
) {
    init {
        require(!sync || binding.chatId != null)
        require(!persona || !binding.role.isRaw())
        require(!recall || (binding.chatId != null && !binding.role.isRaw()))
    }
}

internal const val CLIENT_ROUNDS = 6

/** 历史只保留预览涉及的完整轮次和末条锚点。记忆单独授权，不从历史推断是否可发送。 */
internal data class ClientWindow(val visible: List<MessageEntity>, val last: MessageEntity?) {
    companion object {
        fun read(chat: ChatEntity, history: List<MessageEntity>): ClientWindow {
            if (history.any { it.state in activeStates }) ClientError.BUSY.fail()
            val timeline = PrivateTimeline(chat.id, history, PrivateChatContextJson.decode(chat.privateContextJson))
            val visible = timeline.window.takeLast(CLIENT_ROUNDS).flatMap { it.messages }.filter { it.content.isNotBlank() }
            return ClientWindow(visible, history.lastOrNull())
        }
    }
}

internal class ClientPlan(
    val options: ClientOptions,
    val window: ClientWindow?,
    request: ClientRequest.Chat,
    val memory: MemorySelection? = null
) {
    private val binding = options.binding
    private val role = binding.role
    val userText = request.turns.last().content
    val omitted = if (options.sync) request.turns.size - 1 else 0
    val snapshot: RequestSnapshot

    init {
        require(options.sync == (window != null))
        require(options.recall == (memory != null))
        require(request.turns.last().role == "user" && userText.isNotBlank() && userText.length <= 12_000)
        // 外部的历史、系统指令和助手发言不能冒充本机私聊。用户看到的每一条就是生成时的输入。
        val turns = buildList {
            if (options.persona) add(PromptTurn("system", "角色名称：${role.name}\n角色设定：${role.prompt}"))
            if (memory != null && memory.instruction.isNotEmpty()) add(PromptTurn("system", memory.instruction))
            if (window == null) {
                addAll(request.turns)
            } else {
                for (row in window.visible) {
                    if (row.chatId != binding.chatId || row.state != MessageState.COMPLETE ||
                        row.kind != "user" && row.kind != "assistant"
                    ) ClientError.CHANGED.fail()
                    add(PromptTurn(row.kind, row.content))
                }
                add(PromptTurn("user", userText))
            }
        }
        if (turns.any { it.images.isNotEmpty() || it.materials.isNotEmpty() }) ClientError.TEXT_ONLY.fail()
        if (turns.sumOf { it.content.length.toLong() } > RequestContext.TEXT_LIMIT) ClientError.LIMIT.fail()
        val id = UUID.randomUUID().toString()
        val thread = if (options.sync) requireNotNull(binding.chatId) else "sandbox:$id"
        snapshot = RequestSnapshot(id, thread, UUID.randomUUID().toString(), role, binding.config, turns,
            maxOutputTokens = request.maxTokens)
    }

    fun source(index: Int): String = when {
        options.persona && index == 0 -> "星语 · 角色人设"
        memory != null && memory.instruction.isNotEmpty() && index == (if (options.persona) 1 else 0) -> "星语 · 长期记忆"
        options.sync && index < snapshot.turns.lastIndex ->
            if (snapshot.turns[index].role == "user") "私聊 · 我" else "私聊 · ${role.name}"
        else -> when (snapshot.turns[index].role) {
            "system" -> "客户端 · 系统指令"
            "assistant" -> "客户端 · 助手"
            else -> "客户端 · 用户"
        }
    }

    fun messages(reply: String, now: Long): List<MessageEntity> {
        val last = requireNotNull(window).last
        val time = if (last == null) now else maxOf(now, Math.addExact(last.createdAt, 1L))
        return listOf(
            MessageEntity(UUID.randomUUID().toString(), snapshot.chatId, snapshot.requestId, "user",
                userText, MessageState.COMPLETE, time),
            MessageEntity(snapshot.assistantId, snapshot.chatId, snapshot.requestId, "assistant",
                reply, MessageState.COMPLETE, Math.addExact(time, 1L), bubbleStyle = role.effectiveReplyStyle())
        )
    }
}

/** 只注入普通模型服务。私聊的工具调度、自动总结、附件和脚本都不经过本入口。 */
internal class LocalClientModels(
    private val db: AppDatabase,
    private val credentials: Credentials,
    private val provider: AIService
) {
    suspend fun bindings(role: RoleEntity): List<ClientBinding> = db.withTransaction {
        if (db.dao().role(role.id) != role) ClientError.CHANGED.fail()
        val chat = db.dao().privateChat(role.id, role.spaceId)
        val bindings = mutableListOf<ClientBinding>()
        val default = role.defaultConfigId
        if (default != null && default != chat?.configId) {
            bindings.add(ClientBinding(role, db.dao().config(default) ?: ClientError.CHANGED.fail(), null))
        }
        if (chat != null) {
            bindings.add(ClientBinding(role, db.dao().config(chat.configId) ?: ClientError.CHANGED.fail(), chat.id))
        }
        bindings
    }

    private suspend fun current(options: ClientOptions): ClientWindow? {
        val (role, config, thread) = options.binding
        val dao = db.dao()
        if (dao.role(role.id) != role || dao.config(config.id) != config) ClientError.CHANGED.fail()
        if (thread == null) return null
        val chat = dao.chat(role.id, role.spaceId, thread) ?: ClientError.CHANGED.fail()
        if (chat.configId != config.id) ClientError.CHANGED.fail()
        if (!options.sync) return null
        return ClientWindow.read(chat, dao.history(role.id, role.spaceId, thread))
    }

    private suspend fun recall(options: ClientOptions, text: String): MemorySelection? {
        if (!options.recall) return null
        val role = options.binding.role
        val thread = requireNotNull(options.binding.chatId)
        val chat = db.dao().chat(role.id, role.spaceId, thread) ?: ClientError.CHANGED.fail()
        val limits = PrivateChatContextJson.decode(chat.privateContextJson).settings.memoryRecall
        // 只用客户端最后一条用户文字检索，避免沙盒请求读取任何私聊消息。
        return Memories.select(role.scope(), db.memories().read(role.id, role.spaceId), query = text, recall = limits)
    }

    private suspend fun verify(plan: ClientPlan) {
        if (current(plan.options) != plan.window || recall(plan.options, plan.userText) != plan.memory)
            ClientError.CHANGED.fail()
    }

    suspend fun prepare(options: ClientOptions, request: ClientRequest.Chat): ClientPlan = db.withTransaction {
        ClientPlan(options, current(options), request, recall(options, request.turns.last().content))
    }

    suspend fun generate(review: ClientState.Review, checkAccess: () -> Unit, onApproved: () -> Unit): String {
        review.awaitApproval()
        checkAccess()
        val plan = review.plan
        val request = plan.snapshot
        val config = request.config
        if (!ModelGenerationGate.acquire(request.requestId)) ClientError.BUSY.fail()
        try {
            onApproved()
            db.withTransaction {
                checkAccess()
                verify(plan)
            }
            checkAccess()
            val key = credentials.read(config.credentialRef, config.endpoint)
            checkAccess()
            val reply = readClientReply(provider, request, key, checkAccess)
            checkAccess()
            // 生成期间可能发生撤权、删聊或改绑。提交前再核对，不留下失败、取消或仅有用户消息的半轮。
            db.withTransaction {
                checkAccess()
                verify(plan)
                if (plan.options.sync) {
                    checkAccess()
                    db.dao().insertMessages(plan.messages(reply, System.currentTimeMillis()))
                }
                checkAccess()
            }
            checkAccess()
            return reply
        } finally {
            ModelGenerationGate.release(request.requestId)
        }
    }
}

internal suspend fun readClientReply(
    service: AIService, request: RequestSnapshot, key: String, checkAccess: () -> Unit
): String {
    require(request.tools.isEmpty())
    val text = StringBuilder()
    var ended = false
    try {
        service.sendEvents(request, key).collect { event ->
            currentCoroutineContext().ensureActive()
            checkAccess()
            if (ended) ClientError.MODEL.fail()
            when (event) {
                is ChatStreamEvent.Text -> {
                    if (event.value.length > 32_768 - text.length) ClientError.MODEL.fail()
                    text.append(event.value)
                }
                ChatStreamEvent.Reasoning -> Unit
                ChatStreamEvent.RoundEnd -> ended = true
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // 上游异常可能带有 URL、鉴权或响应正文，不能作为本机客户端的错误或日志。
        ClientError.MODEL.fail()
    }
    val result = text.toString()
    if (!ended || result.isBlank() || '\u0000' in result || !Charsets.UTF_8.newEncoder().canEncode(result) ||
        key in result || request.config.credentialRef in result
    ) ClientError.MODEL.fail()
    return result
}
