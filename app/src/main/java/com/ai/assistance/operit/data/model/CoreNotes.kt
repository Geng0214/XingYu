package com.ai.assistance.operit.data.model

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

enum class NoteKind(val label: String, val limit: Int) {
    MEMORY("角色长期笔记", 2200),
    USER("角色眼中的你", 1375),
    SHARED("共享用户档案", 1375)
}

data class CoreLimits(
    val memory: Int = 2200, val user: Int = 1375, val daily: Int = 600,
    val event: Int = 1200, val quote: Int = 1500, val deep: Int = 3000
) {
    init {
        require(memory in 1..16000 && user in 1..16000)
        require(listOf(daily,event,quote,deep).all { it in 1..4000 })
    }
    fun limit(kind: NoteKind) = when (kind) {
        NoteKind.MEMORY -> memory
        NoteKind.USER -> user
        NoteKind.SHARED -> kind.limit
    }
    fun values() = listOf(memory, user, daily, event, quote, deep)
}

data class NoteDocument(val scope: RoleAccessScope, val kind: NoteKind, val text: String, val limit: Int)

data class CoreSnapshot(val scope: RoleAccessScope, val chatId: String, val notes: Map<NoteKind, String>, val limits: CoreLimits) {
    fun prompt(owner: RoleAccessScope, chat: String, maxTokens: Int): String {
        if (scope != owner || chatId != chat) throw ChatFailure("ACCESS")
        val result = StringBuilder()
        for (kind in NoteKind.entries) {
            val text = notes.getValue(kind)
            if (text.isBlank()) continue
            val heading = "\n\n【${kind.label}】"
            var first = true
            for (paragraph in text.split("\n\n")) {
                if (paragraph.isBlank()) continue
                val block = (if (first) heading + "\n" else "\n\n") + paragraph
                if (result.length + block.length <= Memories.BUDGET && estimate(result.toString() + block) <= maxTokens) {
                    result.append(block)
                    first = false
                }
            }
        }
        return result.toString()
    }

    companion object {
        // 仅用于本机筛选。服务端实际分词由模型决定，不能把估算值写入账单。
        fun estimate(text: String): Int {
            var units = 0
            var pos = 0
            while (pos < text.length) {
                val code = text.codePointAt(pos)
                units += when {
                    code < 128 -> 1
                    code <= 0xffff -> 4
                    else -> 8
                }
                pos += Character.charCount(code)
            }
            return (units + 3) / 4
        }
    }
}

/** Only called on the IO dispatcher. One process-wide lock also covers separate worker instances. */
class CoreNotes(private val root: File) {
    private companion object { val lock = Any() }

    private fun directory(parent: File, id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        val child = File(parent, id)
        require(!Files.isSymbolicLink(child.toPath()))
        return child
    }

    private fun role(scope: RoleAccessScope): File {
        val space = directory(directory(root, "spaces"), scope.spaceId)
        return directory(directory(space, "roles"), scope.roleId)
    }

    private fun note(scope: RoleAccessScope, kind: NoteKind): File = when (kind) {
        NoteKind.SHARED -> File(root, "USER.md")
        NoteKind.MEMORY -> File(directory(role(scope), "memories"), "MEMORY.md")
        NoteKind.USER -> File(directory(role(scope), "memories"), "USER.md")
    }

