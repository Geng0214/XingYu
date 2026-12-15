package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.api.audio.CommunicationDevice
import com.ai.assistance.operit.data.model.RoleAccessScope

internal data class ChatVoiceDevices(val input: CommunicationDevice, val output: CommunicationDevice)

@Composable
internal fun ChatVoiceInput(
    scope: RoleAccessScope,
    chatId: String,
    devices: ChatVoiceDevices,
    state: CompanionState,
    vm: CompanionViewModel,
    modifier: Modifier = Modifier
) {
    var cancelOnRelease by remember { mutableStateOf(false) }
    val enabled = state.voiceRecording || (!state.working && !state.transcribingVoice &&
        state.speakingMessageId == null && state.voiceConversation == null && state.recordedVoice == null &&
        state.busyChat == null && state.generatingImageId == null)
    val canPress by rememberUpdatedState(enabled)

    fun start() = vm.startVoiceRecording(scope, chatId, devices.input, devices.output)
    fun finish(preview: Boolean) {
        // 连接设备可能比手势更久。松手时直接读录音状态，避免未就绪的麦克风在手指离开后继续采集。
        val active = vm.state.value
        if (active.scope != scope || active.chatId != chatId || !active.voiceRecording) return
        if (preview && active.voiceRecordingReady) vm.stopVoiceRecording() else vm.cancelVoiceCapture()
    }
    fun activate(): Boolean {
        if (!enabled) return false
        if (vm.state.value.voiceRecording) finish(preview = true) else start()
        return true
    }

    val colors = MaterialTheme.colorScheme
    val background = when {
        cancelOnRelease -> colors.errorContainer
        state.voiceRecordingReady -> colors.primary
        else -> colors.surfaceVariant
    }
    val foreground = when {
        cancelOnRelease -> colors.onErrorContainer
        state.voiceRecordingReady -> colors.onPrimary
        enabled -> colors.onSurfaceVariant
        else -> colors.onSurface.copy(alpha = 0.38f)
    }
    Surface(
        modifier = modifier.heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (!enabled) disabled()
                onClick(label = when {
                    state.voiceRecordingReady -> "停止并预览"
                    state.voiceRecording -> "取消连接"
                    else -> "开始录音"
                }) { activate() }
            }
            .onKeyEvent { event ->
                if (event.key != Key.Enter && event.key != Key.Spacebar && event.key != Key.DirectionCenter) false
                else if (event.type == KeyEventType.KeyUp) activate() else true
            }
            .focusable(enabled)
            // 就绪信号、录音提示和上滑状态都会触发重组。手势只随会话或设备变化而重建。
            .pointerInput(vm, scope, chatId, devices) {
                val cancelDistance = 56.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!canPress || vm.state.value.voiceRecording) return@awaitEachGesture
                    down.consume()
                    val startY = down.position.y
                    var released = false
                    start()
                    try {
                        while (true) {
                            val touch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (touch.isConsumed) break
                            cancelOnRelease = startY - touch.position.y >= cancelDistance
                            touch.consume()
                            if (!touch.pressed) {
                                released = true
                                break
                            }
                        }
                    } finally {
                        finish(preview = released && !cancelOnRelease)
                        cancelOnRelease = false
                    }
                }
            },
        color = background,
        contentColor = foreground,
        shape = RoundedCornerShape(14.dp)
    ) {
        Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(when {
                cancelOnRelease -> "松开取消"
                state.voiceRecordingReady -> "松开预览 · 上滑取消"
                state.voiceRecording -> "正在连接…"
                else -> "按住说话"
            }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}
