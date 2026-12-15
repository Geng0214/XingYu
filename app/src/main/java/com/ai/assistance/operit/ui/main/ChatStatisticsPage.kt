package com.ai.assistance.operit.ui.main

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ai.assistance.operit.data.model.*
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val fullDate = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
private val shortDate = DateTimeFormatter.ofPattern("M/d", Locale.CHINA)

private fun originKeyPrefix(scope: RoleAccessScope): String {
    val identity = "${scope.roleId.length}:${scope.roleId}${scope.spaceId}"
    return "chat-statistics-origin-${UUID.nameUUIDFromBytes(identity.toByteArray())}-"
}

// 每个角色只有一段私聊。角色或私聊删除成功后同步移除手选日期，不保留已删会话的偏好。
internal fun SharedPreferences.clearChatStatisticsOrigin(scope: RoleAccessScope) {
    val prefix = originKeyPrefix(scope)
    val editor = edit()
    all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
    editor.apply()
}

@Composable
internal fun ChatStatisticsPage(role: RoleEntity, chatId: String, vm: CompanionViewModel, onBack: () -> Unit) {
    val scope = role.scope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    var statistics by remember { mutableStateOf<ChatStatistics?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    // 跨午夜即使没有新消息也要移动 30 天窗口。设备换时区后重新执行本地日期分组。
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val time = ZonedDateTime.now()
                now = time
                delay(60_000L - time.toInstant().toEpochMilli() % 60_000L)
            }
        }
    }
    LaunchedEffect(lifecycle, vm, scope, chatId, now.zone, attempt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            statistics = null
            failure = null
            try {
                vm.observeChatStatistics(scope, chatId).collect {
                    now = ZonedDateTime.now()
                    statistics = it
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ChatFailure) {
                failure = errorText(error.code)
            } catch (_: Exception) {
                failure = "无法读取这段私聊的统计数据。"
            }
        }
    }

    // 独立窗口保留底下的聊天草稿、引用和滚动位置，系统返回键只关闭统计页。
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { ThemedIcon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    Column(Modifier.weight(1f)) {
                        Text("聊天统计", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(role.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RoleAvatar(role.name, role.id, 40.dp)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val error = failure
                    val data = statistics
                    when {
                        error != null -> Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(error, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { attempt++ }) { Text("重新读取") }
                        }
                        data == null -> CircularProgressIndicator()
                        else -> StatisticsContent(role, chatId, data, now)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatisticsContent(role: RoleEntity, chatId: String, data: ChatStatistics, now: ZonedDateTime) {
    val today = now.toLocalDate()
    var range by rememberSaveable { mutableStateOf(ChatStatisticsRange.LAST_30_DAYS) }
    val period = remember(data, range, today) { data.period(range, today) }
    val first = data.first
    val preferences = LocalContext.current.getSharedPreferences("companion-ui", Context.MODE_PRIVATE)
    // 只保存这段私聊的显示选项，不缓存统计结果、自动推算的日期或记忆内容。
    val originKey = remember(role.id, role.spaceId, chatId) {
        originKeyPrefix(role.scope()) + UUID.nameUUIDFromBytes(chatId.toByteArray())
    }
    var origin by remember(originKey) {
        val saved = preferences.getString(originKey, null)
        mutableStateOf<ChatAcquaintanceOrigin>(when (saved) {
            null -> ChatAcquaintanceOrigin.FirstChat
            "earliest" -> ChatAcquaintanceOrigin.EarliestRecord
            else -> ChatAcquaintanceOrigin.Manual(LocalDate.parse(saved))
        })
    }
    var editing by remember { mutableStateOf(false) }
    val acquaintance = data.acquaintance(origin, now.toInstant(), now.zone)
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item("acquaintance") {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val title = when {
                            acquaintance == null -> "暂无相识日期"
                            acquaintance.days == null -> "尚未到相识日期"
                            origin == ChatAcquaintanceOrigin.FirstChat -> "相识第 ${acquaintance.days} 天"
                            else -> "相识已满 ${acquaintance.days} 天"
                        }
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { editing = true }) { Text("设置起点") }
                    }
                    if (first == null) {
                        Text("还没有首聊记录")
                    } else {
                        val firstDate = first.at.atZone(now.zone).toLocalDate()
                        val speaker = if (first.fromUser) "我" else role.name
                        Text("首聊于 ${firstDate.format(fullDate)} · ${speaker}先开口")
                    }
                    if (acquaintance != null && origin != ChatAcquaintanceOrigin.FirstChat) {
                        val source = if (origin == ChatAcquaintanceOrigin.EarliestRecord) "最早记录" else "自定日期"
                        Text("$source · ${acquaintance.date.format(fullDate)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("当前记忆 ${data.currentMemories} 条", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item("range") {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(selected = range == ChatStatisticsRange.LAST_30_DAYS,
                    onClick = { range = ChatStatisticsRange.LAST_30_DAYS }, label = { Text("近 30 天") })
                FilterChip(selected = range == ChatStatisticsRange.ALL,
                    onClick = { range = ChatStatisticsRange.ALL }, label = { Text("全部") })
            }
            val start = period.start
            if (start != null) {
                Text("${start.format(fullDate)} 至 ${period.endDate.format(fullDate)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item("messages") { MessageBreakdown(role.name, period) }
        item("trend") {
            key(range) { DailyTrend(period, role.name) }
        }
        item("media") {
            SectionTitle("媒体与通话")
            Metric("图片消息", "${period.pictures} 条")
            Metric("语音条", "${period.voices} 条")
            Metric("仅有图片标记", "${period.pictureMarkers} 条")
            Metric("视频标记", "${period.videos} 条")
            Metric("语音通话结束记录", "${period.calls} 次")
            Text(
                "图片和语音条按消息附件统计。文字标记 [图片] 和 [视频] 单独计数。通话仅统计系统保存的结束记录。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (editing) OriginDialog(origin, today, onDismiss = { editing = false }) { next ->
        val editor = preferences.edit()
        when (next) {
            ChatAcquaintanceOrigin.FirstChat -> editor.remove(originKey)
            ChatAcquaintanceOrigin.EarliestRecord -> editor.putString(originKey, "earliest")
            is ChatAcquaintanceOrigin.Manual -> editor.putString(originKey, next.date.toString())
        }
        editor.apply()
        origin = next
        editing = false
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.semantics { heading() }.padding(bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Metric(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun MessageBreakdown(roleName: String, period: ChatStatisticsPeriod) {
    SectionTitle("消息总数  ${period.total} 条")
    val colors = MaterialTheme.colorScheme
    if (period.total == 0L) {
        Metric("我", "0 条")
        Metric(roleName, "0 条")
        Metric("双方占比", "暂无对话")
    } else {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(MaterialTheme.shapes.small)) {
            if (period.user > 0L) Box(Modifier.weight(period.user.toFloat()).fillMaxHeight().background(colors.primary))
            if (period.assistant > 0L) Box(Modifier.weight(period.assistant.toFloat()).fillMaxHeight().background(colors.tertiary))
        }
        Metric("我", "${period.user} 条 · ${period.userPercent}%")
        Metric(roleName, "${period.assistant} 条 · ${period.assistantPercent}%")
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = colors.outlineVariant)
    Metric("活跃天数", "${period.activeDays} 天")
    Metric("夜间消息（23:00 至次日 05:00 前）", "${period.night} 条")
    val peak = period.peak
    if (peak != null) Metric("最活跃日 · ${peak.date.format(fullDate)}", "${peak.total} 条")
}

@Composable
private fun DailyTrend(period: ChatStatisticsPeriod, roleName: String) {
    SectionTitle("逐日趋势")
    val peak = period.peak
    val start = period.start
    if (peak == null || start == null) {
        Text("这段时间还没有完成的消息。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val end = period.endDate
    val count = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val byDate = remember(period) { period.days.associateBy { it.date } }
    val scroll = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var selected by rememberSaveable(start, end) { mutableStateOf(end) }
    fun show(date: LocalDate) {
        selected = date
        coroutineScope.launch { scroll.scrollToItem(ChronoUnit.DAYS.between(date, end).toInt()) }
    }
    if (count > 1) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { show(start) }) { Text("首日") }
            TextButton(onClick = { show(peak.date) }) { Text("峰值日") }
            TextButton(onClick = { show(end) }) { Text("最近") }
        }
    }
    // 从右向左浏览历史。跨度再长，也只绘制可见日期；无消息的自然日保持零高度。
    LazyRow(state = scroll, reverseLayout = true, modifier = Modifier.fillMaxWidth().selectableGroup()) {
        items(count = count, key = { end.toEpochDay() - it }) { index ->
            val date = end.minusDays(index.toLong())
            val record = byDate[date]
            val number = if (record == null) 0L else record.total
            val active = selected == date
            val colors = MaterialTheme.colorScheme
            val background = if (active) colors.secondaryContainer else colors.surface
            val foreground = if (active) colors.onSecondaryContainer else colors.onSurface
            Column(
                Modifier.widthIn(min = 48.dp).clip(MaterialTheme.shapes.small).background(background)
                    .selectable(selected = active, role = Role.RadioButton, onClick = { selected = date })
                    .clearAndSetSemantics { contentDescription = "${date.format(fullDate)}，$number 条消息" }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(number.toString(), color = foreground, style = MaterialTheme.typography.labelMedium)
                Box(Modifier.width(16.dp).height(80.dp), contentAlignment = Alignment.BottomCenter) {
                    if (number > 0L) {
                        Box(Modifier.width(16.dp).heightIn(min = 2.dp).fillMaxHeight(number.toFloat() / peak.total)
                            .background(if (active) foreground else colors.primary, MaterialTheme.shapes.small))
                    }
                }
                Text(date.format(shortDate), color = foreground, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    val day = byDate[selected]
    val detail = if (day == null || day.total == 0L) "暂无对话" else "我 ${day.user} 条 · $roleName ${day.assistant} 条"
    Text("${selected.format(fullDate)} · $detail", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun OriginDialog(
    origin: ChatAcquaintanceOrigin,
    today: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (ChatAcquaintanceOrigin) -> Unit
) {
    var choice by remember { mutableStateOf(origin) }
    var date by remember { mutableStateOf(if (origin is ChatAcquaintanceOrigin.Manual) origin.date else today) }
    val manual = choice is ChatAcquaintanceOrigin.Manual
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("相识起点") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OriginOption("首聊日期", "首聊当天算第 1 天，按本机日期计算。", choice == ChatAcquaintanceOrigin.FirstChat) {
                    choice = ChatAcquaintanceOrigin.FirstChat
                }
                OriginOption("自动查找最早记录", "取首聊时间和当前记忆中的最早日期，每满 24 小时计 1 天。",
                    choice == ChatAcquaintanceOrigin.EarliestRecord) {
                    choice = ChatAcquaintanceOrigin.EarliestRecord
                }
                OriginOption("手动指定日期", "从所选日期的本地零点开始，每满 24 小时计 1 天。", manual) {
                    choice = ChatAcquaintanceOrigin.Manual(date)
                }
                if (manual) {
                    PlannerDateField(date.toString(), "相识日期", {
                        date = LocalDate.parse(it)
                        choice = ChatAcquaintanceOrigin.Manual(date)
                    }, Modifier.fillMaxWidth())
                    if (date > today) Text("相识日期不能晚于今天。", color = MaterialTheme.colorScheme.error)
                }
                Text("选项仅保存在本机，不会改动聊天和记忆。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !manual || date <= today, onClick = { onConfirm(choice) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun OriginOption(title: String, description: String, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = chosen, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
