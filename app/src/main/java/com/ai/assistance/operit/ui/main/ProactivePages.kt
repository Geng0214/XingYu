package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.proactive.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 放在应用根页面，不能随设置弹窗一起销毁。聊天列表、群聊和角色管理页均不算打开私聊。 */
@Composable
internal fun ProactiveHost(state: CompanionState, canAccess: Boolean, showingMessenger: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val app = LocalContext.current.applicationContext
    val owner = remember(lifecycle) { Any() }
    val ready = canAccess && state.ready && !state.fatal
    val open = ready && showingMessenger && state.group == null && state.groupEditor == null && state.chatId != null
    val screen by rememberUpdatedState(ContactScreen(
        interactive = ready,
        scope = if (open) state.scope else null,
        chatId = if (open) state.chatId else null
    ))
    fun publish() {
        val stage = lifecycle.currentState
        ProactiveRuntime.show(owner, screen.copy(
            visible = stage.isAtLeast(Lifecycle.State.STARTED),
            interactive = screen.interactive && stage.isAtLeast(Lifecycle.State.RESUMED)
        ))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> publish() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            ProactiveRuntime.hide(owner)
        }
    }
    SideEffect { publish() }
    // 宠物只响应房间内的手动操作，前台轮询仅用于已开启的主动消息。
    LaunchedEffect(lifecycle, ready, state.proactiveMaster) {
        if (!ready || !state.proactiveMaster) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                // 每次检查独立取消。离开某段私聊不会停掉其他角色之后的前台检查。
                launch(Dispatchers.IO) { ProactiveRuntime.checkContacts(app, ContactSurface.FOREGROUND) }.join()
                delay(30_000L)
            }
        }
    }
}

