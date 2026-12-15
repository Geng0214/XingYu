package com.ai.assistance.operit.api.audio

/** Tracks speech and trailing quiet in fixed PCM windows, independent of AudioRecord read sizes. */
internal class SpeechPauseDetector(sampleRate: Int) {
    private val windowSize = sampleRate * WINDOW_MS / 1000
    private val speechEnergy = windowSize * SPEECH_RMS * SPEECH_RMS
    private var windowSamples = 0
    private var windowEnergy = 0L
    private var speechWindows = 0
    private var quietWindows = 0
    var hasSpeech = false
        private set

    init {
        require(sampleRate == 8_000 || sampleRate == 16_000)
    }

    /** Returns the number of bytes through the pause boundary in this read. */
    fun bytesThroughPause(pcm: ByteArray, count: Int): Int? {
        require(count in 0..pcm.size && count % 2 == 0)
        for (offset in 0 until count step 2) {
            val sample = (pcm[offset].toInt() and 255) or (pcm[offset + 1].toInt() shl 8)
            windowEnergy += sample.toLong() * sample
            windowSamples++
            if (windowSamples != windowSize) continue

            if (windowEnergy >= speechEnergy) {
                // Require a sustained onset so short clicks do not start an utterance.
                if (!hasSpeech) {
                    speechWindows++
                    hasSpeech = speechWindows >= SPEECH_WINDOWS
                }
                quietWindows = 0
            } else {
                speechWindows = 0
                if (hasSpeech) quietWindows++
            }
            windowSamples = 0
            windowEnergy = 0
            if (quietWindows >= PAUSE_WINDOWS) return offset + 2
        }
        return null
    }

    private companion object {
        const val WINDOW_MS = 20
        const val SPEECH_RMS = 500L
        const val SPEECH_WINDOWS = 120 / WINDOW_MS
        const val PAUSE_WINDOWS = 1000 / WINDOW_MS
    }
}
