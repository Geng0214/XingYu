package com.ai.assistance.operit.api.chat

import androidx.room.withTransaction
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.MemoryRepository
import com.ai.assistance.operit.data.db.RoleRepository
import com.ai.assistance.operit.data.model.*
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 会话状态跟随 chats 的所有权与生命周期，和长期记忆使用同一个加密数据库、同一个事务。 */
class PrivateChatContexts(private val db: AppDatabase) {
    private val roles = RoleRepository(db)

    suspend fun read(scope: RoleAccessScope, chatId: String): PrivateChatContext =
        PrivateChatContextJson.decode(roles.requireChat(scope, chatId).privateContextJson)

    private fun write(scope: RoleAccessScope, chatId: String, context: PrivateChatContext) {
        val sql = """UPDATE chats SET privateContextJson=? WHERE id=? AND roleId=?
            AND EXISTS (SELECT 1 FROM roles r WHERE r.id=chats.roleId AND r.spaceId=?)"""
        db.openHelper.writableDatabase.compileStatement(sql).use { statement ->
            statement.bindString(1, PrivateChatContextJson.encode(context))
            statement.bindString(2, chatId)
            statement.bindString(3, scope.roleId)
            statement.bindString(4, scope.spaceId)
            if (statement.executeUpdateDelete() != 1) throw ChatFailure("ACCESS")
        }
    }

    // 与来源消息的删除共用外层事务。待添加项不能在来源被删除后变为正式记忆。
    suspend fun removeSources(scope: RoleAccessScope, chatId: String, messageIds: Collection<String>) = db.withTransaction {
        val current = read(scope, chatId)
        val removed = messageIds.toSet()
        val retained = current.pending.filterNot { it.userId in removed || it.assistantId in removed }
        val through = current.through
        // 同毫秒的消息恢复后按新 ID 排序，游标必须锚定到一条仍存在的用户消息。
        val boundary = if (through != null && through.userId in removed) {
            db.dao().history(scope.roleId, scope.spaceId, chatId).lastOrNull {
                it.kind == "user" && it.state == MessageState.COMPLETE && it.id !in removed && !through.precedes(it)
            }?.let { SummaryPosition(it.createdAt, it.id) }
        } else through
        if (retained.size != current.pending.size || boundary != through) {
            write(scope, chatId, current.copy(through = boundary, pending = retained))
        }
    }

    private suspend fun config(scope: RoleAccessScope, chatId: String): ModelConfigData {
        val chat = roles.requireChat(scope, chatId)
        return db.dao().config(chat.configId) ?: throw ChatFailure("MODEL_CONFIG_CHANGED")
    }

    private suspend fun load(scope: RoleAccessScope, chatId: String, context: PrivateChatContext): Pair<ChatContextView, PrivateTimeline> {
        val role = roles.requireRole(scope)
        val config = config(scope, chatId)
        val history = db.dao().history(scope.roleId, scope.spaceId, chatId)
        val timeline = PrivateTimeline(chatId, history, context)
        return ChatContextView(role, chatId, config, context, timeline.unsummarized.size, timeline.manualRounds) to timeline
    }

    suspend fun view(scope: RoleAccessScope, chatId: String): ChatContextView = db.withTransaction {
        load(scope, chatId, read(scope, chatId)).first
    }

    suspend fun save(
        expected: ChatContextView,
        settings: ChatContextSettings,
        retained: List<PendingChatMemory>,
        checkAccess: () -> Unit
    ): ChatContextView = db.withTransaction {
        checkAccess()
        val scope = expected.role.scope()
        val current = read(scope, expected.chatId)
        if (current != expected.context || roles.requireRole(scope) != expected.role) throw ChatFailure("MEMORY_CHANGED")
        if (config(scope, expected.chatId) != expected.config) throw ChatFailure("MODEL_CONFIG_CHANGED")
        if (settings.problem() != null || retained != current.pending.filter { it in retained }) throw ChatFailure("INPUT")
        if (settings.mode != ChatContextMode.MIXED && retained.isNotEmpty()) throw ChatFailure("CONTEXT_PENDING")
        val model = if (settings.automatic) SummaryModel(expected.config) else null
        val next = current.copy(settings = settings, pending = retained.toList(), authorizedModel = model)
        write(scope, expected.chatId, next)
        val updated = load(scope, expected.chatId, next).first
        checkAccess()
        updated
    }

