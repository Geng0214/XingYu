package com.ai.assistance.operit.ui.main

import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.ai.assistance.operit.api.image.AuxiliaryVision
import com.ai.assistance.operit.api.image.VisionPicture
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.security.PrivacyState
import java.util.Locale
import kotlin.math.roundToLong

private class LocalVisionPhotos : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private class VisionPickers(val photos: () -> Unit, val video: () -> Unit)

// 上锁时宿主可能离开组合。用固定且互不相同的注册键，让解锁后重建的宿主接收同一次选择。
// 选择目标只在控制器内存中保存，进程重建后没有对应目标的结果不会被读取。
@Composable
private fun rememberVisionPickers(controller: ChatVisionController): VisionPickers? {
    val registry = checkNotNull(LocalActivityResultRegistryOwner.current).activityResultRegistry
    var pickers by remember(registry, controller) { mutableStateOf<VisionPickers?>(null) }
    DisposableEffect(registry, controller) {
        val photos = registry.register("chat-vision:photos", LocalVisionPhotos()) { controller.picked(false, it) }
        val video = registry.register("chat-vision:video", LocalImagePicker()) { controller.picked(true, listOfNotNull(it)) }
        pickers = VisionPickers(
            photos = { photos.launch(arrayOf("image/jpeg", "image/png", "image/webp")) },
            video = { video.launch(arrayOf("video/*")) }
        )
        onDispose {
            photos.unregister()
            video.unregister()
        }
    }
    return pickers
}

@Composable
internal fun ChatVisionHost(controller: ChatVisionController, state: CompanionState, privacy: PrivacyState) {
    val pickers = rememberVisionPickers(controller) ?: return
    val current by controller.session.collectAsState()
    val page = current ?: return
    if (!privacy.canAccess || !privacy.foreground || privacy.epoch != page.epoch ||
        page.scope != state.scope || page.chatId != state.chatId) return
    val services = state.configs.filter { AuxiliaryVision.selectable(page.main, it) }
    val sending = page.busy != null && (page.step == VisionStep.TEXT || page.step == VisionStep.DIRECT)
    val title = when (page.step) {
        VisionStep.PICK -> "辅助视觉"
        VisionStep.FRAMES -> "选取关键帧"
        VisionStep.REVIEW -> "核对分析请求"
        VisionStep.TEXT -> if (page.extractText) "核对提取的文字" else "预览文字描述"
        VisionStep.DIRECT -> "预览单帧消息"
    }
    Dialog(
        onDismissRequest = { if (!sending) controller.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)
    ) {
        Surface(
            Modifier.padding(12.dp).imePadding().widthIn(max = 560.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(controller::close, enabled = !sending) { ThemedIcon(Icons.Default.Close, "关闭辅助视觉") }
                }
                key(page, page.step) {
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (page.step) {
                            VisionStep.PICK -> VisionSource(
                                page, services.isNotEmpty(),
                                photos = { controller.pick(page, false, pickers.photos) },
                                video = { controller.pick(page, true, pickers.video) }
                            )
                            VisionStep.FRAMES -> FrameSelection(controller, page)
                            VisionStep.REVIEW -> VisionReview(controller, page, services)
                            VisionStep.TEXT, VisionStep.DIRECT -> VisionDelivery(controller, page)
                        }
                    }
                }
                page.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                page.busy?.let { status ->
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(status, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        if (!sending) TextButton(controller::close) { Text("停止并关闭") }
                    }
                }
            }
        }
    }
}

@Composable
private fun VisionSource(page: ChatVisionSession, available: Boolean, photos: () -> Unit, video: () -> Unit) {
    Text("选图和截帧在本机完成。核对画面、模型和地址后，由你决定是否发送。")
    VisionService("当前私聊 · ${page.roleName}", page.main)
    if (!available) {
        Text("暂无可用的辅助视觉模型。请在模型服务的连接偏好中，为支持图片的模型开启「图片输入」。")
        return
    }
    Text(if (page.main.visionEnabled) "可让辅助模型生成文字描述，也可选一帧直接发给主模型。"
        else "主模型未开启图片输入。可另选辅助模型分析，再把核对过的文字发给主模型。")
    Button(photos, Modifier.fillMaxWidth(), enabled = page.busy == null) {
        ThemedIcon(Icons.Default.AddPhotoAlternate, null)
        Spacer(Modifier.width(8.dp))
        Text("选择本机图片")
    }
    VisionNote("一次最多 ${AuxiliaryVision.MAX_IMAGES} 张，支持 JPEG、PNG 和 WebP，每张不超过 20 MiB。")
    OutlinedButton(video, Modifier.fillMaxWidth(), enabled = page.busy == null) {
        ThemedIcon(Icons.Default.VideoLibrary, null)
        Spacer(Modifier.width(8.dp))
        Text("从本机视频选帧")
    }
    VisionNote("视频最长 6 小时，最大 512 MiB，可选 1 至 ${AuxiliaryVision.MAX_IMAGES} 帧。原视频和声音不会发送。")
}

