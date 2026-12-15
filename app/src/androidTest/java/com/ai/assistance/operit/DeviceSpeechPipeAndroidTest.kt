package com.ai.assistance.operit

import android.system.Os
import com.ai.assistance.operit.api.audio.withDeviceSpeechPipe
import com.ai.assistance.operit.data.model.ChatFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** 使用合成字节验证系统管道，不打开麦克风，不依赖设备的语音服务。 */
class DeviceSpeechPipeAndroidTest {
    @Test fun recognitionRequiresACompleteRead() = runBlocking {
        val expected = ByteArray(512) { it.toByte() }
        suspend fun consume(count: Int) = withDeviceSpeechPipe { input, output ->
            output.feed(CompletableDeferred()) { write -> write(expected, expected.size) }
            val buffer = ByteArray(count)
            if (count > 0) assertEquals(count, Os.read(input.fileDescriptor, buffer, 0, count))
            assertArrayEquals(expected.copyOf(count), buffer)
            "读完了"
        }
        assertEquals("读完了", consume(expected.size))
        for (count in listOf(0, expected.size - 1)) {
            val error = runCatching { consume(count) }.exceptionOrNull()
            assertEquals("DEVICE_SPEECH_INPUT", (error as ChatFailure).code)
        }
    }

    @Test fun earlyFinalStopsTheWriterAndCannotBePublished() = runBlocking {
        val released = CompletableDeferred<Unit>()
        val error = runCatching {
            withTimeout(3_000) {
                withDeviceSpeechPipe { _, output ->
                    val result = CompletableDeferred<String>()
                    output.feed(result) {
                        try {
                            result.complete("提前结束")
                            awaitCancellation()
                        } finally {
                            released.complete(Unit)
                        }
                    }
                    result.await()
                }
            }
        }.exceptionOrNull()
        assertEquals("DEVICE_SPEECH_INPUT", (error as ChatFailure).code)
        assertTrue(released.isCompleted)
    }
}
