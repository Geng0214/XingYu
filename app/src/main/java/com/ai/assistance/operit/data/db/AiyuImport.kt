package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ai.assistance.operit.data.model.*
import java.util.UUID

@Entity(
    tableName = "aiyu_imports",
    indices = [Index(value = ["roleId", "spaceId"])],
    foreignKeys = [ForeignKey(entity = RoleEntity::class, parentColumns = ["id", "spaceId"],
        childColumns = ["roleId", "spaceId"], onDelete = ForeignKey.CASCADE)]
)
data class AiyuBatch(
    @PrimaryKey val digest: String, val roleId: String, val spaceId: String,
    val messages: Int, val notes: Int, val events: Int, val importedAt: Long
)

object AiyuMigration : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        migrateMomentInteractions(db)
        migrateChatEvents(db)
        db.execSQL("ALTER TABLE chats ADD COLUMN privateContextJson TEXT NOT NULL DEFAULT ''")
        db.execSQL("""
            CREATE TABLE aiyu_imports (
                digest TEXT NOT NULL PRIMARY KEY, roleId TEXT NOT NULL, spaceId TEXT NOT NULL,
                messages INTEGER NOT NULL, notes INTEGER NOT NULL, events INTEGER NOT NULL, importedAt INTEGER NOT NULL,
                FOREIGN KEY(roleId, spaceId) REFERENCES roles(id, spaceId) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX index_aiyu_imports_roleId_spaceId ON aiyu_imports(roleId, spaceId)")
    }
}

@Dao
interface AiyuImportDao {
    @Query("SELECT * FROM aiyu_imports WHERE digest=:digest")
    suspend fun batch(digest: String): AiyuBatch?
    @Insert suspend fun record(batch: AiyuBatch)
}

sealed interface AiyuTarget {
    data class Create(val source: AiyuCard, val name: String, val opening: String) : AiyuTarget
    data class Merge(val scope: RoleAccessScope, val version: Long) : AiyuTarget
}

data class AiyuImport(
    val target: AiyuTarget, val config: ModelConfigData?, val chat: AiyuChat?,
    val memories: AiyuMemories?, val categories: Map<Int, String>
) {
    fun digest(): String {
        val source = buildString {
            when (target) {
                is AiyuTarget.Create -> append("new:${target.source.file.digest}:${target.source.key.length}:${target.source.key}")
                is AiyuTarget.Merge -> append("merge:${target.scope.roleId}:${target.scope.spaceId}")
            }
            chat?.let { append("|chat:${it.file.digest}") }
            memories?.let { append("|mem:${it.file.digest}:${categories.keys.sorted().joinToString(",")}") }
        }
        return AiyuArchive.digest(source.toByteArray())
    }
}

data class AiyuReceipt(val role: RoleEntity, val batch: AiyuBatch, val repeated: Boolean)

class AiyuImporter(private val db: AppDatabase) {
    private val roles = RoleRepository(db)

    suspend fun commit(plan: AiyuImport, checkAccess: () -> Unit): AiyuReceipt = db.withTransaction {
        checkAccess()
        if (plan.memories == null && plan.categories.isNotEmpty()) throw AiyuFormat("请重新选择分类对应的记忆文件。")
        val digest = plan.digest()
        val previous = db.aiyu().batch(digest)
        if (previous != null) {
            val role = roles.requireRole(RoleAccessScope(previous.roleId, previous.spaceId))
            return@withTransaction AiyuReceipt(role, previous, true)
        }
        val config = plan.config
        if (config != null && db.dao().config(config.id) != config) throw ChatFailure("MODEL_CONFIG_CHANGED")
        val role = when (val target = plan.target) {
            is AiyuTarget.Create -> roles.importCharacterCard(target.source.edited(target.name, target.opening), config?.id)
            is AiyuTarget.Merge -> {
                if (plan.chat == null && plan.memories == null) throw AiyuFormat("请指定要追加的私聊或记忆。")
                val current = roles.requireRole(target.scope)
                if (current.version != target.version) throw AiyuFormat("目标角色已更改，请重新核对。")
                current
            }
        }
        var messageCount = 0
        var eventCount = 0
        if (plan.chat != null) {
            val thread = db.dao().privateChat(role.id, role.spaceId)
            val chat = if (thread == null) {
                if (config == null) throw AiyuFormat("创建私聊需要选择星语模型服务。")
                roles.createChat(role.scope(), config.id, minOf(plan.chat.firstImportedTime, System.currentTimeMillis()))
            } else {
                if (config != null) throw AiyuFormat("此角色已有私聊，请保留原会话的模型绑定。")
                thread
            }
            val history = db.dao().history(role.id, role.spaceId, chat.id)
            if (history.any { it.state in activeStates }) throw AiyuFormat("目标私聊正在生成回复，请结束后再合并。")
            val lineIds = mutableMapOf<Int, String>()
            val rows = messages(role, chat, plan.chat.lines, history) { line, id -> lineIds[line] = id }
            rows.chunked(256).forEach { part ->
                checkAccess()
                db.dao().insertMessages(part)
            }
            messageCount = rows.size
            val events = missingEvents(chat.id,db.chatEvents().forChat(chat.id),plan.chat.events,lineIds)
            if (events.isNotEmpty()) db.chatEvents().insert(events)
            eventCount = events.size
        }
        var noteCount = 0
        if (plan.memories != null) {
            val existing = db.memories().read(role.id, role.spaceId)
            val selection = plan.memories.selection(plan.categories, existing)
            if (!selection.fits) {
                throw AiyuFormat("记忆库还有 ${selection.remaining} 个位置。请减少选中的条目。")
            }
            selection.fresh.forEach { note ->
                val entry = MemoryEntry(UUID.randomUUID().toString(), role.id, role.spaceId,
                    plan.categories.getValue(note.index), note.title, note.content, enabled = false,
                    priority = if (note.pinned) 100 else 50)
                Memories.validateStored(entry)
                db.memories().insert(entry)
            }
            noteCount = selection.fresh.size
        }
        if (plan.target is AiyuTarget.Merge && (noteCount > 0 || messageCount > 0)) {
            db.dao().saveRole(role.copy(version = role.version + 1))
        }
        checkAccess()
        val batch = AiyuBatch(digest, role.id, role.spaceId, messageCount, noteCount, eventCount, System.currentTimeMillis())
        db.aiyu().record(batch)
        AiyuReceipt(roles.requireRole(role.scope()), batch, false)
    }

    internal companion object {
        fun messages(role: RoleEntity, chat: ChatEntity, lines: List<AiyuLine>, history: List<MessageEntity>,
                     identify: (Int, String) -> Unit = { _, _ -> }): List<MessageEntity> {
            require(chat.roleId == role.id && history.all { it.chatId == chat.id })
            val copies = mutableMapOf<AiyuLine, ArrayDeque<String>>()
            history.filter { it.state == MessageState.COMPLETE }.forEach { message ->
                val line = AiyuLine(message.kind, message.content, message.createdAt)
                copies.getOrPut(line) { ArrayDeque() }.addLast(message.id)
            }
            val prefix = UUID.randomUUID().toString()
            var pendingUser: String? = null
            return buildList {
                lines.forEachIndexed { index, line ->
                    val match = copies[line]?.removeFirstOrNull()
                    if (match != null) {
                        identify(index, match)
                        pendingUser = null
                    } else {
                        val user = line.role == "user"
                        val request = if (!user && pendingUser != null) requireNotNull(pendingUser) else UUID.randomUUID().toString()
                        pendingUser = if (user) request else null
                        // 星语按时间和 ID 排序。同毫秒用原序号打破平局，避免更改原始时间。
                        val id = "$prefix-${index.toString().padStart(8, '0')}"
                        identify(index, id)
                        add(MessageEntity(id, chat.id, request, line.role, line.text, MessageState.COMPLETE, line.time,
                            bubbleStyle = if (user) "paragraph" else role.effectiveReplyStyle()))
                    }
                }
            }
        }
    }
}
