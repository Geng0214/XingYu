package com.ai.assistance.operit.ui.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.security.PrivacyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DesktopPetPage(state: CompanionState, vm: CompanionViewModel, onBack: () -> Unit) {
    val session = LocalDesktopPet.current
    val privacy by vm.privacy.state.collectAsState()
    if (!privacy.canAccess || !state.ready || state.fatal) return
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
                    EditorHeader("悬浮桌宠", onBack)
                    session.error?.let {
                        Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
                    }
                    val active = session.active
                    if (active == null) {
                        key(privacy.epoch) { PetSelection(state, vm, privacy) }
                    } else {
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            state.roles.firstOrNull { it.scope() == active.role }?.let {
                                Text("${it.name}正在陪你", style = MaterialTheme.typography.titleLarge)
                            }
                            Text("拖动桌宠可以移动位置，轻点进入私聊。点桌宠右上角的 × 就能关闭。")
                            Button(onClick = session::close, modifier = Modifier.fillMaxWidth()) { Text("关闭桌宠") }
                            PetPrivacyNote(privacy.enabled)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.PetSelection(state: CompanionState, vm: CompanionViewModel, privacy: PrivacyState) {
    var selected by remember { mutableStateOf<RoleAccessScope?>(null) }
    val role = state.roles.firstOrNull { it.scope() == selected }
    if (role == null) {
        PetRoleList(state, vm) { selected = it }
        return
    }
    key(role.scope()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(role.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { selected = null }) { Text("重选角色") }
            }
            PetSetup(state, vm, role, privacy)
        }
    }
}

