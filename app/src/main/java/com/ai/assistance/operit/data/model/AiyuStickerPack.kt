package com.ai.assistance.operit.data.model

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class AiyuStickerEntry(
    val fileName: String,
    val description: String,
    val group: String?
) {
    // 星语的素材和消息快照共用一个名称，预览时明确展示最终会随消息发送的文字。
    val suggestedName: String get() = if (group == null) description else "【$group】$description"
}

internal data class AiyuStickerMatch<T>(
    val entry: AiyuStickerEntry,
    val matches: List<T>
)

internal data class AiyuStickerMatches<T>(
    val rows: List<AiyuStickerMatch<T>>,
    val unrelated: Int
)

internal class AiyuStickerPack private constructor(val entries: List<AiyuStickerEntry>) {
    // 唯一能提供图片来源的是本次选择结果。清单只参与等值比较，不能用它生成路径或 URI。
    fun <T> match(selected: List<Pair<String, T>>): AiyuStickerMatches<T> {
        if (selected.size !in 1..MAX_FILES) throw AiyuFormat("请一次选择 1～$MAX_FILES 张本机图片。")
        val byName = entries.associate { it.fileName to mutableListOf<T>() }
        var unrelated = 0
        for ((name, source) in selected) {
            val files = byName[name]
            if (files == null) unrelated++ else files.add(source)
        }
        return AiyuStickerMatches(entries.map { AiyuStickerMatch(it, byName.getValue(it.fileName)) }, unrelated)
    }

    companion object {
        const val MANIFEST = "custom_stickers.json"
        const val MAX_FILES = 512
        const val MAX_BYTES = 1024 * 1024

        fun read(input: InputStream): AiyuStickerPack {
            val bytes = input.readBytesBounded()
            val array = try {
                val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
                StrictJson(text).validate()
                JSONArray(text)
            } catch (_: CharacterCodingException) {
                throw AiyuFormat("表情清单需要使用 UTF-8 编码。")
            } catch (_: JSONException) {
                throw AiyuFormat("请选择爱语导出的表情清单，顶层应为 JSON 数组。")
            } catch (_: IllegalArgumentException) {
                throw AiyuFormat("表情清单包含无效的 JSON、重复字段或过深的嵌套。")
            } catch (_: IllegalStateException) {
                throw AiyuFormat("表情清单不完整。")
            }
            if (array.length() !in 1..MAX_FILES) throw AiyuFormat("表情清单需要包含 1～$MAX_FILES 项。")
            val names = mutableSetOf<String>()
            val entries = List(array.length()) { index ->
                val number = index + 1
                val row = array.optJSONObject(index) ?: throw AiyuFormat("第 $number 项应为表情记录。")
                val name = row.text("fileName", number, 255)
                if (name != name.trim() || name == "." || name == ".." || name.any { it in "/\\:" }) {
                    throw AiyuFormat("第 $number 项的 fileName 必须是单个文件名，不能包含路径。")
                }
                if (!names.add(name)) throw AiyuFormat("第 $number 项的文件名在清单中重复。")
                val description = row.text("description", number, 1024).trim()
                val group = if (row.isNull("group")) null else {
                    row.text("group", number, 128, allowBlank = true).trim().ifEmpty { null }
                }
                AiyuStickerEntry(name, description, group)
            }
            return AiyuStickerPack(entries)
        }

        private fun JSONObject.text(key: String, number: Int, limit: Int, allowBlank: Boolean = false): String {
            val value = opt(key)
            if (value !is String || (!allowBlank && value.isBlank()) || value.length > limit ||
                value.any(Char::isISOControl) || !Charsets.UTF_8.newEncoder().canEncode(value)) {
                throw AiyuFormat("第 $number 项的 $key 需要是 $limit 个字符以内的有效文本。")
            }
            return value
        }

        private fun InputStream.readBytesBounded(): ByteArray {
            val buffer = ByteArray(MAX_BYTES + 1)
            var size = 0
            while (size <= MAX_BYTES) {
                val read = read(buffer, size, buffer.size - size)
                if (read < 0) return buffer.copyOf(size)
                if (read == 0) throw AiyuFormat("表情清单读取中断。")
                size += read
            }
            throw AiyuFormat("表情清单超过 1 MiB。")
        }
    }
}

internal data class AiyuStickerKey(val displayName: String, val sha256: String)

internal object AiyuStickerSelection {
    fun validName(name: String): Boolean = name.isNotBlank() && name.length <= StickerAssets.MAX_NAME &&
        name.none(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(name)

    fun validate(chosen: List<AiyuStickerKey>, existing: List<StickerAsset>, scope: RoleAccessScope) {
        if (existing.any { it.roleId != scope.roleId || it.spaceId != scope.spaceId }) throw ChatFailure("ACCESS")
        if (chosen.isEmpty()) throw AiyuFormat("请勾选要导入的表情。")
        if (chosen.size > StickerAssets.MAX_PER_ROLE - existing.size) {
            throw AiyuFormat("所选数量超过这个角色的剩余容量，请减少勾选或清理素材库。")
        }
        val keys = existing.mapTo(mutableSetOf()) { AiyuStickerKey(it.displayName, it.sha256) }
        for (item in chosen) {
            if (!validName(item.displayName) || item.displayName != item.displayName.trim()) {
                throw AiyuFormat("请填写 1～${StickerAssets.MAX_NAME} 个字符的有效素材名称。")
            }
            // 不同表情包可同名。同一空间内只有名称和重编码像素都相同时才构成重复。
            if (!keys.add(item)) throw AiyuFormat("“${item.displayName}”的名称和图片重复，请取消重复项或改名。")
        }
    }
}
