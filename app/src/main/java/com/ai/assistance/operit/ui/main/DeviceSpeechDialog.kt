package com.ai.assistance.operit.ui.main

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RecordedVoice
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.SpeechServices
import com.ai.assistance.operit.data.model.errorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed class DeviceSpeechTarget(val recording: RecordedVoice?) {
    data object Test : DeviceSpeechTarget(null)
    class Draft(
        val scope: RoleAccessScope,
        val chatId: String,
        recording: RecordedVoice?,
        val insert: (String) -> Boolean
    ) : DeviceSpeechTarget(recording)

    fun requireCurrent(state: CompanionState) {
        if (recording !== state.recordedVoice ||
            (this is Draft && (scope != state.scope || chatId != state.chatId))
        ) throw ChatFailure("ACCESS")
    }
}

internal fun speechIssueText(code: String): String = when (code) {
    "DEVICE_SPEECH_VERSION" -> "本机实时听写需要 Android 12 或更高版本。"
    "DEVICE_SPEECH_INPUT_VERSION" -> "本机识别录音和通话需要 Android 13 或更高版本。"
    "DEVICE_SPEECH_MISSING" -> "系统没有可用的设备端识别服务。请检查系统语音设置。"
    "DEVICE_SPEECH_LANGUAGE" -> "本机缺少普通话识别支持，请在系统语音设置中检查简体中文离线语言包。"
    "DEVICE_SPEECH_CHECK" -> "系统服务无法确认本机识别能力，本次识别已停止。"
    "DEVICE_SPEECH_TIMEOUT" -> "等待设备端识别服务超时，请重新开始。"
    "DEVICE_SPEECH_EMPTY" -> "没有识别到清晰的话语，请重新说一次。"
    "DEVICE_SPEECH_AUDIO" -> "本机识别器无法读取音频，请检查麦克风和设备连接。"
    "DEVICE_SPEECH_INPUT" -> "本机识别器没有完整读取录音，本次结果已丢弃。"
    "DEVICE_SPEECH_RESULT" -> "本机识别结果无效，本次没有保存文字。"
    "DEVICE_SPEECH_OFFLINE" -> "系统服务无法离线完成识别，星语已停止本次识别。"
    "DEVICE_SPEECH_FAILED" -> "本机识别服务未能完成本次识别，请检查系统语音设置。"
    else -> errorText(code)
}

private enum class DeviceSpeechStage { IDLE, CONNECTING, LISTENING, FINISHING, FINISHED }

@Composable
internal fun rememberDeviceSpeechIssue(vm: CompanionViewModel, recordedAudio: Boolean): String? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var issue by remember(vm, recordedAudio) { mutableStateOf(vm.deviceSpeechIssue(recordedAudio)) }
    DisposableEffect(vm, lifecycle, recordedAudio) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) issue = vm.deviceSpeechIssue(recordedAudio)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return issue
}

