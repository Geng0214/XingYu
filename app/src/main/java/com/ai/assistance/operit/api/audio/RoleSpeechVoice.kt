package com.ai.assistance.operit.api.audio

import android.content.Context
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.SpeechServiceConfig
import com.ai.assistance.operit.data.model.SpeechServices
import java.security.MessageDigest

/** 预览时冻结角色、服务和音色。临时选择与保存的专属音色使用相同的发送校验。 */
data class RoleSpeechVoice(
    val scope: RoleAccessScope,
    val service: SpeechServiceConfig,
    val voice: String
) {
    init {
        require(service.kind == SpeechServices.SYNTHESIS)
        require(validVoiceId(voice))
    }

    fun resolve(owner: RoleAccessScope, current: SpeechServiceConfig?): SpeechServiceConfig {
        if (owner != scope) throw ChatFailure("ACCESS")
        if (current != service) throw ChatFailure("SPEECH_CONFIG")
        val selected = service.copy(voice = voice)
        try {
            SpeechServices.validateConfig(selected)
        } catch (_: IllegalArgumentException) {
            throw ChatFailure("SPEECH_CONFIG")
        }
        return selected
    }
}

internal fun validVoiceId(value: String): Boolean =
    value.length in 1..100 && value.isNotBlank() && value == value.trim() && value.none { it.isISOControl() }

// 只为当前设备保存服务指纹和音色标识。私有偏好中不复制角色资料、地址、密钥引用或音频。
internal class RoleVoicePreferences(context: Context) {
    private val storage = context.applicationContext.getSharedPreferences("role-speech-voices", Context.MODE_PRIVATE)

    fun read(scope: RoleAccessScope): String? = storage.getString(roleVoiceKey(scope), null)

    fun save(selection: RoleSpeechVoice) {
        storage.edit().putString(roleVoiceKey(selection.scope), roleVoiceValue(selection)).apply()
    }

    fun clear(scope: RoleAccessScope) {
        storage.edit().remove(roleVoiceKey(scope)).apply()
    }
}

internal fun roleVoiceKey(scope: RoleAccessScope): String = fingerprint(scope.roleId, scope.spaceId)

private fun serviceKey(scope: RoleAccessScope, config: SpeechServiceConfig): String =
    fingerprint(scope.roleId, scope.spaceId, config.id, config.version.toString(), config.kind, config.endpoint, config.model, config.voice)

internal fun roleVoiceValue(selection: RoleSpeechVoice): String =
    serviceKey(selection.scope, selection.service) + "\n" + selection.voice

internal fun resolveRoleVoice(
    scope: RoleAccessScope,
    value: String,
    services: List<SpeechServiceConfig>
): RoleSpeechVoice? {
    val delimiter = value.indexOf('\n')
    if (delimiter != 64) return null
    val key = value.substring(0, delimiter)
    val voice = value.substring(delimiter + 1)
    if (!validVoiceId(voice)) return null
    val service = services.singleOrNull { it.kind == SpeechServices.SYNTHESIS && serviceKey(scope, it) == key }
        ?: return null
    return RoleSpeechVoice(scope, service, voice)
}

private fun fingerprint(vararg fields: String): String {
    val encoded = fields.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray()).joinToString("") { "%02x".format(it) }
}
