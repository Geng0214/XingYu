package com.ai.assistance.operit.ui.main

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.LocalWallpaper

@Composable
private fun ProfileAvatar(bytes: ByteArray?, name: String) {
    if (bytes == null) {
        Surface(Modifier.size(76.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Text(if (name.isBlank()) "我" else name.substring(0, name.offsetByCodePoints(0, 1)),
                    style = MaterialTheme.typography.headlineMedium)
            }
        }
    } else {
        Image(remember(bytes) { LocalWallpaper.decode(bytes).asImageBitmap() }, "个人头像",
            Modifier.size(76.dp).clip(CircleShape))
    }
}

@Composable
internal fun ProfileHeader(state: CompanionState, vm: CompanionViewModel) {
    val profile by remember(vm) { vm.personalProfile() }.collectAsStateWithLifecycle(initialValue = null)
    var editing by remember { mutableStateOf(false) }
    val saved = profile
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProfileAvatar(saved?.avatar, saved?.name.orEmpty())
                Text(if (saved == null) "我的资料" else saved.name, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge)
                TextButton(enabled = !state.working, onClick = { editing = true }) { Text("编辑资料") }
            }
            if (saved == null) Text("填写昵称和简介，让伙伴在聊天时认识你。")
            else if (saved.bio.isNotBlank()) Text(saved.bio)
        }
    }
    if (editing) ProfileEditor(saved, state.working, vm) { editing = false }
}

@Composable
private fun ProfileEditor(saved: PersonalProfile?, working: Boolean, vm: CompanionViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var bio by remember { mutableStateOf(saved?.bio.orEmpty()) }
    var avatar by remember { mutableStateOf(saved?.avatar) }
    var clearing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.readProfileAvatar(uri) { avatar = it }
    }
    AlertDialog(onDismissRequest = { if (!working) close() }, title = { Text("编辑个人资料") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProfileAvatar(avatar, name)
                Row {
                    TextButton(enabled = !working, onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }) { Text("选择头像") }
                    if (avatar != null) TextButton(enabled = !working, onClick = { avatar = null }) { Text("移除头像") }
                }
                OutlinedTextField(name, { if (it.length <= UserPersona.NAME_LIMIT && it.none(Char::isISOControl)) name = it },
                    Modifier.fillMaxWidth(), label = { Text("昵称") }, singleLine = true)
                OutlinedTextField(bio, { if (it.length <= 500) bio = it }, Modifier.fillMaxWidth(),
                    label = { Text("简介") }, minLines = 3, maxLines = 6, supportingText = { Text("${bio.length}/500") })
                Text("保存后，角色私聊、主动消息和模型生成的定时消息会把昵称与简介发送给所选模型。启用专属面具时只使用面具。头像和个人动态不会随资料发送。", style = MaterialTheme.typography.bodySmall)
                if (saved != null) TextButton(enabled = !working, onClick = { clearing = true }) { Text("清除个人资料") }
            }
        }, confirmButton = {
            TextButton(enabled = !working && name.isNotBlank(), onClick = {
                vm.savePersonalProfile(name.trim(), bio.trim(), avatar, close)
            }) { Text("保存") }
        }, dismissButton = { TextButton(enabled = !working, onClick = close) { Text("取消") } })
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("清除头像、昵称和简介？") },
        text = { Text("后续请求不再附加个人资料。专属面具、动态和已有消息不受影响。") },
        confirmButton = { TextButton(enabled = !working, onClick = { vm.clearPersonalProfile(close) }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("取消") } })
}

@Composable
internal fun MyMoments(state: CompanionState, vm: CompanionViewModel, back: () -> Unit) {
    BackHandler(onBack = back)
    val people = remember(state.roles, state.inbox) { MomentPeople(state.roles, state.inbox) }
    val posts by remember(vm) { vm.ownMoments() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var choosing by remember { mutableStateOf(false) }
    var owner by remember { mutableStateOf<RoleAccessScope?>(null) }
    Column(Modifier.fillMaxSize()) {
        EditorHeader("我的动态", back)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Button(enabled = !state.working && state.roles.isNotEmpty(), onClick = { choosing = true }) { Text("发动态") }
                if (state.roles.isEmpty()) Text("先在「聊天 → ＋ → 伙伴管理」创建角色。")
                else if (posts.isEmpty()) Text("你还没有发布动态。")
            }
            items(posts, key = { it.moment.id }) { thread ->
                RoleMomentCard(thread, thread.moment.owner(), people, state.working, vm)
            }
        }
    }
    if (choosing) AlertDialog(onDismissRequest = { choosing = false }, title = { Text("选择动态所属空间") },
        text = {
            LazyColumn {
                item { Text("动态保存在所选角色空间，删除该角色会删除动态。发布时可单独选择可见范围。") }
                items(state.roles, key = { it.id }) { role ->
                    TextButton(onClick = { owner = role.scope(); choosing = false }) { Text(people.display(role.scope())) }
                }
            }
        }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("取消") } })
    owner?.let { scope ->
        if (scope in people.byScope) MomentPostDialog(scope, people, state.working, vm) { owner = null }
    }
}
