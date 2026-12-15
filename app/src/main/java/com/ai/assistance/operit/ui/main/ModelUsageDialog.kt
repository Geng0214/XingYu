package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ai.assistance.operit.api.chat.llmprovider.*
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.ModelConfigData
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UsagePeriod(val label: String, val days: Long) {
    TODAY("今天", 1), WEEK("近 7 天", 7), MONTH("近 30 天", 30), ALL("全部", 0)
}

private fun percent(count: Long, base: Long) = String.format(Locale.CHINA, "%.1f%%", count * 100.0 / base)

private fun yuan(value: BigDecimal): String {
    val displayed = value.setScale(8, RoundingMode.HALF_UP)
    if (displayed.signum() == 0 && value.signum() > 0) return "低于 0.00000001 元"
    return "${displayed.stripTrailingZeros().toPlainString()} 元"
}

private val callTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelUsageDialog(ledger: UsageLedger, configs: List<ModelConfigData>, onClose: () -> Unit) {
    var period by remember { mutableStateOf(UsagePeriod.MONTH) }
    var filter by remember { mutableStateOf<UsageModel?>(null) }
    var chooseModel by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val today = LocalDate.now()
    val services = remember(configs) { configs.associate { UsageModel.of(it).service to it.name } }
    fun label(model: UsageModel): String {
        val name = services[model.service]
        return if (name == null) "历史服务 ${model.service.take(6)} · ${model.model}" else "$name · ${model.model}"
    }
    val daily = remember(ledger) { ledger.daily() }
    val models = remember(daily, services) { daily.keys.map { it.model }.distinct().sortedBy { label(it) } }
    fun included(day: UsageDay): Boolean {
        if (filter != null && day.model != filter) return false
        return period == UsagePeriod.ALL || day.date in today.minusDays(period.days - 1)..today
    }
    val days = remember(daily, period, filter, today) {
        val grouped = mutableMapOf<LocalDate, UsageTotals>()
        for ((day, totals) in daily) {
            if (included(day)) grouped.merge(day.date, totals, UsageTotals::plus)
        }
        grouped.toList().sortedByDescending { it.first }
    }
    val totals = remember(days) { days.fold(UsageTotals()) { sum, entry -> sum + entry.second } }
    val recent = remember(ledger, period, filter, today) {
        ledger.recent.filter { included(it.day) && it.day.date >= today.minusDays(30) }
    }
    LaunchedEffect(period, filter, details) { listState.scrollToItem(0) }
    Dialog(onDismissRequest = { if (!clearing) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 600.dp).fillMaxWidth().fillMaxHeight(0.94f),
            shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("本机用量统计", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = !clearing, onClick = onClose) { Text("关闭") }
                }
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (range in UsagePeriod.entries) {
                                FilterChip(selected = range == period, onClick = { period = range }, label = { Text(range.label) })
                            }
                        }
                        Box {
                            OutlinedButton(onClick = { chooseModel = true }, modifier = Modifier.fillMaxWidth(),
                                enabled = models.isNotEmpty(), shape = RoundedCornerShape(6.dp)) {
                                val selected = filter
                                Text(if (selected == null) "全部模型" else label(selected), Modifier.weight(1f),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("选择")
                            }
                            DropdownMenu(expanded = chooseModel, onDismissRequest = { chooseModel = false }) {
                                DropdownMenuItem(text = { Text("全部模型") }, onClick = { filter = null; chooseModel = false })
                                models.forEach { model ->
                                    DropdownMenuItem(text = { Text(label(model)) }, onClick = { filter = model; chooseModel = false })
                                }
                            }
                        }
                    }
                    item {
                        if (totals.calls == 0L) {
                            Text("这段时间还没有用量记录。", style = MaterialTheme.typography.titleMedium)
                        } else {
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${totals.total} Token", style = MaterialTheme.typography.headlineSmall)
                                    UsageFigures(totals)
                                }
                            }
                        }
                    }
                    item {
                        UsageNote("按服务实际返回的用量统计，包括连接测试和每轮工具请求。流式服务可在「请求设置」中开启请求用量。缓存命中已包含在输入中。")
                        UsageNote("费用按请求发出时的费率估算，以服务商账单为准。未设费率或缺少分价所需的缓存量时，该次费用不计入合计。")
                    }
                    if (totals.calls > 0) {
                        item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !details, onClick = { details = false }, label = { Text("按天汇总") })
                                FilterChip(selected = details, onClick = { details = true }, label = { Text("请求明细") })
                            }
                            if (details) UsageNote("显示今天和此前 30 天内的明细，更早的用量按天汇总。")
                        }
                        if (details) {
                            if (recent.isEmpty()) item { UsageNote("所选范围内没有近期明细。") }
                            items(recent) { entry ->
                                UsageDetail(entry, label(entry.model), ledger.profiles[entry.model]?.contextK)
                            }
                        } else {
                            items(days) { (date, counts) ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    HorizontalDivider()
                                    Text("$date · ${counts.total} Token", style = MaterialTheme.typography.titleSmall)
                                    UsageFigures(counts)
                                }
                            }
                        }
                    }
                }
                if (failed) Text("本机用量未能清空。请检查设备存储。", color = MaterialTheme.colorScheme.error)
                if (daily.isNotEmpty()) {
                    TextButton(onClick = { clear = true }, enabled = !clearing) {
                        Text("清空全部用量", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清空本机全部用量？") },
        text = { Text("将删除所有模型的用量明细和每日汇总，保留费率、请求设置和聊天记录。清空后无法恢复。") },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } },
        confirmButton = {
            TextButton(onClick = {
                clear = false
                clearing = true
                failed = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { ModelUsage.clearUsage() }
                        filter = null
                    } catch (_: ChatFailure) {
                        failed = true
                    } finally {
                        clearing = false
                    }
                }
            }) { Text("清空全部", color = MaterialTheme.colorScheme.error) }
        })
}

@Composable
private fun UsageFigures(totals: UsageTotals) {
    Text("${totals.calls} 次请求 · 输入 ${totals.input} · 输出 ${totals.output}", style = MaterialTheme.typography.bodyMedium)
    if (totals.cacheReports == 0L) {
        UsageNote("服务未报告缓存用量")
    } else {
        val ratio = if (totals.cacheInput > 0) " · 命中率 ${percent(totals.cached, totals.cacheInput)}" else ""
        UsageNote("缓存命中 ${totals.cached}$ratio")
        if (totals.cacheReports < totals.calls) UsageNote("命中率仅统计报告缓存的 ${totals.cacheReports} 次请求。")
    }
    val fee = if (totals.priced == 0L) "暂无估价" else "预估费用 ${yuan(totals.cost)}"
    val unpriced = if (totals.priced < totals.calls) " · ${totals.calls - totals.priced} 次未估价" else ""
    Text(fee + unpriced, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun UsageDetail(record: UsageRecord, name: String, contextK: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Text(name, style = MaterialTheme.typography.titleSmall)
        val context = if (contextK == null) "" else " · 占当前容量 ${percent(record.tokens.total, contextK * 1000L)}"
        UsageNote("${record.time.format(callTime)} · ${record.tokens.total} Token$context")
        UsageFigures(record.totals())
    }
}
