package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.api.chat.*
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.Memories
import com.ai.assistance.operit.data.model.MemoryRecall
import kotlin.math.roundToInt
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.errorText
import com.ai.assistance.operit.ui.main.ThemedIcon as Icon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ContextAction { SAVE, SUMMARIZE, DISCARD }

@Composable
internal fun ChatContextDialog(role: RoleEntity, chatId: String, coordinator: ChatCoordinator, onDismiss: () -> Unit) {
    key(role.scope(), chatId) {
        val scope = rememberCoroutineScope()
        val summary by coordinator.summarizing.collectAsStateWithLifecycle()
        val busyChat by coordinator.busyChat.collectAsStateWithLifecycle()
        val summarizing = summary?.takeIf { it.scope == role.scope() && it.chatId == chatId }
        var loaded by remember { mutableStateOf<ChatContextView?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var notice by remember { mutableStateOf<String?>(null) }
        var working by remember { mutableStateOf(false) }
        var action by remember { mutableStateOf<ContextAction?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var dirty by remember { mutableStateOf(false) }

        fun dismiss() {
            if (!working) {
                if (dirty) action = ContextAction.DISCARD else onDismiss()
            }
        }
        suspend fun read() {
            loaded = coordinator.chatContext(role.scope(), chatId)
        }
        fun runAction(block: suspend () -> Unit) {
            if (working) return
            error = null
            notice = null
            working = true
            scope.launch {
                try { block() }
                catch (e: CancellationException) { throw e }
                catch (e: ChatFailure) { error = errorText(e.code) }
                catch (_: IllegalArgumentException) { error = errorText("INPUT") }
                catch (_: Exception) { error = errorText("STORAGE") }
                finally { working = false }
            }
        }
        LaunchedEffect(refresh, summarizing != null, busyChat == chatId) {
            if (!dirty && !working && summarizing == null) {
                try {
                    read()
                } catch (e: CancellationException) { throw e }
                catch (e: ChatFailure) { error = errorText(e.code) }
                catch (_: Exception) { error = errorText("STORAGE") }
            }
        }
        Dialog(onDismissRequest = ::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = ::dismiss, enabled = !working) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                        }
                        Column(Modifier.weight(1f)) {
                            Text("上下文管理", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(role.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val current = loaded
                    if (summarizing != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (summarizing.foreground) "正在总结对话…" else "正在后台总结…", Modifier.weight(1f))
                            TextButton(onClick = { summarizing.job.cancel() }) { Text("停止总结") }
                        }
                    }
                    error?.let { message ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                            TextButton(enabled = !working, onClick = {
                                dirty = false
                                loaded = null
                                error = null
                                refresh++
                            }) { Text(if (dirty) "放弃并重载" else "重新读取") }
                        }
                    }
                    notice?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
                    if (current == null) {
                        if (error == null && summarizing == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                    } else {
                        ContextEditor(current, !working && busyChat != chatId && summarizing == null,
                            action, { action = it }, { dirty = it },
                            onSave = { settings, retained ->
                                runAction {
                                    loaded = coordinator.saveChatContext(current, settings, retained)
                                    dirty = false
                                    notice = "已保存，从下一次发送或重试生效。"
                                }
                            },
                            onSummarize = {
                                runAction {
                                    val count = coordinator.summarizeNow(current)
                                    read()
                                    notice = "已总结 ${current.manualRounds} 轮，写入 $count 条新记忆。"
                                }
                            },
                            onDiscard = onDismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ContextEditor(
    view: ChatContextView,
    enabled: Boolean,
    action: ContextAction?,
    select: (ContextAction?) -> Unit,
    onDirty: (Boolean) -> Unit,
    onSave: (ChatContextSettings, List<PendingChatMemory>) -> Unit,
    onSummarize: () -> Unit,
    onDiscard: () -> Unit
) {
    val saved = view.context
    var settings by remember(view) { mutableStateOf(saved.settings) }
    var retained by remember(view) { mutableStateOf(saved.pending) }
    val modelChanged = saved.settings.automatic && saved.authorizedModel != SummaryModel(view.config)
    val changed = settings != saved.settings || retained != saved.pending
    val canSwitch = enabled && settings.validCounts()
    val raw = view.role.isRaw()
    val problem = when {
        retained.isNotEmpty() && settings.mode != ChatContextMode.MIXED -> "请先总结或移除待添加项，再切换模式。"
        else -> settings.problem()
    }
    SideEffect { onDirty(changed) }

    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("尚未总结 ${view.unsummarizedRounds} 轮", style = MaterialTheme.typography.titleMedium)
                Text("你发一条消息并收到完整回复算一轮。多条回复气泡合并计数，主动消息不计轮数。调整窗口不会删除聊天记录。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatContextMode.entries.forEach { mode ->
                FilterChip(selected = settings.mode == mode, onClick = { settings = settings.copy(mode = mode) },
                    enabled = enabled && settings.problem() == null, label = { Text(when (mode) {
                        ChatContextMode.DYNAMIC -> "动态"
                        ChatContextMode.MIXED -> "混合"
                        ChatContextMode.ROLLING -> "滚动"
                    }) })
            }
        }
        if (settings.mode == ChatContextMode.ROLLING) {
            Text("每次发送附带最近几轮对话。窗口向前移动时不会触发总结，私聊里确认的提炼记忆立即写入。")
            RoundCount("发送最近几轮", settings.rollingRounds, enabled) { settings = settings.copy(rollingRounds = it) }
            ContextSwitch("自动总结聊天记录", settings.rollingAuto, canSwitch) { settings = settings.copy(rollingAuto = it) }
            if (settings.rollingAuto) {
                ContextSwitch("总结间隔跟随窗口轮数", settings.followWindow, canSwitch) { settings = settings.copy(followWindow = it) }
                if (!settings.followWindow) {
                    RoundCount("每累积几轮总结一次", settings.rollingInterval, enabled) { settings = settings.copy(rollingInterval = it) }
                }
            }
        } else {
            val mixed = settings.mode == ChatContextMode.MIXED
            Text(if (mixed) "总结后继续保留最近几轮原文。私聊里确认的提炼记忆进入待添加队列，总结成功时写入。"
                else "保护最近几轮原文，只总结更早的对话。私聊中的新记忆通过总结写入，不能逐条提炼。")
            RoundCount("最近保留轮数", settings.keepRounds, enabled) { settings = settings.copy(keepRounds = it) }
            ContextSwitch("达到指定轮数自动总结", settings.triggerEnabled, canSwitch) { settings = settings.copy(triggerEnabled = it) }
            if (settings.triggerEnabled) {
                RoundCount("总结触发轮数", settings.triggerRounds, enabled) { settings = settings.copy(triggerRounds = it) }
            }
            ContextSwitch(if (mixed) "达到上限强制总结" else "限制请求中的历史轮数",
                settings.maximumEnabled, canSwitch) { settings = settings.copy(maximumEnabled = it) }
            if (settings.maximumEnabled) {
                RoundCount(if (mixed) "强制总结轮数" else "最多发送几轮", settings.maximumRounds, enabled) {
                    settings = settings.copy(maximumRounds = it)
                }
                Text(if (mixed) "达到上限时在前台总结全部未总结轮次，完成后继续处理排队消息。"
                    else "超过上限的旧轮次不随聊天请求发送，仍可参与总结。", style = MaterialTheme.typography.bodySmall)
            }
            if (mixed && settings.triggerEnabled) {
                Text("常规总结范围", style = MaterialTheme.typography.titleMedium)
                MixedSummaryScope.entries.forEach { choice ->
                    FilterChip(selected = settings.mixedScope == choice, enabled = enabled,
                        onClick = { settings = settings.copy(mixedScope = choice) },
                        label = { Text(when (choice) {
                            MixedSummaryScope.FOREGROUND -> "前台总结全部"
                            MixedSummaryScope.BACKGROUND_OLDER -> "后台仅总结旧消息"
                            MixedSummaryScope.BACKGROUND_ALL -> "后台总结全部"
                        }) })
                }
                Text(when (settings.mixedScope) {
                    MixedSummaryScope.FOREGROUND -> "等待总结完成后继续聊天。"
                    MixedSummaryScope.BACKGROUND_OLDER -> "跳过最近保留的轮次，等这些消息移出保护范围后再总结。"
                    MixedSummaryScope.BACKGROUND_ALL -> "最近保留的轮次也参与总结，请在提示词中说明去重要求。"
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("长期记忆范围", style = MaterialTheme.typography.titleMedium)
        val recall = settings.memoryRecall
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MemoryRecall.ranges.forEach { days ->
                FilterChip(selected = days == recall.days, enabled = enabled && !raw, onClick = {
                    settings = settings.copy(memoryRecall = recall.copy(days = days))
                }, label = { Text(if (days == 0) "不限时间" else "近 $days 天") })
            }
        }
        Text(if (recall.matchPercent == 0) "按内容检索 · 全部参与" else "按内容检索 · 至少匹配 ${recall.matchPercent}%")
        Slider(value = recall.matchPercent.toFloat(), onValueChange = { percent ->
            settings = settings.copy(memoryRecall = recall.copy(matchPercent = percent.roundToInt()))
        }, enabled = enabled && !raw, valueRange = 0f..100f, steps = 99)
        Text("按记忆创建时间筛选。调到 0% 可让范围内的全部有效记忆参与。始终带入的记忆不受匹配阈值限制。已关闭、已忘记和过期的条目不会发给模型，仍受上下文容量限制。",
            style = MaterialTheme.typography.bodySmall)
        if (saved.pending.isNotEmpty()) {
            Text("待添加记忆（${retained.size}）", style = MaterialTheme.typography.titleMedium)
            Text("这些内容尚未参与记忆召回。取消勾选并保存即可移除。", style = MaterialTheme.typography.bodySmall)
            saved.pending.forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Checkbox(item in retained, { keep ->
                        retained = saved.pending.filter { if (it == item) keep else it in retained }
                    }, enabled = enabled)
                    Column(Modifier.weight(1f).padding(top = 8.dp)) {
                        Text("${Memories.label(item.candidate.kind)} · ${item.candidate.title}", fontWeight = FontWeight.SemiBold)
                        Text(item.candidate.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        OutlinedTextField(settings.summaryPrompt, { if (it.length <= ChatContextSettings.PROMPT_LIMIT) settings = settings.copy(summaryPrompt = it) },
            Modifier.fillMaxWidth(), enabled = enabled, minLines = 4, maxLines = 10, label = { Text("总结提示词") },
            supportingText = { Text("${settings.summaryPrompt.length} / ${ChatContextSettings.PROMPT_LIMIT}") })
        TextButton(onClick = { settings = settings.copy(summaryPrompt = ChatContextSettings.DEFAULT_PROMPT) },
            enabled = enabled && settings.summaryPrompt != ChatContextSettings.DEFAULT_PROMPT) { Text("使用默认提示词") }
        Text("总结使用的模型", style = MaterialTheme.typography.titleMedium)
        Text("${view.config.name} · ${view.config.model}\n${view.config.endpoint}", style = MaterialTheme.typography.bodySmall)
        Text("总结只发送选中范围的消息文本和提示词。长对话会分批请求，可能产生费用。总结结果会直接写入长期记忆，可在记忆库中核对、修改或删除。",
            style = MaterialTheme.typography.bodySmall)
        if (raw) Text("原味模式下不发起总结，也不注入长期记忆。", color = MaterialTheme.colorScheme.primary)
        if (modelChanged) Text("模型配置已变更，请核对后重新保存，授权自动总结。", color = MaterialTheme.colorScheme.error)
        if (changed) Text("保存设置后可立即总结。", style = MaterialTheme.typography.bodySmall)
        else if (view.manualRounds == 0) Text("目前没有可总结的轮次。", style = MaterialTheme.typography.bodySmall)
    }

    problem?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ select(ContextAction.SUMMARIZE) }, Modifier.weight(1f),
            enabled = enabled && !changed && !raw && view.manualRounds > 0) { Text("立即总结") }
        Button({
            if (settings.automatic || retained != saved.pending) select(ContextAction.SAVE)
            else onSave(settings, retained)
        }, Modifier.weight(1f), enabled = enabled && (changed || modelChanged) && problem == null) { Text("保存设置") }
    }
    if (action != null) {
        val discard = action == ContextAction.DISCARD
        val manual = action == ContextAction.SUMMARIZE
        AlertDialog(onDismissRequest = { select(null) }, title = { Text(when (action) {
            ContextAction.SAVE -> "保存上下文设置？"
            ContextAction.SUMMARIZE -> "总结 ${view.manualRounds} 轮对话？"
            ContextAction.DISCARD -> "放弃未保存的修改？"
        }) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (discard) Text("本次编辑的设置和待添加项选择将被放弃。")
                if (action == ContextAction.SAVE && retained != saved.pending) Text("将移除 ${saved.pending.size - retained.size} 条待添加记忆。")
                if (manual && retained.isNotEmpty()) Text("总结成功后还会写入 ${retained.size} 条待添加记忆。")
                if (manual || !discard && settings.automatic) {
                    Text(if (manual) "将发送这段私聊中符合范围的消息文本和总结提示词。"
                        else "达到设定轮数时，星语将自动发送这段私聊中符合范围的消息文本和总结提示词。")
                    Text("${view.config.model}\n${view.config.endpoint}", style = MaterialTheme.typography.bodySmall)
                    Text("长对话会分批请求，可能产生费用。生成的记忆会直接保存并参与后续对话。")
                }
            }
        }, confirmButton = {
            TextButton(onClick = {
                select(null)
                when (action) {
                    ContextAction.SAVE -> onSave(settings, retained)
                    ContextAction.SUMMARIZE -> onSummarize()
                    ContextAction.DISCARD -> onDiscard()
                }
            }, enabled = discard || enabled) { Text(if (manual) "发送并总结" else if (discard) "放弃修改" else "确认保存") }
        }, dismissButton = { TextButton(onClick = { select(null) }) { Text("取消") } })
    }
}

@Composable
private fun RoundCount(label: String, value: Int, enabled: Boolean, change: (Int) -> Unit) {
    OutlinedTextField(if (value == 0) "" else value.toString(), { input ->
        if (input.isEmpty()) change(0)
        else if (input.length <= 4 && input.all { it in '0'..'9' }) change(input.toInt())
    }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, isError = value !in 1..ChatContextSettings.MAX_ROUNDS,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(label) }, suffix = { Text("轮") })
}

@Composable
private fun ContextSwitch(label: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f))
        Switch(value, null, enabled = enabled)
    }
}
