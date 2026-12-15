package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ai.assistance.operit.data.model.AiyuStickerKey
import com.ai.assistance.operit.data.model.AiyuStickerPack
import com.ai.assistance.operit.data.model.AiyuStickerSelection
import com.ai.assistance.operit.data.model.StickerAssets
import com.ai.assistance.operit.data.security.AiyuStickerRow

@Composable
internal fun AiyuStickerDialog(state: CompanionState) {
    val picker = LocalAiyuStickerPicker.current
    val active by picker.imports.page.collectAsState()
    val page = active ?: return
    if (state.scope != page.scope) return
    val role = state.roles.firstOrNull { it.scope() == page.scope } ?: return
    val close = { if (!state.working) picker.imports.close() }
    val remaining = StickerAssets.MAX_PER_ROLE - state.stickerAssets.size
    val target = "${role.name} · ${role.id.take(8)}"
    when {
        page.imported > 0 -> AlertDialog(
            onDismissRequest = close, title = { Text("导入完成") },
            text = { Text("已将 ${page.imported} 张表情保存到 $target 的素材库。") },
            confirmButton = { TextButton(onClick = close) { Text("完成") } }
        )
        page.draft != null -> Dialog(
            onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(Modifier.fillMaxSize()) {
                key(page.draft) {
                    StickerReview(page.draft, target, state, picker, page.error, close)
                }
            }
        }
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text("批量导入爱语表情包") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("导入到 $target\n还可保存 $remaining 张", style = MaterialTheme.typography.titleSmall)
                    if (page.reading != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(page.reading)
                    } else {
                        Text("选择 custom_stickers.json，再长按多选同一包的本机图片。只读取你选中的文件，预览后勾选要保存的表情。")
                        Text("清单最大 1 MiB，最多 ${AiyuStickerPack.MAX_FILES} 项。图片每张不超过 20 MiB，支持 JPEG、PNG、WebP 和 GIF 首帧。",
                            style = MaterialTheme.typography.bodySmall)
                        val pack = page.pack
                        OutlinedButton(onClick = picker.manifest, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                            Text(if (pack == null) "1  选择表情清单" else "1  已识别 ${pack.entries.size} 项 · 重选清单")
                        }
                        Button(onClick = picker.pictures, enabled = pack != null && !state.working && remaining > 0,
                            modifier = Modifier.fillMaxWidth()) { Text("2  多选本机图片") }
                        page.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close, enabled = !state.working) { Text("取消") } }
        )
    }
}

