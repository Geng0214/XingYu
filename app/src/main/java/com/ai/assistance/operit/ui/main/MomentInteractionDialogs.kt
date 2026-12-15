package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.api.chat.MomentTrigger
import com.ai.assistance.operit.api.chat.RoleMomentChange
import com.ai.assistance.operit.data.model.*

@Composable
internal fun MomentDialogContent(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = adaptiveDialogContentMaxHeight(420.dp)).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

@Composable
internal fun MomentPostDialog(
    owner: RoleAccessScope, people: MomentPeople, working: Boolean, vm: CompanionViewModel, onClose: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var audience by remember { mutableStateOf(setOf(owner)) }
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text("发布动态") },
        text = {
            MomentDialogContent {
                MomentTextField(text, { text = it }, "正文", RoleMomentText.POST_LIMIT, !working)
                MomentAudiencePicker(owner, people, audience, !working) { audience = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && text.isNotBlank() && text.length <= RoleMomentText.POST_LIMIT &&
                    people.byScope.keys.containsAll(audience),
                onClick = { vm.applyMomentChange(RoleMomentChange.Post(owner, audience, text), onClose) }
            ) { Text("发布") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("取消") } }
    )
}

@Composable
internal fun MomentVisibilityDialog(
    owner: RoleAccessScope, id: String, current: Set<RoleAccessScope>, people: MomentPeople, working: Boolean,
    vm: CompanionViewModel, onClose: () -> Unit
) {
    val previous = remember { current }
    var audience by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text("更改可见范围") },
        text = {
            MomentDialogContent {
                MomentAudiencePicker(owner, people, audience, !working) { audience = it }
                Text("变更适用于整条动态和已有评论。移出范围的角色不能再参与，已发布的点赞和评论会保留。")
                if (previous != current) Text(errorText("MOMENT_CHANGED"), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && previous == current && audience != previous && people.byScope.keys.containsAll(audience),
                onClick = { vm.applyMomentChange(RoleMomentChange.Visibility(owner, id, previous, audience), onClose) }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("取消") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MomentAudiencePicker(
    owner: RoleAccessScope, people: MomentPeople, audience: Set<RoleAccessScope>, enabled: Boolean,
    onChange: (Set<RoleAccessScope>) -> Unit
) {
    var choosing by remember { mutableStateOf(false) }
    Text("可见范围", style = MaterialTheme.typography.titleSmall)
    Text(people.visibility(audience), color = MaterialTheme.colorScheme.primary)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = audience.isEmpty(), enabled = enabled,
            onClick = { onChange(emptySet()); choosing = false }, label = { Text("仅自己") }
        )
        FilterChip(
            selected = audience == setOf(owner), enabled = enabled,
            onClick = { onChange(setOf(owner)); choosing = false }, label = { Text("仅当前角色") }
        )
        if (people.byScope.size > 1) {
            FilterChip(
                selected = audience == people.byScope.keys, enabled = enabled,
                onClick = { onChange(people.byScope.keys.toSet()); choosing = false }, label = { Text("全部现有角色") }
            )
            FilterChip(
                selected = choosing, enabled = enabled, onClick = { choosing = !choosing },
                label = { Text(if (choosing) "收起选择" else "指定角色") }
            )
        }
    }
    if (choosing) {
        people.byScope.forEach { (scope, role) ->
            val checked = scope in audience
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = checked, role = Role.Checkbox, enabled = enabled,
                    onValueChange = { include -> onChange(if (include) audience + scope else audience - scope) }
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked, onCheckedChange = null, enabled = enabled)
                RoleAvatar(role.name, role.id, 28.dp)
                Text(people.display(scope), Modifier.weight(1f))
            }
        }
    }
    Text(
        "动态保存在本机。只有选中的角色可以参与，生成回应前会让你确认发送内容。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MomentInviteDialog(
    thread: RoleMomentThread,
    parent: RoleMomentComment?,
    people: MomentPeople,
    working: Boolean,
    onClose: () -> Unit,
    onLike: (RoleAccessScope, Boolean) -> Unit,
    onRespond: (RoleAccessScope, MomentTrigger) -> Unit
) {
    val post = thread.moment
    val postAuthor = if (post.author == MomentAuthor.ROLE) post.owner() else null
    var selection by remember { mutableStateOf<RoleAccessScope?>(null) }
    val participants = thread.participants.filter { it.visible }.sortedBy { people.display(it.scope()) }
    val selected = participants.singleOrNull { it.scope() == selection }
    val valid = participants.isNotEmpty() && (parent == null || parent in thread.comments)
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text(if (parent == null) "角色互动" else "请角色回复") },
        text = {
            MomentDialogContent {
                if (!valid) {
                    Text(errorText("MOMENT_CHANGED"), color = MaterialTheme.colorScheme.error)
                    return@MomentDialogContent
                }
                Text(
                    if (parent == null) post.content else parent.content,
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
                Text("选择参与角色", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    participants.forEach { participant ->
                        val scope = participant.scope()
                        FilterChip(
                            selected = selection == scope, enabled = !working, onClick = { selection = scope },
                            leadingIcon = { RoleAvatar(people.display(scope), scope.roleId, 22.dp) },
                            label = { Text(people.choice(scope, postAuthor)) }
                        )
                    }
                }
                if (parent == null && selected != null) {
                    HorizontalDivider()
                    OutlinedButton(
                        enabled = !working, modifier = Modifier.fillMaxWidth(),
                        onClick = { onLike(selected.scope(), !selected.liked) }
                    ) { Text(if (selected.liked) "取消 TA 的赞" else "让 TA 点赞") }
                    if (post.liked) {
                        OutlinedButton(
                            enabled = !working, modifier = Modifier.fillMaxWidth(),
                            onClick = { onRespond(selected.scope(), MomentTrigger.UserLike) }
                        ) { Text("请 TA 回应我的赞") }
                    }
                }
                Text(
                    if (parent == null) "点赞只在本机记录。评论和回应会先生成草稿，由你确认发布。"
                    else "回复将放在这条评论下方，由你确认后发布。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && selected != null && valid,
                onClick = {
                    val trigger = if (parent == null) MomentTrigger.Post else {
                        val name = parent.authorScope()?.let { people.byScope.getValue(it).name }
                        MomentTrigger.Comment(parent, name)
                    }
                    onRespond(requireNotNull(selected).scope(), trigger)
                }
            ) { Text(if (parent == null) "请 TA 评论" else "请 TA 回复") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onClose) { Text("取消") } }
    )
}