@Composable
private fun ContactSwitch(
    title: String, detail: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth().toggleable(
        value = checked, enabled = enabled, role = Role.Switch, onValueChange = change
    ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun TimeAwarenessSetting(role: RoleEntity, preferences: ProactivePreferences) {
    val scope = role.scope()
    var aware by remember(scope) { mutableStateOf(preferences.timeAwarenessEnabled(scope)) }
    ContactSwitch(
        "私聊时间感知",
        if (role.isRaw()) "仅在角色模式下可用。"
        else "相隔至少 3 分钟再发消息时，告诉这个角色当前本地时间和间隔。单独保存，立即生效，不开启主动消息。",
        aware && !role.isRaw(), enabled = !role.isRaw()
    ) {
        preferences.setTimeAwareness(scope, it)
        aware = it
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdleChoices(minutes: List<Int>, selected: Int, select: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        minutes.forEach { value ->
            FilterChip(selected == value, { select(value) }, label = {
                Text(if (value < 60) "$value 分钟" else "${value / 60} 小时")
            })
        }
    }
}

@Composable
private fun ContactSettings(options: ContactOptions, change: (ContactOptions) -> Unit) {
    Text("什么时候联系", fontWeight = FontWeight.SemiBold)
    Text("从保存或最近一条消息起等待。收到新消息后重新计时，前后台共用最短间隔和每日次数。",
        style = MaterialTheme.typography.bodySmall)
    ContactSwitch("前台联系", "星语在屏幕上且已解锁时，等待多久再联系。", options.foreground) {
        change(options.copy(foreground = it))
    }
    if (options.foreground) {
        IdleChoices(ContactOptions.foregroundIntervals, options.foregroundIdleMinutes) {
            change(options.copy(foregroundIdleMinutes = it))
        }
    }
    ContactSwitch("后台联系", "星语切到后台后，允许系统调度模型请求。隐私锁不会阻止已授权的后台联系。", options.background) {
        change(options.copy(background = it))
    }
    if (options.background) {
        IdleChoices(ContactOptions.backgroundIntervals, options.backgroundIdleMinutes) {
            change(options.copy(backgroundIdleMinutes = it))
        }
    }
    if (!options.foreground && !options.background) {
        Text("请至少选择前台联系或后台联系。", color = MaterialTheme.colorScheme.error)
    }
    ContactSwitch("退出私聊就停止", "只在这段私聊保持打开时联系。退出、切换对话或结束应用后停止，重新进入后恢复。", options.stopOnExit) {
        change(options.copy(stopOnExit = it))
    }
    ContactSwitch("由角色决定下次联系时间", "每次主动联系时一起决定下次间隔，最久 7 天。仍遵守最短间隔、静音时段和次数上限。", options.roleChooses) {
        change(options.copy(roleChooses = it))
    }
}

@Composable
private fun SavedContactTimes(setting: ProactiveRoleSetting, saved: ContactOptions, vm: CompanionViewModel) {
    val latest by remember(setting) { vm.lastContactMessage(setting) }.collectAsStateWithLifecycle(initialValue = null)
    val zone = ZoneId.systemDefault()
    val format = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.CHINA)
    fun threshold(surface: ContactSurface) = Instant.ofEpochMilli(saved.readyAt(setting, surface, latest))
        .atZone(zone).format(format)
    Text("已保存的最早联系时间", fontWeight = FontWeight.Medium)
    if (saved.foreground) Text("前台 · ${threshold(ContactSurface.FOREGROUND)}")
    if (saved.background) Text("后台 · ${threshold(ContactSurface.BACKGROUND)}")
    Text("新消息会重新计时。达到时间后仍受静音、每日上限、网络和系统调度限制。", style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ProactiveDialog(role:RoleEntity,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val scope=role.scope();val data by remember(scope){vm.proactive(scope)}.collectAsStateWithLifecycle<ProactiveData?>(null)
    val loaded=data;val setting=loaded?.setting
    var enabled by remember(setting?.version){mutableStateOf(setting?.enabled==true)}
    var chatId by remember(scope, setting?.version, loaded?.chats?.map { it.id }) {
        mutableStateOf(if (setting == null) loaded?.chats?.singleOrNull()?.id else setting.chatId)
    }
    var showMaster by remember(scope) { mutableStateOf(false) }
    var configId by remember(scope,setting?.version){mutableStateOf(setting?.configId.orEmpty())}
    var quietEnabled by remember(setting?.version){mutableStateOf(setting?.let {it.quietStartMinute!=it.quietEndMinute}?:true)}
    var quietStart by remember(setting?.version){mutableStateOf(minuteText(setting?.quietStartMinute?:1320))}
    var quietEnd by remember(setting?.version){mutableStateOf(minuteText(setting?.quietEndMinute?:480))}
    var interval by remember(setting?.version){mutableIntStateOf(setting?.minIntervalHours?:24)}
    var daily by remember(setting?.version){mutableIntStateOf(setting?.dailyLimit?:1)}
    var error by remember(setting?.version){mutableStateOf<String?>(null)}
    val context=LocalContext.current
    val preferences = remember(context) { ProactivePreferences(context) }
    var options by remember(scope, loaded != null) {
        // 新角色仅预选前台。恢复的设置仍须重新确认本机授权，不能替用户开启后台请求。
        mutableStateOf(if (loaded != null && setting == null) ContactOptions(foreground = true) else preferences.contact(scope))
    }
    val selectedConfig = state.configs.singleOrNull { it.id == configId }
    var notificationGranted by remember {mutableStateOf(Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)}
    var afterPermission by remember {mutableStateOf("")}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        notificationGranted=granted
        if(!granted) error="未获得通知权限，无法开启主动消息。请在系统设置中允许星语发送通知。"
        if(granted&&afterPermission=="enable")enabled=true
        if(granted&&afterPermission=="preview")vm.previewProactiveNotification()
        afterPermission=""
    }
    Dialog(onDismissRequest={if(!state.working)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        // 独立窗口的页面必须不透明，否则会透出主界面的背景图。
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                // Pass the close callback as the click listener; returning it from an if branch does not invoke it.
                IconButton(enabled=!state.working,onClick=onDismiss){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
                Column(Modifier.weight(1f)){Text("主动消息与时间感知",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold);Text(role.name,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)}
            }
            when {
                loaded==null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                else->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    val createChat = loaded.chats.isEmpty() && setting == null
                    Surface(color=MaterialTheme.colorScheme.primaryContainer,shape=MaterialTheme.shapes.large) {Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(if(state.proactiveMaster)"本机总开关已开启 · 每天共 ${state.proactiveDailyLimit} 次" else "本机总开关未开启",fontWeight=FontWeight.SemiBold)
                        Text("无需先发消息。角色会结合人设和最近的聊天主动找你。主动联系会将文字上下文发送给选定的模型，可能产生费用。",style=MaterialTheme.typography.bodySmall)
                        if (!state.proactiveMaster) Text("总开关关闭时，所有角色都会暂停主动联系。",style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { showMaster = true }, enabled = !state.working) {
                            Text(if (state.proactiveMaster) "管理总开关与每日上限" else "设置主动消息总开关")
                        }
                        if (state.proactiveMaster && setting?.enabled == true) {
                            val savedModel = state.configs.singleOrNull { it.id == setting.configId }
                            when {
                                !ProactiveScheduler.hasNotificationPermission(context) ->
                                    Text("主动联系已暂停。请在系统设置中允许星语及主动消息频道发送通知。")
                                savedModel == null || !preferences.authorized(setting, savedModel) ->
                                    Text("主动联系已暂停。请重新确认模型和联系时段并保存。")
                                else -> SavedContactTimes(setting, preferences.contact(scope), vm)
                            }
                        }
                    }}
                    if(role.isRaw())Text("原味模型角色不能开启主动消息，请先切回角色模式。",color=MaterialTheme.colorScheme.error)
                    ContactSwitch("允许这个角色主动联系我", "需要通知权限。锁屏显示内容可在主动消息总开关中设置。", enabled && !role.isRaw(), !role.isRaw()) { value ->
                        if(value&&!notificationGranted&&Build.VERSION.SDK_INT>=33){afterPermission="enable";permission.launch(Manifest.permission.POST_NOTIFICATIONS)}else enabled=value
                    }
                    Text("目标对话",fontWeight=FontWeight.SemiBold)
                    if(createChat) Text("开启并保存时，将使用下方选择的模型为${role.name}新建私聊。取消不会创建。", style=MaterialTheme.typography.bodySmall)
                    loaded.chats.forEach {chat->FilterChip(chatId==chat.id,{chatId=chat.id},label={Text(chat.title,maxLines=1,overflow=TextOverflow.Ellipsis)})}
                    Text("模型服务",fontWeight=FontWeight.SemiBold)
                    if (state.configs.isEmpty()) Text("请先添加模型服务。",color=MaterialTheme.colorScheme.error)
                    state.configs.forEach {config->FilterChip(configId==config.id,{configId=config.id},label={Text(config.name,maxLines=1)})}
                    if (selectedConfig != null) {
                        Text("${selectedConfig.model} · ${selectedConfig.endpoint}", style = MaterialTheme.typography.bodySmall)
                        if (enabled && setting?.enabled == true && !preferences.authorized(setting, selectedConfig)) {
                            Text("请核对服务地址和联系时段，保存后才会授权此服务。", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (enabled && !role.isRaw()) ContactSettings(options) { options = it }
                    TimeAwarenessSetting(role, preferences)
                    ContactSwitch("静音时段", "按本地时间生效，可跨午夜。期间不发起主动请求，也不推送通知。", quietEnabled) { quietEnabled = it }
                    if(quietEnabled)BoxWithConstraints(Modifier.fillMaxWidth()) {
                        // 窄屏或放大字号时上下排列，保证开始和结束标签都能读清。
                        val stackFields=maxWidth<360.dp||LocalDensity.current.fontScale>=1.2f
                        if(stackFields)Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(quietStart,{quietStart=it.take(5)},Modifier.fillMaxWidth(),label={Text("开始 HH:mm")},singleLine=true)
                            OutlinedTextField(quietEnd,{quietEnd=it.take(5)},Modifier.fillMaxWidth(),label={Text("结束 HH:mm")},singleLine=true)
                        } else Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(quietStart,{quietStart=it.take(5)},Modifier.weight(1f),label={Text("开始 HH:mm")},singleLine=true)
                            OutlinedTextField(quietEnd,{quietEnd=it.take(5)},Modifier.weight(1f),label={Text("结束 HH:mm")},singleLine=true)
                        }
                    }
                    Text("两次主动联系的最短间隔",fontWeight=FontWeight.SemiBold);FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){ProactiveMessages.intervals.forEach {value->FilterChip(interval==value,{interval=value},label={Text("${value}小时")})}}
                    Text("角色每日上限",fontWeight=FontWeight.SemiBold);FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){(1..3).forEach {value->FilterChip(daily==value,{daily=value},label={Text("${value}次")})}}
                    OutlinedButton(onClick={if(notificationGranted)vm.previewProactiveNotification()else {afterPermission="preview";permission.launch(Manifest.permission.POST_NOTIFICATIONS)}},modifier=Modifier.fillMaxWidth()) {Icon(Icons.Default.Notifications,null);Spacer(Modifier.width(8.dp));Text("预览锁屏通知")}
                    Text("后台检查受网络、电量和系统调度影响。每次最多联系一次，不补发积压消息。主动联系不使用插件、图片、文件或自动操作。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
                    Button(enabled=!state.working&&!role.isRaw()&&((createChat && enabled) || loaded.chats.any { it.id == chatId }) && selectedConfig != null &&
                        (!enabled || options.foreground || options.background),onClick={
                        val start = if (quietEnabled) parseMinute(quietStart) else 0
                        val end = if (quietEnabled) parseMinute(quietEnd) else 0
                        if (start == null || end == null || (quietEnabled && start == end)) {
                            error = "请按 24 小时制填写不同的开始和结束时间，例如 22:00 和 08:00。"
                            return@Button
                        }
                        error = null
                        val config = requireNotNull(selectedConfig)
                        val target = chatId
                        val allow = enabled
                        val contact = options
                        // Room 校验角色、对话和版本成功后，才保存此次明确选择的本机授权。
                        vm.saveProactive(scope, allow, target, config.id, start, end, interval, daily, setting?.version) { savedChatId ->
                            preferences.saveContact(scope, allow, savedChatId, config, contact)
                            ProactiveScheduler.sync(context.applicationContext, preferences.enabled())
                            onDismiss()
                        }
                    },modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){
                        Text(if (createChat) "新建私聊并保存主动消息设置" else "保存主动消息设置")
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }}
        if (showMaster) ProactiveGlobalDialog(state, vm) { showMaster = false }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ProactiveGlobalDialog(state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val context=LocalContext.current;var daily by remember(state.proactiveDailyLimit){mutableIntStateOf(state.proactiveDailyLimit)}
    var permissionAction by remember {mutableStateOf("")}
    var details by remember { mutableStateOf(ProactivePreferences(context).showDetails()) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted&&permissionAction=="enable")vm.setProactiveMaster(true,daily)
        if(granted&&permissionAction=="preview")vm.previewProactiveNotification()
        permissionAction=""
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text("主动消息总开关")},text={Column(Modifier.heightIn(max=adaptiveDialogContentMaxHeight(480.dp)).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("开启后，所有已授权的角色都可以联系你。到「聊天 → ＋ → 伙伴管理」长按角色，或打开私聊右上角的聊天设置，选择「主动消息」分别授权。后台联系可能在应用锁定后调用模型。")
        ContactSwitch("锁屏显示头像、名字和正文", "立即对所有角色生效。开启后，即使星语已上锁，旁人也可能看到消息。系统可限制显示。", details) {
            ProactiveScheduler.setDetails(context, it)
            details = it
        }
        Text("所有角色每日总上限",fontWeight=FontWeight.SemiBold);FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){(1..10).forEach {value->FilterChip(daily==value,{daily=value},label={Text("${value}次")})}}
        Text("按本地自然日计算，前后台共用次数。一次请求产生多个气泡也只计一次。联网后失败或取消仍计次。关闭总开关将停止前后台主动联系。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick={
            val granted=Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
            if(granted)vm.previewProactiveNotification()else {permissionAction="preview";permission.launch(Manifest.permission.POST_NOTIFICATIONS)}
        },modifier=Modifier.fillMaxWidth()){Text("预览锁屏通知")}
    }},confirmButton={TextButton(enabled=!state.working,onClick={
        if(state.proactiveMaster)vm.setProactiveMaster(true,daily)
        else {
            val granted=Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
            if(granted)vm.setProactiveMaster(true,daily)else {permissionAction="enable";permission.launch(Manifest.permission.POST_NOTIFICATIONS)}
        }
    }){Text(if(state.proactiveMaster)"保存上限" else "保存并开启")}},dismissButton={Row {if(state.proactiveMaster)TextButton(enabled=!state.working,onClick={vm.setProactiveMaster(false,daily)}){Text("关闭总开关")};TextButton(onClick=onDismiss){Text("完成")}}})
}

private fun minuteText(value:Int)="%02d:%02d".format(Locale.ROOT, value/60,value%60)
private fun parseMinute(value: String): Int? {
    if (!Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(value)) return null
    return value.substring(0, 2).toInt() * 60 + value.substring(3).toInt()
}
