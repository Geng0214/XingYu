package com.ai.assistance.operit.api.audio

import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RecordedVoice
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.SpeechServiceConfig
import com.ai.assistance.operit.data.model.SpeechServices

/** 只有用户确认的在线选项才持有服务地址和凭据引用。本机识别没有伪造的服务 ID。 */
sealed class VoiceRecognition(val name: String, val endpoint: String) {
    data object OnDevice : VoiceRecognition("本机离线识别 · 普通话", "")

    data class Online(val config: SpeechServiceConfig) : VoiceRecognition(config.name, config.endpoint) {
        init {
            require(config.kind == SpeechServices.TRANSCRIPTION)
        }
    }

    fun confirmConversation(
        scope: RoleAccessScope, voice: RoleSpeechVoice, configs: List<SpeechServiceConfig>
    ): SpeechServiceConfig {
        val synthesis = voice.resolve(scope, configs.singleOrNull { it.id == voice.service.id })
        if (this is Online) {
            // 确认后改过服务时必须重新选择，不能把录音发往变化后的地址。
            if (config !in configs) throw ChatFailure("SPEECH_CONFIG")
            try {
                SpeechServices.validateConversationConfigs(config, synthesis)
            } catch (_: IllegalArgumentException) {
                throw ChatFailure("SPEECH_CONFIG")
            }
        }
        return synthesis
    }
}

/** 中间结果会反复修订，只拼接已结束的分段。未定稿的片段绝不能用作消息。 */
internal class DeviceTranscript {
    private val segments = StringBuilder()

    fun preview(text: String): String {
        checkText(text, segments.length)
        return segments.toString() + text
    }

    fun segment(text: String): String {
        checkText(text, segments.length)
        return segments.append(text).toString()
    }

    fun finish(): String = finalText(segments.toString())

    fun finalText(text: String): String {
        if (text.isBlank()) throw ChatFailure("DEVICE_SPEECH_EMPTY")
        checkText(text, 0)
        return text.trim()
    }

    private fun checkText(text: String, length: Int) {
        if (text.length > SpeechServices.MAX_TRANSCRIPT_CHARS - length) throw ChatFailure("SPEECH_LIMIT")
        if (text.any { it.isISOControl() && it != '\n' && it != '\t' }) throw ChatFailure("DEVICE_SPEECH_RESULT")
    }
}

/**
 * 两种输入共用设备、手动结束、停顿检测和通话状态机。
 * 将在线请求留在分支内部，本机识别失败会直接暂停这一轮。
 */
internal suspend fun VoiceRecognition.recognizeTurn(
    recognizeOnDevice: suspend () -> String,
    captureOnline: suspend () -> RecordedVoice,
    transcribeOnline: suspend (SpeechServiceConfig, RecordedVoice) -> String
): String = when (this) {
    VoiceRecognition.OnDevice -> recognizeOnDevice()
    is VoiceRecognition.Online -> {
        val recording = captureOnline()
        try {
            transcribeOnline(config, recording)
        } finally {
            recording.pcm.fill(0)
        }
    }
}