    /** 私聊内确认的单轮提炼在此分流。手工管理长期记忆仍走原来的记忆库。 */
    suspend fun confirmExtraction(
        frozen: FrozenMemoryExtraction,
        candidates: List<MemoryCandidate>,
        extractedAt: Long
    ): ChatContextMode = db.withTransaction {
        val source = frozen.source
        val scope = source.scope
        val current = read(scope, source.chatId)
        val mode = current.settings.mode
        if (mode != frozen.contextMode) throw ChatFailure("MEMORY_SOURCE_CHANGED")
        when (mode) {
            ChatContextMode.DYNAMIC -> throw ChatFailure("CONTEXT_DYNAMIC_MEMORY")
            ChatContextMode.ROLLING -> MemoryRepository(db).saveExtracted(frozen, candidates, extractedAt)
            ChatContextMode.MIXED -> {
                MemoryExtractions.validateSource(source)
                if (roles.requireRole(scope) != frozen.role || config(scope, source.chatId) != frozen.config) {
                    throw ChatFailure("MEMORY_SOURCE_CHANGED")
                }
                val user = db.dao().message(scope.roleId, scope.spaceId, source.chatId, source.userMessageId)
                val reply = db.dao().message(scope.roleId, scope.spaceId, source.chatId, source.assistantMessageId)
                if (user == null || reply == null || user.kind != "user" || reply.kind != "assistant" ||
                    user.state != MessageState.COMPLETE || reply.state != MessageState.COMPLETE ||
                    user.requestId != source.requestId || reply.requestId != source.requestId ||
                    user.content != source.userText || reply.content != source.assistantText || reply.createdAt != source.messageAt) {
                    throw ChatFailure("MEMORY_SOURCE_CHANGED")
                }
                require(candidates.size in 1..MemoryExtractions.MAX_CANDIDATES)
                val added = candidates.map { candidate ->
                    PendingChatMemory(candidate, user.requestId, user.id, reply.id, reply.createdAt,
                        "${frozen.config.provider} · ${frozen.config.model}", frozen.config.version, extractedAt)
                }
                val pending = current.pending + added
                if (pending.distinctBy { it.candidate.kind to it.candidate.content }.size != pending.size) {
                    throw ChatFailure("MEMORY_CONFLICT")
                }
                if (pending.size > Memories.MAX_ENTRIES) throw ChatFailure("MEMORY_LIMIT")
                write(scope, source.chatId, current.copy(pending = pending))
            }
        }
        mode
    }

    internal suspend fun automatic(snapshot: RequestSnapshot): SummaryWork? = db.withTransaction {
        GroupConversations.requirePrivate(snapshot)
        if (snapshot.role.isRaw()) return@withTransaction null
        val context = read(snapshot.scope, snapshot.chatId)
        if (!context.settings.automatic) return@withTransaction null
        val (view, timeline) = load(snapshot.scope, snapshot.chatId, context)
        val plan = timeline.plan() ?: return@withTransaction null
        if (view.role != snapshot.role || view.config != snapshot.config ||
            context.authorizedModel != SummaryModel(view.config)) throw ChatFailure("MEMORY_SOURCE_CHANGED")
        SummaryWork(view, plan)
    }

    internal suspend fun manual(expected: ChatContextView): SummaryWork = db.withTransaction {
        val scope = expected.role.scope()
        val (view, timeline) = load(scope, expected.chatId, read(scope, expected.chatId))
        if (view != expected || view.role.isRaw()) throw ChatFailure("MEMORY_SOURCE_CHANGED")
        SummaryWork(view, timeline.plan(manual = true) ?: throw ChatFailure("CONTEXT_NO_ROUNDS"))
    }

    internal suspend fun verify(work: SummaryWork) = db.withTransaction {
        val scope = work.view.role.scope()
        val chatId = work.view.chatId
        val (current, timeline) = load(scope, chatId, read(scope, chatId))
        if (current != work.view || timeline.plan(work.plan.trigger == SummaryTrigger.MANUAL) != work.plan) {
            throw ChatFailure("MEMORY_SOURCE_CHANGED")
        }
    }

    internal suspend fun commit(work: SummaryWork, generated: List<PendingChatMemory>, checkAccess: () -> Unit): Int = db.withTransaction {
        checkAccess()
        verify(work)
        val view = work.view
        val role = view.role
        val scope = role.scope()
        val existing = db.memories().read(scope.roleId, scope.spaceId)
        val known = existing.mapTo(mutableSetOf()) { it.kind to it.content.trim() }
        val now = System.currentTimeMillis()
        val entries = mutableListOf<MemoryEntry>()
        // 用户确认过的待添加项保留其原始提炼来源。总结的来源锚定在每批最后一轮。
        for (row in view.context.pending + generated) {
            val user = db.dao().message(role.id, role.spaceId, view.chatId, row.userId)
            val reply = db.dao().message(role.id, role.spaceId, view.chatId, row.assistantId)
            if (user == null || reply == null || user.kind != "user" || reply.kind != "assistant" ||
                user.requestId != row.requestId || reply.requestId != row.requestId ||
                user.state != MessageState.COMPLETE || reply.state != MessageState.COMPLETE || reply.createdAt != row.messageAt) {
                throw ChatFailure("MEMORY_SOURCE_CHANGED")
            }
            val candidate = row.candidate
            if (!known.add(candidate.kind to candidate.content.trim())) continue
            val entry = MemoryEntry(UUID.randomUUID().toString(), role.id, role.spaceId, candidate.kind,
                candidate.title.trim(), candidate.content, enabled = true, priority = 50, source = "extracted",
                createdAt = maxOf(now, row.extractedAt), sourceChatId = view.chatId, sourceRequestId = row.requestId,
                sourceUserMessageId = row.userId, sourceAssistantMessageId = row.assistantId,
                sourceModel = row.model, sourceConfigVersion = row.configVersion, sourceMessageAt = row.messageAt,
                extractedAt = row.extractedAt, recallMode = if (row in view.context.pending) "auto" else "always")
            Memories.validateStored(entry)
            entries += entry
        }
        if (existing.size + entries.size > Memories.MAX_ENTRIES) throw ChatFailure("MEMORY_LIMIT")
        for (entry in entries) db.memories().insert(entry)
        if (entries.isNotEmpty()) db.dao().saveRole(role.copy(version = role.version + 1))
        write(scope, view.chatId, view.context.copy(through = work.plan.through, pending = emptyList()))
        currentCoroutineContext().ensureActive()
        checkAccess()
        entries.size
    }
}