    private fun read(file: File, limit: Int): String {
        require(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
        require(file.length() <= limit * 4L)
        val text = file.readBytes().decodeToString(throwOnInvalidSequence = true)
        require(text.codePointCount(0, text.length) <= limit)
        return text
    }

    private fun write(file: File, value: String) {
        val parent = requireNotNull(file.parentFile)
        Files.createDirectories(parent.toPath())
        val tmp = File.createTempFile("note-", ".tmp", parent)
        try {
            FileOutputStream(tmp).use {
                it.write(value.encodeToByteArray(throwOnInvalidSequence = true))
                it.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }

    fun limits(scope: RoleAccessScope): CoreLimits = synchronized(lock) {
        val file = File(role(scope), "limits")
        if (Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            write(file, CoreLimits().values().joinToString("\n"))
        }
        val v = read(file, 128).lines().map { it.toInt() }
        require(v.size == 6)
        CoreLimits(v[0], v[1], v[2], v[3], v[4], v[5])
    }

    fun changeLimits(scope: RoleAccessScope, expected: CoreLimits, next: CoreLimits) = synchronized(lock) {
        if (limits(scope) != expected) throw ChatFailure("MEMORY_CHANGED")
        for (kind in listOf(NoteKind.MEMORY, NoteKind.USER)) {
            val text = open(scope, kind).text
            if (text.codePointCount(0, text.length) > next.limit(kind)) throw ChatFailure("CORE_NOTE_LIMIT")
        }
        write(File(role(scope), "limits"), next.values().joinToString("\n"))
    }

    fun open(scope: RoleAccessScope, kind: NoteKind): NoteDocument = synchronized(lock) {
        val limit = limits(scope).limit(kind)
        val path = note(scope, kind)
        if (Files.notExists(path.toPath(), LinkOption.NOFOLLOW_LINKS)) write(path, "")
        NoteDocument(scope, kind, read(path, limit), limit)
    }

    fun save(expected: NoteDocument, value: String) = synchronized(lock) {
        val (scope, kind, original) = expected
        if (limits(scope).limit(kind) != expected.limit) throw ChatFailure("MEMORY_CHANGED")
        if (value.codePointCount(0, value.length) > expected.limit) throw ChatFailure("CORE_NOTE_LIMIT")
        val path = note(scope, kind)
        if (read(path, expected.limit) != original) throw ChatFailure("MEMORY_CHANGED")
        // 改写前作废旧边界，否则相同长度的另一段正文可能被当成旧会话内容。
        if (!value.startsWith(original)) {
            if (kind == NoteKind.SHARED) {
                File(root, "spaces").walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .onFail { _, error -> throw error }
                    .filter { it.name == snapshotName(kind) }.forEach { Files.delete(it.toPath()) }
            } else invalidate(scope, kind)
        }
        write(path, value)
    }

    private fun invalidate(scope: RoleAccessScope, kind: NoteKind) {
        val sessions = directory(role(scope), "sessions")
        if (!sessions.exists()) return
        Files.newDirectoryStream(sessions.toPath()).use { paths ->
            for (path in paths) {
                require(!Files.isSymbolicLink(path))
                Files.deleteIfExists(path.resolve(snapshotName(kind)))
            }
        }
    }

    private fun snapshotName(kind: NoteKind) = ".${kind.name.lowercase()}-length"

    fun snapshot(scope: RoleAccessScope, chatId: String, preview: Boolean = false): CoreSnapshot = synchronized(lock) {
        val session = directory(directory(role(scope), "sessions"), chatId)
        val policy = limits(scope)
        CoreSnapshot(scope, chatId, NoteKind.entries.associateWith { kind ->
            val path = File(session, snapshotName(kind))
            val text = open(scope, kind).text
            // 只记录会话可见前缀的边界，不复制正文。追加内容不改变本轮前缀。
            if (Files.notExists(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                if (!preview) write(path, text.length.toString())
                text
            } else {
                val length = read(path, 6).toInt()
                require(length in 0..text.length)
                text.substring(0, length)
            }
        }, policy)
    }

    fun reset(scope: RoleAccessScope, chatId: String) = synchronized(lock) {
        val session = directory(directory(role(scope), "sessions"), chatId)
        for (kind in NoteKind.entries) Files.deleteIfExists(File(session, snapshotName(kind)).toPath())
    }

    fun removeRole(scope: RoleAccessScope) = synchronized(lock) {
        val dir = role(scope)
        if (dir.exists()) {
            dir.walkBottomUp().onEnter { require(!Files.isSymbolicLink(it.toPath())); true }
                .onFail { _, error -> throw error }.forEach { Files.delete(it.toPath()) }
        }
    }
}
