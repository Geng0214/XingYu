package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.backup.BackupSummary
import java.text.DateFormat
import java.util.Date

@Composable internal fun BackupPage(state:CompanionState,vm:CompanionViewModel,onBack:()->Unit) {
    val files=LocalFileActions.current
    var keys by remember {mutableStateOf(false)}
    BackHandler(onBack=onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")};Text("加密备份",style=MaterialTheme.typography.headlineSmall)}
        Icon(Icons.Default.EnhancedEncryption,null,Modifier.size(40.dp),tint=MaterialTheme.colorScheme.primary)
        Text("把陪伴妥善保存",style=MaterialTheme.typography.titleLarge)
        Text("备份角色、人设、对话模式、用户面具、关系、长期记忆、世界书、会话、消息、图片、文字资料、伴读书架与进度、收藏、背景头像、模型配置和插件。文件由独立口令加密，可在另一台安装星语的手机上恢复。")
        Row(verticalAlignment=Alignment.CenterVertically) {
            Checkbox(checked=keys,onCheckedChange={keys=it},enabled=!state.working)
            Column(Modifier.weight(1f)){Text("同时备份 API Key");Text("默认不包含。启用后，持有文件和口令的人可以使用这些 Key。",style=MaterialTheme.typography.bodySmall)}
        }
        Button(onClick={vm.previewBackup(keys)},enabled=!state.working,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("预览并创建备份")}
        HorizontalDivider()
        Text("从备份恢复",style=MaterialTheme.typography.titleMedium)
        Text("先选文件、输入口令，再核对内容。恢复会追加独立副本，不覆盖已有角色和聊天；同一个备份重复恢复也会新增副本。")
        OutlinedButton(onClick=files.importBackup,enabled=!state.working,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("选择备份文件")}
        Text("恢复的扩展及工具授权保持关闭，隐私锁仍按本机设置执行。不含 Key 的备份需要重新填写模型和服务凭据。",style=MaterialTheme.typography.bodyMedium)
        Text("请使用独立长口令并另行保管，遗忘后无法找回。保存位置由系统文件选择器决定；选择云盘会把加密文件交给相应服务。",style=MaterialTheme.typography.bodyMedium)
        Text("可以读取本项目旧版 .cbackup 备份。最多 32 MiB 内容、10 万条记录。未包含手机系统密钥或隐私锁设置。生成中的回复、图片、语音、提炼或游戏回合会先停止，已完成内容仍保存。",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        DailyBackupSection(state,vm)
        HorizontalDivider()
        AiyuBackupSection(state)
        HorizontalDivider()
        Text("酒馆聊天记录",style=MaterialTheme.typography.titleMedium)
        Text("把 SillyTavern 导出的 .jsonl 聊天记录导入当前角色（仅限空会话，消息按原时间保存）；或把当前角色的会话导出为酒馆 jsonl。隐私锁打开时需要先解锁。",style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick=files.importChatLog,enabled=!state.working,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("导入 .jsonl")}
            OutlinedButton(onClick=files.exportChatLog,enabled=!state.working,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("导出 .jsonl")}
        }
    }
}

