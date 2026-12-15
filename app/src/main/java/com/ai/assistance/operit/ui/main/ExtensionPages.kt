package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import androidx.activity.compose.BackHandler
import com.ai.assistance.operit.data.db.ToolPkgAddress
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.core.tools.mcp.McpServiceProfile
import com.ai.assistance.operit.core.tools.mcp.McpServices
import com.ai.assistance.operit.core.tools.mcp.McpTransport
import com.ai.assistance.operit.core.tools.mcp.RemoteMcpSession
import com.ai.assistance.operit.data.model.*

@Composable internal fun ExtensionPage(state:CompanionState,vm:CompanionViewModel,onBack:()->Unit) {
    var editing by remember {mutableStateOf(false)}
    var selected by remember {mutableStateOf<String?>(null)}
    var roleTarget by remember {mutableStateOf<RoleEntity?>(null)}
    val files=LocalFileActions.current
    BackHandler {if(editing)editing=false else onBack()}
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick={if(editing)editing=false else onBack()}){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
            Text(if(editing)"扩展详情"else"MCP 与工具",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            if(!editing)IconButton(enabled=!state.working,onClick={selected=null;editing=true}){Icon(Icons.Default.Add,"添加 MCP 服务")}
        }
        if(editing) {
            val server=state.extensions.firstOrNull {it.id==selected}
            if(selected!=null&&server==null)Text("此扩展已删除。",Modifier.padding(24.dp))
            else if(server!=null&&ToolPkgAddress.isLocal(server.endpoint))LocalToolPkgEditor(server,state,vm){selected=null;editing=false}
            else {
                // 连接、目录和启用状态都会更新版本。清空旧表单时保留正在操作的位置。
                val scroll = rememberScrollState()
                key(server?.id,server?.version) {
                    ExtensionEditor(server,state,vm,scroll,onSaved={selected=it},onDeleted={selected=null;editing=false})
                }
            }
        } else Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("让角色使用你选择的工具",style=MaterialTheme.typography.titleMedium)
            Text("添加 MCP 服务时，按服务商说明选择 Streamable HTTP 或 HTTP+SSE。保存后获取工具列表，启用服务，再到下方为角色选择工具。",style=MaterialTheme.typography.bodyMedium)
            Text("只有获授权的角色能在私聊中请求工具。每次调用前，你都可以核对服务、工具和完整参数，决定是否允许。",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled=!state.working,onClick=files.importToolPkg){Text("导入 ToolPkg")}
                TextButton(enabled=!state.working,onClick=vm::previewTimeExample){Text("试用时间示例")}
            }
            if(state.extensions.isEmpty())OutlinedButton(enabled=!state.working,onClick={selected=null;editing=true}){Text("添加第一个 MCP 服务")}
            state.extensions.forEach {server->
                val local = ToolPkgAddress.isLocal(server.endpoint)
                val profile = if (local) null else McpServiceProfile.parse(server.name)
                Surface(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth().clickable {selected=server.id;editing=true}) {
                    Row(Modifier.padding(18.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Icon(Icons.Default.Extension,null,tint=MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Text(if (profile == null) server.name else profile.title,style=MaterialTheme.typography.titleMedium)
                            if (profile != null) {
                                Text(profile.transport.label + profile.alias?.let { " · @$it" }.orEmpty(),style=MaterialTheme.typography.labelMedium)
                            } else if (!local) {
                                Text("请编辑并选择传输方式",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelMedium)
                            }
                            Text(if(server.enabled)"已启用 · 按角色授权"else"已停用",style=MaterialTheme.typography.labelMedium)
                            Text(if(local)"本机 ToolPkg · 日期与文本计算"else server.endpoint,style=MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Default.ChevronRight,null)
                    }
                }
            }
            Text("角色工具权限",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=8.dp))
            if(state.roles.isEmpty())Text("先在“角色”页创建一个角色。")
            state.roles.forEach {role->OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={roleTarget=role}){Text("${role.name} · 选择工具")}}
            Text("本机 ToolPkg 支持 API 1.0.0 的纯工具子包。依赖设备、网络、界面或 Hook 的旧 ToolPkg 尚不兼容。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    roleTarget?.let {role->RoleToolsDialog(role,state,vm){roleTarget=null}}
}

