package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.api.chat.llmprovider.*
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.ModelConfigData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UsageEditor(val title: String) { REQUEST("请求设置"), PRICE("模型费率") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelUsageSection(configs: List<ModelConfigData>, config: ModelConfigData?, enabled: Boolean) {
    val ledger by ModelUsage.ledger.collectAsState()
    val missed by ModelUsage.recordingFailed.collectAsState()
    val model = remember(config) { config?.let { UsageModel.of(it) } }
    var editor by remember(model) { mutableStateOf<UsageEditor?>(null) }
    var statistics by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        failed = false
        try {
            withContext(Dispatchers.IO) { ModelUsage.load() }
        } catch (_: ChatFailure) {
            failed = true
        }
    }
    val book = ledger
    val description = if (config == null) "保存服务后，可为所选模型单独设置请求参数和费率。"
        else "${config.name} · ${config.model}"
    ConnectionSection("模型请求与用量", description) {
        when {
            failed -> {
                Text("无法读取本机加密设置与用量记录。请检查设备存储。", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { attempt++ }) { Text("重新读取") }
            }
            book == null -> Text("正在读取本机统计…")
            else -> {
                if (model != null) {
                    val profile = book.profile(model)
                    val mode = when {
                        !profile.options.streaming -> "完整回复"
                        profile.options.includeUsage -> "流式回复 · 请求用量"
                        else -> "流式回复 · 未请求用量"
                    }
                    val price = if (profile.rate == null) "未设费率" else "已设费率"
                    UsageNote("$mode · $price")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (item in UsageEditor.entries) {
                        OutlinedButton(onClick = { editor = item }, enabled = enabled && model != null,
                            shape = RoundedCornerShape(6.dp)) { Text(item.title) }
                    }
                    FilledTonalButton(onClick = { statistics = true }, shape = RoundedCornerShape(6.dp)) {
                        Text("本机统计")
                    }
                }
                if (missed) Text("部分用量未能写入，本次启动后的统计可能不完整。", color = MaterialTheme.colorScheme.error)
                UsageNote("只统计服务返回的有效用量。费率和统计加密保存在本机，不记录对话或 Key。")
            }
        }
    }
    if (book != null) {
        if (statistics) ModelUsageDialog(book, configs) { statistics = false }
        val editing = editor
        if (editing != null && model != null) {
            ModelProfileDialog(editing, model, book.profile(model), description) { editor = null }
        }
    }
}

@Composable
internal fun UsageNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun UsageSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
}

private val decimalPattern = Regex("[0-9]{1,9}([.][0-9]{1,8})?")