private fun positionLabel(ms: Long): String = String.format(
    Locale.ROOT, "%02d:%02d:%02d.%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000
)

@Composable
private fun FrameSelection(controller: ChatVisionController, page: ChatVisionSession) {
    val frame = page.frame ?: return
    val at = requireNotNull(frame.picture.positionMs)
    val last = frame.durationMs - 1
    val idle = page.busy == null
    var cursor by remember(frame) { mutableLongStateOf(at) }
    VisionNote("拖动进度条，松手后预览该位置附近的画面。已选帧按视频时间排列。")
    VisionImage(frame.picture, "当前预览画面")
    Text("${positionLabel(cursor)} / ${positionLabel(frame.durationMs)}", style = MaterialTheme.typography.labelLarge)
    if (last > 0) Slider(
        value = (cursor.toDouble() / last).toFloat(),
        onValueChange = { cursor = (it.toDouble() * last).roundToLong() },
        onValueChangeFinished = { controller.seek(page, cursor) },
        enabled = idle, modifier = Modifier.semantics { contentDescription = "选择视频位置" }
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ controller.seek(page, (at - 1000).coerceAtLeast(0)) }, Modifier.weight(1f),
            enabled = idle && at > 0) { Text("前 1 秒") }
        FilledTonalButton(
            page::addFrame, enabled = idle && cursor == at && page.pictures.size < AuxiliaryVision.MAX_IMAGES
        ) { Text("选入此帧") }
        TextButton({ controller.seek(page, (at + 1000).coerceAtMost(last)) }, Modifier.weight(1f),
            enabled = idle && at < last) { Text("后 1 秒") }
    }
    Text("已选 ${page.pictures.size} / ${AuxiliaryVision.MAX_IMAGES} 帧", style = MaterialTheme.typography.titleSmall)
    VisionPictures(page)
    Button({ page.go(VisionStep.REVIEW) }, Modifier.fillMaxWidth(), enabled = idle && page.pictures.isNotEmpty()) {
        Text("选择辅助模型")
    }
    if (page.main.visionEnabled) {
        OutlinedButton({ page.go(VisionStep.DIRECT) }, Modifier.fillMaxWidth(), enabled = idle && page.pictures.size == 1) {
            Text("预览发给主模型的单帧")
        }
        VisionNote("只选一帧时可以直接发送，确认前不会上传。")
    } else VisionNote("主模型未开启图片输入，不能发送画面。")
    TextButton({ controller.reselect(page) }, enabled = idle) { Text("重新选择文件") }
}

@Composable
private fun VisionPictures(page: ChatVisionSession) {
    var expanded by remember { mutableStateOf<VisionPicture?>(null) }
    page.pictures.forEachIndexed { index, picture ->
        val label = AuxiliaryVision.label(index, page.pictures.size)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "放大预览") { expanded = picture },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(picture.image.bitmap.asImageBitmap(), null, Modifier.size(72.dp), contentScale = ContentScale.Fit)
                Column {
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    picture.positionMs?.let { VisionNote(positionLabel(it)) }
                    VisionNote("${picture.image.width} × ${picture.image.height} · JPEG")
                }
            }
            IconButton(onClick = {
                page.pictures = page.pictures - picture
                page.error = null
            }, enabled = page.busy == null) { ThemedIcon(Icons.Default.Close, "移除$label") }
        }
    }
    expanded?.let { picture ->
        Dialog(onDismissRequest = { expanded = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().padding(12.dp)) {
                    IconButton({ expanded = null }, Modifier.align(Alignment.End)) { ThemedIcon(Icons.Default.Close, "关闭大图") }
                    Image(picture.image.bitmap.asImageBitmap(), "放大的画面", Modifier.weight(1f).fillMaxWidth(),
                        contentScale = ContentScale.Fit)
                }
            }
        }
    }
}

