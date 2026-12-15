package com.ai.assistance.operit.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ai.assistance.operit.api.client.*
import com.ai.assistance.operit.data.model.RoleEntity
import kotlinx.coroutines.CancellationException

@Composable
internal fun LocalClientPage(state: CompanionState, vm: CompanionViewModel, onBack: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val access by vm.privacy.state.collectAsState()
    var selected by remember { mutableStateOf(state.scope) }
    var session by remember(vm) { mutableStateOf<LocalClientSession?>(null) }
    var notice by remember { mutableStateOf("") }
    val leave = {
        session?.close()
        onBack()
    }
    DisposableEffect(vm, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY
            ) session?.close()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session?.close()
        }
    }
    if (!state.ready || state.fatal || !access.canAccess || !access.foreground) {
        LaunchedEffect(Unit) { session?.close() }
        return
    }
    val models = remember(vm) { vm.localClientModels() }
    // 不把密钥、请求或已开启状态交给 savedInstanceState。返回、重建和锁定均结束这次接入。
    Dialog(
        onDismissRequest = leave,
        properties = DialogProperties(
            usePlatformDefaultWidth = false, dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                    EditorHeader("本机客户端接入", leave)
                    val current = session
                    if (current == null) {
                        val role = state.roles.singleOrNull { it.scope() == selected }
                        ClientSetup(state, role, { selected = it.scope() }, models, notice) { options ->
                            if (session == null && lifecycle.currentState == Lifecycle.State.RESUMED &&
                                vm.privacy.state.value == access && access.foreground && access.canAccess
                            ) {
                                notice = ""
                                session = LocalClientSession(options, models, vm.privacy)
                            }
                        }
                    } else key(current) {
                        val binding = current.options.binding
                        val valid = binding.role in state.roles && binding.config in state.configs &&
                            (binding.chatId == null || state.inbox.any {
                                it.chatId == binding.chatId && it.roleId == binding.role.id && it.spaceId == binding.role.spaceId
                            })
                        LaunchedEffect(valid) { if (!valid) current.close() }
                        val status by current.state.collectAsState()
                        when (val value = status) {
                            ClientState.Starting -> ClientProgress("正在开启本机接入…", current::close)
                            is ClientState.Ready -> ClientConnection(current, value)
                            is ClientState.Review -> key(value) { ClientReview(value) }
                            ClientState.Generating -> ClientProgress("已确认，正在等待模型回复…", current::close)
                            is ClientState.Closed -> LaunchedEffect(value) {
                                notice = value.reason
                                session = null
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ClientHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ClientSetup(
    state: CompanionState, role: RoleEntity?, select: (RoleEntity) -> Unit,
    models: LocalClientModels, notice: String, start: (ClientOptions) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.primary)
        ClientHint("仅允许本机应用接入。请让星语保持在前台，离开本页、切到后台或上锁都会关闭连接。")
        ClientHeading("选择角色")
        if (state.roles.isEmpty()) {
            Text("请先在「聊天 → ＋ → 伙伴管理」中添加角色并绑定模型服务。")
            return@Column
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.roles, key = { it.id }) { item ->
                val sameName = state.roles.count { it.name == item.name } > 1
                FilterChip(
                    selected = item == role, onClick = { select(item) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon = { RoleAvatar(item.name, item.id, 26.dp) },
                    label = { Text(if (sameName) "${item.name} · ${item.id.take(6)}" else item.name) }
                )
            }
        }
        if (role == null) return@Column
        val thread = state.inbox.singleOrNull { it.roleId == role.id && it.spaceId == role.spaceId }
        key(role, state.configs, thread?.chatId) {
            var bindings by remember { mutableStateOf<List<ClientBinding>?>(null) }
            var error by remember { mutableStateOf(false) }
            LaunchedEffect(models) {
                try {
                    bindings = models.bindings(role)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                }
            }
            val choices = bindings
            when {
                error -> Text("无法读取角色的模型绑定，请重新打开本页。", color = MaterialTheme.colorScheme.error)
                choices == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                choices.isEmpty() -> Text("请在角色资料中绑定默认模型，或为该角色创建私聊并选择模型。")
                else -> ClientChoices(choices, state.working, start)
            }
        }
    }
}

@Composable
private fun ClientChoices(choices: List<ClientBinding>, working: Boolean, start: (ClientOptions) -> Unit) {
    var sync by remember { mutableStateOf(false) }
    var persona by remember { mutableStateOf(false) }
    var sandboxModel by remember { mutableStateOf(choices.singleOrNull()) }
    val thread = choices.singleOrNull { it.chatId != null }
    val binding = if (sync) thread else sandboxModel
    var recall by remember(binding, sync) { mutableStateOf(false) }
    ClientHeading("接入方式")
    Column(Modifier.selectableGroup()) {
        ClientOption("沙盒", "不读写星语聊天历史。可单独选择附带人设或记忆。", !sync) { sync = false }
        ClientOption(
            "同步到私聊",
            if (thread == null) "需要先在星语中为该角色创建私聊。"
            else "最多带入私聊中最近 $CLIENT_ROUNDS 轮已完成的对话文字。只接收客户端最后一条用户消息，回复成功后将这一问一答写入原私聊。",
            sync, enabled = thread != null
        ) { sync = true }
    }
    HorizontalDivider()
    ClientHeading("模型服务")
    if (!sync && choices.size > 1) {
        Column(Modifier.selectableGroup()) {
            choices.forEach { item ->
                ClientOption(
                    if (item.chatId == null) "角色默认模型" else "私聊模型",
                    "${item.config.name} · ${item.config.model}", sandboxModel == item
                ) { sandboxModel = item }
            }
        }
    } else if (binding != null) {
        Text("${binding.config.name} · ${binding.config.model}")
    }
    if (!choices.first().role.isRaw()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(
                value = persona, role = Role.Switch, onValueChange = { persona = it }
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("附带角色名称与人设", Modifier.weight(1f))
            Switch(checked = persona, onCheckedChange = null)
        }
        if (binding?.chatId != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(
                value = recall, role = Role.Switch, onValueChange = { recall = it }
            ), verticalAlignment = Alignment.CenterVertically) {
                Text("允许检索角色的长期记忆", Modifier.weight(1f))
                Switch(checked = recall, onCheckedChange = null)
            }
            if (recall) ClientHint("按私聊的记忆范围和匹配阈值，用客户端最后一条用户消息检索。请逐次核对将发送的记忆，回复可能泄露私人信息。")
        }
    }
    ClientHint("每次聊天都要由你预览并确认，模型服务可能收费。客户端只会收到模型回复，回复可能提及随请求发送的内容。")
    Button(
        enabled = binding != null && !working,
        onClick = { start(ClientOptions(requireNotNull(binding), sync, persona, recall)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("开启本次接入") }
    ClientHint("仅支持 OpenAI 兼容的文字聊天与模型列表。一次处理一个请求，不开放工具、文件或设备操作。")
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ClientOption(title: String, detail: String, chosen: Boolean, enabled: Boolean = true, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(
            selected = chosen, enabled = enabled, role = Role.RadioButton, onClick = choose
        ).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = chosen, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            ClientHint(detail)
        }
    }
}

@Composable
private fun ClientProgress(text: String, close: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(text)
        OutlinedButton(onClick = close) { Text("取消并关闭接入") }
    }
}

@Composable
private fun ClientConnection(session: LocalClientSession, ready: ClientState.Ready) {
    val connection = ready.connection
    val binding = session.options.binding
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf("") }
    fun copy(label: String, value: String) {
        if (session.state.value !== ready) return
        val clip = ClipData.newPlainText(label, value)
        // 只在用户点击后写入，标明敏感内容，且不读取剪贴板已有内容。
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        copied = "已复制$label"
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ClientHeading(if (session.options.sync) "正在接入 · 同步到私聊" else "正在接入 · 沙盒")
        Text("${binding.role.name} · ${binding.config.name} · ${binding.config.model}")
        if (session.options.recall) ClientHint("已允许检索长期记忆，逐次确认后才发送。")
        Text(ready.notice, color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = session::close, modifier = Modifier.fillMaxWidth()) { Text("关闭接入") }
        HorizontalDivider()
        ClientHeading("在本机客户端中填写")
        ClientHint("API 基地址")
        Text(connection.baseUrl, fontFamily = FontFamily.Monospace)
        TextButton(onClick = { copy("基地址", connection.baseUrl) }) { Text("复制基地址") }
        ClientHint("模型名称")
        Text(LOCAL_MODEL, fontFamily = FontFamily.Monospace)
        TextButton(onClick = { copy("模型名称", LOCAL_MODEL) }) { Text("复制模型名称") }
        ClientHint("临时 API Key · 仅本次有效")
        if (reveal) Text(connection.token, fontFamily = FontFamily.Monospace)
        Row {
            TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏密钥" else "显示密钥") }
            TextButton(onClick = { copy("临时密钥", connection.token) }) { Text("复制临时密钥") }
        }
        if (copied.isNotEmpty()) Text(copied, color = MaterialTheme.colorScheme.primary)
        ClientHint("仅把临时密钥交给可信的本机客户端。复制会写入系统剪贴板。请求使用 Bearer 鉴权，密钥输入框只填密钥本身。")
        ClientHint("星语须保持前台。请使用能在后台发起请求的客户端。离开本页或锁定后，请重新开启并更新地址与密钥。")
        ClientHint("支持 GET /v1/models 和 POST /v1/chat/completions。每分钟最多 30 次连接，每次最多 32 条纯文字消息，正文上限为 64 KiB。")
        ClientHint("请关闭客户端的工具和自定义采样参数。选择流式接收时，星语会在核验完整回复后通过 SSE 返回正文。")
    }
}

@Composable
private fun ClientReview(review: ClientState.Review) {
    val plan = review.plan
    val config = plan.snapshot.config
    val sync = plan.options.sync
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ClientHeading(if (sync) "预览本次请求 · 同步到私聊" else "预览本次请求 · 沙盒")
            TextButton(onClick = { review.answer(false) }) { Text("拒绝本次请求") }
            Text("${plan.options.binding.role.name} · ${config.name} · ${config.model}")
            ClientHint(config.endpoint)
            if (plan.options.recall && plan.memory?.instruction?.isEmpty() == true) ClientHint("本次没有选入长期记忆。")
            ClientHint("请在 $REVIEW_SECONDS 秒内确认。以下文字将发送给模型服务，可能产生费用。客户端会收到回复，回复可能包含下方的私人内容。")
            plan.snapshot.maxOutputTokens?.let { ClientHint("本次最多生成 $it 个词元。") }
        }
        if (sync) item {
            Text("将把客户端最后一条用户消息和新回复写入此角色的私聊。")
            if (plan.omitted > 0) ClientHint("客户端另有 ${plan.omitted} 条消息，均不发送、不保存。")
        }
        plan.snapshot.turns.forEachIndexed { index, turn ->
            item {
                HorizontalDivider()
                Text(plan.source(index), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            }
            // 超长换行文本按块排版，保证大字号时仍可滚动查看全文。
            items(previewBlocks(turn.content)) { block -> Text(block, style = MaterialTheme.typography.bodyMedium) }
        }
        item {
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            ClientHint(if (sync) "确认后会同步到星语私聊。" else "本次沙盒聊天不会读写星语私聊。")
            Button(onClick = { review.answer(true) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (sync) "确认发送并同步" else "确认发送本次请求")
            }
            TextButton(onClick = { review.answer(false) }, modifier = Modifier.fillMaxWidth()) { Text("拒绝本次请求") }
        }
    }
}

private fun previewBlocks(text: String): List<String> = buildList {
    var start = 0
    while (start < text.length) {
        var end = minOf(start + 800, text.length)
        if (end < text.length && text[end].isLowSurrogate()) end--
        add(text.substring(start, end))
        start = end
    }
}
