package com.ai.assistance.operit.api.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RecordedVoice
import com.ai.assistance.operit.data.model.SpeechServices
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class AndroidOnDeviceSpeech(context: Context) {
    private val app = context.applicationContext

    /** 只检查系统能力，不打开麦克风，也不请求安装语言包。 */
    fun unavailableReason(recordedAudio: Boolean): String? {
        if (Build.VERSION.SDK_INT < 31) return "DEVICE_SPEECH_VERSION"
        if (recordedAudio && Build.VERSION.SDK_INT < 33) return "DEVICE_SPEECH_INPUT_VERSION"
        return try {
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) null else "DEVICE_SPEECH_MISSING"
        } catch (_: RuntimeException) {
            "DEVICE_SPEECH_MISSING"
        }
    }

    /** 由系统设备端识别器直接使用麦克风，用于测试和单次实时听写。 */
    suspend fun dictate(
        stop: Deferred<Unit>,
        onReady: () -> Unit,
        onVolume: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onFinishing: () -> Unit
    ): String {
        if (Build.VERSION.SDK_INT < 31) throw ChatFailure("DEVICE_SPEECH_VERSION")
        return recognize(request(), DeviceListener(onPartial, onVolume)) { recognizer, listener ->
            val ready = withTimeoutOrNull<Boolean>(10_000) {
                select<Boolean> {
                    listener.result.onAwait { false }
                    listener.ready.onAwait { true }
                }
            } ?: throw ChatFailure("DEVICE_SPEECH_TIMEOUT")
            if (ready) {
                onReady()
                val stopped = withTimeoutOrNull<Boolean>(SpeechServices.MAX_RECORD_SECONDS * 1000L) {
                    select<Boolean> {
                        listener.result.onAwait { false }
                        listener.ended.onAwait { false }
                        stop.onAwait { true }
                    }
                }
                if (stopped != false && !listener.result.isCompleted) recognizer.stopListening()
                onFinishing()
            }
            listener.awaitFinal()
        }
    }

    suspend fun transcribe(recording: RecordedVoice, onPartial: (String) -> Unit): String {
        SpeechServices.validateRecording(recording)
        return stream(SpeechServices.RECORD_SAMPLE_RATE, onPartial) { write ->
            write(recording.pcm, recording.pcm.size)
        }
    }

    suspend fun stream(
        sampleRate: Int,
        onPartial: (String) -> Unit,
        capture: suspend (write: suspend (ByteArray, Int) -> Unit) -> Unit
    ): String {
        if (Build.VERSION.SDK_INT < 33) throw ChatFailure("DEVICE_SPEECH_INPUT_VERSION")
        return withDeviceSpeechPipe { input, output ->
            val intent = request().apply {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, input)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRate)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            recognize(intent, DeviceListener(onPartial)) { _, listener ->
                output.feed(listener.result, capture)
                listener.awaitFinal()
            }
        }
    }

    private fun request() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.SIMPLIFIED_CHINESE.toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    @RequiresApi(31)
    private suspend fun recognize(
        intent: Intent,
        listener: DeviceListener,
        run: suspend (SpeechRecognizer, DeviceListener) -> String
    ): String = withContext(Dispatchers.Main.immediate) {
        unavailableReason(Build.VERSION.SDK_INT >= 33 && intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE))?.let { throw ChatFailure(it) }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw ChatFailure("MICROPHONE_PERMISSION")
        }
        try {
            // 只能由系统设备端工厂创建。单独设置离线偏好无法约束通用识别服务。
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            try {
                recognizer.setRecognitionListener(listener)
                if (Build.VERSION.SDK_INT >= 33) checkInstalledLanguage(recognizer, intent)
                currentCoroutineContext().ensureActive()
                recognizer.startListening(intent)
                run(recognizer, listener)
            } finally {
                // 取消、超时和页面离开都在主线程关闭这一实例。迟到的结果没有发布对象。
                listener.result.cancel()
                try {
                    recognizer.cancel()
                } finally {
                    recognizer.destroy()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            throw ChatFailure("MICROPHONE_PERMISSION")
        } catch (_: UnsupportedOperationException) {
            throw ChatFailure("DEVICE_SPEECH_MISSING")
        } catch (_: RuntimeException) {
            throw ChatFailure("DEVICE_SPEECH_FAILED")
        }
    }

    @RequiresApi(33)
    private suspend fun checkInstalledLanguage(recognizer: SpeechRecognizer, intent: Intent) {
        val checked = CompletableDeferred<Unit>()
        recognizer.checkRecognitionSupport(intent, app.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                val installed = recognitionSupport.installedOnDeviceLanguages.any { tag ->
                    val locale = Locale.forLanguageTag(tag)
                    locale.language in setOf("zh", "cmn") && locale.country in setOf("", "CN") &&
                        locale.script in setOf("", "Hans")
                }
                if (installed) checked.complete(Unit)
                else checked.completeExceptionally(ChatFailure("DEVICE_SPEECH_LANGUAGE"))
            }

            override fun onError(error: Int) {
                checked.completeExceptionally(ChatFailure(deviceSpeechCode(error)))
            }
        })
        try {
            withTimeoutOrNull(8_000) { checked.await() } ?: throw ChatFailure("DEVICE_SPEECH_TIMEOUT")
        } finally {
            checked.cancel()
        }
    }
}

