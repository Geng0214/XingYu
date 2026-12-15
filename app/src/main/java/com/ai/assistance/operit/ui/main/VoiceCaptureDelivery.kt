package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.api.audio.AndroidVoiceRecorder
import com.ai.assistance.operit.api.audio.CommunicationAudioBinding
import com.ai.assistance.operit.api.audio.VoiceRecognition
import com.ai.assistance.operit.api.audio.recognizeTurn
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.PrivacyGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

internal fun publishVoiceCapture(state:MutableStateFlow<CompanionState>,scope:RoleAccessScope,chatId:String,voice:RecordedVoice) {
    state.update {
        if(!it.voiceRecording)throw CancellationException("Capture ended")
        if(it.scope!=scope||it.chatId!=chatId)throw ChatFailure("ACCESS")
        it.copy(recordedVoice=voice)
    }
}

internal fun discardVoiceCapture(state:MutableStateFlow<CompanionState>) {
    // Capture publication and cancellation race on the same CAS. Never clear a newer PCM
    // reference after reading an older one; the returned state owns exactly what we removed.
    val removed=state.getAndUpdate {it.copy(recordedVoice=null,voiceRecording=false,voiceRecordingReady=false)}
    removed.recordedVoice?.pcm?.fill(0)
}

internal fun appendDeviceDraft(current: String, text: String, replace: (String) -> Unit): Boolean {
    if (text.isBlank()) return false
    val next = if (current.isBlank()) text else "$current\n$text"
    // 超限时保留原草稿和听写结果，让用户自行删改，不截断其中任意一段。
    if (next.length > SpeechServices.MAX_TRANSCRIPT_CHARS) return false
    replace(next)
    return true
}

/** 只有终稿作为返回值交给聊天。中间字幕只在本轮 LISTENING 状态可见。 */
internal suspend fun recognizeConversationTurn(
    state: MutableStateFlow<CompanionState>,
    recorder: AndroidVoiceRecorder,
    source: VoiceRecognition,
    binding: CommunicationAudioBinding,
    autoPause: Boolean,
    sessionId: String,
    privacy: PrivacyGate,
    permit: Long,
    transition: (VoiceConversationEvent) -> Unit,
    transcribeOnline: suspend (SpeechServiceConfig, RecordedVoice) -> String
): String {
    val context = currentCoroutineContext()
    fun checkTurn() {
        context.ensureActive()
        privacy.withForegroundPermit(permit) {
            val current = state.value
            val ui = current.voiceConversation
            if (ui == null || ui.id != sessionId || ui.scope != current.scope || ui.chatId != current.chatId) {
                throw CancellationException("Voice session ended")
            }
        }
        binding.requireLease()
    }
    fun caption(text: String) {
        state.update { current ->
            val ui = current.voiceConversation
            if (ui == null || ui.id != sessionId || ui.stage != VoiceConversationStage.LISTENING ||
                current.scope != ui.scope || current.chatId != ui.chatId) current
            else current.copy(voiceConversation = ui.copy(transcript = text, reply = ""))
        }
    }
    fun ready() {
        checkTurn()
        transition(VoiceConversationEvent.CAPTURE_READY)
        if (source == VoiceRecognition.OnDevice) caption("")
    }
    fun captured() {
        checkTurn()
        transition(VoiceConversationEvent.CAPTURED)
    }
    checkTurn()
    return source.recognizeTurn(
        recognizeOnDevice = {
            try {
                recorder.recognizeOnDevice(binding, autoPause, ::ready, ::captured) { text ->
                    privacy.withForegroundPermit(permit) { caption(text) }
                }
            } finally {
                // 异常结束时也要在进入暂停状态前清空尚未提交的字幕。
                caption("")
            }
        },
        captureOnline = { recorder.record(binding, autoPause, ::ready) },
        transcribeOnline = { config, recording ->
            captured()
            transcribeOnline(config, recording)
        }
    ).also { checkTurn() }
}