@Composable
internal fun DeviceSpeechDialog(vm: CompanionViewModel, target: DeviceSpeechTarget, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val privacy by vm.privacy.state.collectAsState()
    val recorded = target.recording != null
    var stage by remember { mutableStateOf(DeviceSpeechStage.IDLE) }
    var job by remember { mutableStateOf<Job?>(null) }
    var stop by remember { mutableStateOf(CompletableDeferred<Unit>()) }
    var permit by remember { mutableLongStateOf(privacy.epoch) }
    var text by remember { mutableStateOf("") }
    var issue by remember { mutableStateOf("") }
    var level by remember { mutableFloatStateOf(0f) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val busy = stage == DeviceSpeechStage.CONNECTING || stage == DeviceSpeechStage.LISTENING ||
        stage == DeviceSpeechStage.FINISHING

    fun close() {
        job?.cancel()
        text = ""
        latestDismiss()
    }

    DisposableEffect(lifecycle) {
        // 没有开启应用锁时也不能在后台保留听写会话或中间字幕。
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) close() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            job?.cancel()
        }
    }
    LaunchedEffect(privacy.canAccess, privacy.foreground, privacy.epoch) {
        if (!privacy.canAccess || !privacy.foreground || privacy.epoch != permit) close()
    }

    fun start() {
        if (job?.isActive == true) return
        val signal = CompletableDeferred<Unit>()
        stop = signal
        text = ""
        level = 0f
        issue = ""
        stage = if (recorded) DeviceSpeechStage.FINISHING else DeviceSpeechStage.CONNECTING
        job = scope.launch {
            try {
                permit = vm.privacy.permit()
                val finalText = vm.recognizeDeviceSpeech(
                    target, permit, signal,
                    onReady = { stage = DeviceSpeechStage.LISTENING },
                    onVolume = { level = ((it + 2f) / 14f).coerceIn(0f, 1f) },
                    onPartial = { text = it },
                    onFinishing = { stage = DeviceSpeechStage.FINISHING }
                )
                text = finalText
                stage = DeviceSpeechStage.FINISHED
            } catch (e: CancellationException) {
                throw e
            } catch (e: ChatFailure) {
                issue = speechIssueText(e.code)
            } finally {
                if (stage != DeviceSpeechStage.FINISHED) {
                    text = ""
                    stage = DeviceSpeechStage.IDLE
                }
            }
        }
    }

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start() else issue = errorText("MICROPHONE_PERMISSION")
    }

    AlertDialog(
        onDismissRequest = { close() },
        title = {
            Text(when {
                target == DeviceSpeechTarget.Test -> "实时识别测试"
                recorded -> "本机识别录音"
                else -> "本机实时听写"
            })
        },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("普通话 · 仅用本机离线识别，录音不上传。")
                Text(when {
                    target == DeviceSpeechTarget.Test -> "使用系统麦克风试说，最多 60 秒。测试文字只显示在这里，关闭即清除。"
                    recorded -> "使用预览中的录音。若系统忽略录音输入，可能开启麦克风，星语会拒绝未读完录音的结果。"
                    else -> "由系统选择麦克风，最多听写 60 秒。可在结束后修改文字，放入输入框后由你发送。"
                }, style = MaterialTheme.typography.bodySmall)
                val status = when (stage) {
                    DeviceSpeechStage.IDLE -> "准备好后点下方按钮开始。"
                    DeviceSpeechStage.CONNECTING -> "正在检查本机识别服务…"
                    DeviceSpeechStage.LISTENING -> "正在听，请说话"
                    DeviceSpeechStage.FINISHING -> "正在识别…"
                    DeviceSpeechStage.FINISHED -> "识别完成"
                }
                Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
                if (stage == DeviceSpeechStage.LISTENING) {
                    LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth())
                } else if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (stage == DeviceSpeechStage.FINISHED && target is DeviceSpeechTarget.Draft) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { if (it.length <= SpeechServices.MAX_TRANSCRIPT_CHARS) { text = it; issue = "" } },
                        label = { Text("识别文字") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2, maxLines = 7
                    )
                } else if (text.isNotBlank()) {
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                } else if (busy) {
                    Text("中间文字会随识别更新，部分设备只提供最终结果。", style = MaterialTheme.typography.bodySmall)
                }
                if (issue.isNotBlank()) Text(
                    issue, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error
                )
                if (!busy) OutlinedButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        start()
                    } else microphone.launch(Manifest.permission.RECORD_AUDIO)
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(when {
                        stage == DeviceSpeechStage.FINISHED -> "重新识别"
                        recorded -> "在本机识别录音"
                        else -> "开始实时识别"
                    })
                }
            }
        },
        confirmButton = {
            if (stage == DeviceSpeechStage.LISTENING) {
                TextButton(onClick = { stop.complete(Unit); stage = DeviceSpeechStage.FINISHING }) { Text("说完了") }
            }
            if (stage == DeviceSpeechStage.FINISHED && target is DeviceSpeechTarget.Draft) {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    try {
                        vm.privacy.withForegroundPermit(permit) {
                            target.requireCurrent(vm.state.value)
                            if (target.insert(text)) {
                                if (recorded) vm.dismissRecordedVoice()
                                close()
                            } else issue = "加上原草稿后超过 12000 个字符，请缩短识别文字。"
                        }
                    } catch (e: ChatFailure) {
                        issue = speechIssueText(e.code)
                    }
                }) { Text("放入输入框") }
            }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text(if (busy) "取消识别" else "关闭") } }
    )
}
