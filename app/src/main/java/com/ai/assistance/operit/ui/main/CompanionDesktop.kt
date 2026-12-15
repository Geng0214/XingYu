package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Yard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import com.ai.assistance.operit.data.model.MusicTrack
import com.ai.assistance.operit.data.model.LocalMusic
import com.ai.assistance.operit.data.model.PlannerEntry
import com.ai.assistance.operit.data.model.PlannerRecords
import com.ai.assistance.operit.data.model.ReadingDocument
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.SharedActivity
import com.ai.assistance.operit.data.model.PlayStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

internal enum class DesktopSection(val key: String, val title: String, val description: String) {
    TODAY("today", "今天", "日程、待办和生活安排"),
    READING("reading", "继续共读", "本机书架和最近阅读进度"),
    ACTIVITIES("activities", "共同回忆", "继续之前保存的活动")
}

internal enum class CompanionDockDestination(val title: String) {
    CHAT("聊天"), MOMENTS("动态"), HOME("家园"), LIFE("生活"), ME("我的")
}

internal enum class DesktopWidgetSize(val key: String, val label: String, val padding: androidx.compose.ui.unit.Dp, val spacing: androidx.compose.ui.unit.Dp, val itemLimit: Int) {
    COMPACT("compact", "紧凑", 12.dp, 6.dp, 2),
    STANDARD("standard", "标准", 16.dp, 10.dp, 4),
    EXPANDED("expanded", "舒展", 20.dp, 14.dp, 7)
}

private val LocalDesktopWidgetSize = staticCompositionLocalOf { DesktopWidgetSize.STANDARD }

internal enum class CompanionActivityKind(val key: String, val label: String) {
    HUB("hub", "共同活动"),
    READING("reading", "共读"),
    AUDIO("audio", "听歌"),
    VIDEO("video", "本机视频"),
    BILIBILI("bilibili", "B 站"),
    PLAY("play", "游戏与剧情"),
}

internal data class DesktopActivityLink(
    val chatId: String,
    val id: String,
    val kind: CompanionActivityKind,
    val title: String,
    val detail: String,
    val updatedAt: Long
)

internal data class TodayOptions(val schedule: Boolean = true, val tasks: Boolean = true) {
    fun storedValue():String = buildList {
        if(schedule)add("schedule")
        if(tasks)add("tasks")
    }.joinToString(",")

    companion object {
        private const val KEY = "desktop-today-options"

        fun fromStoredValue(saved:String?):TodayOptions {
            val values=saved?.split(',')?.toSet()?:return TodayOptions()
            return TodayOptions("schedule" in values, "tasks" in values)
        }

        fun read(preferences: SharedPreferences):TodayOptions = fromStoredValue(preferences.getString(KEY,null))

        fun putInto(editor:SharedPreferences.Editor,value:TodayOptions):SharedPreferences.Editor = editor.putString(KEY,value.storedValue())
    }
}

internal data class DesktopLayoutValues(
    val sectionOrder:String?,
    val visibleSections:String?,
    val sizes:String?
)

