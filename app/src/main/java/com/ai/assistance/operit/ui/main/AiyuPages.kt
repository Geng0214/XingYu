package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.data.db.AiyuImport
import com.ai.assistance.operit.data.db.AiyuTarget
import com.ai.assistance.operit.data.model.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class AiyuExport(val label: String) { CHAT("私聊"), MEMORIES("记忆") }

class AiyuPreview(sources: List<AiyuSource>) {
    val cards = sources.filterIsInstance<AiyuCard>()
    val chats = sources.filterIsInstance<AiyuChat>()
    val memories = sources.filterIsInstance<AiyuMemories>()
}

private val AiyuCard.origin: String
    get() = when (format) {
        AiyuCardFormat.TAVERN -> "${file.label} · 酒馆 ${card.spec.uppercase()}"
        else -> "${file.label} · ${format.label} · 原键 $key"
    }

@Composable
internal fun AiyuBackupSection(state: CompanionState) {
    val files = LocalFileActions.current
    var exporting by remember { mutableStateOf(false) }
    Text("爱语存档", style = MaterialTheme.typography.titleMedium)
    Text("长按多选人设、私聊和记忆 JSON，也可只选其中一类。一次最多 12 份，合计 8 MiB。文件在本机解析，核对归属后才会写入。", style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(files.importAiyu, Modifier.fillMaxWidth(), enabled = !state.working) { Text("从爱语导入") }
    OutlinedButton({ exporting = true }, Modifier.fillMaxWidth(), enabled = !state.working && state.roles.isNotEmpty()) {
        Text("导出私聊或记忆 JSON")
    }
    if (exporting) {
        AlertDialog(onDismissRequest = { exporting = false }, title = { Text("选择要导出的角色") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("文件是明文。私聊只含已完成的双方文字和时间，记忆包含已关闭注入的条目，不含已忘记的条目。优先级 100 会标为置顶。请选择可信的保存位置。")
                    }
                    items(state.roles, key = { it.id }) { role ->
                        Text("${role.name} · ${role.id.take(8)}", style = MaterialTheme.typography.titleSmall)
                        Row {
                            AiyuExport.entries.forEach { type ->
                                TextButton(onClick = {
                                    exporting = false
                                    files.exportAiyu(role.scope(), type)
                                }) { Text("导出${type.label}") }
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton({ exporting = false }) { Text("取消") } })
    }
}

@Composable
private fun ChoiceLine(label: String, selected: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(selected, enabled = enabled, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun AiyuDialogs(state: CompanionState, vm: CompanionViewModel) {
    state.aiyuReceipt?.let { receipt ->
        val batch = receipt.batch
        AlertDialog(onDismissRequest = vm::closeAiyu, title = { Text(if (receipt.repeated) "此前已导入，未重复写入" else "导入完成") },
            text = { Text("${receipt.role.name} · ${receipt.role.id.take(8)}\n本批次新增 ${batch.messages} 条消息、${batch.notes} 条记忆、${batch.events} 个统计标记。记忆默认关闭注入。") },
            confirmButton = { TextButton(onClick = vm::closeAiyu) { Text("完成") } })
    }
    val preview = state.aiyuPreview ?: return
    Dialog(onDismissRequest = vm::closeAiyu, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            key(preview) { AiyuSelection(preview, state, vm) }
        }
    }
}

@Composable
private fun rememberCardCheck(source: AiyuCard, name: String, opening: String): CharacterCardResult? {
    // 每次编辑立即撤销旧校验结果，避免快速切卡或改名时确认了上一份草稿。
    var result by remember(source, name, opening) { mutableStateOf<CharacterCardResult?>(null) }
    LaunchedEffect(source, name, opening) {
        result = withContext(Dispatchers.Default) { source.validateEdit(name, opening) }
    }
    return result
}

@Composable
private fun AiyuSelection(preview: AiyuPreview, state: CompanionState, vm: CompanionViewModel) {
    val enabled = !state.working
    var card by remember { mutableStateOf<AiyuCard?>(null) }
    var existing by remember { mutableStateOf<RoleEntity?>(null) }
    var name by remember(card) { mutableStateOf(card?.card?.name.orEmpty()) }
    var opening by remember(card) { mutableStateOf(card?.card?.openingMessage.orEmpty()) }
    // 两种数组都没有角色外键。切换目标时不能沿用上一位角色的文件、分类或模型。
    var chat by remember(card, existing) { mutableStateOf<AiyuChat?>(null) }
    var memories by remember(card, existing) { mutableStateOf<AiyuMemories?>(null) }
    var config by remember(card, existing, chat) { mutableStateOf<ModelConfigData?>(null) }
    var categories by remember(memories) { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var showAll by remember(chat) { mutableStateOf(false) }
    val current = existing
    val selected = card
    val history = chat
    val notes = memories
    val hasRole = selected != null || current != null
    val changedRole = current != null && state.roles.none { it.scope() == current.scope() && it.version == current.version }
    val inventory = if (notes != null && current != null && !changedRole) key(current.scope()) {
        remember(current) { vm.memories(current.scope()) }.collectAsStateWithLifecycle<MemoryData?>(null).value
    } else null
    val selection = remember(notes, categories, inventory, current) {
        when {
            notes == null || categories.isEmpty() -> null
            current == null -> notes.selection(categories, emptyList())
            inventory != null && inventory.error == null -> notes.selection(categories, inventory.entries)
            else -> null
        }
    }
    val check = if (selected != null) rememberCardCheck(selected, name, opening) else null
    val needModel = history != null && (current == null || state.inbox.none { it.roleId == current.id && it.spaceId == current.spaceId })
    val target = when {
        selected != null && check is CharacterCardResult.Success -> AiyuTarget.Create(selected, check.card.name, opening)
        current != null && (history != null || notes != null) -> AiyuTarget.Merge(current.scope(), current.version)
        else -> null
    }
    val chosenModel = if (needModel) config else null
    val ready = target != null && !changedRole && (!needModel || (chosenModel != null && chosenModel in state.configs)) &&
        (notes == null || selection?.fits == true)
    val plan = if (ready) AiyuImport(requireNotNull(target), chosenModel, history, notes, categories) else null
    var cardConfirmed by remember(plan) { mutableStateOf(false) }
    var chatConfirmed by remember(plan, selection) { mutableStateOf(false) }
    var notesConfirmed by remember(plan, selection) { mutableStateOf(false) }
    val acknowledged = if (history == null && notes == null) cardConfirmed
        else (history == null || chatConfirmed) && (notes == null || notesConfirmed)
    val time = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("从爱语导入", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = vm::closeAiyu, enabled = enabled) { Text("取消") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Text("1  确认角色", style = MaterialTheme.typography.titleMedium)
                Text("文件序号和摘要用于区分来源。只使用星语的模型服务和授权，不会打开文件内的路径。")
                if (preview.chats.isNotEmpty() || preview.memories.isNotEmpty()) {
                    Text("私聊和记忆文件没有角色 ID。请先选目标角色，逐份核对来源和正文。更换角色会清除文件选择。")
                }
                if (preview.cards.isNotEmpty()) Text("共 ${preview.cards.size} 张人设卡，选择一张预览并新建独立角色。")
            }
            items(preview.cards) { source ->
                ChoiceLine("新建 · ${source.card.name}\n${source.origin}", selected === source, enabled) {
                    card = if (it) source else null
                    existing = null
                }
            }
            if (preview.chats.isNotEmpty() || preview.memories.isNotEmpty()) {
                items(state.roles, key = { "role:${it.id}" }) { role ->
                    ChoiceLine("追加到 · ${role.name} · ${role.id.take(8)}", role == current, enabled) {
                        existing = if (it) role else null
                        card = null
                    }
                }
            }
            if (selected != null) {
                item {
                    Text("人设预览 · ${selected.card.name}", style = MaterialTheme.typography.titleMedium)
                    Text(selected.origin, style = MaterialTheme.typography.bodySmall)
                    Text(selected.card.prompt, style = MaterialTheme.typography.bodyMedium)
                    if (selected.format == AiyuCardFormat.TAVERN) {
                        Text("酒馆卡保留原始卡片字段，请核对文件中是否有私人信息。")
                        Text("备选开场白 ${selected.card.alternateGreetings.size} 条 · 世界书 ${selected.card.lore.size} 条（默认关闭）")
                        if (selected.card.postHistory.isNotBlank()) Text("【历史后指令】\n${selected.card.postHistory}")
                        if (selected.card.ignoredFields > 0) Text("忽略 ${selected.card.ignoredFields} 个未知字段。")
                    } else {
                        if (selected.fieldNotes.isNotEmpty()) Text(selected.fieldNotes.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text("开场白由你填写。描述和对话示例只用于人设，不会生成聊天记录。")
                    }
                }
                item {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), enabled = enabled,
                        label = { Text("星语角色名") }, singleLine = true,
                        supportingText = { Text("${name.trim().length} / ${CharacterCards.MAX_NAME}") })
                    OutlinedTextField(opening, { opening = it }, Modifier.fillMaxWidth(), enabled = enabled,
                        label = { Text("开场白（可留空）") }, maxLines = 4,
                        supportingText = { Text("${opening.length} / ${CharacterCards.MAX_OPENING}") })
                    when (check) {
                        null -> Text("正在校验人设…")
                        is CharacterCardResult.Rejected -> Text(check.reason, color = MaterialTheme.colorScheme.error)
                        is CharacterCardResult.Success -> Text("人设校验通过 · ${check.card.prompt.length} 字")
                    }
                    if (state.roles.any { it.name == name.trim() }) Text("本机已有同名角色，本次会新建独立角色。")
                }
            } else if (current != null) {
                item {
                    if (changedRole) Text("目标角色已更改或删除，请重新选择。", color = MaterialTheme.colorScheme.error)
                    Text("保留现有人设和私聊。已有消息按发言方、时间和完整正文逐条比对，重叠部分只保留一份，记忆按全文去重。")
                }
            } else if (preview.cards.isEmpty() && state.roles.isEmpty()) {
                item { Text("本机没有角色，请连同人设文件一起选择。", color = MaterialTheme.colorScheme.error) }
            }
            if (preview.chats.isNotEmpty()) {
                item { HorizontalDivider(); Text("2  选择一段私聊（可选）", style = MaterialTheme.typography.titleMedium) }
                items(preview.chats) { source ->
                    ChoiceLine("${source.file.label} · ${source.total} 条\n${time.format(Date(source.firstTime))} 至 ${time.format(Date(source.lastTime))}",
                        history === source, enabled && hasRole && !changedRole) { chat = if (it) source else null }
                }
            }
            if (history != null) {
                item {
                    Text("文件共 ${history.total} 条，双方文字 ${history.lines.size} 条（我 ${history.userLines} 条，角色 ${history.lines.size - history.userLines} 条）。")
                    Text("略过 ${history.otherRoles} 条系统或工具正文、${history.empty} 条无正文记录。另有 ${history.events.size} 个媒体或通话统计标记。")
                    if (history.omissionCounts.isNotEmpty()) {
                        Text("不导入的附加字段（同一条可含多类）")
                        Text(history.omissionCounts.entries.joinToString(" · ") { "${it.key.label} ${it.value} 条" })
                    }
                    if (history.repeatedTimes > 0) Text("${history.repeatedTimes} 条与前一条同毫秒，按文件顺序保留。")
                    Text("以文件中的条目为准。爱语导出时可能已合并同毫秒记录。导入的文字会参与后续对话。")
                    if (history.total > 2) TextButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) "只看前两条" else "查看全部记录")
                    }
                }
                itemsIndexed(if (showAll) history.records else history.records.take(2)) { index, row ->
                    val speaker = when (row.role) {
                        "user" -> "我"
                        "assistant" -> "角色"
                        "system" -> "系统"
                        "tool" -> "工具"
                        else -> error("未校验的发言方")
                    }
                    Text("第 ${index + 1} 条 · $speaker · ${time.format(Date(row.time))}", style = MaterialTheme.typography.labelMedium)
                    if (row.line == null) Text("不写入正文") else Text(history.lines[row.line].text)
                    if (row.omitted.isNotEmpty()) Text("略过 " + row.omitted.joinToString("、") { it.label },
                        style = MaterialTheme.typography.bodySmall)
                }
                if (needModel) {
                    item {
                        Text("新私聊使用的星语模型", style = MaterialTheme.typography.titleSmall)
                        if (state.configs.isEmpty()) Text("请先在模型服务中添加连接。")
                    }
                    items(state.configs) { model ->
                        ChoiceLine("${model.name} · ${model.model}", config == model, enabled) { config = if (it) model else null }
                    }
                }
            }
            if (preview.memories.isNotEmpty()) {
                item { HorizontalDivider(); Text("3  选择一份记忆（可选）", style = MaterialTheme.typography.titleMedium) }
                items(preview.memories) { source ->
                    ChoiceLine("${source.file.label} · ${source.entries.size} 条记忆 · 置顶 ${source.pinned} 条",
                        notes === source, enabled && hasRole && !changedRole) {
                        memories = if (it) source else null
                    }
                }
            }
            if (notes != null) {
                item {
                    Text("点分类选中一条，再点取消。最多选 ${Memories.MAX_ENTRIES} 条。置顶对应优先级 100，默认关闭注入。")
                    if (notes.dated > 0) Text("${notes.dated} 条以日期开头 · ${notes.firstDate} 至 ${notes.lastDate}。日期仅供核对。")
                    if (current != null && !changedRole && inventory == null) Text("正在核对目标记忆库…")
                    inventory?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (notes.entries.size <= Memories.MAX_ENTRIES) {
                        Text("统一分类", style = MaterialTheme.typography.titleSmall)
                        AiyuCategories(null, enabled) { kind -> categories = notes.entries.associate { it.index to kind } }
                    }
                    TextButton(onClick = { categories = emptyMap() }, enabled = enabled) { Text("清除选择") }
                }
                items(notes.entries, key = { "note:${notes.file.digest}:${it.index}" }) { note ->
                    Text(buildString {
                        append("第 ${note.index + 1} 条")
                        if (note.pinned) append(" · 置顶")
                        note.dateLabel?.let { append(" · $it") }
                    }, style = MaterialTheme.typography.labelLarge)
                    Text(note.content)
                    val kind = categories[note.index]
                    AiyuCategories(kind, enabled && (kind != null || categories.size < Memories.MAX_ENTRIES)) {
                        if (categories[note.index] == it) categories = categories - note.index
                        else if (note.index in categories || categories.size < Memories.MAX_ENTRIES) {
                            categories = categories + (note.index to it)
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                if (selection != null) {
                    Text("已选 ${categories.size} 条记忆，重复 ${selection.duplicates} 条，预计新增 ${selection.fresh.size} 条（置顶 ${selection.fresh.count { it.pinned }} 条）。")
                    if (selection.duplicates > 0) Text("已有相同正文时保留原记录。文件内正文重复时只取选中项中的第一条。")
                    if (selection.fits) Text("本次导入前，目标记忆库可新增 ${selection.remaining} 条。")
                    else Text("目标记忆库还可新增 ${selection.remaining} 条，请减少选择。", color = MaterialTheme.colorScheme.error)
                }
                if (ready) {
                    val label = if (current == null) name.trim() else "${current.name} · ${current.id.take(8)}"
                    if (selected != null) Text("新建「$label」 · ${selected.origin}")
                    if (history == null && notes == null) {
                        ChoiceLine("我已核对人设，确认新建「$label」", cardConfirmed, enabled) { cardConfirmed = it }
                    }
                    if (history != null) {
                        ChoiceLine("我确认私聊（${history.file.label}，${history.lines.size} 条文字）属于「$label」",
                            chatConfirmed, enabled) { chatConfirmed = it }
                    }
                    if (notes != null) {
                        ChoiceLine("我确认正式记忆（${notes.file.label}，已选 ${categories.size} 条）属于「$label」",
                            notesConfirmed, enabled) { notesConfirmed = it }
                    }
                } else if (selected == null || check is CharacterCardResult.Success) {
                    Text("选择新建或已有角色，核对所选私聊的模型与记忆分类后确认。")
                }
            }
        }
        state.aiyuError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            vm.importAiyu(preview, requireNotNull(plan))
        }, enabled = ready && acknowledged && enabled, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(when {
                !enabled -> "正在写入…"
                selected != null -> "创建角色并导入"
                current != null -> "追加到已有角色"
                else -> "请选择角色"
            })
        }
    }
}

@Composable
private fun AiyuCategories(selected: String?, enabled: Boolean, choose: (String) -> Unit) {
    Memories.KINDS.chunked(2).forEach { kinds ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { kind ->
                FilterChip(selected = selected == kind, onClick = { choose(kind) }, enabled = enabled,
                    label = { Text(Memories.label(kind)) })
            }
        }
    }
}
