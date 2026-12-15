package com.ai.assistance.operit

import com.ai.assistance.operit.api.audio.*
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.ui.main.CompanionState
import com.ai.assistance.operit.ui.main.DeviceSpeechTarget
import com.ai.assistance.operit.ui.main.appendDeviceDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DeviceSpeechTest {
    private val role = RoleAccessScope("role", "space")
    private val other = role.copy(spaceId = "another")
    private val tts = SpeechServiceConfig(
        "tts", "合成", SpeechServices.SYNTHESIS, "https://example.invalid/v1/audio/speech",
        "tts-model", "alloy", 60, "private-ref", 1
    )
    private val stt = SpeechServiceConfig(
        "stt", "识别", SpeechServices.TRANSCRIPTION, "https://example.invalid/v1/audio/transcriptions",
        "stt-model", "", 60, "stt-ref", 1
    )
    private val voice = RoleSpeechVoice(role, tts, "voice-1")

    @Test fun localTurnNeedsNoTranscriptionServiceAndNeverEntersOnlineCode() = runTest {
        val source: VoiceRecognition = VoiceRecognition.OnDevice
        assertEquals(voice.voice, source.confirmConversation(role, voice, listOf(tts)).voice)
        suspend fun local(recognize: suspend () -> String): String = source.recognizeTurn(
            recognizeOnDevice = recognize,
            captureOnline = { error("本机模式不应生成上传录音") },
            transcribeOnline = { _, _ -> error("本机模式不应访问在线转写") }
        )
        assertEquals("早上好", local { "早上好" })
        val failure = ChatFailure("DEVICE_SPEECH_INPUT")
        assertSame(failure, runCatching { local { throw failure } }.exceptionOrNull())
        val cancelled = CancellationException("取消本轮")
        assertSame(cancelled, runCatching { local { throw cancelled } }.exceptionOrNull())
    }

    @Test fun onlineTurnRequiresConfirmedServiceAndWipesAudioEvenWhenInterrupted() = runTest {
        val source: VoiceRecognition = VoiceRecognition.Online(stt)
        assertEquals(voice.voice, source.confirmConversation(role, voice, listOf(stt, tts)).voice)
        assertEquals("SPEECH_CONFIG", assertThrows(ChatFailure::class.java) {
            source.confirmConversation(role, voice, listOf(stt.copy(version = 2), tts))
        }.code)
        val recording = RecordedVoice(ByteArray(8_000) { 7 }, 250)
        val failure = runCatching {
            source.recognizeTurn(
                recognizeOnDevice = { error("未选择本机识别") },
                captureOnline = { recording },
                transcribeOnline = { config, audio ->
                    assertEquals(stt, config)
                    assertSame(recording, audio)
                    throw ChatFailure("NETWORK")
                }
            )
        }.exceptionOrNull()
        assertEquals("NETWORK", (failure as ChatFailure).code)
        assertTrue(recording.pcm.all { it == 0.toByte() })
    }

    @Test fun partialResultsAreRevisedAndOnlyCompletedSegmentsAreCommitted() {
        val result = DeviceTranscript()
        assertEquals("今天", result.preview("今天"))
        assertEquals("今天出发", result.preview("今天出发"))
        assertEquals("DEVICE_SPEECH_EMPTY", assertThrows(ChatFailure::class.java) { result.finish() }.code)
        result.segment("明天出发，")
        assertEquals("明天出发，可以吗", result.preview("可以吗"))
        result.segment("好吗？")
        assertEquals("明天出发，好吗？", result.finish())
        assertEquals("最终文字", result.finalText(" 最终文字 "))
        assertThrows(ChatFailure::class.java) { result.finalText("无效\u0000文字") }
        assertEquals("SPEECH_LIMIT", assertThrows(ChatFailure::class.java) {
            result.preview("长".repeat(SpeechServices.MAX_TRANSCRIPT_CHARS))
        }.code)
    }

    @Test fun roleVoiceStaysWithTheRoleSpaceAndConfirmedServiceRevision() {
        val value = roleVoiceValue(voice)
        assertFalse(value.contains(tts.credentialRef))
        assertFalse(value.contains(tts.endpoint))
        assertEquals(voice, resolveRoleVoice(role, value, listOf(tts)))
        assertNotEquals(roleVoiceKey(role), roleVoiceKey(other))
        assertNull(resolveRoleVoice(other, value, listOf(tts)))
        assertNull(resolveRoleVoice(role, value, listOf(tts.copy(version = 2))))
        assertNull(resolveRoleVoice(role, value, listOf(tts.copy(endpoint = "https://changed.invalid/v1/audio/speech"))))
        assertNull(resolveRoleVoice(role, value, listOf(stt)))
        assertNull(resolveRoleVoice(role, value + "\n", listOf(tts)))
        assertEquals("ACCESS", assertThrows(ChatFailure::class.java) { voice.resolve(other, tts) }.code)
        assertEquals("SPEECH_CONFIG", assertThrows(ChatFailure::class.java) { voice.resolve(role, null) }.code)
        val second = RoleSpeechVoice(other, tts, "voice-2")
        assertEquals("voice-1", voice.resolve(role, tts).voice)
        assertEquals("voice-2", second.resolve(other, tts).voice)
        assertEquals("alloy", tts.voice)
        for (invalid in listOf("", "   ", " a", "a\nb", "b".repeat(101))) {
            assertThrows(IllegalArgumentException::class.java) { RoleSpeechVoice(role, tts, invalid) }
        }
    }

    @Test fun localDraftCanOnlyUseItsOwnRecordingAndNeverTruncates() {
        val recording = RecordedVoice(ByteArray(8_000), 250)
        val target = DeviceSpeechTarget.Draft(role, "chat", recording) { error("校验不能直接写入草稿") }
        val state = CompanionState(scope = role, chatId = "chat", recordedVoice = recording)
        target.requireCurrent(state)
        for (changed in listOf(state.copy(scope = other), state.copy(chatId = "changed"),
            state.copy(recordedVoice = recording.copy()), state.copy(recordedVoice = null))) {
            assertThrows(ChatFailure::class.java) { target.requireCurrent(changed) }
        }
        var draft = "原有文字"
        assertTrue(appendDeviceDraft(draft, "后续内容") { draft = it })
        assertEquals("原有文字\n后续内容", draft)
        assertFalse(appendDeviceDraft(draft, "字".repeat(SpeechServices.MAX_TRANSCRIPT_CHARS)) { draft = it })
        assertEquals("原有文字\n后续内容", draft)
    }
}
