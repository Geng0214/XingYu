package com.ai.assistance.operit.ui.main

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.api.image.AuxiliaryVision
import com.ai.assistance.operit.api.image.LocalVisionMedia
import com.ai.assistance.operit.api.image.VisionFrame
import com.ai.assistance.operit.api.image.VisionPicture
import com.ai.assistance.operit.data.db.CompanionDao
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.errorText
import com.ai.assistance.operit.data.security.Credentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class VisionStep { PICK, FRAMES, REVIEW, TEXT, DIRECT }

internal class ChatVisionSession(
    val scope: RoleAccessScope,
    val chatId: String,
    val roleName: String,
    val main: ModelConfigData,
    val epoch: Long,
    val video: Boolean
) {
    var step by mutableStateOf(VisionStep.PICK)
    var busy by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var pictures by mutableStateOf<List<VisionPicture>>(emptyList())
    var frame by mutableStateOf<VisionFrame?>(null)
    val position = MutableStateFlow(0L)
    var auxiliary by mutableStateOf<ModelConfigData?>(null)
    var description by mutableStateOf("")
    var extractText by mutableStateOf(false)

    fun go(next: VisionStep) {
        if (busy != null) return
        when (next) {
            VisionStep.FRAMES -> if (!video || frame == null) return
            VisionStep.REVIEW -> if (pictures.isEmpty()) return
            VisionStep.DIRECT -> if (!video || !main.visionEnabled || pictures.singleOrNull()?.positionMs == null) return
            VisionStep.PICK, VisionStep.TEXT -> return
        }
        error = null
        step = next
    }

    fun addFrame() {
        val picture = frame?.picture ?: return
        if (busy != null || step != VisionStep.FRAMES || picture.positionMs != position.value ||
            pictures.size >= AuxiliaryVision.MAX_IMAGES) return
        if (pictures.any { it.image.sha256 == picture.image.sha256 }) {
            error = "这幅画面已选入，请换一个位置。"
            return
        }
        pictures = (pictures + picture).sortedBy { it.positionMs }
        error = null
    }
}

private data class VisionPick(val scope: RoleAccessScope, val chatId: String, val video: Boolean)

private fun CompanionState.hasPendingVisionConflict(chatId: String) =
    pendingImage != null || pendingMaterial != null || materialPreview != null || pendingSticker != null ||
        recordedVoice != null || followUps.containsKey(chatId)

