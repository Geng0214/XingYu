package com.ai.assistance.operit.data.model

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class AiyuFormat(val reason: String) : Exception(reason)

data class AiyuFile(val ordinal: Int, val digest: String) {
    val label get() = "文件 $ordinal · ${digest.take(10)}"
}

sealed interface AiyuSource { val file: AiyuFile }

data class AiyuLine(val role: String, val text: String, val time: Long)
data class AiyuEvent(val kind: String, val time: Long, val line: Int?)

enum class AiyuPart(val label: String, val fields: Set<String>) {
    MEDIA("媒体路径或描述", setOf("imagePath", "imageDesc", "videoPath", "videoDesc", "audioPath")),
    REPLY("引用", setOf("replyContent")),
    FORWARD("转发", setOf("forwardedContent")),
    REASONING("推理或时长", setOf("reasoningContent", "reasoning_content", "reasoning", "thinking", "reasoning_text", "reasoningDuration")),
    TOOL("工具信息", setOf("toolCalls", "toolCallId"))
}

// 保留原数组下标和跳过原因。行匹配仍只看发言方、时间和正文，避免影响已有会话的重复比对。
data class AiyuRecord(val role: String, val time: Long, val line: Int?, val omitted: List<AiyuPart>)

data class AiyuChat(
    override val file: AiyuFile,
    val lines: List<AiyuLine>,
    val records: List<AiyuRecord>,
    val events: List<AiyuEvent>
) : AiyuSource {
    val total = records.size
    val firstTime = records.first().time
    val lastTime = records.last().time
    val firstImportedTime = listOfNotNull(lines.firstOrNull()?.time, events.firstOrNull()?.time).min()
    val otherRoles = records.count { it.role == "system" || it.role == "tool" }
    val empty = total - otherRoles - lines.size
    val userLines = lines.count { it.role == "user" }
    val repeatedTimes = records.indices.count { it > 0 && records[it].time == records[it - 1].time }
    val omissionCounts = records.asSequence().flatMap { it.omitted }.groupingBy { it }.eachCount()
    val withMedia = records.count { AiyuPart.MEDIA in it.omitted }
    val withExtras = records.count { row -> row.omitted.any { it != AiyuPart.MEDIA } }
}

data class AiyuNote(val index: Int, val content: String, val pinned: Boolean) {
    val title: String get() {
        val plain = content.trim().filterNot(Char::isISOControl)
        return plain.take(Memories.TITLE_LIMIT).dropLastWhile(Char::isHighSurrogate)
    }
    val dateLabel: String?
    val date: LocalDate?
    init {
        val match = datePattern.find(content.trimStart())
        // 爱语只识别开头的日期。沿用星语日历校验，保留原文和创建时间。
        date = match?.let(::memoryCalendarDate)
        dateLabel = match?.value?.takeIf { date != null }
    }
    companion object {
        private val datePattern = Regex("""^([0-9]{2,4})年([0-9]{1,2})月([0-9]{1,2})日""")
    }
}

data class AiyuMemorySelection(val fresh: List<AiyuNote>, val duplicates: Int, val remaining: Int) {
    val fits get() = fresh.size <= remaining
}

data class AiyuMemories(override val file: AiyuFile, val entries: List<AiyuNote>) : AiyuSource {
    val pinned = entries.count { it.pinned }
    val dated = entries.count { it.date != null }
    val firstDate = entries.asSequence().mapNotNull { it.date }.minOrNull()
    val lastDate = entries.asSequence().mapNotNull { it.date }.maxOrNull()

    fun selection(categories: Map<Int, String>, existing: List<MemoryEntry>): AiyuMemorySelection {
        if (categories.isEmpty() || categories.size > Memories.MAX_ENTRIES) throw AiyuFormat("请为 1～${Memories.MAX_ENTRIES} 条记忆选择分类。")
        val occupied = existing.mapTo(mutableSetOf()) { it.content }
        val fresh = buildList {
            for (index in categories.keys.sorted()) {
                val note = entries.getOrNull(index) ?: throw AiyuFormat("所选记忆不在当前文件中。")
                if (categories.getValue(index) !in Memories.KINDS) throw AiyuFormat("记忆第 ${index + 1} 条分类无效。")
                if (occupied.add(note.content)) add(note)
            }
        }
        return AiyuMemorySelection(fresh, categories.size - fresh.size, Memories.MAX_ENTRIES - existing.size)
    }
}

