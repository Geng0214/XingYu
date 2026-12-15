package com.ai.assistance.operit

import com.ai.assistance.operit.api.audio.SpeechPauseDetector
import com.ai.assistance.operit.data.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceConversationTest {
    @Test fun automaticPauseRequiresSpeechBeforeOneSecondOfQuietOnBothInputs() {
        for (rate in listOf(8_000, 16_000)) {
            val detector = SpeechPauseDetector(rate)
            fun feed(milliseconds: Int, amplitude: Int = 0): Int? {
                val bytes = pcm(rate, milliseconds, amplitude)
                return detector.bytesThroughPause(bytes, bytes.size)
            }
            assertNull(feed(1_200))
            assertNull(feed(20, 3_000))
            assertNull(feed(1_200))
            assertFalse(detector.hasSpeech)
            assertNull(feed(53, 2_000))
            assertNull(feed(67, 2_000))
            assertTrue(detector.hasSpeech)
            assertNull(feed(980))
            assertNull(feed(20, 2_000))
            assertNull(feed(980))
            assertEquals(rate * 20 / 1000 * 2, feed(20))
        }
    }

    @Test fun cutoffExcludesTheNextUtteranceEvenWhenItArrivesInTheSameRead() {
        for (rate in listOf(8_000, 16_000)) {
            val detector = SpeechPauseDetector(rate)
            val firstRead = pcm(rate, 180, 2_000) + pcm(rate, 987)
            assertNull(detector.bytesThroughPause(firstRead, firstRead.size))
            val quietTail = pcm(rate, 13)
            val finalRead = quietTail + pcm(rate, 50, 3_000)
            assertEquals(quietTail.size, detector.bytesThroughPause(finalRead, finalRead.size))
        }
    }

    private fun pcm(rate: Int, milliseconds: Int, amplitude: Int = 0): ByteArray =
        ByteArray(rate * milliseconds / 1000 * 2) { index ->
            if (index % 2 == 0) amplitude.toByte() else (amplitude shr 8).toByte()
        }

    @Test fun twentyVoiceTurnsFollowTheExplicitCycle() {
        var stage=VoiceConversationStage.CONNECTING
        repeat(20) {
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.CAPTURE_READY)
            assertEquals(VoiceConversationStage.LISTENING,stage)
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.CAPTURED)
            assertEquals(VoiceConversationStage.TRANSCRIBING,stage)
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.TRANSCRIBED)
            assertEquals(VoiceConversationStage.GENERATING,stage)
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.REPLY_READY)
            assertEquals(VoiceConversationStage.SYNTHESIZING,stage)
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.AUDIO_READY)
            assertEquals(VoiceConversationStage.SPEAKING,stage)
            stage=VoiceConversationMachine.transition(stage,VoiceConversationEvent.TURN_FINISHED)
            assertEquals(VoiceConversationStage.CONNECTING,stage)
        }
    }

    @Test fun afterTheOldLoopStopsItsLatestStageResetsToConnecting() {
        listOf(VoiceConversationStage.CONNECTING,VoiceConversationStage.LISTENING,VoiceConversationStage.TRANSCRIBING,VoiceConversationStage.GENERATING,VoiceConversationStage.SYNTHESIZING,
            VoiceConversationStage.SPEAKING).forEach {stage->
            assertEquals(VoiceConversationStage.CONNECTING,VoiceConversationMachine.transition(stage,VoiceConversationEvent.INTERRUPT))
        }
    }

    @Test fun failuresPauseAndResumeWithoutInventingACompletedTurn() {
        VoiceConversationStage.entries.filter {it!=VoiceConversationStage.ENDED}.forEach {stage->
            assertEquals(VoiceConversationStage.PAUSED,VoiceConversationMachine.transition(stage,VoiceConversationEvent.FAILURE))
        }
        assertEquals(VoiceConversationStage.CONNECTING,VoiceConversationMachine.transition(VoiceConversationStage.PAUSED,VoiceConversationEvent.RESUME))
    }

    @Test fun endIsTerminalAndInvalidTransitionsAreRejected() {
        VoiceConversationStage.entries.forEach {stage->assertEquals(VoiceConversationStage.ENDED,VoiceConversationMachine.transition(stage,VoiceConversationEvent.END))}
        assertThrows(IllegalStateException::class.java){VoiceConversationMachine.transition(VoiceConversationStage.ENDED,VoiceConversationEvent.RESUME)}
        assertThrows(IllegalArgumentException::class.java){VoiceConversationMachine.transition(VoiceConversationStage.LISTENING,VoiceConversationEvent.AUDIO_READY)}
        assertThrows(IllegalArgumentException::class.java){VoiceConversationMachine.transition(VoiceConversationStage.PAUSED,VoiceConversationEvent.INTERRUPT)}
        assertThrows(IllegalArgumentException::class.java){VoiceConversationMachine.transition(VoiceConversationStage.CONNECTING,VoiceConversationEvent.CAPTURED)}
        assertThrows(IllegalArgumentException::class.java){VoiceConversationMachine.transition(VoiceConversationStage.PAUSED,VoiceConversationEvent.CAPTURE_READY)}
    }

    @Test fun continuousConversationRequiresSeparateValidatedSpeechServices() {
        val transcription=SpeechServiceConfig("stt","识别",SpeechServices.TRANSCRIPTION,"https://example.com/v1/audio/transcriptions","whisper-1","",60,"stt-key",1)
        val synthesis=SpeechServiceConfig("tts","合成",SpeechServices.SYNTHESIS,"https://example.com/v1/audio/speech","tts-1","alloy",60,"tts-key",1)
        SpeechServices.validateConversationConfigs(transcription,synthesis)
        assertThrows(IllegalArgumentException::class.java){SpeechServices.validateConversationConfigs(transcription,transcription)}
        assertThrows(IllegalArgumentException::class.java){SpeechServices.validateConversationConfigs(synthesis,transcription)}
    }
}