@Composable private fun DailyBackupSection(state: CompanionState, vm: CompanionViewModel) {
    val info by vm.dailyBackups.collectAsState()
    val daily = info ?: return
    var editing by remember { mutableStateOf(false) }
    Text("每日自动备份",style=MaterialTheme.typography.titleMedium)
    Text("开启时立即保存，之后每天在前台解锁使用时保存一次。仅在应用内保留最近 3 份，不含 API Key。卸载会清除这些副本，可用「另存」保存到其他位置。",style=MaterialTheme.typography.bodyMedium)
    OutlinedButton(enabled = !state.working, onClick = {
        if (daily.enabled) vm.disableDailyBackups() else editing = true
    }, modifier = Modifier.fillMaxWidth()) {
        Text(if (daily.enabled) "关闭自动备份并移除保管的口令" else "设置口令并开启自动备份")
    }
    daily.created.forEach { stamp ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(stamp)), Modifier.weight(1f))
            TextButton({ vm.openDailyBackup(stamp, export = false) }, enabled = !state.working) { Text("恢复") }
            TextButton({ vm.openDailyBackup(stamp, export = true) }, enabled = !state.working) { Text("另存") }
        }
    }
    if (editing) {
        var password by remember { mutableStateOf("") }
        var repeat by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("设置自动备份口令") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("为每天加密，星语会用本机密钥保管口令。关闭后移除保管的口令。恢复副本始终需要手动输入原口令，请妥善保存。")
                    OutlinedTextField(password, { if (it.length <= 128) password = it }, label = { Text("12～128 个字符") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    OutlinedTextField(repeat, { if (it.length <= 128) repeat = it }, label = { Text("再次输入") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                }
            }, confirmButton = {
                TextButton(enabled = !state.working && password.length in 12..128 && password == repeat, onClick = {
                    editing = false
                    vm.enableDailyBackups(password)
                }) { Text("开启并保存") }
            }, dismissButton = { TextButton({ editing = false }) { Text("取消") } })
    }
}

@Composable private fun BackupCounts(summary:BackupSummary) {
    Text("备份时间：${DateFormat.getDateTimeInstance().format(Date(summary.createdAt))}")
    Text("${summary.roles} 个角色 · ${summary.chats} 段会话 · ${summary.messages} 条消息")
    Text("${summary.models} 个模型配置 · ${summary.images} 张图片 · ${summary.extensions} 个扩展")
    Text("${summary.materials} 份 TXT、Markdown 或链接文字资料")
    Text("${summary.stickerAssets} 个表情素材 · ${summary.stickerMessages} 条表情消息")
    Text("${summary.imageGenerationConfigs} 个生图服务 · ${summary.generatedImages} 条生图记录")
    Text("${summary.speechServiceConfigs} 个语音服务配置（录音与合成音频不进入备份）")
    Text("${summary.readingDocuments} 份伴读原文（包含章节与本机阅读进度）")
    Text("${summary.sharedActivities} 次共同活动（包含会话、进度和感想）")
    Text("${summary.musicTracks} 个本机音视频条目、${summary.musicSessions} 次播放记录。包含名称、进度和感想；原文件及系统读取授权不在备份中，恢复后需重新选择原文件。")
    Text("${summary.bilibiliWatches} 次 B 站观看记录。保存视频身份、进度和感想，不保存网页缓存、Cookie 或登录状态；恢复后不会自动连接网站。")
    Text("${summary.groups} 个群、${summary.groupMessages} 条群消息。恢复为独立群身份，未完成请求标为中断，不自动发言。")
    Text("${summary.playSessions} 个剧情或游戏存档、${summary.playRequests} 条角色回合记录。保留局面与剧情；恢复后不自动继续生成。")
    if(summary.pets>0)Text("包含宠物、合养关系及最近的喂食、洗澡和休息时间。")
    if(summary.yards>0)Text("包含小院田地、采集点、钓鱼进度、背包和金币。")
    Text("${summary.personas} 份用户面具设定（包括已关闭但保留内容的面具）")
    Text("${summary.worldbookEntries} 条世界书设定（保留启用状态和会话范围）")
    Text("${summary.relationships} 条关系设定（保留启用状态、优先级和会话范围）")
    Text("${summary.memories} 条长期记忆（保留类型、开关和优先级）")
    Text("${summary.diaries} 篇日记与心事（保留用户填写或模型生成来源）")
    Text("${summary.moments} 条角色动态 · ${summary.momentComments} 条评论（保留点赞状态）")
    Text("${summary.environments} 份时间与天气设定（包含明确选择的城市、开关和最后快照）")
    Text("${summary.plannerEntries} 条日程/待办/纪念日 · ${summary.cycleRecords} 条经期记录")
    Text("${summary.proactiveSettings} 个主动消息设置 · ${summary.proactiveRequests} 条主动请求记录；恢复后角色开关全部关闭")
    Text(if(summary.includesCredentials)"包含 ${summary.credentials} 个 API Key，已由备份口令保护。"else"不包含 API Key，恢复后需要重新填写。")
}