@Composable private fun McpTransportSelector(
    transport: McpTransport?,
    enabled: Boolean,
    onSelected: (McpTransport) -> Unit
) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        Text("传输方式", style = MaterialTheme.typography.titleMedium)
        McpTransport.entries.forEach { choice ->
            val selected = choice == transport
            Row(
                Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton) {
                    onSelected(choice)
                }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(selected, onClick = null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(choice.label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when (choice) {
                            McpTransport.STREAMABLE_HTTP -> "填写统一入口，例如 https://example.com/mcp。支持 JSON 和事件流响应。"
                            McpTransport.HTTP_SSE -> "填写事件流入口，例如 https://example.com/sse。服务会指定同源的消息地址。"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable private fun ExtensionEditor(
    server: McpExtension?, state: CompanionState, vm: CompanionViewModel, scroll: ScrollState,
    onSaved: (String) -> Unit, onDeleted: () -> Unit
) {
    val saved = remember(server) { server?.let { McpServiceProfile.parse(it.name) } }
    var name by remember { mutableStateOf(when {
        saved != null -> saved.title
        server != null -> server.name
        else -> ""
    }) }
    var alias by remember { mutableStateOf(saved?.alias.orEmpty()) }
    var transport by remember { mutableStateOf(saved?.transport) }
    var endpoint by remember { mutableStateOf(server?.endpoint.orEmpty()) }
    var token by remember { mutableStateOf("") }
    var anonymous by remember { mutableStateOf(server?.credentialRef == null) }
    var timeout by remember { mutableStateOf(if (server == null) "60" else (server.timeoutMs / 1000).toString()) }
    var confirmSave by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ExtensionTool?>(null) }
    var chooseRole by remember { mutableStateOf<RoleEntity?>(null) }
    val normalized = remember(endpoint) {
        try { RemoteMcpSession.normalizeEndpoint(endpoint) } catch (_: IllegalArgumentException) { null }
    }
    val method = transport
    val title = name.trim()
    val tag = alias.takeIf { it.isNotEmpty() }
    val aliasValid = tag == null || McpServiceProfile.validAlias(tag)
    val aliasTaken = remember(tag, state.extensions, server?.id) {
        tag != null && state.extensions.any { other ->
            other.id != server?.id && !ToolPkgAddress.isLocal(other.endpoint) &&
                McpServiceProfile.parse(other.name)?.alias.equals(tag, ignoreCase = true)
        }
    }
    val titleLimit = if (method == null) McpServiceProfile.MAX_NAME else McpServiceProfile.titleLimit(tag, method)
    val titleValid = title.length <= titleLimit && McpServiceProfile.validTitle(title)
    val profile = if (method != null && titleValid && aliasValid && !aliasTaken)
        McpServiceProfile(title, tag, method) else null
    val canKeepToken = server?.credentialRef != null && server.endpoint == normalized &&
        method != null && saved?.transport == method
    val validToken = RemoteMcpSession.validBearer(token)
    val authReady = anonymous || validToken || (canKeepToken && token.isEmpty())
    val seconds = timeout.toLongOrNull()
    val validSeconds = seconds != null && seconds in 1L..300L
    val changed = server == null || profile == null || profile != saved || server.endpoint != normalized ||
        anonymous != (server.credentialRef == null) || token.isNotEmpty() || seconds?.times(1000L) != server.timeoutMs
    val canSave = !state.working && changed && profile != null && normalized != null && validSeconds && authReady

    Column(Modifier.verticalScroll(scroll).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (server != null && saved == null) {
            Text("此服务还需确认传输方式。请按服务商说明选择并保存，再重新获取工具和授权。", color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(
            name, { if (it.length <= McpServiceProfile.MAX_NAME) name = it }, Modifier.fillMaxWidth(),
            enabled = !state.working, label = { Text("服务名称") }, singleLine = true,
            isError = name.isNotEmpty() && !titleValid,
            supportingText = { Text("仅在本机显示。当前最多 $titleLimit 个字符。") }
        )
        OutlinedTextField(
            alias, { if (it.length <= McpServiceProfile.MAX_ALIAS) alias = it }, Modifier.fillMaxWidth(),
            enabled = !state.working, label = { Text("服务别名（可选）") }, singleLine = true,
            isError = !aliasValid || aliasTaken, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            supportingText = { Text(when {
                aliasTaken -> "此别名已用于其他服务，请换一个。"
                !aliasValid -> "用英文字母开头，可包含数字、短横线和下划线。下划线不能连续或放在末尾。"
                tag == null -> "最多 20 个字符。留空时模型使用固定编号。填写后模型可见别名，例如 mcp__weather__search。"
                else -> "模型将看到 mcp__${tag}__工具名。请勿填写个人信息或密钥。"
            }) }
        )
        McpTransportSelector(method, !state.working) {
            if (it != transport) {
                transport = it
                token = ""
            }
        }
        OutlinedTextField(
            endpoint, { if (it.length <= 2048 && it != endpoint) { endpoint = it; token = "" } },
            Modifier.fillMaxWidth(), enabled = !state.working, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            isError = endpoint.isNotBlank() && normalized == null,
            label = { Text(if (method == McpTransport.HTTP_SSE) "事件流入口地址" else "完整 MCP 地址") },
            supportingText = { Text("仅允许 HTTPS，不接受用户名、密码、查询参数、片段或重定向。") }
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("此服务不需要凭据", Modifier.weight(1f))
            Switch(anonymous, { anonymous = it; token = "" }, enabled = !state.working,
                modifier = Modifier.semantics { contentDescription = "此服务不需要凭据" })
        }
        if (!anonymous) OutlinedTextField(
            token, { if (it.length <= 8192) token = it }, Modifier.fillMaxWidth(), enabled = !state.working,
            label = { Text("访问令牌（Bearer Token）") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = token.isNotEmpty() && !validToken,
            supportingText = { Text(when {
                token.isNotEmpty() && !validToken -> "请只粘贴令牌，不含空格、换行或 Bearer 前缀。"
                canKeepToken -> "留空保留原凭据。更换地址或传输方式需重新填写。"
                else -> "请填写令牌，星语会将它单独加密保存。更改地址或传输方式会清空输入。"
            }) }
        )
        OutlinedTextField(
            timeout, { if (it.length <= 3 && it.all(Char::isDigit)) timeout = it }, Modifier.fillMaxWidth(),
            enabled = !state.working, label = { Text("超时（秒）") }, singleLine = true, isError = !validSeconds,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { Text("1～300 秒") }
        )
        if (method == null) Text("请选择服务商提供的传输方式。", style = MaterialTheme.typography.bodySmall)
        if (!anonymous && !authReady && token.isEmpty()) Text("请填写此连接的访问令牌。", color = MaterialTheme.colorScheme.error)
        Button(enabled = canSave, onClick = { confirmSave = true }) { Text("保存连接") }
        if (server != null) {
            HorizontalDivider()
            if (changed) Text("连接有未保存的修改。保存后再测试和授权。", style = MaterialTheme.typography.bodyMedium)
            if (state.extensionTesting == server.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("正在连接并读取工具…")
                }
                TextButton(onClick = { vm.cancelExtensionTest() }) { Text("取消连接") }
            } else OutlinedButton(enabled = !state.working && !changed, onClick = { vm.refreshTools(server) }) {
                Text("测试连接并获取工具")
            }
            Text("测试只读取工具列表。更新连接、停用服务或刷新列表成功后，当前生成会停止，旧授权会撤回。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val tools by remember(server.id) { vm.extensionTools(server.id) }.collectAsStateWithLifecycle(emptyList())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("启用扩展", style = MaterialTheme.typography.titleMedium)
                    Text("启用后还需选择角色和工具。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(server.enabled, { vm.enableExtension(server, it) },
                    enabled = !state.working && !changed && (server.enabled || tools.isNotEmpty()),
                    modifier = Modifier.semantics { contentDescription = "启用 ${server.name}" })
            }
            if (!changed && server.enabled && tools.isNotEmpty()) {
                Text("为角色授权", style = MaterialTheme.typography.titleMedium)
                if (state.roles.isEmpty()) Text("请先创建角色。")
                state.roles.forEach { role ->
                    OutlinedButton(onClick = { chooseRole = role }, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                        Text("${role.name} · 选择工具")
                    }
                }
            }
            Text("已保存的工具 · ${tools.size}", style = MaterialTheme.typography.titleMedium)
            if (tools.isEmpty()) Text("当前列表为空，请测试连接并检查服务是否提供工具。")
            tools.forEach { tool ->
                TextButton(onClick = { detail = tool }, modifier = Modifier.fillMaxWidth()) {
                    Text(tool.name, Modifier.weight(1f))
                    Icon(Icons.Default.ChevronRight, "查看工具详情")
                }
            }
            TextButton(enabled = !state.working, onClick = { deleting = true }) {
                Text("删除扩展", color = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (confirmSave && profile != null && normalized != null && seconds != null) AlertDialog(
        onDismissRequest = { confirmSave = false }, title = { Text("确认连接目的地") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(profile.storedName)
                Text(normalized)
                Text(when (profile.transport) {
                    McpTransport.STREAMABLE_HTTP -> "所有请求都发往以上完整地址。"
                    McpTransport.HTTP_SSE -> "星语在此入口接收事件，并向服务指定的消息地址发送请求。消息地址必须使用 HTTPS，主机和端口必须与入口一致。"
                })
                Text(when {
                    anonymous -> "不发送认证凭据。"
                    profile.transport == McpTransport.HTTP_SSE -> "入口和消息地址都会收到此访问令牌。"
                    else -> "凭据只会发送到以上完整地址。"
                })
                profile.alias?.let { Text("角色获得授权后，模型可在工具名中看到别名「$it」。") }
                if (server != null) Text("保存会停止当前生成、停用此扩展并清除旧工具和角色授权。")
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = {
                confirmSave = false
                vm.saveExtension(server, profile.storedName, normalized, token, anonymous, seconds * 1000L) {
                    token = ""
                    onSaved(it)
                }
            }) { Text("确认并保存") }
        },
        dismissButton = { TextButton(onClick = { confirmSave = false }) { Text("返回检查") } }
    )
    if(deleting&&server!=null)AlertDialog(onDismissRequest={deleting=false},title={Text("删除 ${server.name}？")},text={Text("将停止当前生成并撤回所有角色授权。所属对话中的历史调用记录会保留。")},confirmButton={TextButton(enabled=!state.working,onClick={deleting=false;vm.deleteExtension(server,onDeleted)}){Text("删除扩展")}},dismissButton={TextButton(onClick={deleting=false}){Text("保留")}})
    detail?.let { tool ->
        AlertDialog(onDismissRequest = { detail = null }, title = { Text(tool.name) }, text = {
            SelectionContainer {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (saved != null) {
                        Text("模型工具名", style = MaterialTheme.typography.titleSmall)
                        Text(saved.modelName(tool.extensionId, tool.name))
                        Text("工具名不随列表顺序变化。包含特殊字符、过长或以 x_ 开头的名称会编码。实际调用使用上方原名。",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (tool.description.isNotBlank()) Text(tool.description)
                    Text("参数定义", style = MaterialTheme.typography.titleSmall)
                    Text(tool.inputSchema)
                }
            }
        }, confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
    chooseRole?.let { role -> RoleToolsDialog(role, state, vm) { chooseRole = null } }
}

@Composable internal fun RoleToolsDialog(role:RoleEntity,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val grants by remember(role.id,role.spaceId){vm.roleToolGrants(role.scope())}.collectAsStateWithLifecycle(emptyList())
    AlertDialog(onDismissRequest=onDismiss,title={Text("${role.name}的工具")},text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("仅授权当前角色在私聊中使用，最多 32 个工具。授权后模型可看到工具名、说明和参数定义。修改授权会停止该角色正在进行的生成。")
        if(role.isRaw())Text("当前使用原味模型，不会向模型提供工具。授权会保留，切回角色模式后继续生效。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
        if(state.extensions.isEmpty())Text("请在聊天首页向右滑，打开「MCP 与工具」添加服务。")
        state.extensions.forEach {server->
            val tools by remember(server.id){vm.extensionTools(server.id)}.collectAsStateWithLifecycle(emptyList())
            val local = ToolPkgAddress.isLocal(server.endpoint)
            val profile = if (local) null else McpServiceProfile.parse(server.name)
            val ready = local || profile != null
            HorizontalDivider();Text(server.name,style=MaterialTheme.typography.titleMedium)
            if (!local) Text(server.endpoint, style = MaterialTheme.typography.bodySmall)
            when {
                !ready -> Text("请先编辑并保存传输方式。", style = MaterialTheme.typography.bodySmall)
                tools.isEmpty() -> Text("请在扩展设置中测试连接并获取工具。", style = MaterialTheme.typography.bodySmall)
                !server.enabled -> Text("请先在扩展设置中启用此服务。", style = MaterialTheme.typography.bodySmall)
            }
            tools.forEach {tool->
                val selected=grants.any {it.extensionId==server.id&&it.toolName==tool.name&&it.enabled}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(tool.name)
                        if (profile != null) Text(profile.modelName(server.id, tool.name), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (tool.description.isNotBlank()) Text(tool.description,style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(selected,{vm.grantTool(role.scope(),server,tool.name,it)},
                        enabled=!state.working && (selected || (ready && server.enabled && grants.count {it.enabled}<32)),
                        modifier=Modifier.semantics{contentDescription="允许${role.name}使用 ${server.name} 的 ${tool.name}"})
                }
            }
        }
    }},confirmButton={TextButton(onClick=onDismiss){Text("完成")}})
}

@Composable internal fun ToolApprovalDialog(state:CompanionState,vm:CompanionViewModel) {
    val pending by vm.pendingApproval.collectAsStateWithLifecycle()
    pending?.let {ticket->
        val call=ticket.call
        val role=state.roles.firstOrNull {it.scope()==call.owner.scope}
        val local = ToolPkgAddress.isLocal(call.permission.endpoint)
        val server = state.extensions.firstOrNull { McpServices.matches(it, call.permission) }
        val profile = if (server == null || local) null else McpServiceProfile.parse(server.name)
        val canApprove = role != null && server != null && (local || profile != null)
        AlertDialog(onDismissRequest={vm.answerTool(ticket.id,false)},title={Text("${role?.name?:"角色"}请求使用工具")},text={SelectionContainer {
            Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(call.permission.definition.name,style=MaterialTheme.typography.titleMedium)
                if (!canApprove) Text("角色或扩展配置已变更，请结束本次调用。", color = MaterialTheme.colorScheme.error)
                if (server != null) Text(server.name)
                if (local) {
                    Text("在本机运行插件。插件无法访问网络、文件或聊天数据库。",style=MaterialTheme.typography.bodySmall)
                } else {
                    if (profile != null) {
                        Text("模型工具名", style = MaterialTheme.typography.labelMedium)
                        Text(profile.modelName(call.permission.extensionId, call.permission.definition.name))
                        if (profile.transport == McpTransport.HTTP_SSE) {
                            Text("参数将发往下方入口指定的 HTTPS 消息地址，主机和端口与入口一致。")
                        } else Text("参数将发送到")
                    }
                    Text(call.permission.endpoint)
                }
                Text("本次完整参数");Text(call.arguments)
                Text("确认后才执行。工具结果会交给本次请求的模型用于回复。外部操作执行后可能无法撤销。",style=MaterialTheme.typography.bodySmall)
            }
        }},confirmButton={TextButton(enabled=canApprove,onClick={vm.answerTool(ticket.id,true)}){Text("允许本次调用")}},dismissButton={TextButton(onClick={vm.answerTool(ticket.id,false)}){Text("拒绝并停止")}})
    }
}

@Composable internal fun ToolHistory(records:List<ToolInvocationRecord>) {
    var open by remember {mutableStateOf(false)}
    if(records.isNotEmpty())TextButton(onClick={open=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Extension,null);Spacer(Modifier.width(8.dp));Text("工具记录 · ${records.size}")}
    if(open)ToolHistoryDialog("本对话的工具记录", records) { open = false }
}

@Composable internal fun ReplyToolHistory(records: List<ToolInvocationRecord>) {
    var open by remember { mutableStateOf(false) }
    val status = when {
        records.any { it.state == "WAITING_APPROVAL" } -> "待确认"
        records.any { it.state == "RUNNING" } -> "执行中"
        records.all { it.state == "COMPLETE" } -> "已完成"
        records.any { it.state == "FAILED" } -> "有失败"
        else -> "已取消"
    }
    TextButton(onClick = { open = true }, modifier = Modifier.padding(start = 40.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Default.Extension, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("工具调用 ${records.size} 次 · $status")
    }
    if (open) ToolHistoryDialog("本轮工具调用", records) { open = false }
}

@Composable private fun ToolHistoryDialog(title: String, records: List<ToolInvocationRecord>, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest=onDismiss,title={Text(title)},text={SelectionContainer {LazyColumn(Modifier.heightIn(max=480.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        items(records,key={it.requestId+":"+it.callId}) {row->Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(row.toolName,style=MaterialTheme.typography.titleMedium)
            Text(when(row.state){"WAITING_APPROVAL"->"等待确认";"RUNNING"->"执行中";"COMPLETE"->"已完成";"CANCELLED"->"已取消";else->"未完成 · ${extensionErrorText(row.errorCode)}"})
            Text("参数：${row.arguments}",style=MaterialTheme.typography.bodySmall)
            if(row.result.isNotEmpty())Text("结果：${row.result}",style=MaterialTheme.typography.bodySmall)
            HorizontalDivider()
        }}
    }}},confirmButton={TextButton(onClick=onDismiss){Text("关闭")}})
}
