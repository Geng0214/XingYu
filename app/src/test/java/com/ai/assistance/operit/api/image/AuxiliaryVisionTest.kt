package com.ai.assistance.operit.api.image

import com.ai.assistance.operit.api.chat.ModelGenerationGate
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.api.chat.llmprovider.ChatStreamEvent
import com.ai.assistance.operit.api.chat.llmprovider.OpenAiMessages
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.MessageImages
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.model.PromptImage
import com.ai.assistance.operit.data.model.RequestSnapshot
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AuxiliaryVisionTest {
    private val main = ModelConfigData(
        "main", "文字", "OpenAI 兼容", "https://chat.example/v1/chat/completions", "text", 30, "main-ref"
    )
    private val visual = main.copy(
        id = "visual", name = "识图", model = "vision", endpoint = "https://vision.example/v1/chat/completions",
        credentialRef = "visual-ref", visionEnabled = true
    )
    private val requests = mutableListOf<RequestSnapshot>()
    private val reads = mutableListOf<Pair<String, String>>()
    private val credentials = object : Credentials {
        override fun read(ref: String, endpoint: String): String {
            reads.add(ref to endpoint)
            return "test"
        }
    }
    private fun service(events: Flow<ChatStreamEvent>) = object : AIService {
        override fun sendMessage(request: RequestSnapshot, key: String): Flow<String> = error("必须检查完整结束事件")
        override fun sendEvents(request: RequestSnapshot, key: String): Flow<ChatStreamEvent> {
            assertTrue(ModelGenerationGate.busy())
            assertEquals("test", key)
            requests.add(request)
            return events
        }
    }

    private fun picture(n: Int): PromptImage {
        val bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), n.toByte(), 0xff.toByte(), 0xd9.toByte())
        return PromptImage(MessageImages.MIME_TYPE, 32, 24, MessageImages.sha256(bytes), bytes)
    }

    private suspend fun rejected(code: String, block: suspend () -> Unit) {
        try {
            block()
            fail("应拒绝请求 $code")
        } catch (failure: ChatFailure) {
            assertEquals(code, failure.code)
        }
    }

    @Test fun oneAnalysisUsesOnlyApprovedPicturesAndTheSelectedCredential() = runTest {
        val frames = listOf(picture(2), picture(1), picture(4))
        val answer = AuxiliaryVision.describe(
            service(flowOf(ChatStreamEvent.Reasoning, ChatStreamEvent.Text(" 云散了 "), ChatStreamEvent.RoundEnd)),
            credentials, main, visual, frames, video = true, verify = {}
        )
        assertEquals("云散了", answer)
        assertEquals(listOf(visual.credentialRef to visual.endpoint), reads)
        val request = requests.single()
        assertEquals(visual, request.config)
        assertTrue(request.tools.isEmpty())
        assertTrue(request.role.prompt.isEmpty())
        assertEquals("system", request.turns.first().role)
        assertEquals(AuxiliaryVision.instruction(true), request.turns.first().content)
        val turns = request.turns.drop(1)
        assertEquals(frames.size, turns.size)
        turns.forEachIndexed { index, turn ->
            assertEquals("user", turn.role)
            assertEquals(AuxiliaryVision.label(index, frames.size), turn.content)
            assertTrue(turn.materials.isEmpty())
            val sent = turn.images.single()
            assertNotSame(frames[index].data, sent.data)
            assertArrayEquals(frames[index].data, sent.data)
        }
        val wire = OpenAiMessages.encode(request.turns)
        OpenAiMessages.checkSize(wire)
        assertEquals(frames.size + 1, wire.length())
        assertFalse(ModelGenerationGate.busy())
    }

    @Test fun textExtractionSendsOnlyTheSelectedFrameAndReviewedInstruction() = runTest {
        val output = AuxiliaryVision.describe(
            service(flowOf(ChatStreamEvent.Text("第一行\n第二行"), ChatStreamEvent.RoundEnd)),
            credentials, main, visual, listOf(picture(3)), video = false, extractText = true
        ) {}
        val sent = requests.single()
        assertEquals("第一行\n第二行", output)
        assertEquals(2, sent.turns.size)
        assertEquals(AuxiliaryVision.instruction(false, true), sent.turns[0].content)
        assertNotEquals(AuxiliaryVision.instruction(false), sent.turns[0].content)
        assertTrue(sent.turns[0].content.contains("逐行转录"))
        assertTrue(sent.tools.isEmpty())
    }

    @Test fun disabledMainAndDuplicateConnectionCannotReceiveImages() = runTest {
        val client = service(flowOf(ChatStreamEvent.RoundEnd))
        for (candidate in listOf(main, main.copy(id = "alias", visionEnabled = true), visual.copy(visionEnabled = false))) {
            rejected("VISION_DISABLED") {
                AuxiliaryVision.describe(client, credentials, main, candidate, listOf(picture(1)), false) {}
            }
        }
        rejected("INPUT") {
            AuxiliaryVision.describe(client, credentials, main, visual, List(AuxiliaryVision.MAX_IMAGES + 1, ::picture), false) {}
        }
        assertTrue(reads.isEmpty())
        assertTrue(requests.isEmpty())
        assertFalse(ModelGenerationGate.busy())
    }

    @Test fun recheckAfterReadingKeyBlocksChangedAccessBeforeAnyUpload() = runTest {
        rejected("LOCKED") {
            AuxiliaryVision.describe(service(flowOf(ChatStreamEvent.RoundEnd)), credentials, main, visual, listOf(picture(1)), false) {
                if (reads.isNotEmpty()) throw ChatFailure("LOCKED")
            }
        }
        assertEquals(1, reads.size)
        assertTrue(requests.isEmpty())
        assertFalse(ModelGenerationGate.busy())
    }

    @Test fun partialOrEmptyAnswersNeverProduceAChatDraft() = runTest {
        val cases = listOf(
            "TRUNCATED" to flowOf(ChatStreamEvent.Text("不完整")),
            "EMPTY" to flowOf(ChatStreamEvent.Reasoning, ChatStreamEvent.RoundEnd),
            "PROTOCOL" to flowOf(ChatStreamEvent.RoundEnd, ChatStreamEvent.Text("多余")),
            "VISION_TEXT_LIMIT" to flowOf(ChatStreamEvent.Text("字".repeat(AuxiliaryVision.MAX_TEXT + 1)))
        )
        for ((code, events) in cases) {
            rejected(code) {
                AuxiliaryVision.describe(service(events), credentials, main, visual, listOf(picture(1)), false) {}
            }
            assertFalse(ModelGenerationGate.busy())
        }
    }

    @Test fun concurrentGenerationIsRejectedAndCancellationReleasesTheGate() = runTest {
        val entered = CompletableDeferred<Unit>()
        val pending = service(flow {
            entered.complete(Unit)
            awaitCancellation()
        })
        val job = launch {
            AuxiliaryVision.describe(pending, credentials, main, visual, listOf(picture(1)), false) {}
        }
        entered.await()
        try {
            rejected("MODEL_GENERATION_BUSY") {
                AuxiliaryVision.describe(pending, credentials, main, visual, listOf(picture(2)), true) {}
            }
            assertEquals(1, reads.size)
            assertEquals(1, requests.size)
        } finally {
            job.cancelAndJoin()
        }
        assertFalse(ModelGenerationGate.busy())
    }
}