@Composable
private fun StickerReview(
    draft: AiyuStickerDraft,
    target: String,
    state: CompanionState,
    picker: AiyuStickerPicker,
    error: String?,
    close: () -> Unit
) {
    val preview = draft.preview
    val enabled = !state.working
    val capacity = StickerAssets.MAX_PER_ROLE - state.stickerAssets.size
    val library = remember(state.stickerAssets) {
        state.stickerAssets.mapTo(mutableSetOf()) { AiyuStickerKey(it.displayName, it.sha256) }
    }
    val groups = remember(preview) { preview.rows.map { it.entry.group }.distinct() }
    var groupIndex by draft.groupIndex
    var query by draft.query
    var onlySelected by draft.onlySelected
    var editing by remember { mutableStateOf<AiyuStickerRow.Picture?>(null) }
    var names by draft.names
    var selected by draft.selected
    // 清单可能有几百项而用户只选了几张图，先展示能看到像素的记录。保存仍按清单顺序。
    val ordered = remember(preview) { preview.rows.sortedBy { it is AiyuStickerRow.Unavailable } }
    val filtered = remember(groupIndex, query, names, onlySelected, selected) {
        val text = query.trim()
        ordered.filter { row ->
            val entry = row.entry
            (!onlySelected || entry.fileName in selected) && (groupIndex == -1 || entry.group == groups[groupIndex]) &&
                (entry.fileName.contains(text, true) || entry.suggestedName.contains(text, true) ||
                    names.getValue(entry.fileName).contains(text, true))
        }
    }
    val issues = remember(library, names) {
        buildMap {
            for (row in preview.rows) {
                val file = row.entry.fileName
                val name = names.getValue(file)
                when {
                    row is AiyuStickerRow.Unavailable -> put(file, row.reason)
                    !AiyuStickerSelection.validName(name) -> put(file, "请改为 1～${StickerAssets.MAX_NAME} 个字符的名称")
                    row is AiyuStickerRow.Picture && AiyuStickerKey(name, row.sha256) in library ->
                        put(file, "这个角色已保存同名同图的表情")
                }
            }
        }
    }
    val selectable = remember(filtered, issues) {
        filtered.map { it.entry.fileName }.filterNot(issues::containsKey)
    }
    val all = selected + selectable
    val selectedKeys = preview.pictures.filter { it.entry.fileName in selected }
        .map { AiyuStickerKey(names.getValue(it.entry.fileName), it.sha256) }
    val invalid = when {
        selected.size > capacity -> "剩余名额已变化，请减少勾选。"
        selected.any(issues::containsKey) -> "请取消勾选有提示的表情或修改名称。"
        selectedKeys.distinct().size != selected.size -> "勾选中有同名同图的表情，请取消重复项或改名。"
        else -> null
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("预览爱语表情包", style = MaterialTheme.typography.titleLarge)
                Text("导入到 $target", style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = close, enabled = enabled) { Text("取消") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Text("清单 ${preview.rows.size} 项，已匹配 ${preview.pictures.size} 张，无法预览 ${preview.rows.size - preview.pictures.size} 项。")
                if (preview.unrelated > 0) Text("另有 ${preview.unrelated} 张图片不在清单中。")
                Text("分组和描述组成素材名称，可单独改名。导入仅保存名称和静态 JPEG。发送时模型会收到名称，开启图片输入后也会收到图片。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = picker.pictures, enabled = enabled) { Text("重新选择图片并刷新预览") }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    enabled = enabled, label = { Text("搜索描述、文件名或素材名称") })
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(onlySelected, { onlySelected = !onlySelected }, label = { Text("只看已选") }, enabled = enabled)
                    }
                    if (groups.size > 1) item {
                        FilterChip(groupIndex == -1, { groupIndex = -1 }, label = { Text("全部分组") }, enabled = enabled)
                    }
                    if (groups.size > 1) items(groups.size) { index ->
                        val group = groups[index]
                        FilterChip(groupIndex == index, { groupIndex = index },
                            label = { Text(if (group == null) "未分组" else group) }, enabled = enabled)
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = all },
                        enabled = enabled && all.size > selected.size && all.size <= capacity) {
                        Text("全选可用项（${selectable.size}）")
                    }
                    TextButton(onClick = { selected = emptySet() }, enabled = enabled && selected.isNotEmpty()) {
                        Text("清空勾选")
                    }
                }
                if (all.size > capacity) Text("全部勾选会超出名额，请按分组、搜索结果或逐张选择。", style = MaterialTheme.typography.bodySmall)
                if (filtered.isEmpty()) Text("没有符合条件的表情。")
            }
            items(filtered, key = { it.entry.fileName }) { row ->
                val file = row.entry.fileName
                val issue = issues[file]
                val checked = file in selected
                StickerChoice(row, names.getValue(file), issue, checked, enabled,
                    canToggle = enabled && (checked || (issue == null && selected.size < capacity)),
                    toggle = { selected = if (it) selected + file else selected - file },
                    edit = { editing = it })
            }
        }
        HorizontalDivider()
        if (invalid != null) Text(invalid, color = MaterialTheme.colorScheme.error)
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("已选 ${selected.size} 张\n可用名额 $capacity", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Button(
                enabled = enabled && selected.isNotEmpty() && invalid == null,
                onClick = { picker.imports.save(draft) }
            ) { Text(if (enabled) "确认导入" else "正在处理") }
        }
    }
    editing?.let { row ->
        val file = row.entry.fileName
        var value by remember(file) { mutableStateOf(names.getValue(file)) }
        val name = value.trim()
        val valid = AiyuStickerSelection.validName(name)
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("编辑素材名称") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Image(row.thumbnail.asImageBitmap(), null, Modifier.size(92.dp))
                    Text(row.entry.suggestedName, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("随消息发送的名称") }, isError = !valid,
                        supportingText = { Text("${name.length} / ${StickerAssets.MAX_NAME}") })
                }
            }, confirmButton = {
                TextButton(onClick = { names = names + (file to name); editing = null }, enabled = valid) { Text("确定") }
            }, dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } })
    }
}

@Composable
private fun StickerChoice(
    row: AiyuStickerRow,
    name: String,
    issue: String?,
    checked: Boolean,
    enabled: Boolean,
    canToggle: Boolean,
    toggle: (Boolean) -> Unit,
    edit: (AiyuStickerRow.Picture) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 64.dp).toggleable(checked, enabled = canToggle,
            role = Role.Checkbox, onValueChange = toggle), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, onCheckedChange = null, enabled = canToggle)
            if (row is AiyuStickerRow.Picture) Image(row.thumbnail.asImageBitmap(), null, Modifier.size(60.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                if (name != row.entry.suggestedName) Text(row.entry.suggestedName, style = MaterialTheme.typography.bodySmall)
                Text(row.entry.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (issue != null) Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (row is AiyuStickerRow.Picture) {
            IconButton(onClick = { edit(row) }, enabled = enabled) {
                ThemedIcon(Icons.Default.Edit, "修改 $name 的名称")
            }
        }
    }
}
