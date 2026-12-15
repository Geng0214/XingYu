package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.data.db.ToolPkgAddress
import com.ai.assistance.operit.data.model.*
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.PartnersPage(
    onBack: () -> Unit,
    state: CompanionState, vm: CompanionViewModel,
    onPortraitPick: (RoleAccessScope, String) -> Unit,
    roleId: String?, editing: Boolean, onEdit: (String?) -> Unit,
    onCloseEditor: () -> Unit
) {
    var statistics by remember { mutableStateOf<ConversationCard?>(null) }
    var contactScope by remember { mutableStateOf<RoleAccessScope?>(null) }
    state.roles.firstOrNull { it.scope() == contactScope }?.let { partner ->
        ProactiveDialog(partner, state, vm) { contactScope = null }
    }
    statistics?.let { card ->
        val partner = state.roles.firstOrNull { it.id == card.roleId && it.spaceId == card.spaceId }
        if (partner != null) ChatStatisticsPage(partner, card.chatId, vm) { statistics = null }
    }
    var search by rememberSaveable { mutableStateOf("") }
    var menuRoleId by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<RoleDeleteRequest?>(null) }
    val roles=state.roles.filter {search.isBlank()||it.name.contains(search,true)||it.prompt.contains(search,true)}
    val files=LocalFileActions.current
    BackHandler(editing){onCloseEditor()}
    Column(Modifier.fillMaxSize()) {
        if(editing) {
            EditorHeader(if(roleId==null)"新增角色"else"编辑角色"){onCloseEditor()}
            RoleEditorPage(state,vm,roleId,onPortraitPick){onCloseEditor()}
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Give large text its own heading row; keeping all actions beside it leaves a single orphaned character on phones.
                val separateActions=maxWidth < 420.dp || LocalDensity.current.fontScale >= 1.3f
                Column {
                    Row(Modifier.fillMaxWidth().padding(start=24.dp,end=12.dp,top=16.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick = onBack) { Text("返回") }
                        Text("伙伴管理",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                        if(!separateActions) {
                            IconButton(enabled=!state.working,onClick=files.importRole){Icon(Icons.Default.FileDownload,"导入角色模板或角色卡")}
                            TextButton(enabled=!state.working,onClick={onEdit(null)},modifier=Modifier.heightIn(min=48.dp)){Text("新增角色")}
                        }
                    }
                    if(separateActions)Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled=!state.working,onClick=files.importRole){Text("导入角色模板或角色卡")}
                        OutlinedButton(enabled=!state.working,onClick={onEdit(null)}){Text("新增角色")}
                    }
                }
            }
            OutlinedTextField(search,{search=it},Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=8.dp),singleLine=true,
                label={Text("搜索角色")},placeholder={Text("名称或人设")},leadingIcon={Icon(Icons.Default.Search,null)},
                trailingIcon={if(search.isNotEmpty())IconButton(onClick={search=""}){Icon(Icons.Default.Close,"清空角色搜索")}})
            LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=24.dp)) {
                if(roles.isEmpty())item {
                    Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        Text(if(search.isBlank())"为对话添一个熟悉的声音。"else"没有找到匹配的角色",style=MaterialTheme.typography.titleMedium)
                        if(search.isBlank())Button(enabled=!state.working,onClick={onEdit(null)}){Text("创建第一个角色")}
                        else TextButton(onClick={search=""}){Text("清空搜索")}
                    }
                }
                items(roles,key={it.id}) { role->
                    Surface(color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth().combinedClickable(
                        enabled=!state.working,onClick={onEdit(role.id)},onLongClick={menuRoleId=role.id},onLongClickLabel="角色操作"
                    )) {
                        Row(Modifier.padding(horizontal=20.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                            PortraitAvatar(role.name,role.scope(),vm,54.dp)
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                                Text(role.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(role.prompt.replace('\n',' '),style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(enabled=!state.working,onClick={onEdit(role.id)},modifier=Modifier.heightIn(min=48.dp).semantics {contentDescription="编辑 ${role.name}"}){Text("编辑")}
                            Box {
                                IconButton(enabled=!state.working,onClick={menuRoleId=role.id}){Icon(Icons.Default.MoreVert,"${role.name}的角色操作")}
                                DropdownMenu(expanded=menuRoleId==role.id,onDismissRequest={menuRoleId=null}) {
                                    val chat = state.inbox.firstOrNull { it.roleId == role.id && it.spaceId == role.spaceId }
                                    DropdownMenuItem(text = { Text("主动消息") }, enabled = !state.working,
                                        onClick = { menuRoleId = null; contactScope = role.scope() })
                                    if (chat != null) DropdownMenuItem(text={Text("聊天统计")},onClick={
                                        menuRoleId=null
                                        statistics=chat
                                    })
                                    DropdownMenuItem(text={Text("删除角色",color=MaterialTheme.colorScheme.error)},
                                        leadingIcon={Icon(Icons.Default.PersonRemove,null,tint=MaterialTheme.colorScheme.error)},enabled=!state.working,
                                        onClick={menuRoleId=null;vm.roleChatCount(role.scope()){count->deleting=RoleDeleteRequest(role,count)}})
                                }
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(start=88.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.4f))
                }
                item { Text("点编辑管理关系、记忆和主动消息。长按伙伴可查看已有私聊的统计。",Modifier.padding(24.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    deleting?.let { request->RoleDeleteDialog(request,state.working,onDismiss={deleting=null},onConfirm={
        vm.deleteRole(request.role.scope()){deleting=null}
    }) }
}

@Composable internal fun MyPage(state: CompanionState, vm: CompanionViewModel) {
    var choosingPersona by remember { mutableStateOf(false) }
    var personaScope by remember { mutableStateOf<RoleAccessScope?>(null) }
    if (choosingPersona) AlertDialog(
        onDismissRequest = { choosingPersona = false },
        title = { Text("选择伙伴的用户面具") },
        text = {
            LazyColumn {
                if (state.roles.isEmpty()) item { Text("请先在「聊天 → ＋ → 伙伴管理」中添加角色。") }
                items(state.roles, key = { it.id }) { role ->
                    TextButton(onClick = { choosingPersona = false; personaScope = role.scope() }) {
                        Text("${role.name} · ${role.id.take(8)}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosingPersona = false }) { Text("取消") } }
    )
    state.roles.firstOrNull { it.scope() == personaScope }?.let { role ->
        PersonaEditorDialog(role, state, vm) { personaScope = null }
    }
    var backup by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    var posts by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    when {
        posts -> MyMoments(state, vm) { posts = false }
        backup -> BackupPage(state, vm) { backup = false }
        privacy -> PrivacySettingsPage(vm) { privacy = false }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text("我的", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 4.dp))
                ProfileHeader(state, vm)
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column {
                        SettingsRow(Icons.Default.AutoAwesome, "我的动态", "查看和发布自己的动态") { posts = true }
                        HorizontalDivider(Modifier.padding(start = 60.dp))
                        SettingsRow(Icons.Default.Person, "用户面具", "分别设置与每位伙伴相处时的名字和资料") { choosingPersona = true }
                        HorizontalDivider(Modifier.padding(start = 60.dp))
                        SettingsRow(Icons.Default.Lock, "隐私与数据", "隐私锁与本机数据保护") { privacy = true }
                        HorizontalDivider(Modifier.padding(start = 60.dp))
                        SettingsRow(Icons.Default.EnhancedEncryption, "加密备份", "口令保护、跨设备追加恢复") { backup = true }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
internal fun PermissionCenterPage(
    state:CompanionState,
    vm:CompanionViewModel,
    onBack:()->Unit,
    onManageConnections:()->Unit,
    onManageImageGeneration:()->Unit,
    onManageSpeech:()->Unit,
    onManageExtensions:()->Unit
) {
    val operations by remember(vm){vm.recentToolOperationSummaries()}.collectAsStateWithLifecycle(emptyList())
    val context=LocalContext.current
    var settingsRevision by remember {mutableIntStateOf(0)}
    val appSettings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){settingsRevision++}
    val lifecycleOwner=LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        // Android permission settings can be changed outside this page's Activity Result launch.
        val observer=LifecycleEventObserver { _,event->if(event==Lifecycle.Event.ON_RESUME)settingsRevision++}
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {lifecycleOwner.lifecycle.removeObserver(observer)}
    }
    val appNotificationsEnabled=remember(context,settingsRevision){NotificationManagerCompat.from(context).areNotificationsEnabled()}
    val reminderChannelEnabled=remember(context,settingsRevision){com.ai.assistance.operit.reminder.ReminderScheduler.notificationChannelEnabled(context)}
    val proactiveChannelEnabled=remember(context,settingsRevision){com.ai.assistance.operit.proactive.ProactiveScheduler.notificationChannelEnabled(context)}
    val notificationPermissionGranted=Build.VERSION.SDK_INT<33||remember(context,settingsRevision){
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
    }
    val microphonePermissionGranted=remember(context,settingsRevision){
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    }
    val notificationsBlocked=!notificationPermissionGranted||!appNotificationsEnabled||reminderChannelEnabled==false||proactiveChannelEnabled==false
    BackHandler(onBack=onBack)
    Column(Modifier.fillMaxSize()) {
        EditorHeader("权限中心",onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)
        ) {
            Text("这里只显示当前应用已保存的工具服务状态和角色授权。远程 MCP、模型、生图和语音地址使用 HTTPS，不能在地址中填写账号口令、查询参数或片段；API Key 单独加密保存。此页不联网探测服务。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("外部服务",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(state.extensions.isEmpty())Text("还没有配置 MCP 或 ToolPkg 服务。")
            state.extensions.forEach {server->
                val local=ToolPkgAddress.isLocal(server.endpoint)
                val source=if(local)"本机 ToolPkg · 本机计算" else "MCP · ${server.endpoint}"
                Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(server.name,Modifier.semantics {heading()},style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                        Text(source,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if(server.enabled)"服务开关已启用 · 未在此页联网检测" else "服务已停用",style=MaterialTheme.typography.bodySmall,
                            color=if(server.enabled)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Text("模型服务目的地",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(state.configs.isEmpty())Text("还没有保存模型服务。")
            state.configs.forEach {config->
                PermissionDestinationCard(config.name,"${config.provider} · ${config.model}",config.endpoint,"在你选择此连接并发送聊天，或使用已启用的主动消息时使用")
            }
            OutlinedButton(onClick=onManageConnections,modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Hub,null);Spacer(Modifier.width(8.dp));Text("管理模型服务")
            }

            Text("生图服务目的地",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(state.imageGenerationConfigs.isEmpty())Text("还没有保存生图服务。")
            state.imageGenerationConfigs.forEach {config->
                PermissionDestinationCard(config.name,config.model,config.endpoint,"仅在你确认生成图片时使用")
            }
            OutlinedButton(onClick=onManageImageGeneration,modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Default.AutoAwesome,null);Spacer(Modifier.width(8.dp));Text("管理生图服务")
            }

            Text("语音服务目的地",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(state.speechServiceConfigs.isEmpty())Text("还没有保存语音服务。")
            state.speechServiceConfigs.forEach {config->
                val use=if(config.kind==SpeechServices.TRANSCRIPTION)"仅在你确认录音转文字时使用" else "仅在你手动请求朗读时使用"
                PermissionDestinationCard(config.name,"${if(config.kind==SpeechServices.TRANSCRIPTION)"录音识别" else "语音合成"} · ${config.model}",config.endpoint,use)
            }
            OutlinedButton(onClick=onManageSpeech,modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Mic,null);Spacer(Modifier.width(8.dp));Text("管理语音服务")
            }

            Text("Android 系统权限",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            PermissionStatusCard(
                "通知",
                "日程提醒：${notificationChannelStatus(reminderChannelEnabled)}；主动消息：${notificationChannelStatus(proactiveChannelEnabled)}。主动消息的锁屏详情可在总开关中设置。",
                when {
                    !notificationPermissionGranted->"尚未授予 Android 13+ 通知权限"
                    !appNotificationsEnabled->"应用通知在系统设置中关闭"
                    reminderChannelEnabled==false||proactiveChannelEnabled==false->"有通知渠道在系统设置中关闭"
                    else->"应用级通知开关已允许"
                },
                statusColor=if(notificationsBlocked)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
            OutlinedButton(
                onClick={appSettings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)})},
                modifier=Modifier.fillMaxWidth()
            ) {Icon(Icons.Default.NotificationsActive,null);Spacer(Modifier.width(8.dp));Text("打开 Android 通知设置")}
            PermissionStatusCard(
                "麦克风",
                "只在你手动开始录音或连续语音时使用；识别上传前会再次确认目的地。",
                if(microphonePermissionGranted)"应用权限已允许" else "尚未授予录音权限",
                statusColor=if(microphonePermissionGranted)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            OutlinedButton(
                onClick={appSettings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}")))},
                modifier=Modifier.fillMaxWidth()
            ) {Icon(Icons.Default.Mic,null);Spacer(Modifier.width(8.dp));Text("打开 Android 应用权限设置")}
            PermissionStatusCard(
                "文件与媒体",
                "文档和图片通过系统选择器在使用时读取。加入本机曲库的音频和视频会保留对所选文件的读取授权，供之后播放；移除曲目或删除角色后，会回收不再使用的授权。应用未申请全盘存储或媒体库权限。",
                "按文件授权，不读取其他文件",
                statusColor=MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("按角色授权",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Text("关闭授权会立即撤销此工具权限，并停止该角色正在进行的生成。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(state.roles.isEmpty())Text("还没有角色。创建角色后，这里会显示它的工具授权状态。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            else state.roles.forEach {role->
                key(role.id,role.spaceId){RoleToolPermissionGroup(role,state.extensions,state.working,vm)}
            }

            Text("最近工具操作",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(operations.isEmpty())Text("还没有工具操作记录。")
            operations.forEach {operation->
                Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text("${operation.toolName} · ${when(operation.state){"COMPLETE"->"已完成";"WAITING_APPROVAL"->"待确认";"RUNNING"->"执行中";"CANCELLED"->"已取消";else->"未完成"}}",Modifier.semantics {heading()},fontWeight=FontWeight.Medium)
                    Text("${operation.roleName?:"角色记录不可用"} · ${operation.extensionName?:"服务已删除"} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(operation.createdAt))}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                }
            }
            OutlinedButton(onClick=onManageExtensions,modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Extension,null);Spacer(Modifier.width(8.dp));Text("管理服务与完整权限")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

internal data class RoleDeleteRequest(val role:RoleEntity,val conversations:Int)

@Composable internal fun RoleDeleteDialog(request:RoleDeleteRequest,working:Boolean,onDismiss:()->Unit,onConfirm:()->Unit) {
    // Keep one deletion explanation at every entry so a role removal cannot be confused with clearing its private chat.
    AlertDialog(onDismissRequest={if(!working)onDismiss()},title={Text("删除“${request.role.name}”？")},
        text={Column(Modifier.heightIn(max=adaptiveDialogContentMaxHeight(440.dp)).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("将停止该角色的生成，并永久删除其 ${request.conversations} 段私聊、角色设定、长期记忆、日记、角色动态及互动、日程、经期记录及共同活动。此操作无法撤销。")
            Text("该角色会从参与的群聊移除，过去的群发言保留。共享模型服务保留。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }},
        confirmButton={TextButton(enabled=!working,onClick=onConfirm){Text(if(working)"正在删除…"else"删除角色及其数据",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(enabled=!working,onClick=onDismiss){Text("取消")}})
}

@Composable
private fun PermissionDestinationCard(name:String,details:String,endpoint:String,use:String) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(name,Modifier.semantics {heading()},style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            Text(details,style=MaterialTheme.typography.bodySmall)
            Text(endpoint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
            Text("已保存 · 未在此页检测连接 · $use",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PermissionStatusCard(title:String,details:String,status:String,statusColor:Color) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(title,Modifier.semantics {heading()},style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            Text(status,style=MaterialTheme.typography.bodyMedium,color=statusColor)
            Text(details,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun notificationChannelStatus(enabled:Boolean?)=when(enabled) {
    true->"系统设置已允许"
    false->"系统设置已关闭"
    null->"尚未创建（首次使用时建立）"
}

@Composable
private fun RoleToolPermissionGroup(
    role:RoleEntity,
    extensions:List<McpExtension>,
    working:Boolean,
    vm:CompanionViewModel
) {
    val grants by remember(role.id,role.spaceId){vm.roleToolGrants(role.scope())}.collectAsStateWithLifecycle(emptyList())
    val activeGrants=grants.filter {it.enabled}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(role.name,Modifier.semantics {heading()},style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        if(activeGrants.isEmpty()) {
            Text("尚未授权工具。到“管理服务与完整权限”中选择服务和工具。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        } else activeGrants.forEach {grant->
            val server=extensions.firstOrNull {it.id==grant.extensionId}
            Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(start=14.dp,end=8.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(grant.toolName,style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Medium)
                        Text("${server?.name?:"服务已删除"} · ${if(server?.let {ToolPkgAddress.isLocal(it.endpoint)}==true)"仅本机运行" else "向已配置的 MCP 服务发送"}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(when {
                            server==null->"授权记录仍在，但服务不可用"
                            !server.enabled->"已授权 · 服务当前停用"
                            role.isRaw()->"已授权 · 原味模式下不会提供给模型"
                            else->"已授权 · 仅限此角色空间"
                        },style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked=grant.enabled,
                        onCheckedChange={vm.revokeTool(role.scope(),grant.extensionId,grant.toolName)},
                        enabled=!working,
                        modifier=Modifier.semantics {contentDescription="撤销${role.name}使用${grant.toolName}的授权"}
                    )
                }
            }
        }
    }
}

@Composable private fun SettingsRow(icon: ImageVector,title: String,caption: String,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(horizontal=16.dp,vertical=18.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Icon(icon,null,tint=MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(title,style=MaterialTheme.typography.bodyLarge)
            Text(caption,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Default.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun EditorHeader(title: String,onBack:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically) {
        IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
        Text(title,Modifier.semantics {heading()},style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
    }
}