internal data class DesktopLayout(
    val order: List<DesktopSection>,
    val visible: Set<DesktopSection>,
    val sizes: Map<DesktopSection, DesktopWidgetSize>,
) {
    fun storedValues()=DesktopLayoutValues(
        order.joinToString(",") {it.key},
        visible.joinToString(",") {it.key},
        sizes.entries.joinToString(",") {"${it.key.key}:${it.value.key}"}
    )

    companion object {
        val DEFAULT = DesktopLayout(
            DesktopSection.entries,
            DesktopSection.entries.toSet(),
            DesktopSection.entries.associateWith { DesktopWidgetSize.STANDARD },
        )
        private const val ORDER_KEY = "desktop-section-order"
        private const val VISIBLE_KEY = "desktop-visible-sections"
        private const val SIZES_KEY = "desktop-section-sizes"
        fun fromStoredValues(values:DesktopLayoutValues):DesktopLayout {
            val known = DesktopSection.entries.associateBy { it.key }
            val decodedOrder = values.sectionOrder?.split(',')?.mapNotNull(known::get).orEmpty()
            val order = (decodedOrder + DesktopSection.entries).distinct()
            val visible = if (values.visibleSections == null) DesktopSection.entries.toSet()
                else values.visibleSections.split(',').mapNotNull(known::get).toSet()
            val knownSizes = DesktopWidgetSize.entries.associateBy { it.key }
            val decodedSizes = values.sizes?.split(',')
                ?.mapNotNull { entry ->
                    val parts = entry.split(':', limit = 2)
                    val section = parts.firstOrNull()?.let(known::get)
                    val size = parts.getOrNull(1)?.let(knownSizes::get)
                    if (section != null && size != null) section to size else null
            }.orEmpty().toMap()
            val sizes = DesktopSection.entries.associateWith { decodedSizes[it] ?: DesktopWidgetSize.STANDARD }
            return DesktopLayout(order, visible, sizes)
        }

        fun read(preferences:SharedPreferences):DesktopLayout = fromStoredValues(
            DesktopLayoutValues(
                preferences.getString(ORDER_KEY,null),preferences.getString(VISIBLE_KEY,null),preferences.getString(SIZES_KEY,null)
            ),
        )

        private fun putInto(editor:SharedPreferences.Editor,layout:DesktopLayout):SharedPreferences.Editor {
            val values=layout.storedValues()
            return editor
                .putString(ORDER_KEY,values.sectionOrder)
                .putString(VISIBLE_KEY,values.visibleSections)
                .putString(SIZES_KEY,values.sizes)
        }

        fun write(preferences: SharedPreferences, layout: DesktopLayout, todayOptions: TodayOptions) {
            val editor=putInto(preferences.edit(),layout)
            TodayOptions.putInto(editor, todayOptions).apply()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.LifeRecords(
    state: CompanionState,
    vm: CompanionViewModel,
    role: RoleEntity,
    onDiary: () -> Unit,
    onOpenActivity: (RoleEntity, DesktopActivityLink) -> Unit,
    onOpenActivities: (RoleEntity, String) -> Unit
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("companion-ui", Context.MODE_PRIVATE) }
    var layout by remember { mutableStateOf(DesktopLayout.read(preferences)) }
    var todayOptions by remember { mutableStateOf(TodayOptions.read(preferences)) }
    var previewLayout by remember { mutableStateOf<DesktopLayout?>(null) }
    var previewTodayOptions by remember { mutableStateOf<TodayOptions?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var plannerOpen by rememberSaveable { mutableStateOf(false) }
    var plannerEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    val activeLayout = previewLayout ?: layout
    val activeTodayOptions = previewTodayOptions ?: todayOptions
    val scope = role.scope()
    val roleChats = state.inbox.filter { it.roleId == role.id && it.spaceId == role.spaceId }
    val books = state.readingDocuments.sortedByDescending { it.updatedAt }
    val activities = state.sharedActivities
        .filter { it.roleId == role.id && it.spaceId == role.spaceId }
        .sortedByDescending { it.updatedAt }
    var plannerData by remember(scope) { mutableStateOf<PlannerData?>(null) }
    var playSummary by remember(scope) { mutableStateOf<PlaySummaryData?>(null) }
    LaunchedEffect(scope) {
        launch { vm.planner(scope).collect { plannerData = it } }
        launch { vm.playSummary(scope).collect { playSummary = it } }
    }
    val activityLinks = buildList {
        activities.forEach { activity ->
            val book = books.firstOrNull { it.id == activity.readingDocumentId }
            val chapter = book?.chapters()?.getOrNull(activity.chapter)
            add(DesktopActivityLink(
                activity.chatId, activity.id, CompanionActivityKind.READING,
                book?.displayName ?: "共读记录",
                "共读 · ${chapter?.title ?: "进度已保存"} · ${activityStatus(activity.state)}",
                activity.updatedAt
            ))
        }
        val tracks = state.musicTracks.associateBy(MusicTrack::id)
        state.musicSessions.filter { it.roleId == role.id && it.spaceId == role.spaceId }.forEach { session ->
            val track = tracks[session.trackId] ?: return@forEach
            val kind = if (track.mediaKind == "audio") CompanionActivityKind.AUDIO else CompanionActivityKind.VIDEO
            add(DesktopActivityLink(
                session.chatId, session.id, kind, track.displayName,
                "${kind.label} · ${LocalMusic.time(session.positionMs)} · ${mediaStatus(session.state)}",
                session.updatedAt
            ))
        }
        state.bilibiliWatches.filter { it.roleId == role.id && it.spaceId == role.spaceId }.forEach { watch ->
            add(DesktopActivityLink(
                watch.chatId, watch.id, CompanionActivityKind.BILIBILI, watch.title,
                "B 站 · 第 ${watch.part} 集 · ${LocalMusic.time(watch.positionMs)}",
                watch.updatedAt
            ))
        }
        playSummary?.sessions.orEmpty().forEach { session ->
            val status = when (PlayStatus.valueOf(session.status)) {
                PlayStatus.ACTIVE -> "进行中"
                PlayStatus.PAUSED -> "已暂停"
                PlayStatus.COMPLETE -> "已结束"
                PlayStatus.INTERRUPTED -> "已中断"
            }
            val chatTitle = roleChats.firstOrNull { it.chatId == session.chatId }?.title
            add(DesktopActivityLink(
                session.chatId, session.id, CompanionActivityKind.PLAY, session.title,
                "游戏与剧情 · $status${chatTitle?.let { " · $it" } ?: ""}",
                session.updatedAt
            ))
        }
    }.sortedByDescending(DesktopActivityLink::updatedAt)
    val now by produceState(System.currentTimeMillis(), scope) {
        while (true) {
            value = System.currentTimeMillis()
            delay(30_000)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                TextButton(onClick = onDiary) {
                    Icon(Icons.Default.Edit, null)
                    Text("日记与心事簿", Modifier.padding(start = 8.dp))
                }
            }
            IconButton(onClick = { editing = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "编辑记录布局")
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columnCount = if (maxWidth >= 600.dp) 2 else 1
            LazyVerticalGrid(
                columns = GridCells.Fixed(columnCount),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val visibleSections = activeLayout.order.filter { it in activeLayout.visible }
                items(
                    items = visibleSections,
                    key = { it.key },
                    span = { section ->
                        val compactOnWideScreen = columnCount == 2 && activeLayout.sizes.getValue(section) == DesktopWidgetSize.COMPACT
                        GridItemSpan(if (columnCount == 1 || compactOnWideScreen) 1 else maxLineSpan)
                    }
                ) { section ->
                    CompositionLocalProvider(LocalDesktopWidgetSize provides activeLayout.sizes.getValue(section)) {
                        when (section) {
                            DesktopSection.TODAY -> TodaySummaryCard(
                                now = now,
                                options = activeTodayOptions,
                                planner = plannerData,
                                onOpenPlanner = { entry -> plannerEntryId = entry?.id; plannerOpen = true },
                            )
                            DesktopSection.READING -> ReadingCard(role, books, activities, onOpenActivity)
                            DesktopSection.ACTIVITIES -> ActivitiesCard(
                                role, activityLinks, playSummary, roleChats.firstOrNull()?.chatId,
                                onOpenActivity, onOpenActivities
                            )
                        }
                    }
                }
            }
        }
        if (previewLayout != null) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("正在预览，尚未保存", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(onClick = { editing = true }) { Text("调整") }
                        TextButton(onClick = {
                            previewLayout = null
                            previewTodayOptions = null
                        }) { Text("取消") }
                        Button(onClick = {
                            val staged = requireNotNull(previewLayout)
                            val stagedToday = requireNotNull(previewTodayOptions)
                            DesktopLayout.write(preferences, staged, stagedToday)
                            layout = staged
                            todayOptions = stagedToday
                            previewLayout = null
                            previewTodayOptions = null
                        }) { Text("保存") }
                    }
                }
            }
        }
    }

    if (editing) DesktopLayoutEditor(
        layout = activeLayout,
        todayOptions = activeTodayOptions,
        onDismiss = { editing = false },
        onPreview = { updated, summaryOptions ->
            previewLayout = updated
            previewTodayOptions = summaryOptions
            editing = false
        }
    )
    if (plannerOpen) PlannerDialog(role, state, vm, plannerEntryId) { plannerOpen = false; plannerEntryId = null }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodaySummaryCard(
    now: Long,
    options: TodayOptions,
    planner: PlannerData?,
    onOpenPlanner: (PlannerEntry?) -> Unit,
) {
    val size = LocalDesktopWidgetSize.current
    // Use the same sampled instant as entry filtering so the caption cannot cross midnight separately.
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
    DesktopCard(title = "今天的安排", caption = "${today.monthValue}月${today.dayOfMonth}日") {
        val showPlanner = options.schedule || options.tasks
        if (!showPlanner) {
            Text("今天摘要项目都已关闭。可在「编辑记录布局」中重新开启。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val plannerEntries = planner?.entries.orEmpty()
        if (showPlanner) when {
            planner == null -> Text("正在读取日程和待办…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            planner.error != null -> Text("日程读取失败：${planner.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else -> {
                val todayEntries = PlannerRecords.todaySummaryEntries(plannerEntries,options.schedule,options.tasks,now)
                    .sortedWith(compareBy<PlannerEntry>({ if (it.kind == "task") 1 else 0 }, {
                        if (it.kind == "task") -it.startsAt else plannerDisplayTime(it, now).toInstant().toEpochMilli()
                    }))
                val visibleEntries = todayEntries.take(size.itemLimit)
                if (visibleEntries.isEmpty()) {
                    val enabledTypes = listOfNotNull("日程和纪念日".takeIf { options.schedule }, "待办".takeIf { options.tasks })
                    Text("今天还没有${enabledTypes.joinToString("、")}。可以先记下一件想做的事。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else visibleEntries.forEach { entry ->
                    val zone = ZoneId.of(entry.zoneId)
                    val local = plannerDisplayTime(entry, now)
                    val localToday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                    val kindLabel = when (entry.kind) { "task" -> if (local.toLocalDate().isBefore(localToday)) "逾期待办" else "待办"; "anniversary" -> "纪念日"; else -> "日程" }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onOpenPlanner(entry) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (entry.kind == "task") Icons.Default.CheckCircleOutline else Icons.Default.Event, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$kindLabel · ${local.toLocalDate()} ${local.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))} · ${entry.zoneId}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                // Keep the freshness label within the user's enabled categories; hidden entries must not affect the summary.
                visibleEntries.maxOfOrNull { it.updatedAt }?.let { updated ->
                    val source = listOfNotNull(
                        "角色日程和纪念日".takeIf { visibleEntries.any { it.kind != "task" } },
                        "待办".takeIf { visibleEntries.any { it.kind == "task" } }
                    ).joinToString("与")
                    Text("来源：$source · 更新于 ${dateLabel(updated)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (showPlanner) OutlinedButton(onClick = { onOpenPlanner(null) }) { Text("打开日程") }
    }
}

private fun plannerDisplayTime(entry: PlannerEntry, now: Long) =
    Instant.ofEpochMilli(entry.startsAt).atZone(ZoneId.of(entry.zoneId)).let { original ->
        if (entry.kind == "anniversary") {
            Instant.ofEpochMilli(now).atZone(original.zone).toLocalDate().atTime(original.toLocalTime()).atZone(original.zone)
        } else original
    }

@Composable
private fun ReadingCard(
    role: RoleEntity,
    books: List<ReadingDocument>,
    activities: List<SharedActivity>,
    onOpenActivity: (RoleEntity, DesktopActivityLink) -> Unit
) {
    DesktopCard(title = "继续共读", caption = "读取本机书架和保存的进度") {
        when {
            books.isEmpty() -> Text("书架为空 · 导入的书只保存在本机。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                val book = books.first()
                val chapter = book.chapters().getOrNull(book.currentChapter)
                Text(book.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(chapter?.title?.let { "读到：$it" } ?: "已保存阅读进度", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val activity = activities.firstOrNull { it.readingDocumentId == book.id }
                if (activity != null) OutlinedButton(onClick = {
                    onOpenActivity(role, DesktopActivityLink(activity.chatId, activity.id, CompanionActivityKind.READING,
                        book.displayName, "共读 · ${chapter?.title ?: "进度已保存"}", activity.updatedAt))
                }) { Text("打开这次共读") }
                else Text("共保存 ${books.size} 本书；可以从聊天的共同活动中继续共读。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActivitiesCard(
    role: RoleEntity,
    activities: List<DesktopActivityLink>,
    playSummary: PlaySummaryData?,
    latestChatId: String?,
    onOpenActivity: (RoleEntity, DesktopActivityLink) -> Unit,
    onOpenActivities: (RoleEntity, String) -> Unit
) {
    val size = LocalDesktopWidgetSize.current
    DesktopCard(title = "共同回忆", caption = "回到保存的聊天、阅读和活动记录") {
        when {
            activities.isEmpty() && playSummary?.error != null -> Text(
                "游戏与剧情记录读取失败：${playSummary.error}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
            )
            activities.isEmpty() && playSummary == null -> Text("正在读取共同活动记录…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            activities.isEmpty() -> Text("还没有共同活动记录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                activities.take(size.itemLimit).forEachIndexed { index, activity ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .clickable(role = Role.Button) {
                                onOpenActivity(role, activity)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(activityIcon(activity.kind), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(activity.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(activity.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(dateLabel(activity.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (activities.isNotEmpty() && playSummary?.error != null) {
            Text("游戏与剧情摘要读取失败：${playSummary.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (latestChatId != null) OutlinedButton(onClick = { onOpenActivities(role, latestChatId) }) { Text("打开共同活动") }
        else Text("先为这个角色创建一个聊天，就可以从聊天里发起共同活动。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun activityIcon(kind: CompanionActivityKind) = when (kind) {
    CompanionActivityKind.READING -> Icons.AutoMirrored.Filled.MenuBook
    CompanionActivityKind.AUDIO -> Icons.Default.Headphones
    CompanionActivityKind.VIDEO -> Icons.Default.Movie
    CompanionActivityKind.BILIBILI -> Icons.Default.OndemandVideo
    CompanionActivityKind.PLAY -> Icons.Default.SportsEsports
    CompanionActivityKind.HUB -> Icons.Default.Widgets
}

private fun activityStatus(state: String) = when (state) {
    "active" -> "进行中"
    "paused" -> "已暂停"
    "completed" -> "已结束"
    else -> error("Unknown shared activity state")
}

private fun mediaStatus(state: String) = when (state) {
    "playing" -> "播放中"
    "paused" -> "已暂停"
    "completed" -> "已结束"
    else -> error("Unknown media session state")
}

@Composable
private fun DesktopCard(title: String, caption: String, content: @Composable ColumnScope.() -> Unit) {
    val size = LocalDesktopWidgetSize.current
    Surface(shape = RoundedCornerShape((size.padding + 6.dp)), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(size.padding), verticalArrangement = Arrangement.spacedBy(size.spacing)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopLayoutEditor(
    layout: DesktopLayout,
    todayOptions: TodayOptions,
    onDismiss: () -> Unit,
    onPreview: (DesktopLayout, TodayOptions) -> Unit
) {
    var order by remember(layout) { mutableStateOf(layout.order) }
    val density = LocalDensity.current
    val reorderStep = with(density) { 112.dp.toPx() }
    var visible by remember(layout) { mutableStateOf(layout.visible) }
    var sizes by remember(layout) { mutableStateOf(layout.sizes) }
    var summaryOptions by remember(layout, todayOptions) { mutableStateOf(todayOptions) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑记录布局") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = adaptiveDialogContentMaxHeight(540.dp)).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("勾选显示状态，可用上下按钮排序；触屏也可长按拖动手柄。宽屏下紧凑卡片占半行，标准和舒展卡片占整行；窄屏保持单列，尺寸会调整间距和内容条数。")
                order.forEachIndexed { index, section ->
                    key(section.key) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            // Keep each checkbox and its visible label in one TalkBack toggle target.
                            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).toggleable(
                                    value = section in visible,
                                        role = Role.Checkbox,
                                        onValueChange = { checked -> visible = if (checked) visible + section else visible - section }
                                    ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = section in visible, onCheckedChange = null)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(section.title, style = MaterialTheme.typography.titleSmall)
                                        Text(section.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                IconButton(
                                    enabled = index > 0,
                                    onClick = { order = order.toMutableList().also { it.add(index - 1, it.removeAt(index)) } },
                                    modifier = Modifier.size(48.dp).semantics { contentDescription = "将${section.title}上移" }
                                ) { Icon(Icons.Default.ArrowUpward, contentDescription = null) }
                                IconButton(
                                    enabled = index < order.lastIndex,
                                    onClick = { order = order.toMutableList().also { it.add(index + 1, it.removeAt(index)) } },
                                    modifier = Modifier.size(48.dp).semantics { contentDescription = "将${section.title}下移" }
                                ) { Icon(Icons.Default.ArrowDownward, contentDescription = null) }
                            }
                            FlowRow(
                                Modifier.fillMaxWidth().padding(start = 56.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                var dragDistance by remember(section) { mutableFloatStateOf(0f) }
                                // TalkBack users reorder with the real up/down buttons above; exposing this drag-only handle as a button would announce an action it cannot activate.
                                Icon(
                                    Icons.Default.DragHandle,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp)
                                        .pointerInput(section, reorderStep) {
                                            detectDragGesturesAfterLongPress(
                                                onDragEnd = { dragDistance = 0f },
                                                onDragCancel = { dragDistance = 0f }
                                            ) { change, dragAmount ->
                                                change.consume()
                                                dragDistance += dragAmount.y
                                                val direction = when {
                                                    dragDistance >= reorderStep -> 1
                                                    dragDistance <= -reorderStep -> -1
                                                    else -> 0
                                                }
                                                if (direction != 0) {
                                                    val currentIndex = order.indexOf(section)
                                                    val targetIndex = (currentIndex + direction).coerceIn(0, order.lastIndex)
                                                    if (targetIndex != currentIndex) {
                                                        order = order.toMutableList().also { it.add(targetIndex, it.removeAt(currentIndex)) }
                                                        dragDistance -= direction * reorderStep
                                                    } else dragDistance = 0f
                                                }
                                            }
                                        }
                                )
                                DesktopWidgetSize.entries.forEach { size ->
                                    FilterChip(
                                        selected = sizes.getValue(section) == size,
                                        onClick = { sizes = sizes + (section to size) },
                                        label = { Text(size.label) }
                                    )
                                }
                            }
                        }
                    }
                }
                Text("今天摘要显示内容", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                TodayOptionRow("角色日程和纪念日", summaryOptions.schedule) { summaryOptions = summaryOptions.copy(schedule = it) }
                TodayOptionRow("未完成待办", summaryOptions.tasks) { summaryOptions = summaryOptions.copy(tasks = it) }
                HorizontalDivider()
                Text("预览顺序：${order.filter { it in visible }.joinToString(" · ") { it.title }.ifBlank { "记录页暂时没有卡片" }}", style = MaterialTheme.typography.bodySmall)
                Text("卡片尺寸：${order.filter { it in visible }.joinToString(" · ") { "${it.title} ${sizes.getValue(it).label}" }.ifBlank { "无" }}", style = MaterialTheme.typography.bodySmall)
                Text("布局只保存在这台设备，不包含在个人加密备份中。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    order = DesktopLayout.DEFAULT.order
                    visible = DesktopLayout.DEFAULT.visible
                    sizes = DesktopLayout.DEFAULT.sizes
                    summaryOptions = TodayOptions()
                }) { Text("恢复默认布局") }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = { Button(onClick = { onPreview(DesktopLayout(order, visible, sizes), summaryOptions) }) { Text("预览布局") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun TodayOptionRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun dateLabel(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
