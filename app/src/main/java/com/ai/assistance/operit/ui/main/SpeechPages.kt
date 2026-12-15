package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ai.assistance.operit.api.audio.SpeechEndpoint
import com.ai.assistance.operit.api.audio.CommunicationDevice
import com.ai.assistance.operit.api.audio.RoleSpeechVoice
import com.ai.assistance.operit.api.audio.VoiceRecognition
import com.ai.assistance.operit.api.audio.validVoiceId
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.ai.assistance.operit.data.model.*

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SpeechServiceSettingsPage(state:CompanionState,vm:CompanionViewModel,onBack:()->Unit) {
    BackHandler(onBack=onBack)
    var selected by remember {mutableStateOf<String?>(state.speechServiceConfigs.firstOrNull()?.id)}
    val config=state.speechServiceConfigs.firstOrNull {it.id==selected}
    var kind by remember(selected,config?.version){mutableStateOf(config?.kind?:SpeechServices.TRANSCRIPTION)}
    var endpoint by remember(selected,config?.version){mutableStateOf(config?.endpoint?:"")}
    var model by remember(selected,config?.version){mutableStateOf(config?.model?:if(kind==SpeechServices.TRANSCRIPTION)"whisper-1" else "gpt-4o-mini-tts")}
    var voice by remember(selected,config?.version){mutableStateOf(config?.voice?:"alloy")}
    var timeout by remember(selected,config?.version){mutableStateOf((config?.timeoutSeconds?:120).toString())}
    var key by remember(selected,config?.version){mutableStateOf("")}
    var issue by remember {mutableStateOf("")}
    var confirm by remember {mutableStateOf(false)}
    var testDeviceSpeech by remember { mutableStateOf(false) }
    val deviceIssue = rememberDeviceSpeechIssue(vm, recordedAudio = false)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
            Column {Text("语音服务",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold);Text("录音识别与 AI 回复朗读使用独立配置",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=24.dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
            Text("本机离线识别", style = MaterialTheme.typography.titleMedium)
            Text(
                if (deviceIssue == null) "可在聊天麦克风中选择实时听写。每次开始前会检查设备端识别能力，不上传录音。" else speechIssueText(deviceIssue),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(enabled = deviceIssue == null && !state.working, onClick = { testDeviceSpeech = true }) {
                Text("实时识别测试")
            }
            HorizontalDivider()
            Text("在线语音服务", style = MaterialTheme.typography.titleMedium)
            RoleVoiceSettings(state)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                state.speechServiceConfigs.forEach {FilterChip(selected==it.id,{selected=it.id},label={Text(it.name)})}
                AssistChip(onClick={selected=null;kind=SpeechServices.TRANSCRIPTION;endpoint="";model="whisper-1";voice="alloy";key=""},label={Text("＋ 新服务")})
            }
            Text("用途",style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(kind==SpeechServices.TRANSCRIPTION,{kind=SpeechServices.TRANSCRIPTION;if(config==null)model="whisper-1"},label={Text("录音转文字")})
                FilterChip(kind==SpeechServices.SYNTHESIS,{kind=SpeechServices.SYNTHESIS;if(config==null)model="gpt-4o-mini-tts"},label={Text("文字转语音")})
            }
            OutlinedTextField(endpoint,{endpoint=it;issue=""},Modifier.fillMaxWidth(),label={Text("HTTPS 语音地址")},placeholder={Text("https://api.example.com/v1")},singleLine=true,
                supportingText={Text("接受域名、/v1 或完整 ${if(kind==SpeechServices.TRANSCRIPTION)"/audio/transcriptions" else "/audio/speech"} 地址。")})
            OutlinedTextField(model,{if(it.length<=200)model=it},Modifier.fillMaxWidth(),label={Text("模型")},singleLine=true)
            if(kind==SpeechServices.SYNTHESIS)OutlinedTextField(voice,{if(it.length<=100)voice=it},Modifier.fillMaxWidth(),label={Text("服务音色标识")},placeholder={Text("alloy")},singleLine=true)
            OutlinedTextField(key,{key=it},Modifier.fillMaxWidth(),label={Text("API Key")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),singleLine=true,
                supportingText={Text(if(config==null)"独立加密保存，只发往确认的语音地址。" else "已保存的 Key 不回显；地址不变时可留空。")})
            OutlinedTextField(timeout,{if(it.length<=3)timeout=it},Modifier.fillMaxWidth(),label={Text("请求超时（15–300 秒）")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            if(issue.isNotEmpty())Text(issue,color=MaterialTheme.colorScheme.error)
            Button(enabled=!state.working,onClick={
                try {
                    val normalized=SpeechEndpoint.complete(endpoint,kind)
                    if (kind == SpeechServices.SYNTHESIS) require(validVoiceId(voice.trim()))
                    val candidate=SpeechServiceConfig(selected?:"preview","预览",kind,normalized,model.trim(),if(kind==SpeechServices.SYNTHESIS)voice.trim() else "",timeout.toInt(),"pending",1)
                    SpeechServices.validateConfig(candidate);require(key.isNotBlank()||(config!=null&&config.endpoint==normalized));issue="";confirm=true
                }catch(_:Exception){issue="请检查用途、HTTPS 地址、模型、音色标识、超时和密钥。"}
            }){Icon(Icons.Default.Mic,null);Spacer(Modifier.width(8.dp));Text("保存语音服务")}
            Text("聊天录音最长 60 秒，确认在线转写后才上传。通话按开始时选定的方式逐轮识别。消息朗读和通话都会把文字及音色标识发送给选定的合成服务，合成音频只在内存中播放。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (testDeviceSpeech) DeviceSpeechDialog(vm, DeviceSpeechTarget.Test) { testDeviceSpeech = false }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("确认语音目的地")},text={Text("${if(kind==SpeechServices.TRANSCRIPTION)"录音 WAV" else "朗读文字及音色标识"}与 API Key 将发送到：\n\n${SpeechEndpoint.complete(endpoint,kind)}\n\n模型：${model.trim()}${if(kind==SpeechServices.SYNTHESIS)"\n音色：${voice.trim()}" else ""}\n\n请确认该地址由你信任的提供方运营。")},
        confirmButton={TextButton(onClick={confirm=false;vm.saveSpeechServiceConfig(selected,kind,endpoint,model,voice,timeout.toInt(),key){selected=it;key=""}}){Text("确认并保存")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}

@Composable internal fun VoiceTranscriptionDialog(
    state: CompanionState, vm: CompanionViewModel, onSettings: () -> Unit, onLocalDraft: (String) -> Boolean
) {
    val recording=state.recordedVoice?:return
    val scope = state.scope ?: return
    val chatId = state.chatId ?: return
    val configs=state.speechServiceConfigs.filter {it.kind==SpeechServices.TRANSCRIPTION}
    var selected by remember(recording, configs) { mutableStateOf<VoiceRecognition.Online?>(null) }
    val online = selected
    val deviceIssue = rememberDeviceSpeechIssue(vm, recordedAudio = true)
    var local by remember(recording, scope, chatId) { mutableStateOf(false) }
    if (local) {
        DeviceSpeechDialog(vm, DeviceSpeechTarget.Draft(scope, chatId, recording, onLocalDraft)) { local = false }
        return
    }
    AlertDialog(onDismissRequest={if(!state.transcribingVoice)vm.dismissRecordedVoice()},icon={Icon(Icons.Default.Mic,null)},title={Text("语音预览")},text={
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("录音时长：${"%.1f".format(recording.durationMs/1000.0)} 秒 · 16 kHz 单声道")
            Text("可以直接发送为语音消息，或先识别成文字再编辑。发送上限 30 秒。",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(
                enabled = deviceIssue == null && !state.transcribingVoice && !state.voiceRecording,
                onClick = { selected = null; local = true }, modifier = Modifier.fillMaxWidth()
            ) { Text(VoiceRecognition.OnDevice.name) }
            if (deviceIssue != null) Text(speechIssueText(deviceIssue), style = MaterialTheme.typography.bodySmall)
            if(configs.isEmpty()) {
                Text("尚未配置在线转写。录音只保存在本机内存中。")
                OutlinedButton(onClick=onSettings,modifier=Modifier.fillMaxWidth()){Text("打开语音服务设置")}
            } else {
                Text("在线转写",style=MaterialTheme.typography.labelLarge)
                configs.forEach { item ->
                    FilterChip(online?.config == item, { selected = VoiceRecognition.Online(item) },
                        enabled = !state.transcribingVoice, label = { Text(item.name) })
                }
                if (online != null) VoiceDestinationCard(online.config.model, online.endpoint, "确认后上传 WAV 录音，识别结果只放入可编辑输入框。")
            }
            if(state.transcribingVoice)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp);Text("正在识别…")}
        }
    },confirmButton={Row {
        TextButton(enabled=!state.transcribingVoice && !state.voiceRecording && recording.durationMs <= MessageVoices.MAX_DURATION_MS,onClick={vm.sendVoice {}}){Text("发送语音")}
        if(online!=null)TextButton(enabled=!state.transcribingVoice && !state.voiceRecording,onClick={vm.transcribeVoice(online)}){Text("上传并识别")}
    }},dismissButton={
        TextButton(onClick={if(state.transcribingVoice)vm.stopSpeech()else vm.dismissRecordedVoice()}){Text(if(state.transcribingVoice)"停止" else "丢弃")}
    })
}

@Composable internal fun VoiceCaptureStartDialog(
    role: RoleEntity, chat: ChatEntity, vm: CompanionViewModel,
    onDismiss: () -> Unit, onSelect: (ChatVoiceDevices) -> Unit, onLocalDraft: (String) -> Boolean
) {
    var input by remember(role.id,chat.id){mutableStateOf<CommunicationDevice?>(null)}
    var output by remember(role.id,chat.id){mutableStateOf<CommunicationDevice?>(null)}
    val deviceIssue = rememberDeviceSpeechIssue(vm, recordedAudio = false)
    var local by remember(role.scope(), chat.id) { mutableStateOf(false) }
    if (local) {
        DeviceSpeechDialog(vm, DeviceSpeechTarget.Draft(role.scope(), chat.id, null, onLocalDraft)) { local = false }
        return
    }
    AlertDialog(onDismissRequest=onDismiss,icon={Icon(Icons.Default.Mic,null)},title={Text("语音输入")},text={
        Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedButton(enabled = deviceIssue == null, onClick = { local = true }, modifier = Modifier.fillMaxWidth()) {
                Text("本机实时听写")
            }
            Text(if (deviceIssue == null) "使用系统麦克风离线识别普通话，确认后放入输入框。" else speechIssueText(deviceIssue),
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("按住录音", style = MaterialTheme.typography.titleSmall)
            Text("选择和 ${role.name} 聊天时使用的设备。回到聊天后按住说话，出现「正在录音」再开口。")
            VoiceAudioPicker(vm,input,output,{input=it},{output=it})
            Text("按住时连接麦克风，松开预览，上滑取消。连接耳麦时会使用所选输出设备，准备期间的采样会丢弃。语音消息最长 30 秒，转文字可录 60 秒。确认发送或识别前，录音只保存在本机内存中。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },confirmButton={TextButton(enabled=voiceDevicePairReady(input,output),onClick={
        onSelect(ChatVoiceDevices(requireNotNull(input), requireNotNull(output)))
    }){Text("使用所选设备")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable internal fun SingleAudioStatus(state:CompanionState,vm:CompanionViewModel) {
    val label=when {
        state.voiceRecording->if(state.voiceRecordingReady)"正在录音 · 最长 60 秒" else "正在连接麦克风，请稍候"
        state.speakingMessageId!=null->when(state.singleSpeechStage) {
            SingleSpeechStage.CONNECTING->"正在连接播放设备"
            SingleSpeechStage.SYNTHESIZING->"正在合成这条回复的语音"
            SingleSpeechStage.PREPARING->"正在确认声音播放位置"
            SingleSpeechStage.PLAYING->"正在朗读回复"
            null->return
        }
        else->return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(label,Modifier.weight(1f).semantics {liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium)
        TextButton(onClick={if(state.voiceRecording)vm.cancelVoiceCapture()else vm.stopSpeech()},modifier=Modifier.heightIn(min=48.dp)) {
            Text(if(state.voiceRecording)"取消录音" else "停止朗读")
        }
    }
}

@Composable internal fun SpeechPlaybackDialog(role:RoleEntity,messages:List<MessageEntity>,chatId:String,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val picker = rememberRoleVoicePicker(role, state.speechServiceConfigs)
    val voice = picker.choice
    val valid=messages.all {message->runCatching {SpeechServices.validateSpeechText(message.content)}.isSuccess}
    var output by remember(role.id,chatId,messages.firstOrNull()?.id) {mutableStateOf<CommunicationDevice?>(null)}
    AlertDialog(onDismissRequest=onDismiss,icon={Icon(Icons.Default.Mic,null)},title={Text("朗读后续消息")},text={
        Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("从选中的位置开始，按聊天顺序朗读 ${messages.size} 条完整消息。")
            Text(messages.firstOrNull()?.content.orEmpty(),maxLines=8)
            VoiceAudioPicker(vm,null,output,{},{output=it},includeInputs=false)
            if(!valid)Text("这条回复超过 4096 字符或包含无效字符，不能直接合成。",color=MaterialTheme.colorScheme.error)
            RoleVoicePicker(picker)
            if (voice != null) VoiceDestinationCard(
                "${voice.service.model} · ${voice.voice}", voice.service.endpoint,
                "确认后将依次发送这 ${messages.size} 条消息的正文和音色标识，合成音频仅在内存中播放。"
            )
        }
    },confirmButton={if(voice!=null)TextButton(enabled=valid&&output!=null&&state.speakingMessageId==null,onClick={onDismiss();vm.speakMessages(role.scope(),chatId,messages.map {it.id},voice,requireNotNull(output))}){Text("开始朗读")}},
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable internal fun VoiceConversationStartDialog(role:RoleEntity,chat:ChatEntity,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit,onStart:(VoiceRecognition,RoleSpeechVoice,CommunicationDevice,CommunicationDevice,Boolean)->Unit) {
    val transcription=state.speechServiceConfigs.filter {it.kind==SpeechServices.TRANSCRIPTION}
    val picker = rememberRoleVoicePicker(role, state.speechServiceConfigs)
    val voice = picker.choice
    val deviceIssue = rememberDeviceSpeechIssue(vm, recordedAudio = true)
    var recognition by remember(role.scope(), chat.id, transcription, deviceIssue) { mutableStateOf<VoiceRecognition?>(null) }
    var input by remember(role.id,chat.id) {mutableStateOf<CommunicationDevice?>(null)}
    var output by remember(role.id,chat.id) {mutableStateOf<CommunicationDevice?>(null)}
    var autoPause by remember(role.id, chat.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest=onDismiss,icon={Icon(Icons.Default.Call,null)},title={Text("与 ${role.name} 开始语音会话")},text={
        Column(Modifier.heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("通话会依次录音、识别、发送消息并朗读回复。回复期间可以随时打断。")
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = autoPause, role = Role.Switch, onValueChange = { autoPause = it }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("停顿后自动提交", style = MaterialTheme.typography.labelLarge)
                    Text("在本机检测说话后的停顿。也可以点「说完了」提交。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = autoPause, onCheckedChange = null)
            }
            VoiceAudioPicker(vm,input,output,{input=it},{output=it})
            Text("选择每轮识别方式", style = MaterialTheme.typography.labelLarge)
            FilterChip(
                selected = recognition == VoiceRecognition.OnDevice, enabled = deviceIssue == null,
                onClick = { recognition = VoiceRecognition.OnDevice }, label = { Text(VoiceRecognition.OnDevice.name) }
            )
            if (deviceIssue != null) Text(speechIssueText(deviceIssue), style = MaterialTheme.typography.bodySmall)
            transcription.forEach { item ->
                val option = VoiceRecognition.Online(item)
                FilterChip(recognition == option, { recognition = option }, label = { Text("在线 · ${item.name}") })
            }
            when (val selected = recognition) {
                VoiceRecognition.OnDevice -> Text(
                    "本机实时识别，录音和中间文字不上传。每轮识别完成后，最终文字将自动发送给当前聊天模型。",
                    color = MaterialTheme.colorScheme.primary
                )
                is VoiceRecognition.Online -> VoiceDestinationCard(selected.config.model, selected.endpoint, "每轮录音会自动上传到这里，识别文字会发送给当前聊天模型。")
                null -> if (transcription.isEmpty() && deviceIssue != null) Text("当前没有可用的识别方式。")
            }
            RoleVoicePicker(picker)
            if (voice != null) VoiceDestinationCard("${voice.service.model} · ${voice.voice}", voice.service.endpoint, "每轮角色回复和音色标识会发送到这里合成语音。")
            Text("会话只在当前聊天和前台有效。切换页面、锁定应用或进入后台会立即结束；识别文字和 AI 回复仍按普通聊天保存在加密数据库中，音频不落盘。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },confirmButton={TextButton(enabled=recognition!=null&&voice!=null&&voiceDevicePairReady(input,output),onClick={onStart(requireNotNull(recognition),requireNotNull(voice),requireNotNull(input),requireNotNull(output),autoPause)}){Text("连接设备并开始")}},
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable private fun VoiceDestinationCard(title:String,endpoint:String,note:String) {
    Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(title,fontWeight=FontWeight.SemiBold);Text(endpoint,style=MaterialTheme.typography.bodySmall)
            Text(note,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable internal fun VoiceConversationDialog(ui:VoiceConversationUi,vm:CompanionViewModel) {
    BackHandler {vm.endVoiceConversation()}
    val live = ui.stage == VoiceConversationStage.LISTENING && ui.transcriptionEndpoint.isEmpty()
    var input by remember(ui.id,ui.stage) {mutableStateOf<CommunicationDevice?>(null)}
    var output by remember(ui.id,ui.stage) {mutableStateOf<CommunicationDevice?>(null)}
    val status=if(ui.reconnecting)"正在停止上一轮" else when(ui.stage) {
        VoiceConversationStage.CONNECTING->"正在连接音频设备"
        VoiceConversationStage.LISTENING->"正在听你说"
        VoiceConversationStage.TRANSCRIBING->"正在识别"
        VoiceConversationStage.GENERATING->"${ui.roleName} 正在回应"
        VoiceConversationStage.SYNTHESIZING->"正在准备声音"
        VoiceConversationStage.SPEAKING->"${ui.roleName} 正在说话"
        VoiceConversationStage.PAUSED->"语音会话已暂停"
        VoiceConversationStage.ENDED->"语音会话已结束"
    }
    Dialog(onDismissRequest=vm::endVoiceConversation,properties=DialogProperties(dismissOnBackPress=true,dismissOnClickOutside=false,usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick=vm::endVoiceConversation){Icon(Icons.Default.KeyboardArrowDown,"返回文字聊天")}
                    Text("语音会话 · 第 ${ui.turn} 轮",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    IconButton(onClick=vm::endVoiceConversation){Icon(Icons.Default.CallEnd,"结束语音会话",tint=MaterialTheme.colorScheme.error)}
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Surface(shape=CircleShape,color=if(ui.stage==VoiceConversationStage.PAUSED)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer) {
                        Box(Modifier.size(88.dp),contentAlignment=Alignment.Center) {
                            Icon(when(ui.stage){VoiceConversationStage.LISTENING->Icons.Default.Hearing;VoiceConversationStage.SPEAKING->Icons.AutoMirrored.Filled.VolumeUp;VoiceConversationStage.PAUSED->Icons.Default.ErrorOutline;else->Icons.Default.GraphicEq},null,Modifier.size(40.dp),tint=if(ui.stage==VoiceConversationStage.PAUSED)MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Text(status,Modifier.semantics {liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                    Text(when {
                        ui.reconnecting->"等待上一轮录音、请求和播放停止后再连接。"
                        ui.stage==VoiceConversationStage.CONNECTING->"正在准备麦克风和播放设备，请在显示‘正在听你说’后再开口。"
                        ui.stage==VoiceConversationStage.LISTENING->if (ui.autoPause) "说完停顿约 1 秒会自动提交，也可以点「说完了」。" else "说完后点「说完了」，最多录制 60 秒。"
                        ui.stage==VoiceConversationStage.PAUSED->speechIssueText(ui.errorCode)
                        else->"可以点“打断并说话”停止当前步骤。"
                    },style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(ui.stage==VoiceConversationStage.CONNECTING||ui.reconnecting)LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("麦克风：${ui.inputName}\n播放到：${ui.outputName}",Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(ui.stage==VoiceConversationStage.PAUSED)VoiceAudioPicker(vm,input,output,{input=it},{output=it},enabled=!ui.reconnecting)
                    if(ui.transcript.isNotBlank())Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.secondaryContainer) {Column(Modifier.fillMaxWidth().padding(16.dp)) {Text(if (live) "本机实时字幕 · 尚未发送" else "你说",style=MaterialTheme.typography.labelLarge);Text(ui.transcript)}}
                    if(ui.reply.isNotBlank())Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceVariant) {Column(Modifier.fillMaxWidth().padding(16.dp)) {Text(ui.roleName,style=MaterialTheme.typography.labelLarge);Text(ui.reply)}}
                    if(ui.transcript.isBlank()&&ui.reply.isBlank())Text(if (live) "正在本机识别。部分设备仅在说完后返回文字，最终结果会发送给当前聊天模型。" else "本轮识别文字和回复会显示在这里，同时写入当前加密聊天。",Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("识别：${ui.transcriptionName}\n朗读：${ui.synthesisName}",Modifier.fillMaxWidth(),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    when(ui.stage) {
                        VoiceConversationStage.LISTENING->Button(onClick=vm::finishVoiceConversationUtterance,enabled=!ui.reconnecting,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)){Icon(Icons.Default.Stop,null);Spacer(Modifier.width(8.dp));Text("说完了")}
                        VoiceConversationStage.PAUSED->Button(onClick={vm.resumeVoiceConversation(requireNotNull(input),requireNotNull(output))},enabled=voiceDevicePairReady(input,output)&&!ui.reconnecting,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)){Icon(Icons.Default.Refresh,null);Spacer(Modifier.width(8.dp));Text("使用所选设备继续")}
                        VoiceConversationStage.CONNECTING,VoiceConversationStage.ENDED->Unit
                        else->Button(onClick=vm::interruptVoiceConversation,enabled=!ui.reconnecting,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)){Icon(Icons.Default.RecordVoiceOver,null);Spacer(Modifier.width(8.dp));Text("打断并说话")}
                    }
                    OutlinedButton(onClick=vm::endVoiceConversation,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Icon(Icons.Default.CallEnd,null);Spacer(Modifier.width(8.dp));Text("结束并返回文字聊天")}
                }
            }
        }
    }
}
