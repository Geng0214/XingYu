package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.api.chat.MomentDraftInput
import com.ai.assistance.operit.api.chat.MomentResponse
import com.ai.assistance.operit.api.chat.MomentTopic
import com.ai.assistance.operit.api.chat.MomentTrigger
import com.ai.assistance.operit.api.chat.RoleMomentChange
import com.ai.assistance.operit.api.chat.RoleMomentDraftRequest
import com.ai.assistance.operit.api.chat.RoleMomentDraftSource
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal class MomentPeople(roles: List<RoleEntity>, inbox: List<ConversationCard>) {
    val byScope = roles.associateBy { it.scope() }
    private val sameName = roles.groupBy { it.name }
    private val recent = inbox.filter { it.updatedAt != null }.maxByOrNull { requireNotNull(it.updatedAt) }
        ?.let { RoleAccessScope(it.roleId, it.spaceId) }

    fun display(scope: RoleAccessScope?): String {
        if (scope == null) return "我"
        val role = byScope.getValue(scope)
        val matches = sameName.getValue(role.name)
        return if (matches.size == 1) role.name else "${role.name}（${matches.indexOf(role) + 1}）"
    }

    fun choice(scope: RoleAccessScope, postAuthor: RoleAccessScope?) = buildString {
        append(display(scope))
        if (scope == postAuthor) append(" · 作者")
        if (scope == recent) append(" · 最近聊天")
    }

    fun visibility(audience: Set<RoleAccessScope>): String = when {
        audience.isEmpty() -> "仅自己可见"
        !byScope.keys.containsAll(audience) -> "所选角色已变更"
        else -> "我和${audience.joinToString("、") { display(it) }}可见"
    }
}

