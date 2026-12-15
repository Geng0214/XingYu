package com.ai.assistance.operit.api.audio

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.ai.assistance.operit.data.model.ChatFailure
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 传给设备端服务的只有只读管道，不落盘。服务必须实际读完这段 PCM 才能接受结果。 */
internal suspend fun withDeviceSpeechPipe(
    recognize: suspend (ParcelFileDescriptor, DeviceSpeechPipe) -> String
): String = withContext(Dispatchers.IO) {
    try {
        val (input, output) = ParcelFileDescriptor.createPipe()
        input.use {
            val text = output.use { recognize(input, DeviceSpeechPipe(output)) }
            // 部分系统会忽略 EXTRA_AUDIO_SOURCE。写端已关闭，仍有未读取的字节即拒绝结果。
            val probe = ByteArray(1)
            try {
                if (Os.read(input.fileDescriptor, probe, 0, 1) != 0) throw ChatFailure("DEVICE_SPEECH_INPUT")
            } finally {
                probe.fill(0)
            }
            text
        }
    } catch (_: ErrnoException) {
        throw ChatFailure("DEVICE_SPEECH_INPUT")
    } catch (_: IOException) {
        throw ChatFailure("DEVICE_SPEECH_INPUT")
    }
}

internal class DeviceSpeechPipe(private val output: ParcelFileDescriptor) {
    suspend fun feed(
        result: Deferred<String>,
        capture: suspend (write: suspend (ByteArray, Int) -> Unit) -> Unit
    ) = coroutineScope {
        val finished = AtomicBoolean()
        val writer = async(Dispatchers.IO) {
            val fd = output.fileDescriptor
            Os.fcntlInt(fd, OsConstants.F_SETFL, Os.fcntlInt(fd, OsConstants.F_GETFL, 0) or OsConstants.O_NONBLOCK)
            capture(::write)
            finished.set(true)
            // 分段会话以 EOF 为结束信号。必须等采集完成，才能进入最终结果等待。
            output.close()
        }
        try {
            select<Unit> {
                writer.onAwait { }
                result.onAwait {
                    if (!finished.get()) throw ChatFailure("DEVICE_SPEECH_INPUT")
                    writer.await()
                }
            }
        } finally {
            writer.cancel()
        }
    }

    private suspend fun write(bytes: ByteArray, count: Int) {
        var offset = 0
        while (offset < count) {
            currentCoroutineContext().ensureActive()
            val size = minOf(4096, count - offset)
            // 不能阻塞写满的管道，否则用户取消或设备断开时无法及时释放录音器。
            val written = withTimeoutOrNull(5_000) {
                var n = 0
                while (n == 0) {
                    try {
                        n = Os.write(output.fileDescriptor, bytes, offset, size)
                    } catch (e: ErrnoException) {
                        if (e.errno != OsConstants.EAGAIN) throw e
                    }
                    if (n == 0) delay(10)
                }
                n
            } ?: throw ChatFailure("DEVICE_SPEECH_INPUT")
            offset += written
        }
    }
}