internal class ChatVisionController(
    private val vm: CompanionViewModel,
    private val dao: () -> CompanionDao,
    private val credentials: () -> Credentials,
    private val service: AIService
) {
    private val active = MutableStateFlow<ChatVisionSession?>(null)
    val session = active.asStateFlow()
    private var picking: VisionPick? = null
    private var reading: Job? = null
    private var request: Job? = null

    init {
        vm.viewModelScope.launch {
            val chat = vm.state.map { it.scope to it.chatId }.distinctUntilChanged()
            combine(chat, vm.privacy.state) { target, lock -> target to lock }.collect { (target, lock) ->
                picking?.let { if (target != (it.scope to it.chatId)) picking = null }
                val page = active.value ?: return@collect
                if (target != (page.scope to page.chatId) || !lock.canAccess || !lock.foreground || lock.epoch != page.epoch) {
                    close()
                }
            }
        }
    }

    fun open(scope: RoleAccessScope, chatId: String) {
        if (picking == null && active.value == null) start(VisionPick(scope, chatId, false), emptyList())
    }

    fun reselect(page: ChatVisionSession) {
        if (active.value !== page || page.busy != null) return
        close()
        open(page.scope, page.chatId)
    }

    fun close() {
        active.value = null
        reading?.cancel()
        request?.cancel()
        picking = null
    }

    fun pick(page: ChatVisionSession, video: Boolean, launch: () -> Unit) {
        if (active.value !== page || page.busy != null || picking != null) return
        try {
            checkAccess(page)
            // 系统选择器会触发隐私锁。等待回调期间只留目标会话和文件类型。
            picking = VisionPick(page.scope, page.chatId, video)
            launch()
            active.value = null
            reading?.cancel()
        } catch (_: ActivityNotFoundException) {
            picking = null
            page.error = "系统文件选择器不可用。"
        } catch (_: SecurityException) {
            picking = null
            page.error = "无法打开本机文件选择器。"
        } catch (failure: ChatFailure) {
            page.error = errorText(failure.code)
        }
    }

    fun picked(video: Boolean, uris: List<Uri>) {
        val target = picking ?: return
        if (target.video != video) return
        vm.receiveExternalResult {
            // 未启用隐私锁时，系统也可能在 onResume 之前交付结果，此时不能开始读文件。
            vm.viewModelScope.launch {
                vm.privacy.state.first { it.canAccess && it.foreground }
                if (picking !== target) return@launch
                picking = null
                start(target, uris)
            }
        }
    }

    private fun start(target: VisionPick, uris: List<Uri>) {
        val state = vm.state.value
        val lock = vm.privacy.state.value
        if (!lock.foreground || !lock.canAccess || !state.ready || state.scope != target.scope ||
            state.chatId != target.chatId || state.hasPendingVisionConflict(target.chatId)) return
        val role = state.roles.firstOrNull { it.scope() == target.scope } ?: return
        val chat = state.chats.firstOrNull { it.id == target.chatId && it.roleId == target.scope.roleId } ?: return
        val main = state.configs.firstOrNull { it.id == chat.configId } ?: return
        val page = ChatVisionSession(target.scope, target.chatId, role.name, main, lock.epoch, target.video)
        active.value = page
        if (uris.isEmpty()) return
        page.busy = if (target.video) "正在本机读取视频…" else "正在本机处理图片…"
        reading = vm.viewModelScope.launch {
            try {
                val resolver = vm.getApplication<Application>().contentResolver
                verify(page)
                if (target.video) {
                    if (uris.size != 1) throw ChatFailure("INPUT")
                    LocalVisionMedia.frames(resolver, uris.single(), page.position) { checkAccess(page) }.collect { frame ->
                        checkAccess(page)
                        page.frame = frame
                        page.busy = null
                        page.step = VisionStep.FRAMES
                    }
                } else {
                    val pictures = LocalVisionMedia.photos(resolver, uris) { checkAccess(page) }
                    checkAccess(page)
                    page.pictures = pictures
                    page.busy = null
                    page.step = VisionStep.REVIEW
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                page.busy = null
                page.frame = null
                page.pictures = emptyList()
                page.error = visionError(error, "无法读取所选文件，请确认文件仍在本机且可访问。")
                page.step = VisionStep.PICK
            }
        }
    }

    fun seek(page: ChatVisionSession, positionMs: Long) {
        val frame = page.frame ?: return
        if (active.value !== page || page.step != VisionStep.FRAMES || page.busy != null ||
            positionMs !in 0 until frame.durationMs || positionMs == page.position.value) return
        page.error = null
        page.busy = "正在本机定位画面…"
        page.position.value = positionMs
    }

    fun analyze(page: ChatVisionSession, selected: ModelConfigData) {
        if (page.step != VisionStep.REVIEW || selected != page.auxiliary) return
        val images = page.pictures.map { it.prompt() }
        val extractText = page.extractText
        submit(page, if (extractText) "正在请求提取文字…" else "正在向辅助模型请求描述…") {
            val description = withContext(Dispatchers.IO) {
                AuxiliaryVision.describe(service, credentials(), page.main, selected, images, page.video, extractText) {
                    verify(page, selected)
                }
            }
            vm.privacy.withForegroundPermit(page.epoch) {
                checkAccess(page)
                // 进入文字预览后不再持有视频句柄或任何候选画面。
                reading?.cancel()
                page.frame = null
                page.pictures = emptyList()
                page.auxiliary = selected
                page.description = description
                page.step = VisionStep.TEXT
            }
        }
    }

    fun send(page: ChatVisionSession) {
        val text: String
        val picture: VisionPicture?
        when (page.step) {
            VisionStep.TEXT -> {
                text = page.description.trim()
                if (text.isBlank() || text.length > AuxiliaryVision.MAX_TEXT) return
                picture = null
            }
            VisionStep.DIRECT -> {
                if (!page.video || !page.main.visionEnabled) return
                picture = page.pictures.singleOrNull() ?: return
                if (picture.positionMs == null) return
                text = ""
            }
            else -> return
        }
        submit(page, "正在提交私聊消息…") {
            // 只提交本次确认的正文或单帧，不能借用输入框里的待发附件、引用或合并发送队列。
            val accepted = withContext(Dispatchers.IO) {
                verify(page)
                vm.chatCoordinator.send(page.scope, page.chatId, text, image = picture?.prompt())
            }
            if (!accepted) throw ChatFailure("MODEL_GENERATION_BUSY")
            if (active.value === page) {
                active.value = null
                reading?.cancel()
            }
        }
    }

    private fun submit(page: ChatVisionSession, status: String, block: suspend () -> Unit) {
        if (active.value !== page || page.busy != null || request?.isActive == true) return
        page.error = null
        page.busy = status
        request = vm.viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                page.error = visionError(error, "请求未完成，请检查服务配置和网络。")
            } finally {
                page.busy = null
            }
        }
    }

    private fun checkAccess(page: ChatVisionSession) {
        vm.privacy.withForegroundPermit(page.epoch) {
            val state = vm.state.value
            if (active.value !== page || !state.ready || state.scope != page.scope || state.chatId != page.chatId ||
                state.roles.none { it.scope() == page.scope } ||
                state.chats.none { it.id == page.chatId && it.roleId == page.scope.roleId }) throw ChatFailure("ACCESS")
            if (state.chats.none { it.id == page.chatId && it.configId == page.main.id } || page.main !in state.configs) {
                throw ChatFailure("MODEL_CONFIG_CHANGED")
            }
            if (state.hasPendingVisionConflict(page.chatId)) throw ChatFailure("VISION_PENDING")
        }
    }

    private suspend fun verify(page: ChatVisionSession, auxiliary: ModelConfigData? = null) {
        checkAccess(page)
        val saved = dao()
        val chat = saved.chat(page.scope.roleId, page.scope.spaceId, page.chatId) ?: throw ChatFailure("ACCESS")
        if (chat.configId != page.main.id || saved.config(chat.configId) != page.main ||
            (auxiliary != null && (auxiliary !in vm.state.value.configs || saved.config(auxiliary.id) != auxiliary))) {
            throw ChatFailure("MODEL_CONFIG_CHANGED")
        }
        val state = vm.state.value
        if (state.working || state.busyChat != null || state.generatingImageId != null || state.voiceRecording ||
            state.voiceConversation != null || state.transcribingVoice) throw ChatFailure("MODEL_GENERATION_BUSY")
        currentCoroutineContext().ensureActive()
        checkAccess(page)
    }
}

private fun visionError(error: Exception, message: String): String {
    if (error !is ChatFailure) return message
    return when (error.code) {
        "VISION_PENDING" -> "私聊有待发内容，请先处理后再打开辅助视觉。"
        "VISION_COUNT" -> "一次请选择 1 至 ${AuxiliaryVision.MAX_IMAGES} 张图片。"
        "VISION_TEXT_LIMIT" -> "描述超过 ${AuxiliaryVision.MAX_TEXT} 字，未采用这次结果。"
        "VISION_FRAME" -> "无法解码所选画面，请检查视频是否完整，或选择设备支持的视频格式。"
        "VISION_SIZE" -> "视频分辨率过高或可用内存不足，请选择不超过 4096 × 2160 像素的视频。"
        "VISION_BYTES" -> "选中画面的 JPEG 超过 1 MiB，无法作为聊天图片发送。"
        "MUSIC_LIMIT" -> "本机视频最大 512 MiB，最长 6 小时。"
        "MUSIC_CHANGED" -> "视频已更改，请重新选择。"
        "TIMEOUT" -> "请求超时，未取得完整描述。"
        else -> errorText(error.code)
    }
}
