package com.ai.assistance.operit.ui.main

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.security.PrivacyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalDesktopPet = staticCompositionLocalOf<DesktopPetSession> { error("缺少桌宠宿主") }

/** 和主界面同寿命，切换页面不撤窗。回到聊天时由宿主收起导航层并切换到聊天页。 */
@Composable
internal fun rememberDesktopPet(vm: CompanionViewModel, onOpenChat: () -> Unit): DesktopPetSession {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navigate by rememberUpdatedState(onOpenChat)
    val session = remember(context, vm) { DesktopPetSession(context, vm, scope) { navigate() } }
    DisposableEffect(session) { onDispose { session.close() } }
    return session
}

// 只取已有私聊的身份，不持有角色人设、聊天卡片或消息摘要。
internal fun CompanionState.desktopPetChatId(role: RoleAccessScope): String? {
    if (!ready || fatal || roles.none { it.scope() == role }) return null
    return inbox.singleOrNull { it.roleId == role.roleId && it.spaceId == role.spaceId }?.chatId
}

internal data class DesktopPetTarget(val role: RoleAccessScope, val chatId: String, val epoch: Long) {
    fun valid(privacy: PrivacyState, state: CompanionState) =
        privacy.canAccess && privacy.epoch == epoch && state.desktopPetChatId(role) == chatId
}

internal class DesktopPetSession(
    private val context: Context,
    private val vm: CompanionViewModel,
    private val scope: CoroutineScope,
    private val navigate: () -> Unit
) {
    var active by mutableStateOf<DesktopPetTarget?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var window: DesktopPetWindow? = null
    private var observers: Job? = null
    private var opening: Job? = null
    private var watchingScreen = false
    private var watchingPermission = false
    private val ops by lazy { requireNotNull(context.getSystemService(AppOpsManager::class.java)) }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) close()
        }
    }
    private val permissionChanged = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch(Dispatchers.Main.immediate) {
            if (active != null && !Settings.canDrawOverlays(context)) close()
        }
    }

    private fun screenOpen() = requireNotNull(context.getSystemService(PowerManager::class.java)).isInteractive &&
        !requireNotNull(context.getSystemService(KeyguardManager::class.java)).isKeyguardLocked

    private fun allowed(target: DesktopPetTarget) = target.valid(vm.privacy.state.value, vm.state.value) &&
        screenOpen() && Settings.canDrawOverlays(context)

    fun show(target: DesktopPetTarget, artwork: DesktopPetArtwork) {
        if (active != null) return
        error = null
        try {
            vm.privacy.withForegroundPermit(target.epoch) {
                if (!allowed(target)) {
                    error = "请确认角色私聊仍在，并检查星语的悬浮窗权限。"
                    return@withForegroundPermit
                }
                ContextCompat.registerReceiver(context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
                watchingScreen = true
                ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permissionChanged)
                watchingPermission = true
                val pet = DesktopPetWindow(context, artwork, ::openChat, ::close, ::windowFailed)
                window = pet
                pet.show()
                active = target
                observe(target, artwork)
            }
        } catch (_: ChatFailure) {
            close()
        } catch (_: SecurityException) {
            windowFailed()
        } catch (_: WindowManager.BadTokenException) {
            windowFailed()
        } catch (_: WindowManager.InvalidDisplayException) {
            windowFailed()
        }
    }

    private fun observe(target: DesktopPetTarget, artwork: DesktopPetArtwork) {
        // onStop 后界面重组可能暂停。直接订阅隐私门和身份变更，不能等页面恢复才撤窗。
        val job = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            launch {
                vm.privacy.state.collect { if (!allowed(target)) close() }
            }
            launch {
                vm.state.collect { if (it.desktopPetChatId(target.role) != target.chatId) close() }
            }
            if (artwork.shape == DesktopPetShape.AVATAR) launch {
                try {
                    vm.portrait(target.role, "role").collect { current ->
                        if (current == null || !artwork.bitmap.sameAs(current)) close()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    close()
                }
            }
        }
        observers = job
        job.start()
    }

    private fun openChat() {
        val target = active ?: return
        if (!allowed(target)) { close(); return }
        if (opening?.isActive == true) return
        opening = scope.launch(Dispatchers.Main.immediate) {
            try {
                if (!vm.privacy.state.value.foreground) {
                    // Intent 不携带角色、会话或令牌。仅本次点按能在原宿主恢复后触发导航。
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    ))
                    val resumed = withTimeoutOrNull(5_000) { vm.privacy.state.first { it.foreground } }
                    if (resumed == null) {
                        error = "星语未能回到前台，本次点按已取消。"
                        return@launch
                    }
                }
                if (active !== target || !allowed(target)) { close(); return@launch }
                vm.privacy.withForegroundPermit(target.epoch) {
                    val state = vm.state.value
                    if (state.groupEditor != null) vm.closeGroupEditor()
                    if (state.scope != target.role || state.chatId != target.chatId) {
                        vm.selectChat(target.role, target.chatId)
                    }
                    error = null
                    navigate()
                }
            } catch (_: ChatFailure) {
                close()
            } catch (_: ActivityNotFoundException) {
                error = "无法打开星语，请检查应用状态。"
            } catch (_: SecurityException) {
                error = "系统未允许从悬浮窗打开星语。"
            }
        }
    }

    private fun windowFailed() {
        close()
        error = "系统无法显示桌宠，请检查悬浮窗权限和当前屏幕。"
    }

    fun close() {
        active = null
        error = null
        opening?.cancel()
        opening = null
        observers?.cancel()
        observers = null
        val pet = window
        window = null
        try {
            pet?.dismiss()
        } catch (_: IllegalArgumentException) {
            error = "桌宠窗口已被系统移除。"
        } finally {
            if (watchingPermission) {
                ops.stopWatchingMode(permissionChanged)
                watchingPermission = false
            }
            if (watchingScreen) {
                context.unregisterReceiver(screenOff)
                watchingScreen = false
            }
        }
    }
}