object AiyuArchive {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_FILES = 12
    const val MAX_RECORDS = 30000
    private const val PINNED = "[PINNED]"
    private val callEnd = Regex("""\{system:.*语音通话已结束.*\}""")
    private val messageFields = setOf("role", "timestamp", "content") + AiyuPart.entries.flatMap { it.fields }
    private val displayMarkers = listOf("__STAGING__:", "__STAGING_HEADER__", "__STAGING_COLLAPSED__",
        "__PINNED_HEADER__", "__PINNED_COLLAPSED__")

    internal fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun read(input: InputStream, remaining: Int): ByteArray {
        val buffer = ByteArray(8192)
        val output = ByteArrayOutputStream()
        while (true) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining - output.size() + 1))
            if (read < 0) break
            if (read == 0) throw AiyuFormat("未能继续读取文件。")
            if (output.size() + read > remaining) throw AiyuFormat("所选文件合计超过 8 MiB，请分批选择。")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    fun <T> readSelection(documents: List<T>, open: (T) -> InputStream?): List<AiyuSource> {
        if (documents.size !in 1..MAX_FILES) throw AiyuFormat("一次可选 1～$MAX_FILES 份 JSON 文件。")
        val seen = mutableSetOf<String>()
        var remaining = MAX_BYTES
        return buildList {
            documents.forEachIndexed { index, document ->
                val ordinal = index + 1
                val bytes = try {
                    open(document)?.use { read(it, remaining) } ?: throw AiyuFormat("无法打开文件。")
                } catch (error: AiyuFormat) {
                    throw AiyuFormat("文件 $ordinal · ${error.reason}")
                } catch (_: IOException) {
                    throw AiyuFormat("文件 $ordinal 读取失败，请重新选择。")
                } catch (_: SecurityException) {
                    throw AiyuFormat("文件 $ordinal 无读取权限，请重新选择。")
                }
                remaining -= bytes.size
                val sources = parse(bytes, ordinal)
                if (!seen.add(sources.first().file.digest)) throw AiyuFormat("文件 $ordinal 与此前选择的文件内容相同。")
                addAll(sources)
            }
        }
    }

    fun parse(bytes: ByteArray, ordinal: Int): List<AiyuSource> {
        if (bytes.size > MAX_BYTES) throw AiyuFormat("文件过大。")
        val file = AiyuFile(ordinal, digest(bytes))
        try {
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF").trim()
            StrictJson(text).validate()
            return when (text.first()) {
                '{' -> AiyuPersonas.read(file, text, bytes.size)
                '[' -> {
                    val items = JSONArray(text)
                    if (items.length() !in 1..MAX_RECORDS) throw AiyuFormat("数组应包含 1～$MAX_RECORDS 条记录。")
                    when (items.get(0)) {
                        is String -> listOf(notes(file, items))
                        is JSONObject -> listOf(chat(file, items))
                        else -> throw AiyuFormat("请选择爱语的私聊或正式记忆导出文件。")
                    }
                }
                else -> throw AiyuFormat("无法识别人设、私聊或记忆。")
            }
        } catch (error: AiyuFormat) {
            throw AiyuFormat("文件 $ordinal · ${error.reason}")
        } catch (_: CharacterCodingException) {
            throw AiyuFormat("文件 $ordinal 需要是 UTF-8 文本。")
        } catch (_: JSONException) {
            throw AiyuFormat("文件 $ordinal 的 JSON 字段或结构不符合导出格式。")
        } catch (_: IllegalArgumentException) {
            throw AiyuFormat("文件 $ordinal 包含无效 JSON、重复键或过深的嵌套。")
        } catch (_: IllegalStateException) {
            throw AiyuFormat("文件 $ordinal 不是完整的 JSON。")
        }
    }

    private fun chat(file: AiyuFile, items: JSONArray): AiyuChat {
        val records = mutableListOf<AiyuRecord>()
        val lines = mutableListOf<AiyuLine>()
        val events = mutableListOf<AiyuEvent>()
        for (index in 0 until items.length()) {
            val label = "私聊第 ${index + 1} 条"
            val message = items.optJSONObject(index) ?: throw AiyuFormat("$label 需要是消息对象。")
            val role = message.opt("role") as? String ?: throw AiyuFormat("$label 缺少发言方。")
            if (role != "user" && role != "assistant" && role != "system" && role != "tool") {
                throw AiyuFormat("$label 的发言方未识别。")
            }
            val stamp = when (val value = message.opt("timestamp")) {
                is Long -> value
                is Int -> value.toLong()
                else -> throw AiyuFormat("$label 缺少整数毫秒时间。")
            }
            if (stamp !in 0L..253402300799999L) throw AiyuFormat("$label 时间超出范围。")
            if (records.isNotEmpty() && stamp < records.last().time) {
                throw AiyuFormat("$label 时间早于上一条，无法同时保留原时间和顺序。请核对导出文件。")
            }
            val omitted = validateFields(message, label)
            val content = message.opt("content") as? String
            if (content == null && omitted.isEmpty()) throw AiyuFormat("$label 缺少正文和可识别的附加信息。")
            if (content != null && (content.length > ChatLogs.MAX_TEXT || '\u0000' in content ||
                    !Charsets.UTF_8.newEncoder().canEncode(content))) throw AiyuFormat("$label 正文过长或含无效字符。")
            val line = if ((role == "user" || role == "assistant") && !content.isNullOrBlank()) {
                lines.add(AiyuLine(role, content, stamp))
                lines.lastIndex
            } else null
            records.add(AiyuRecord(role, stamp, line, omitted))
            if (role == "system" && content != null && callEnd.containsMatchIn(content)) {
                events.add(AiyuEvent("call", stamp, null))
            }
            if (role == "user") {
                val body = content?.trim()
                fun path(field: String) = (message.opt(field) as? String)?.isNotBlank() == true
                if (path("videoPath") && body != "[视频]") events.add(AiyuEvent("video", stamp, line))
                if (path("imagePath") && body != "[图片]") events.add(AiyuEvent("picture", stamp, line))
                if (path("audioPath")) events.add(AiyuEvent("voice", stamp, line))
            }
        }
        if (lines.isEmpty() && events.isEmpty()) throw AiyuFormat("没有可导入的双方文字或媒体、通话记录。")
        return AiyuChat(file, lines, records, events)
    }

    private fun validateFields(message: JSONObject, label: String): List<AiyuPart> {
        for (field in message.keys()) {
            // 未确认的身份或撤回字段不能静默丢弃后把正文当成普通私聊写入。
            if (field !in messageFields) throw AiyuFormat("$label 含未识别字段，无法确认归属或消息状态，请核对原始导出。")
            if (field == "role" || field == "timestamp" || message.isNull(field)) continue
            val value = message.get(field)
            if (field == "reasoningDuration") {
                if (value !is Int && !(value is Long && value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())) {
                    throw AiyuFormat("$label 的 reasoningDuration 需要是 32 位整数。")
                }
            } else if (value !is String) throw AiyuFormat("$label 的 $field 需要是文本。")
        }
        return AiyuPart.entries.filter { part ->
            part.fields.any { field ->
                !message.isNull(field) && (field == "reasoningDuration" || message.getString(field).isNotBlank())
            }
        }
    }

    private fun notes(file: AiyuFile, items: JSONArray): AiyuMemories {
        val notes = List(items.length()) { index ->
            val raw = items.opt(index) as? String ?: throw AiyuFormat("记忆第 ${index + 1} 条需要是文本。")
            val note = AiyuNote(index, raw.removePrefix(PINNED), raw.startsWith(PINNED))
            if (note.content.lineSequence().any { line -> displayMarkers.any { line.trimStart().startsWith(it) } }) {
                throw AiyuFormat("记忆第 ${index + 1} 条是界面标记，请使用正式记忆导出文件。")
            }
            if (note.title.isBlank() || note.content.length > Memories.CONTENT_LIMIT || '\u0000' in note.content ||
                !Charsets.UTF_8.newEncoder().canEncode(note.content)) {
                throw AiyuFormat("记忆第 ${index + 1} 条需为 1～${Memories.CONTENT_LIMIT} 字的有效文本。")
            }
            note
        }
        return AiyuMemories(file, notes)
    }

    fun exportChat(history: List<MessageEntity>): ByteArray {
        val items = JSONArray()
        history.filter { it.state == MessageState.COMPLETE && it.kind in setOf("user", "assistant") && it.content.isNotBlank() }
            .forEach { items.put(JSONObject().put("role", it.kind).put("content", it.content).put("timestamp", it.createdAt)) }
        return encode(items)
    }

    fun exportMemories(entries: List<MemoryEntry>): ByteArray {
        val items = JSONArray()
        entries.filter { it.forgottenAt == null }.forEach { items.put(if (it.priority == 100) PINNED + it.content else it.content) }
        return encode(items)
    }

    private fun encode(items: JSONArray): ByteArray {
        if (items.length() == 0) throw AiyuFormat("没有可导出的记录。")
        if (items.length() > MAX_RECORDS) throw AiyuFormat("超过 $MAX_RECORDS 条记录，无法生成单份 JSON。")
        val bytes = items.toString().toByteArray()
        if (bytes.size > MAX_BYTES) throw AiyuFormat("导出内容超过 8 MiB。")
        return bytes
    }
}