@Composable
private fun UsageNumber(label: String, value: String, valid: Boolean, integer: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 18) change(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, isError = !valid,
        keyboardOptions = KeyboardOptions(keyboardType = if (integer) KeyboardType.Number else KeyboardType.Decimal),
        shape = RoundedCornerShape(6.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelProfileDialog(
    editor: UsageEditor, model: UsageModel, saved: ModelProfile, description: String, close: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(saved.options) }
    var headerJson by remember { mutableStateOf(saved.options.headerJson) }
    var parameterJson by remember { mutableStateOf(saved.options.parameterJson) }
    val extraError = remember(headerJson, parameterJson) { RequestExtras.problem(headerJson, parameterJson) }
    var temperature by remember { mutableStateOf(saved.options.temperature?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty()) }
    var topP by remember { mutableStateOf(saved.options.topP?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty()) }
    var pricing by remember { mutableStateOf(saved.rate != null) }
    var separate by remember { mutableStateOf(saved.rate?.cached != null) }
    var input by remember { mutableStateOf(saved.rate?.input?.toPlainString().orEmpty()) }
    var output by remember { mutableStateOf(saved.rate?.output?.toPlainString().orEmpty()) }
    var cached by remember { mutableStateOf(saved.rate?.cached?.toPlainString().orEmpty()) }
    var context by remember { mutableStateOf(saved.contextK?.toString().orEmpty()) }
    val temperatureValid = temperature.isEmpty() || (decimalPattern.matches(temperature) && temperature.toDouble() in 0.0..2.0)
    val topPValid = topP.isEmpty() || (decimalPattern.matches(topP) && topP.toDouble() in 0.0..1.0)
    val contextValid = context.isEmpty() || context.toIntOrNull()?.let { it in 1..1_000_000 } == true
    val cacheValid = decimalPattern.matches(cached) && cached.toBigDecimal().signum() > 0
    val feesValid = !pricing || (decimalPattern.matches(input) && decimalPattern.matches(output) && (!separate || cacheValid))
    val valid = if (editor == UsageEditor.REQUEST) temperatureValid && topPValid && extraError == null else feesValid && contextValid

    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text(editor.title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(description, style = MaterialTheme.typography.titleSmall)
            if (editor == UsageEditor.REQUEST) {
                UsageSwitch("流式回复", options.streaming) { options = options.copy(streaming = it) }
                if (options.streaming) {
                    UsageSwitch("请求流式用量", options.includeUsage) { options = options.copy(includeUsage = it) }
                    UsageNote("开启后发送 stream_options.include_usage。请确认服务支持该参数。")
                } else UsageNote("等待模型生成完整回复后一次显示。")
                HorizontalDivider()
                Text("系统消息兼容", style = MaterialTheme.typography.titleSmall)
                UsageSwitch("首条 system 转为 user", options.firstSystemAsUser) { options = options.copy(firstSystemAsUser = it) }
                UsageSwitch("非首条 system 转为 user", options.otherSystemAsUser) { options = options.copy(otherSystemAsUser = it) }
                UsageNote("按发送顺序区分第 1 条与后续消息。只改变系统消息的身份，可能影响模型遵循指令的方式。")
                HorizontalDivider()
                Text("深度思考（enable_thinking）", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, value) in listOf("不发送" to null, "开启" to true, "关闭" to false)) {
                        FilterChip(selected = options.thinking == value, onClick = { options = options.copy(thinking = value) },
                            label = { Text(label) })
                    }
                }
                UsageNumber("温度 temperature（0–2）", temperature, temperatureValid) { temperature = it }
                UsageNumber("采样范围 top_p（0–1）", topP, topPValid) { topP = it }
                OutlinedTextField(headerJson, { if (it.length <= RequestExtras.LIMIT) headerJson = it },
                    Modifier.fillMaxWidth(), label = { Text("附加请求头 JSON") },
                    placeholder = { Text("""{"X-Title":"Xingyu"}""") }, maxLines = 6)
                OutlinedTextField(parameterJson, { if (it.length <= RequestExtras.LIMIT) parameterJson = it },
                    Modifier.fillMaxWidth(), label = { Text("附加请求参数 JSON") },
                    placeholder = { Text("""{"frequency_penalty":0.3}""") }, maxLines = 6)
                UsageNote("仅填服务支持的非敏感元数据和参数。每次使用该模型都会发送，请勿填写密钥。留空表示关闭。")
                if (extraError != null) Text(extraError, color = MaterialTheme.colorScheme.error)
                UsageNote("采样参数留空时不发送。仅为支持的模型设置，开启思考可能增加费用和等待时间。")
            } else {
                UsageSwitch("估算费用", pricing) { pricing = it }
                if (pricing) {
                    UsageNote("单位为人民币元／百万 Token。输入、输出单价可填 0，最多 8 位小数。费率只用于后续请求。")
                    UsageNumber("输入单价", input, decimalPattern.matches(input)) { input = it }
                    UsageNumber("输出单价", output, decimalPattern.matches(output)) { output = it }
                    UsageSwitch("缓存命中单独计价", separate) { separate = it }
                    if (separate) {
                        UsageNumber("缓存输入单价（大于 0）", cached, cacheValid) { cached = it }
                        UsageNote("缓存只占输入的一部分。两种输入单价不同时，缺少缓存数据的请求无法估价。")
                    } else UsageNote("全部输入按同一单价计算，含命中缓存的部分。")
                } else UsageNote("保留历史估价，新请求只统计 Token。")
                UsageNumber("上下文容量（K，可选）", context, contextValid, integer = true) { context = it }
                UsageNote("1 K 为 1,000 Token。填写 1–1,000,000 的整数，用于查看单次用量占比。")
            }
            if (!valid) Text("请检查标红的数值和范围。", color = MaterialTheme.colorScheme.error)
            if (failed) Text("本机加密保存失败，设置未更改。", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(enabled = valid && !saving, onClick = {
            val next = when (editor) {
                UsageEditor.REQUEST -> saved.copy(options = options.copy(
                    headerJson = headerJson.trim(), parameterJson = parameterJson.trim(),
                    temperature = temperature.takeIf { it.isNotEmpty() }?.toDouble(),
                    topP = topP.takeIf { it.isNotEmpty() }?.toDouble()))
                UsageEditor.PRICE -> saved.copy(
                    rate = if (pricing) ModelRate(input.toBigDecimal(), output.toBigDecimal(),
                        if (separate) cached.toBigDecimal() else null) else null,
                    contextK = context.takeIf { it.isNotEmpty() }?.toInt())
            }
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ModelUsage.save(model, next) }
                    close()
                } catch (_: ChatFailure) {
                    failed = true
                    saving = false
                }
            }
        }) { Text(if (saving) "保存中…" else "保存") }
    }, dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("取消") } })
}