@Composable
private fun ColumnScope.PetRoleList(state: CompanionState, vm: CompanionViewModel, choose: (RoleAccessScope) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("谁来陪你？", style = MaterialTheme.typography.titleLarge)
        Text(
            if (state.roles.isEmpty()) "请先在聊天首页添加角色。" else "选一位角色预览桌宠。轻点桌宠，就能回到你们的私聊。",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    val names = remember(state.roles) { state.roles.groupBy { it.name } }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp)) {
        items(state.roles, key = { it.id }) { role ->
            val matches = names.getValue(role.name)
            val label = if (matches.size == 1) role.name else "${role.name}（${matches.indexOf(role) + 1}）"
            Row(
                Modifier.fillMaxWidth().clickable { choose(role.scope()) }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                PortraitAvatar(role.name, role.scope(), vm, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    if (state.desktopPetChatId(role.scope()) == null) {
                        Text("还未建立私聊", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PetStartChat(state: CompanionState, vm: CompanionViewModel, role: RoleEntity) {
    if (state.configs.isEmpty()) {
        Text("桌宠需要一段可以打开的私聊。请在聊天首页向右滑，打开「模型服务」添加模型，再为这个角色建立私聊。")
        return
    }
    Text("点按桌宠会打开角色私聊。请选择聊天模型，为${role.name}建立私聊。这一步不会发送消息。")
    var selected by remember { mutableStateOf<String?>(null) }
    Column(Modifier.selectableGroup()) {
        state.configs.forEach { config ->
            Row(
                Modifier.fillMaxWidth().selectable(selected == config.id, role = Role.RadioButton) {
                    selected = config.id
                }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(selected == config.id, onClick = null)
                Text(config.name)
            }
        }
    }
    val model = state.configs.singleOrNull { it.id == selected }
    Button(
        enabled = model != null && !state.working,
        onClick = { if (model != null) vm.createChat(role.scope(), model.id) }
    ) { Text("建立私聊") }
}

private sealed interface PetPreview {
    data object Loading : PetPreview
    class Ready(val artwork: DesktopPetArtwork) : PetPreview
    class Notice(val text: String) : PetPreview
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PetSetup(state: CompanionState, vm: CompanionViewModel, role: RoleEntity, privacy: PrivacyState) {
    val session = LocalDesktopPet.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = role.scope()
    val epoch = privacy.epoch
    var shape by remember { mutableStateOf(DesktopPetShape.AVATAR) }
    var preview by remember { mutableStateOf<PetPreview>(PetPreview.Loading) }
    var launchError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(shape) {
        if (shape != DesktopPetShape.AVATAR) return@LaunchedEffect
        try {
            vm.portrait(owner, "role").collect { bitmap ->
                if (shape == DesktopPetShape.AVATAR) {
                    preview = if (bitmap == null) PetPreview.Notice("还没有图片头像。可以在「聊天 → ＋ → 伙伴管理」中为这个角色设置头像。")
                    else PetPreview.Ready(DesktopPetArtwork(bitmap, shape))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            preview = PetPreview.Notice("头像读取失败，请在「聊天 → ＋ → 伙伴管理」中检查头像。")
        }
    }
    fun mayPreview(access: PrivacyState) = access.canAccess && access.epoch == epoch &&
        vm.state.value.roles.any { it.scope() == owner }
    val picker = rememberLauncherForActivityResult(remember { LocalImagePicker() }) { uri ->
        if (uri == null || !mayPreview(vm.privacy.state.value)) return@rememberLauncherForActivityResult
        shape = DesktopPetShape.ILLUSTRATION
        preview = PetPreview.Loading
        scope.launch {
            try {
                // 文件选择结果可能先于 onResume 抵达。只允许同一次解锁中的原角色使用。
                val access = vm.privacy.state.first { it.foreground || !it.canAccess || it.epoch != epoch }
                if (!mayPreview(access)) return@launch
                val artwork = withContext(Dispatchers.IO) { readDesktopPetArtwork(context.contentResolver, uri) }
                vm.privacy.withForegroundPermit(epoch) {
                    if (mayPreview(vm.privacy.state.value)) preview = PetPreview.Ready(artwork)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preview = PetPreview.Notice("立绘读取失败。请选择本机静态 PNG、JPEG 或 WebP 图片，大小不超过 8 MB、4000 万像素，长边不超过 16384 像素。")
            }
        }
    }
    PetPicturePreview(preview, owner.roleId)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(
            selected = shape == DesktopPetShape.AVATAR,
            enabled = preview != PetPreview.Loading,
            onClick = {
                if (shape != DesktopPetShape.AVATAR) {
                    launchError = null
                    preview = PetPreview.Loading
                    shape = DesktopPetShape.AVATAR
                }
            },
            label = { Text("角色头像") }
        )
        FilterChip(
            selected = shape == DesktopPetShape.ILLUSTRATION,
            enabled = preview != PetPreview.Loading && !privacy.enabled,
            onClick = {
                launchError = null
                try {
                    picker.launch(desktopPetImageTypes.toTypedArray())
                } catch (_: ActivityNotFoundException) {
                    launchError = "系统没有可用的图片选择器。"
                } catch (_: SecurityException) {
                    launchError = "系统未允许打开图片选择器。"
                }
            },
            label = { Text(if (shape == DesktopPetShape.ILLUSTRATION) "更换立绘" else "本机立绘") }
        )
    }
    launchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    PetPrivacyNote(privacy.enabled)
    val chatId = state.desktopPetChatId(owner)
    if (chatId == null) {
        PetStartChat(state, vm, role)
        return
    }
    val artwork = (preview as? PetPreview.Ready)?.artwork
    PetOverlayPermission(artwork != null && privacy.foreground && !state.working) {
        if (artwork != null) session.show(DesktopPetTarget(owner, chatId, epoch), artwork)
    }
}

@Composable
private fun PetPicturePreview(preview: PetPreview, roleId: String) {
    val tint = Color(roleAvatarArgb(roleId))
    Box(
        Modifier.fillMaxWidth().heightIn(min = 172.dp).background(tint.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        when (preview) {
            PetPreview.Loading -> CircularProgressIndicator()
            is PetPreview.Notice -> Text(preview.text, style = MaterialTheme.typography.bodyMedium)
            is PetPreview.Ready -> {
                val shape = preview.artwork.shape
                val size = Modifier.size(shape.widthDp.dp, shape.heightDp.dp)
                Image(
                    preview.artwork.bitmap.asImageBitmap(), "桌宠预览",
                    if (shape == DesktopPetShape.AVATAR) size.clip(RoundedCornerShape(22.dp)) else size,
                    contentScale = if (shape == DesktopPetShape.AVATAR) ContentScale.Crop else ContentScale.Fit
                )
            }
        }
    }
}

@Composable
private fun PetPrivacyNote(lockedOnExit: Boolean) {
    Text(
        "桌宠会显示在其他应用上方，只在本机使用这张图片。它不读取屏幕或聊天内容，息屏、上锁或星语进程结束时会关闭。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (lockedOnExit) {
        Text("隐私锁已开启，离开星语就会上锁，打开系统选图也会清空预览。此时可在星语内使用已有头像。")
    }
}

@Composable
private fun PetOverlayPermission(ready: Boolean, show: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var permitted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    val settings = rememberLauncherForActivityResult(remember { ActivityResultContracts.StartActivityForResult() }) {
        permitted = Settings.canDrawOverlays(context)
        if (!permitted) error = "还未获得悬浮窗权限，桌宠未开启。"
    }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permitted = Settings.canDrawOverlays(context)
                if (permitted) error = null
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (!permitted) {
        Text("请在系统设置中找到「星语」，允许显示在其他应用上层。返回这里后再点「显示桌宠」。")
    }
    Button(
        enabled = ready,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            error = null
            val granted = Settings.canDrawOverlays(context)
            if (permitted != granted) {
                // 权限在别处发生变化时先更新按钮，仍由用户点按「显示桌宠」确认。
                permitted = granted
            } else if (granted) {
                show()
            } else {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
                try {
                    settings.launch(intent)
                } catch (_: ActivityNotFoundException) {
                    error = "本机没有可用的悬浮窗授权页面。"
                } catch (_: SecurityException) {
                    error = "系统未允许打开悬浮窗授权页面。"
                }
            }
        }
    ) { Text(if (permitted) "显示桌宠" else "前往授权悬浮窗") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
