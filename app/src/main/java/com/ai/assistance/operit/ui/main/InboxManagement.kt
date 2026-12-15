package com.ai.assistance.operit.ui.main

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ai.assistance.operit.BuildConfig
import com.ai.assistance.operit.R
import com.ai.assistance.operit.data.model.DiagnosticReport
import kotlinx.coroutines.launch

internal class InboxNavigation(
    val dock: @Composable () -> Unit,
    val activeThemeId: String?,
    val onOpenTheme: () -> Unit,
    val onApplyTheme: (BuiltinThemePlugin) -> Unit,
    val backdrop: CompanionBackdrop?,
    val onOpenDiagnostic: (DiagnosticReport) -> Unit,
    val appearancePlugins: List<AppearancePluginSpec>,
    val activeAppearanceId: String?,
    val onApplyAppearance: (AppearancePluginSpec) -> Unit,
    val onOpenPageTarget: (String) -> Unit
)

internal enum class ManagementPanel(val title: String) {
    MENU("应用管理"), MODELS("模型服务"), IMAGES("生图服务"), SPEECH("语音服务"),
    TOOLS("MCP 与工具"), MARKET("插件市场"), PAGES("页面插件"), APPEARANCE("外观插件"),
    THEMES("应用主题"), PROACTIVE("主动消息"), PET("悬浮桌宠"),
    CLIENT("本机客户端接入"), PERMISSIONS("权限中心"), ABOUT("关于星语"),
    NOTES("更新说明"), UPDATE("检查新版本"), TEAM("开发团队"), THANKS("特别鸣谢"),
    CONTACT("联系我们"), AGREEMENT("用户协议"), LICENSES("开源声明与许可")
}

internal val managementSections = linkedMapOf(
    "服务与扩展" to mapOf(
        ManagementPanel.MODELS to Icons.Default.Cloud,
        ManagementPanel.TOOLS to Icons.Default.Hub,
        ManagementPanel.MARKET to Icons.Default.Extension,
        ManagementPanel.PROACTIVE to Icons.Default.NotificationsActive,
        ManagementPanel.PET to Icons.Default.AccountCircle,
        ManagementPanel.CLIENT to Icons.Default.Link,
        ManagementPanel.PERMISSIONS to Icons.Default.Security
    ),
    "版本" to mapOf(
        ManagementPanel.NOTES to Icons.Default.Description,
        ManagementPanel.UPDATE to Icons.Default.Refresh
    ),
    "关于与帮助" to mapOf(
        ManagementPanel.ABOUT to Icons.Default.Info,
        ManagementPanel.TEAM to Icons.Default.Groups,
        ManagementPanel.THANKS to Icons.Default.FavoriteBorder,
        ManagementPanel.CONTACT to Icons.Default.Forum,
        ManagementPanel.AGREEMENT to Icons.Default.Description,
        ManagementPanel.LICENSES to Icons.Default.Description
    )
)

// 让第 1 页始终在第 0 页的物理左边，保持从聊天向右滑入的手势。
internal fun reverseInboxPages(direction: LayoutDirection) = direction == LayoutDirection.Ltr

internal class InboxDepth(page: Int, offset: Float, reducedMotion: Boolean) {
    // 越过中点时页码加一，偏移从 +0.5 变成 -0.5。两者相加让拖动和撤回连续。
    private val progress = if (reducedMotion) 0f else (page + offset).coerceIn(0f, 1f)
    val depth = progress * (2f - progress)
    val scale = 1f - 0.12f * depth
    // 抵消分页自带的大部分水平位移，后层只移动屏宽的 16%。
    val translationFraction = -0.84f * progress
    val edge = 4f * progress * (1f - progress)
}

