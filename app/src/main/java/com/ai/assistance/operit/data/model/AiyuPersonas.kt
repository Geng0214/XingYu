package com.ai.assistance.operit.data.model

import org.json.JSONObject

enum class AiyuCardFormat(val label: String) {
    UNVERSIONED("爱语 · 无版本标记"),
    V100("爱语 1.0.0"),
    V120("爱语 1.2.0"),
    TAVERN("酒馆角色卡")
}

data class AiyuCard(
    override val file: AiyuFile,
    val key: String,
    val card: CharacterCard,
    val format: AiyuCardFormat,
    val fieldNotes: List<String>
) : AiyuSource {
    fun validateEdit(name: String, opening: String): CharacterCardResult {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return CharacterCardResult.Rejected("请填写星语角色名。")
        if (trimmed.length > CharacterCards.MAX_NAME) return CharacterCardResult.Rejected("角色名不能超过 ${CharacterCards.MAX_NAME} 字。")
        if (opening.length > CharacterCards.MAX_OPENING) return CharacterCardResult.Rejected("开场白不能超过 ${CharacterCards.MAX_OPENING} 字。")
        if (name.any(Char::isISOControl)) return CharacterCardResult.Rejected("角色名不能包含控制字符。")
        if ('\u0000' in opening || !name.isWellFormed() || !opening.isWellFormed()) {
            return CharacterCardResult.Rejected("角色名或开场白含无效字符。")
        }
        val data = JSONObject(card.rawJson).put("name", trimmed).put("first_mes", opening)
        val root = JSONObject().put("spec", "chara_card_${card.spec}").put("data", data)
        return CharacterCards.read(root.toString().toByteArray())
    }

    fun edited(name: String, opening: String) = validateEdit(name, opening).requireCard()
}

private fun String.isWellFormed() = Charsets.UTF_8.newEncoder().canEncode(this)

private fun CharacterCardResult.requireCard(): CharacterCard = when (this) {
    is CharacterCardResult.Success -> card
    is CharacterCardResult.Rejected -> throw AiyuFormat(reason)
}

internal object AiyuPersonas {
    private val optionalFields = mapOf(
        "personality" to "性格", "scenario" to "场景", "mes_example" to "对话示例", "creator_notes" to "作者备注"
    )
    private val fields = listOf("name", "description") + optionalFields.keys

    fun read(file: AiyuFile, text: String, byteCount: Int): List<AiyuCard> {
        val root = JSONObject(text)
        val data = root.optJSONObject("data") ?: throw AiyuFormat("人设文件缺少 data 对象。")
        if (root.has("spec") || root.has("spec_version")) {
            if (data.has("prompts")) throw AiyuFormat("不能同时标记为酒馆角色卡和 data.prompts 封装。")
            val version = when (root.opt("spec")) {
                "chara_card_v2" -> "2.0"
                "chara_card_v3" -> "3.0"
                else -> throw AiyuFormat("未识别酒馆角色卡的 spec。")
            }
            if (root.has("spec_version") && root.opt("spec_version") != version) {
                throw AiyuFormat("酒馆角色卡的 spec_version 与 spec 不符。")
            }
            if (byteCount > CharacterCards.MAX_BYTES) throw AiyuFormat("酒馆角色卡超过 1 MiB。")
            checkText(data, fields + listOf("first_mes", "system_prompt", "post_history_instructions"))
            val card = CharacterCards.read(text.toByteArray()).requireCard()
            return listOf(AiyuCard(file, "酒馆角色卡", card, AiyuCardFormat.TAVERN, emptyList()))
        }

        val prompts = data.optJSONObject("prompts") ?: throw AiyuFormat("data.prompts 必须是人设字典。")
        val format = when {
            !root.has("version") -> AiyuCardFormat.UNVERSIONED
            root.opt("version") == "1.0.0" -> AiyuCardFormat.V100
            root.opt("version") == "1.2.0" -> AiyuCardFormat.V120
            else -> throw AiyuFormat("未识别人设封装的 version。")
        }
        if (root.has("timestamp") && root.opt("timestamp") !is Number) throw AiyuFormat("timestamp 需要是数字。")
        if (root.has("exportDate") && root.opt("exportDate") !is String) throw AiyuFormat("exportDate 需要是文本。")
        if (prompts.length() !in 1..128) throw AiyuFormat("一个文件需要包含 1～128 张人设卡。")
        return prompts.keys().asSequence().mapIndexed { index, key ->
            if (key.isBlank() || key.length > 256 || key.any(Char::isISOControl) || !key.isWellFormed()) {
                throw AiyuFormat("data.prompts 第 ${index + 1} 个条目键不合法。")
            }
            try {
                val entry = prompts.optJSONObject(key) ?: throw AiyuFormat("内卡需要是对象。")
                wrappedCard(file, key, format, entry)
            } catch (error: AiyuFormat) {
                throw AiyuFormat("data.prompts[$key] · ${error.reason}")
            }
        }.toList()
    }

    private fun wrappedCard(file: AiyuFile, key: String, format: AiyuCardFormat, entry: JSONObject): AiyuCard {
        if (format == AiyuCardFormat.UNVERSIONED) {
            if (entry.has("spec") || entry.has("spec_version")) throw AiyuFormat("无版本封装的内卡不能带酒馆版本标记。")
        } else if (entry.opt("spec") != "chara_card_v2" || entry.opt("spec_version") != "2.0") {
            throw AiyuFormat("${format.label} 的内卡需要 chara_card_v2 和 spec_version 2.0。")
        }
        val original = entry.optJSONObject("data") ?: throw AiyuFormat("缺少内卡 data 对象。")
        checkText(original, fields)
        for (field in listOf("name", "description")) {
            if (!original.has(field)) throw AiyuFormat("缺少人设字段 $field。")
            if (original.getString(field).isBlank()) throw AiyuFormat("人设字段 $field 不能为空。")
        }
        // 只复制实际出现的人设字段，保留缺失和空串的区别。开场白由用户填写。
        val data = JSONObject()
        for (field in fields) if (original.has(field)) data.put(field, original.get(field))
        val root = JSONObject().put("spec", "chara_card_v2").put("spec_version", "2.0").put("data", data)
        val card = CharacterCards.read(root.toString().toByteArray()).requireCard()
        val notes = buildList {
            for ((field, label) in optionalFields) {
                when {
                    !data.has(field) -> add("${label}缺失")
                    data.getString(field).isBlank() -> add("${label}为空")
                }
            }
            val ignored = original.length() - data.length()
            if (ignored > 0) add("另有 $ignored 个字段不导入")
        }
        return AiyuCard(file, key, card, format, notes)
    }

    private fun checkText(data: JSONObject, names: List<String>) {
        for (field in names) {
            if (!data.has(field)) continue
            val value = data.get(field) as? String ?: throw AiyuFormat("$field 需要是文本。")
            if ('\u0000' in value || !value.isWellFormed() || (field == "name" && value.any(Char::isISOControl))) {
                throw AiyuFormat("$field 含无效字符。")
            }
        }
    }
}