@Composable internal fun BackupDialogs(state:CompanionState,vm:CompanionViewModel) {
    val backup=state.backup?:return
    val files=LocalFileActions.current
    var password by remember(backup.stage){mutableStateOf("")}
    var repeat by remember(backup.stage){mutableStateOf("")}
    var acknowledged by remember(backup.stage){mutableStateOf(false)}
    val creating=backup.stage=="EXPORT_PREVIEW"
    val decrypting=backup.stage=="RESTORE_PASSWORD"
    val preview=backup.stage=="RESTORE_PREVIEW"
    AlertDialog(onDismissRequest={if(!state.working)vm.dismissBackup()},title={Text(when(backup.stage){
        "EXPORT_PREVIEW"->"创建加密备份";"EXPORT_READY"->"选择保存位置";"RESTORE_PASSWORD"->"解密备份";"RESTORING"->"正在恢复备份";else->"确认恢复内容"
    })},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        backup.summary?.let {BackupCounts(it)}
        if(creating||decrypting) {
            Text(if(creating)"设置 12～128 个字符的独立口令。我们不保存口令，遗忘后无法恢复。"else"输入创建此备份时的口令。验证成功后会先显示预览，不会立即导入。")
            OutlinedTextField(password,{if(it.length<=128)password=it},Modifier.fillMaxWidth(),label={Text("备份口令")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),enabled=!state.working)
            if(creating)OutlinedTextField(repeat,{if(it.length<=128)repeat=it},Modifier.fillMaxWidth(),label={Text("再次输入口令")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),enabled=!state.working)
        }
        if (creating) Text("核心笔记只在本机以明文保存，取得原文件的人可以阅读。手动和每日备份均不包含核心笔记，不能通过恢复备份找回旧内容。使用云端模型时，注入内容会发送给模型服务。")
        if(preview) {
            Text("追加独立副本，保留本机全部数据。原有身份全部重新分配；中断请求不会自动续发。插件文件仅保存，恢复时不执行脚本或连接服务。")
            Text("导入的扩展与角色授权均关闭。使用前请核对模型和 MCP 服务地址；本机隐私锁设置不变。")
            if(backup.summary?.pets==1)Text("本机已领养的猫和合养关系会保留。")
            if(backup.summary?.yards==1)Text("本机已有小院时，会保留本机的田地和物品。")
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(acknowledged,{acknowledged=it},enabled=!state.working);Text("我确认这是自己信任的个人备份")}
        }
        if(backup.stage=="EXPORT_READY")Text("加密内容已经准备好。请选择文件位置；保存结束后会回读核对。系统选择器返回时，如启用了隐私锁，需要先解锁。")
        if(state.working){LinearProgressIndicator(Modifier.fillMaxWidth());Text("正在处理，请稍候。",style=MaterialTheme.typography.bodySmall)}
    }},confirmButton={TextButton(enabled=!state.working&&when{creating->password.length in 12..128&&password==repeat;decrypting->password.length in 12..128;preview->acknowledged;else->backup.stage=="EXPORT_READY"},onClick={
        when {creating->{val value=password;password="";repeat="";vm.encryptBackup(value,files.exportBackup)}
            decrypting->{val value=password;password="";vm.decryptBackup(value)}
            preview->vm.restoreBackup()
            else->files.exportBackup()
        }
    }){Text(when{creating->"加密并选择位置";decrypting->"验证并预览";preview->"追加恢复";else->"保存文件"})}},dismissButton={TextButton(onClick={if(state.working)vm.cancelBackup()else vm.dismissBackup()}){Text(if(state.working)"停止处理"else"取消")}})
}