@Composable
internal fun InboxPager(
    state: CompanionState,
    vm: CompanionViewModel,
    navigation: InboxNavigation,
    allowSwipe: Boolean,
    inbox: @Composable ColumnScope.(openManagement: () -> Unit) -> Unit
) {
    val pager = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val reducedMotion = scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    val colors = MaterialTheme.colorScheme
    // 只在绘制时读取连续进度，拖动无需重组会话列表或逐行重新测量文字。
    val frame by remember(pager, reducedMotion) {
        derivedStateOf { InboxDepth(pager.currentPage, pager.currentPageOffsetFraction, reducedMotion) }
    }
    val moveTo: (Int) -> Unit = { page ->
        scope.launch {
            if (reducedMotion) pager.scrollToPage(page) else pager.animateScrollToPage(page)
        }
    }
    // 只保存页面名。离开会话列表或隐私锁生效时，服务编辑器和本机接入随页面销毁。
    var path by rememberSaveable { mutableStateOf(arrayListOf(ManagementPanel.MENU)) }
    val current = path.last()
    val atMenu = current == ManagementPanel.MENU
    val back: () -> Unit = {
        if (path.size > 1) path = ArrayList(path.dropLast(1))
        else moveTo(0)
    }
    val open: (ManagementPanel) -> Unit = { target ->
        if (pager.settledPage == 1 && !pager.isScrollInProgress && path.last() == current) {
            path = ArrayList(path + target)
        }
    }
    BackHandler(pager.currentPage == 1, onBack = back)
    HorizontalPager(
        state = pager,
        modifier = Modifier.fillMaxSize().drawBehind {
            if (frame.depth > 0f) drawRect(colors.scrim, alpha = 0.28f * frame.depth)
        },
        reverseLayout = reverseInboxPages(LocalLayoutDirection.current),
        overscrollEffect = null,
        userScrollEnabled = allowSwipe && atMenu
    ) { page ->
        if (page == 0) {
            Column(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val motion = frame
                        translationX = size.width * motion.translationFraction
                        translationY = minOf(size.height * 0.032f, 28.dp.toPx()) * motion.depth
                        scaleX = motion.scale
                        scaleY = motion.scale
                        shape = RoundedCornerShape(24.dp * motion.depth)
                        clip = motion.depth > 0f
                    }
                    .drawWithContent {
                        if (navigation.backdrop == null) drawRect(colors.background)
                        drawContent()
                        if (frame.depth > 0f) drawRect(colors.scrim, alpha = 0.16f * frame.depth)
                    }
            ) {
                inbox {
                    if (allowSwipe && atMenu) moveTo(1)
                }
                navigation.dock()
            }
        } else {
            // 管理页盖在会话与底栏上方。进出时只有右边缘露出圆角和阴影，停稳后铺满窗口。
            Box(
                Modifier.fillMaxSize().zIndex(1f)
                    .graphicsLayer {
                        val edge = frame.edge
                        val radius = 26.dp * edge
                        shape = AbsoluteRoundedCornerShape(topRight = radius, bottomRight = radius)
                        clip = edge > 0f
                        shadowElevation = 18.dp.toPx() * edge
                    }
                    .background(colors.background)
            ) {
                navigation.backdrop?.let { CompanionGlassBackdrop(it, companionIsDark()) }
                ManagementPage(current, state, vm, navigation, open, back) { target ->
                    // 插件也能打开聊天首页，切换同一个底栏项不会自动复位横向分页。
                    scope.launch {
                        pager.scrollToPage(0)
                        path = arrayListOf(ManagementPanel.MENU)
                        navigation.onOpenPageTarget(target)
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagementPage(
    current: ManagementPanel,
    state: CompanionState,
    vm: CompanionViewModel,
    navigation: InboxNavigation,
    open: (ManagementPanel) -> Unit,
    back: () -> Unit,
    onOpenTarget: (String) -> Unit
) {
    val menuScroll = rememberScrollState()
    when (current) {
        ManagementPanel.MENU, ManagementPanel.CLIENT, ManagementPanel.PROACTIVE, ManagementPanel.PET -> {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                EditorHeader(ManagementPanel.MENU.title, back)
                Column(
                    Modifier.widthIn(max = 680.dp).fillMaxSize().verticalScroll(menuScroll)
                        .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                ) {
                    StarBanner("星语", subtitle = "版本 ${BuildConfig.VERSION_NAME}")
                    managementSections.forEach { (title, entries) ->
                        SectionTitle(title)
                        entries.forEach { (panel, icon) -> ManagementRow(icon, panel, open) }
                    }
                }
            }
            if (current == ManagementPanel.CLIENT) LocalClientPage(state, vm, back)
            if (current == ManagementPanel.PROACTIVE) ProactiveGlobalDialog(state, vm, back)
            if (current == ManagementPanel.PET) DesktopPetPage(state, vm, back)
        }
        ManagementPanel.MARKET -> Column(Modifier.fillMaxSize()) {
            EditorHeader(current.title, back)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                ManagementRow(Icons.Default.Palette, ManagementPanel.THEMES, open)
                ManagementRow(Icons.Default.AutoAwesome, ManagementPanel.APPEARANCE, open)
                ManagementRow(Icons.Default.Extension, ManagementPanel.PAGES, open)
            }
        }
        ManagementPanel.THEMES -> Column(Modifier.fillMaxSize()) {
            EditorHeader(current.title, back)
            ApplicationThemes(navigation.activeThemeId, navigation.onOpenTheme, navigation.onApplyTheme)
        }
        ManagementPanel.MODELS -> ServiceEditor(ServiceScreen.MODELS, state, vm, navigation.onOpenDiagnostic, back)
        ManagementPanel.IMAGES -> ImageGenerationSettingsPage(state, vm, back)
        ManagementPanel.SPEECH -> SpeechServiceSettingsPage(state, vm, back)
        ManagementPanel.TOOLS -> ExtensionPage(state, vm, back)
        ManagementPanel.PAGES -> PagePlugins(state, vm, onOpenTarget, back)
        ManagementPanel.APPEARANCE -> Column(Modifier.fillMaxSize()) {
            EditorHeader(current.title, back)
            AppearancePlugins(navigation.appearancePlugins, navigation.activeAppearanceId, navigation.onApplyAppearance)
        }
        ManagementPanel.PERMISSIONS -> PermissionCenterPage(
            state, vm, onBack = back,
            onManageConnections = { open(ManagementPanel.MODELS) },
            onManageImageGeneration = { open(ManagementPanel.IMAGES) },
            onManageSpeech = { open(ManagementPanel.SPEECH) },
            onManageExtensions = { open(ManagementPanel.TOOLS) }
        )
        ManagementPanel.UPDATE -> VersionCheckPage(current.title, back)
        ManagementPanel.ABOUT -> AppTextPage(current.title, "星语 ${BuildConfig.VERSION_NAME}\n\n基于 Operit 修改，采用 LGPL-3.0-only。\n\n源码与构建说明随安装包提供。完整许可见应用管理中的「开源声明与许可」。", back)
        ManagementPanel.NOTES -> AppTextPage(current.title, stringResource(R.string.xingyu_release_notes), back)
        ManagementPanel.TEAM -> AppTextPage(current.title, stringResource(R.string.xingyu_development_team), back)
        ManagementPanel.THANKS -> AppTextPage(current.title, stringResource(R.string.xingyu_acknowledgements), back)
        ManagementPanel.CONTACT -> AppTextPage(current.title, stringResource(R.string.xingyu_contact), back)
        ManagementPanel.AGREEMENT -> AppTextPage(current.title, stringResource(R.string.xingyu_user_agreement), back)
        ManagementPanel.LICENSES -> LicensePage(current.title, back)
    }
}

@Composable
private fun SectionTitle(title: String) {
    HorizontalDivider(Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(
        title, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun ManagementRow(icon: ImageVector, panel: ManagementPanel, open: (ManagementPanel) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open(panel) }
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ThemedIcon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(panel.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        ThemedIcon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PagePlugins(state: CompanionState, vm: CompanionViewModel, onOpenTarget: (String) -> Unit, back: () -> Unit) {
    var plugin by rememberSaveable { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize()) {
        PagePluginMarket(state, vm, onOpenPage = { plugin = it }, onBack = back)
        // 保留市场分类和详情，关闭全屏插件后仍能看到刚才浏览的页面。
        plugin?.let { id ->
            BackHandler { plugin = null }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                PagePluginScreen(id, state, vm, onOpenTarget, onBack = { plugin = null })
            }
        }
    }
}
