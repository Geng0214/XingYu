package com.ai.assistance.operit.api.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RecordedVoice
import com.ai.assistance.operit.data.model.SpeechServices
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay

class AndroidVoiceRecorder(private val context:Context) {
    private val audioManager=context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var stopRequested=false
    @Volatile private var cancelRequested=false
    private val active=AtomicReference<AudioRecord?>()
    private class WipingBuffer:ByteArrayOutputStream() {fun wipe(){buf.fill(0);reset()}}

    fun prepare(){stopRequested=false;cancelRequested=false}

    suspend fun record(binding:CommunicationAudioBinding,autoPause:Boolean=false,onReady:()->Unit={}):RecordedVoice {
        var produced:RecordedVoice?=null
        val out = WipingBuffer()
        try {
            return capture(binding, autoPause, onReady, { bytes, size -> out.write(bytes, 0, size) }) { rate, check ->
                val raw = out.toByteArray()
                var pcm: ByteArray? = null
                try {
                    pcm = if (rate == 8_000) CommunicationPcm.capture(raw, check) else raw
                    val result = RecordedVoice(pcm, pcm.size * 1000L / (SpeechServices.RECORD_SAMPLE_RATE * 2))
                    produced = result
                    SpeechServices.validateRecording(result)
                    check()
                    result
                } catch (e: Throwable) {
                    pcm?.fill(0)
                    throw e
                } finally {
                    if (pcm !== raw) raw.fill(0)
                }
            }
        } catch (e: Throwable) {
            // Cancellation on the IO-to-caller handoff or failed cleanup must not abandon PCM.
            produced?.pcm?.fill(0)
            throw e
        } finally {
            out.wipe()
        }
    }

    internal suspend fun recognizeOnDevice(
        binding: CommunicationAudioBinding,
        autoPause: Boolean,
        onReady: () -> Unit,
        onCaptured: () -> Unit,
        onPartial: (String) -> Unit
    ): String = AndroidOnDeviceSpeech(context).stream(sampleRate(binding), onPartial) { write ->
        // 路由确认前的采样不进入识别器。本机通话逐块传输，不生成可供在线服务提交的录音。
        capture(binding, autoPause, onReady, write) { _, check -> check() }
        onCaptured()
    }

    private fun sampleRate(binding: CommunicationAudioBinding) =
        if (binding.input.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 8_000 else SpeechServices.RECORD_SAMPLE_RATE

    private suspend fun <T> capture(
        binding: CommunicationAudioBinding,
        autoPause: Boolean,
        onReady: () -> Unit,
        deliver: suspend (ByteArray, Int) -> Unit,
        finish: (Int, () -> Unit) -> T
    ): T = withContext(Dispatchers.IO) {
        if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw ChatFailure("MICROPHONE_PERMISSION")
        val channel=AudioFormat.CHANNEL_IN_MONO;val encoding=AudioFormat.ENCODING_PCM_16BIT
        val rate=sampleRate(binding)
        val limit=rate*2*SpeechServices.MAX_RECORD_SECONDS
        val minimum=AudioRecord.getMinBufferSize(rate,channel,encoding)
        if(minimum<=0)throw ChatFailure("MICROPHONE_UNAVAILABLE")
        val buffer=ByteArray(maxOf(minimum,rate/5*2))
        val recorder=try {AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(channel).build())
            .setBufferSizeInBytes(buffer.size*2).build()} catch(_:SecurityException){throw ChatFailure("MICROPHONE_PERMISSION")}
          catch(_:Exception){throw ChatFailure("MICROPHONE_UNAVAILABLE")}
        if(!active.compareAndSet(null,recorder)){recorder.release();throw ChatFailure("SPEECH_BUSY")}
        val observer=AndroidObservedAudioRoute(audioManager,recorder,binding.input,true,binding.requireLease) {
            try {recorder.stop()}catch(_:Exception){}
        }
        try {
            if(recorder.state!=AudioRecord.STATE_INITIALIZED)throw ChatFailure("MICROPHONE_UNAVAILABLE")
            val coroutine=currentCoroutineContext()
            fun checkOwner(){
                coroutine.ensureActive();binding.requireLease()
                if(cancelRequested)throw CancellationException("Recording cancelled")
            }
            checkOwner();observer.install()
            recorder.startRecording()
            run {
                // Discard samples captured before the actual input is confirmed.
                withTimeoutOrNull(30_000) {
                    while(!observer.poll()) {
                        checkOwner()
                        if(stopRequested)throw ChatFailure("RECORDING_TOO_SHORT")
                        val read=recorder.read(buffer,0,buffer.size,AudioRecord.READ_NON_BLOCKING)
                        buffer.fill(0)
                        if(read<0){observer.requireReady();throw ChatFailure("MICROPHONE_UNAVAILABLE")}
                        delay(10)
                    }
                    // Discard a full native buffer after confirmation, including any frames queued
                    // on a previous input. A single read need not empty AudioRecord's larger buffer.
                    var remaining=recorder.bufferSizeInFrames.toLong()*2
                    if(remaining<=0||remaining>rate*4L)throw ChatFailure("MICROPHONE_UNAVAILABLE")
                    while(remaining>0) {
                        checkOwner();observer.requireReady()
                        if(stopRequested)throw ChatFailure("RECORDING_TOO_SHORT")
                        val queued=recorder.read(buffer,0,minOf(buffer.size.toLong(),remaining).toInt(),AudioRecord.READ_NON_BLOCKING)
                        buffer.fill(0);observer.requireReady()
                        if(queued<0)throw ChatFailure("MICROPHONE_UNAVAILABLE")
                        remaining-=queued
                        if(queued==0)delay(10)
                    }
                    true
                }?:throw ChatFailure("AUDIO_ROUTE_TIMEOUT")
            }
            fun checkRecording(){checkOwner();observer.requireReady()}
            checkRecording();onReady();checkRecording()
            val pauseDetector = if (autoPause) SpeechPauseDetector(rate) else null
            var captured = 0
            while(!stopRequested&&captured<limit) {
                checkRecording()
                val requested=minOf(buffer.size,limit-captured)
                val read=PcmTransfer.read(requested,{count->recorder.read(buffer,0,count,AudioRecord.READ_NON_BLOCKING)},::checkRecording,{stopRequested})
                checkRecording()
                if(read>0) {
                    val bytesThroughPause = pauseDetector?.bytesThroughPause(buffer, read)
                    // A single read can contain samples from after the pause boundary.
                    val size = if (bytesThroughPause == null) read else bytesThroughPause
                    deliver(buffer, size)
                    captured += size
                    if (bytesThroughPause != null) break
                }
            }
            checkOwner();observer.requireReady()
            if (pauseDetector != null && !pauseDetector.hasSpeech && !stopRequested) throw ChatFailure("VOICE_NO_SPEECH")
            if (captured * 1000L < SpeechServices.MIN_RECORD_MS * rate * 2) throw ChatFailure("RECORDING_TOO_SHORT")
            finish(rate, ::checkRecording)
        } catch(e:IllegalArgumentException){throw ChatFailure("RECORDING_TOO_SHORT")}
          finally {
            buffer.fill(0)
            try {observer.close()}finally {
                try {if(recorder.recordingState==AudioRecord.RECORDSTATE_RECORDING)recorder.stop()}catch(_:Exception){}
                try {recorder.release()}finally{active.compareAndSet(recorder,null)}
            }
        }
    }

    fun stop(){stopRequested=true}
    fun cancel(){cancelRequested=true;stopRequested=true;try {active.get()?.stop()}catch(_:Exception){}}
}