private class DeviceListener(
    private val onPartial: (String) -> Unit,
    private val onVolume: (Float) -> Unit = {}
) : RecognitionListener {
    val ready = CompletableDeferred<Unit>()
    val ended = CompletableDeferred<Unit>()
    val result = CompletableDeferred<String>()
    private val transcript = DeviceTranscript()

    suspend fun awaitFinal(): String =
        withTimeoutOrNull(15_000) { result.await() } ?: throw ChatFailure("DEVICE_SPEECH_TIMEOUT")

    override fun onReadyForSpeech(params: Bundle?) { ready.complete(Unit) }
    override fun onBeginningOfSpeech() = Unit
    override fun onEndOfSpeech() { ended.complete(Unit) }
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
    override fun onRmsChanged(rmsdB: Float) {
        if (!result.isCompleted && rmsdB.isFinite()) onVolume(rmsdB)
    }

    override fun onError(error: Int) {
        result.completeExceptionally(ChatFailure(deviceSpeechCode(error)))
    }

    private fun Bundle?.topText() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private inline fun receive(action: () -> Unit) {
        if (result.isCompleted) return
        try {
            action()
        } catch (e: ChatFailure) {
            result.completeExceptionally(e)
        } catch (_: RuntimeException) {
            result.completeExceptionally(ChatFailure("DEVICE_SPEECH_RESULT"))
        }
    }

    override fun onPartialResults(partialResults: Bundle?) = receive {
        val text = partialResults.topText() ?: return@receive
        onPartial(transcript.preview(text))
    }

    override fun onSegmentResults(segmentResults: Bundle) = receive {
        val text = segmentResults.topText() ?: throw ChatFailure("DEVICE_SPEECH_RESULT")
        onPartial(transcript.segment(text))
    }

    override fun onEndOfSegmentedSession() = receive {
        result.complete(transcript.finish())
    }

    override fun onResults(results: Bundle?) = receive {
        val text = results.topText() ?: throw ChatFailure("DEVICE_SPEECH_EMPTY")
        result.complete(transcript.finalText(text))
    }
}

private fun deviceSpeechCode(error: Int): String = when (error) {
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "MICROPHONE_PERMISSION"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "SPEECH_BUSY"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> "DEVICE_SPEECH_EMPTY"
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "DEVICE_SPEECH_LANGUAGE"
    SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "DEVICE_SPEECH_CHECK"
    SpeechRecognizer.ERROR_AUDIO -> "DEVICE_SPEECH_AUDIO"
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "DEVICE_SPEECH_OFFLINE"
    else -> "DEVICE_SPEECH_FAILED"
}