@Composable
private fun VisionReview(controller: ChatVisionController, page: ChatVisionSession, services: List<ModelConfigData>) {
    val idle = page.busy == null
    val selected = page.auxiliary
    VisionNote("点画面可放大。只向下方勾选的服务发送这些 JPEG 画面、编号和分析要求，可能产生模型费用。")
    VisionPictures(page)
    if (page.pictures.isEmpty()) Text("尚未选中画面。")
    if (page.video) {
        TextButton({ page.go(VisionStep.FRAMES) }, enabled = idle) { Text("继续选帧") }
    } else {
        TextButton({ controller.reselect(page) }, enabled = idle) { Text("重新选择文件") }
    }
    HorizontalDivider()
    Text("分析要求", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !page.extractText, onClick = { page.extractText = false },
            enabled = idle, label = { Text("描述画面") })
        FilterChip(selected = page.extractText, onClick = { page.extractText = true },
            enabled = idle, label = { Text("提取文字") })
    }
    if (page.extractText) VisionNote("将完整的所选画面发给辅助模型识字。请先去掉截图里的隐私信息，核对识别结果后再发送。")
    Text(AuxiliaryVision.instruction(page.video, page.extractText), style = MaterialTheme.typography.bodyMedium)
    Text("辅助视觉服务", style = MaterialTheme.typography.titleMedium)
    if (services.isEmpty()) Text("没有可用的辅助视觉服务，请在模型设置中检查图片输入。")
    Column(Modifier.selectableGroup()) {
        services.forEach { service ->
            Row(
                Modifier.fillMaxWidth().selectable(selected == service, enabled = idle, role = Role.RadioButton) {
                    page.auxiliary = service
                    page.error = null
                }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(selected == service, onClick = null, enabled = idle)
                VisionService(if (service == page.main) "同时是当前主模型" else "图片输入已开启", service)
            }
        }
    }
    if (selected != null && selected in services) {
        if (services.size > 1) VisionService("本次发送至", selected)
        if (selected.endpoint == page.main.endpoint) {
            Text("所选服务与主模型使用同一地址，画面将发往该地址。", color = MaterialTheme.colorScheme.primary)
        }
    }
    VisionNote("不发送原文件、文件名、音频、角色资料或聊天记录。结果由你预览，确认前不会加入私聊。")
    Button(
        onClick = { if (selected != null) controller.analyze(page, selected) },
        enabled = idle && selected != null && selected in services && page.pictures.isNotEmpty(),
        modifier = Modifier.fillMaxWidth()
    ) { Text("确认发送 ${page.pictures.size} 张图给辅助模型分析") }
}

@Composable
private fun VisionDelivery(controller: ChatVisionController, page: ChatVisionSession) {
    val asText = page.step == VisionStep.TEXT
    val idle = page.busy == null
    if (asText) {
        val auxiliary = requireNotNull(page.auxiliary)
        VisionNote("由 ${auxiliary.name} · ${auxiliary.model} 生成，可能有误。请核对并编辑后再发送。")
        OutlinedTextField(
            page.description, { page.description = it }, Modifier.fillMaxWidth(), enabled = idle,
            label = { Text("将发送的文字") }, minLines = 4, maxLines = 10,
            isError = page.description.length > AuxiliaryVision.MAX_TEXT,
            supportingText = { Text("${page.description.length} / ${AuxiliaryVision.MAX_TEXT}") }
        )
        Text("本条消息只提交上面的文字，不附带本次分析的图片或视频。")
    } else {
        val picture = page.pictures.single()
        VisionImage(picture, "将发送的单帧")
        Text("只提交选取位置 ${positionLabel(requireNotNull(picture.positionMs))} 的这一帧。原视频、声音和其他画面不发送。")
    }
    VisionService("私聊主模型 · ${page.roleName}", page.main)
    VisionNote("发送后会保存到加密对话。主模型按私聊设置使用上下文和已授权工具。" +
        if (page.main.visionEnabled) "上下文可能包含历史图片。" else "主模型未开启图片输入。")
    Button(
        onClick = { controller.send(page) }, modifier = Modifier.fillMaxWidth(),
        enabled = idle && if (asText) page.description.isNotBlank() && page.description.length <= AuxiliaryVision.MAX_TEXT
            else page.main.visionEnabled
    ) { Text(if (asText) "确认发送文字给主模型" else "确认发送这一帧给主模型") }
    if (!asText) TextButton({ page.go(VisionStep.FRAMES) }, enabled = idle) { Text("返回选帧") }
}

@Composable
private fun VisionService(label: String, config: ModelConfigData) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        Text("${config.name} · ${config.model}", style = MaterialTheme.typography.titleSmall)
        VisionNote(config.endpoint)
    }
}

@Composable
private fun VisionImage(picture: VisionPicture, description: String) {
    Image(
        picture.image.bitmap.asImageBitmap(), description,
        Modifier.fillMaxWidth().height(220.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Fit
    )
}

@Composable
private fun VisionNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