@Composable
internal fun ColumnScope.RoleMomentsPage(state: CompanionState, vm: CompanionViewModel) {
    var selection by remember { mutableStateOf(state.scope) }
    var choosingRole by remember { mutableStateOf(false) }
    val role = state.roles.firstOrNull { it.scope() == selection }
    val people = remember(state.roles, state.inbox) { MomentPeople(state.roles, state.inbox) }

    Row(
        Modifier.fillMaxWidth().padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            Text("动态", modifier = Modifier.padding(start = 20.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Box {
            TextButton(enabled = state.roles.isNotEmpty(), onClick = { choosingRole = true }) {
                Text(if (role == null) "选择角色" else "切换角色")
            }
            DropdownMenu(
                expanded = choosingRole && state.roles.isNotEmpty(),
                onDismissRequest = { choosingRole = false },
                modifier = Modifier.heightIn(max = adaptiveDialogContentMaxHeight(360.dp))
            ) {
                state.roles.forEach { candidate ->
                    DropdownMenuItem(
                        text = { Text(people.display(candidate.scope())) },
                        leadingIcon = { RoleAvatar(candidate.name, candidate.id, 28.dp) },
                        onClick = { selection = candidate.scope(); choosingRole = false }
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    if (role == null) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                StarBanner("角色动态")
                Text(
                    if (state.roles.isEmpty()) "请通过「聊天 → ＋ → 伙伴管理」添加角色。" else "选择角色后即可查看该角色的动态。",
                    Modifier.padding(horizontal = 4.dp, vertical = 16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else {
        key(role.scope()) { RoleMomentTimeline(role.scope(), people, state.working, vm) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.RoleMomentTimeline(
    scope: RoleAccessScope, people: MomentPeople, working: Boolean, vm: CompanionViewModel
) {
    var threads by remember { mutableStateOf<List<RoleMomentThread>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var writing by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    LaunchedEffect(vm, scope) {
        try {
            vm.observeRoleMoments(scope).collect { threads = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = momentError(error)
        }
    }
    val records = threads
    val error = failure
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("moments-banner") { StarBanner(people.display(scope)) }
            item("moments-actions") {
                val canPost = !working && records != null && error == null
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(enabled = canPost, onClick = { writing = true }) {
                        ThemedIcon(Icons.Default.Edit, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("我发一条")
                    }
                    OutlinedButton(enabled = canPost, onClick = { generating = true }) {
                        ThemedIcon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("请 TA 写一条")
                    }
                }
            }
            when {
                error != null -> item("moments-error") { Text(error, color = MaterialTheme.colorScheme.error) }
                records == null -> item("moments-loading") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                records.isEmpty() -> item("moments-empty") {
                    Text("还没有动态。", Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> items(records, key = { it.moment.id }) { thread ->
                    RoleMomentCard(thread, scope, people, working, vm)
                }
            }
        }
    }
    if (writing) MomentPostDialog(scope, people, working, vm) { writing = false }
    if (generating) RoleMomentDraftDialog(scope, people, null, working, vm, { generating = false }) { generating = false }
}

private sealed interface MomentDialog {
    data object Visibility : MomentDialog
    data object Delete : MomentDialog
    data class DeleteComment(val comment: RoleMomentComment) : MomentDialog
    data class Write(val parent: RoleMomentComment?) : MomentDialog
    data class Invite(val parent: RoleMomentComment?) : MomentDialog
    data class Draft(val actor: RoleAccessScope, val response: MomentResponse) : MomentDialog
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoleMomentCard(
    thread: RoleMomentThread, scope: RoleAccessScope, people: MomentPeople, working: Boolean, vm: CompanionViewModel
) {
    val moment = thread.moment
    val owner = moment.owner()
    if (owner !in people.byScope || thread.participants.any { it.scope() !in people.byScope }) {
        Text(errorText("MOMENT_CHANGED"), color = MaterialTheme.colorScheme.error)
        return
    }
    val audience = remember(thread.participants) { thread.audience() }
    val authorScope = if (moment.author == MomentAuthor.ROLE) owner else null
    val author = people.display(authorScope)
    val likes = buildList {
        if (moment.liked) add("我")
        addAll(thread.participants.filter { it.liked }.map { people.display(it.scope()) }.sorted())
    }
    var showComments by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<MomentDialog?>(null) }
    val close = { dialog = null }
    val commented = { showComments = true; dialog = null }
    val colors = MaterialTheme.colorScheme
    val tint = if (moment.author == MomentAuthor.ROLE) colors.secondaryContainer else colors.tertiaryContainer
    OutlinedCard(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 24.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = lerp(colors.surface, tint, 0.32f)),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val avatarId = if (authorScope == null) "moment-user" else authorScope.roleId
                RoleAvatar(author, avatarId, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(author, style = MaterialTheme.typography.titleMedium)
                    Text(
                        momentTime(moment.createdAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (scope == owner) {
                    Box {
                        IconButton(enabled = !working, onClick = { menu = true }) {
                            ThemedIcon(Icons.Default.MoreVert, "动态操作")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("更改可见范围") },
                                onClick = { menu = false; dialog = MomentDialog.Visibility }
                            )
                            DropdownMenuItem(
                                text = { Text("删除动态", color = colors.error) },
                                onClick = { menu = false; dialog = MomentDialog.Delete }
                            )
                        }
                    }
                }
            }
            Text(moment.content, style = MaterialTheme.typography.bodyLarge)
            val location = if (scope == owner) "" else "来自${people.display(owner)}的动态 · "
            Text(location + people.visibility(audience), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = moment.liked, enabled = !working,
                    onClick = { vm.likeRoleMoment(scope, moment.id, !moment.liked) },
                    label = { Text(if (moment.liked) "取消点赞" else "点赞") },
                    leadingIcon = { ThemedIcon(Icons.Default.FavoriteBorder, null, Modifier.size(16.dp)) })
                FilterChip(selected = showComments, onClick = { showComments = !showComments },
                    label = { Text(if (showComments) "收起评论" else "评论（${thread.comments.size}）") },
                    leadingIcon = { ThemedIcon(Icons.Default.Forum, null, Modifier.size(16.dp)) })
                if (audience.isNotEmpty()) {
                    AssistChip(
                        enabled = !working, onClick = { dialog = MomentDialog.Invite(null) },
                        label = { Text("角色互动") },
                        leadingIcon = { ThemedIcon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp)) }
                    )
                }
            }
            if (likes.isNotEmpty()) {
                Text("${likes.size} 人点赞 · ${likes.joinToString("、")}", style = MaterialTheme.typography.bodyMedium, color = colors.primary)
            }
            if (showComments) {
                HorizontalDivider()
                TextButton(enabled = !working, onClick = { dialog = MomentDialog.Write(null) }) { Text("写评论") }
                val rows = remember(thread.comments) { momentCommentRows(moment.id, thread.comments) }
                rows.forEach { row ->
                    key(row.comment.id) {
                        MomentComment(row, people, working, audience.isNotEmpty()) { dialog = it }
                    }
                }
            }
        }
    }
    val active = dialog
    // 目标消失或可见范围变更时立即离开草稿组合，取消仍在运行的生成任务。
    if ((active is MomentDialog.Draft && !active.response.matches(thread, active.actor)) ||
        (active is MomentDialog.Write && active.parent != null && active.parent !in thread.comments)
    ) {
        AlertDialog(
            onDismissRequest = close,
            text = { Text(errorText("MOMENT_CHANGED")) },
            confirmButton = { TextButton(onClick = close) { Text("关闭") } }
        )
        return
    }
    when (active) {
        null -> Unit
        MomentDialog.Visibility -> MomentVisibilityDialog(owner, moment.id, audience, people, working, vm, close)
        MomentDialog.Delete -> MomentDeleteDialog(
            "删除这条动态？", "所有可见角色页中的这条动态、点赞和评论将一并删除。", working,
            close, onDelete = { vm.deleteRoleMoment(scope, moment.id, close) }
        )
        is MomentDialog.DeleteComment -> MomentDeleteDialog(
            "删除这条评论？", "这条评论和下方所有对它的回复将一并删除。\n\n${active.comment.content}", working,
            close, onDelete = { vm.deleteRoleMomentComment(scope, moment.id, active.comment.id, close) }
        )
        is MomentDialog.Write -> MomentCommentDialog(active.parent, people, working, close) { text ->
            vm.applyMomentChange(RoleMomentChange.Comment(scope, moment.id, active.parent?.id, text), commented)
        }
        is MomentDialog.Invite -> MomentInviteDialog(
            thread, active.parent, people, working, close,
            onLike = { actor, liked ->
                vm.applyMomentChange(RoleMomentChange.RoleLike(scope, moment.id, actor, liked), close)
            },
            onRespond = { actor, trigger ->
                val name = authorScope?.let { people.byScope.getValue(it).name }
                dialog = MomentDialog.Draft(actor, MomentResponse(scope, moment, audience, name, trigger))
            }
        )
        is MomentDialog.Draft -> RoleMomentDraftDialog(active.actor, people, active.response, working, vm, close, commented)
    }
}

private fun momentTime(timestamp: Long) =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(timestamp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MomentComment(
    row: MomentCommentRow, people: MomentPeople, working: Boolean, canInvite: Boolean, open: (MomentDialog) -> Unit
) {
    val comment = row.comment
    val parent = row.parent
    val author = people.display(comment.authorScope())
    Column(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(3) * 12).dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            if (parent == null) author else "$author 回复 ${people.display(parent.authorScope())}",
            Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(momentTime(comment.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (parent != null) {
            Text("「${parent.content}」", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(comment.content, Modifier.padding(top = 4.dp))
        FlowRow {
            TextButton(enabled = !working, onClick = { open(MomentDialog.Write(comment)) }) { Text("回复") }
            if (canInvite) {
                TextButton(enabled = !working, onClick = { open(MomentDialog.Invite(comment)) }) { Text("请角色回复") }
            }
            TextButton(enabled = !working, onClick = { open(MomentDialog.DeleteComment(comment)) }) { Text("删除评论") }
        }
    }
}

@Composable
private fun MomentCommentDialog(
    parent: RoleMomentComment?,
    people: MomentPeople,
    working: Boolean,
    onClose: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    val limit = RoleMomentText.COMMENT_LIMIT
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text(if (parent == null) "写评论" else "回复${people.display(parent.authorScope())}") },
        text = {
            MomentDialogContent {
                if (parent != null) Text(parent.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                MomentTextField(text, { text = it }, "评论", limit, !working)
            }
        },
        confirmButton = {
            TextButton(enabled = !working && text.isNotBlank() && text.length <= limit, onClick = { onSubmit(text) }) {
                Text("发送")
            }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("取消") } }
    )
}

@Composable
internal fun MomentTextField(value: String, change: (String) -> Unit, label: String, limit: Int, enabled: Boolean) {
    OutlinedTextField(
        value, change, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) },
        minLines = 2, maxLines = 5, isError = value.length > limit,
        supportingText = { Text("${value.length} / $limit") }
    )
}

@Composable
private fun MomentDeleteDialog(title: String, message: String, working: Boolean, onClose: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text(title) },
        text = {
            Text(message, Modifier.heightIn(max = adaptiveDialogContentMaxHeight(300.dp)).verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = onDelete) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("取消") } }
    )
}

@Composable
private fun RoleMomentDraftDialog(
    scope: RoleAccessScope,
    people: MomentPeople,
    response: MomentResponse?,
    working: Boolean,
    vm: CompanionViewModel,
    onClose: () -> Unit,
    onSaved: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<RoleMomentDraftSource>?>(null) }
    var source by remember { mutableStateOf<RoleMomentDraftSource?>(null) }
    var topic by remember { mutableStateOf("") }
    var audience by remember { mutableStateOf(setOf(scope)) }
    var request by remember { mutableStateOf<RoleMomentDraftRequest?>(null) }
    var running by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(vm, scope) {
        try {
            val bound = vm.roleMomentDraftSources(scope)
            sources = bound
            source = bound.singleOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = momentError(failure)
        }
    }
    val current = request
    val choices = sources
    val selected = source
    val edited = draft
    val title = when {
        edited != null -> if (response == null) "编辑动态草稿" else "编辑回应草稿"
        running -> "生成草稿"
        current != null -> "预览模型请求"
        response == null -> "请 TA 写一条"
        else -> "请角色回应"
    }
    AlertDialog(
        onDismissRequest = { if (running || !working) onClose() },
        title = { Text(title) },
        text = {
            key(current, running, edited != null) {
                MomentDialogContent {
                    Text("发言角色 · ${people.display(scope)}", style = MaterialTheme.typography.titleSmall)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    when {
                        edited != null && current != null -> {
                            if (response != null) {
                                MomentResponseSummary(response, people)
                                Text(people.visibility(response.audience), style = MaterialTheme.typography.bodySmall)
                            }
                            MomentTextField(
                                edited, { draft = it }, if (response == null) "动态正文" else "回应正文",
                                current.limit, !working
                            )
                            if (response == null) {
                                MomentAudiencePicker(scope, people, audience, !working) { audience = it }
                            }
                        }
                        running -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("正在生成草稿…")
                        }
                        current != null -> {
                            Text("模型服务", style = MaterialTheme.typography.titleSmall)
                            Text(current.source.config.name)
                            Text(current.source.config.model)
                            Text(current.source.config.endpoint)
                            Text("将发送的写作指令", style = MaterialTheme.typography.titleSmall)
                            Text(current.instruction)
                            Text("将发送的内容", style = MaterialTheme.typography.titleSmall)
                            Text(current.content)
                            TextButton(enabled = !working, onClick = { request = null; error = null }) { Text("返回修改") }
                        }
                        choices == null && error == null -> CircularProgressIndicator()
                        choices?.isEmpty() == true -> Text("请在角色资料中绑定默认模型，或先为这个角色设置私聊模型。")
                        choices != null -> {
                            if (choices.size > 1) {
                                Text("选择模型服务", style = MaterialTheme.typography.titleSmall)
                                choices.forEach { choice ->
                                    FilterChip(
                                        selected = selected == choice,
                                        onClick = { source = choice },
                                        label = { Text("${choice.config.name} · ${choice.config.model}") }
                                    )
                                }
                            }
                            if (response == null) {
                                MomentTextField(topic, { topic = it }, "主题", RoleMomentText.TOPIC_LIMIT, !working)
                            } else {
                                MomentResponseSummary(response, people)
                            }
                            Text("确认生成时才会联系模型服务。草稿可编辑，确认发布后才会显示。", style = MaterialTheme.typography.bodySmall)
                        }
                        else -> Unit
                    }
                }
            }
        },
        confirmButton = {
            when {
                edited != null && current != null -> TextButton(
                    enabled = !working && edited.isNotBlank() && edited.length <= current.limit &&
                        (response != null || people.byScope.keys.containsAll(audience)),
                    onClick = {
                        val change = if (response == null) RoleMomentChange.Post(scope, audience, edited, current)
                            else RoleMomentChange.Respond(current, edited)
                        vm.applyMomentChange(change, onSaved)
                    }
                ) { Text(if (response == null) "发布" else "发布回应") }
                running -> Unit
                current != null -> TextButton(
                    enabled = !working && error == null,
                    onClick = {
                        running = true
                        coroutineScope.launch {
                            try {
                                draft = vm.generateRoleMomentDraft(current)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = momentError(failure)
                            } finally {
                                running = false
                            }
                        }
                    }
                ) { Text("确认生成") }
                selected != null -> TextButton(
                    enabled = !working && (response != null || (topic.isNotBlank() && topic.length <= RoleMomentText.TOPIC_LIMIT)),
                    onClick = {
                        try {
                            val input: MomentDraftInput = if (response == null) MomentTopic(topic.trim()) else response
                            request = RoleMomentDraftRequest(selected, input)
                            error = null
                        } catch (_: IllegalArgumentException) {
                            error = errorText("INPUT")
                        }
                    }
                ) { Text("预览请求") }
                else -> Unit
            }
        },
        dismissButton = {
            TextButton(enabled = running || !working, onClick = onClose) { Text(if (running) "停止生成" else "取消") }
        }
    )
}

@Composable
private fun MomentResponseSummary(response: MomentResponse, people: MomentPeople) {
    val trigger = response.trigger
    val action = when (trigger) {
        MomentTrigger.Post -> "评论动态"
        MomentTrigger.UserLike -> "回应我的赞"
        is MomentTrigger.Comment -> "回复${people.display(trigger.parent.authorScope())}的评论"
    }
    Text(action, style = MaterialTheme.typography.titleSmall)
    Text(
        if (trigger is MomentTrigger.Comment) trigger.parent.content else response.moment.content,
        maxLines = 3, overflow = TextOverflow.Ellipsis
    )
}

private fun momentError(error: Exception) = errorText(if (error is ChatFailure) error.code else "STORAGE")
