package com.ai.assistance.operit.proactive

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import com.ai.assistance.operit.api.chat.ModelGenerationGate
import com.ai.assistance.operit.api.chat.RoomRequestStore
import com.ai.assistance.operit.api.chat.llmprovider.ChatStreamEvent
import com.ai.assistance.operit.api.chat.llmprovider.OpenAIProvider
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.ProactiveRepository
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.CredentialVault
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

internal fun Context.hasModelNetwork(): Boolean {
    val manager = requireNotNull(getSystemService(ConnectivityManager::class.java))
    val network = manager.activeNetwork ?: return false
    return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

internal class ProactiveEngine(
    private val context: Context,
    private val preferences: ProactivePreferences,
    private val surface: ContactSurface
) {
    private fun permitted(request: ProactiveRepository.Prepared): Boolean {
        val scope = request.snapshot.scope
        return preferences.enabled() && ProactiveScheduler.hasNotificationPermission(context) &&
            preferences.authorized(request.setting, request.snapshot.config) &&
            preferences.contact(scope) == request.options &&
            ProactiveRuntime.permits(surface, request.options, scope, request.snapshot.chatId)
    }

    suspend fun runOnce(db: AppDatabase) {
        if (!preferences.enabled() || !ProactiveScheduler.hasNotificationPermission(context) || !context.hasModelNetwork()) return
        val repository = ProactiveRepository(db)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        if (db.proactive().globalDayCount(ProactiveMessages.dayKey(now, zone)) >= preferences.dailyLimit()) return
        for (setting in db.proactive().enabledSettings()) {
            currentCoroutineContext().ensureActive()
            if (setting.nextEligibleAt > now) break // 查询已按下次可联系时间升序排列
            val scope = RoleAccessScope(setting.roleId, setting.spaceId)
            val options = preferences.contact(scope)
            if (!ProactiveRuntime.permits(surface, options, scope, setting.chatId) ||
                now < options.readyAt(setting, surface, null) ||
                ProactiveMessages.quiet(now, zone, setting.quietStartMinute, setting.quietEndMinute)) continue
            val owner = "proactive:${System.nanoTime()}"
            if (!ModelGenerationGate.acquire(owner)) return
            try {
                // 预留和获取占位结果之间不能丢失取消信号，否则会留下无法释放的待发记录。
                val prepared = try {
                    val core = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.ai.assistance.operit.data.model.CoreNotes(java.io.File(context.filesDir, "XingYu"))
                            .snapshot(scope, setting.chatId)
                    }
                    withContext(NonCancellable) {
                        repository.prepare(setting, preferences.dailyLimit(), now, zone, surface, options, core) { config ->
                            preferences.enabled() && preferences.authorized(setting, config) &&
                                ProactiveRuntime.permits(surface, options, scope, setting.chatId)
                        }
                    }
                } catch (e: ChatFailure) {
                    when (e.code) {
                        "PROACTIVE_LIMIT", "PROACTIVE_CONFIG", "PROACTIVE_DISABLED" -> continue
                        else -> throw e
                    }
                }
                ProactiveRuntime.bind(scope, setting.chatId, options)
                generate(db, repository, prepared)
                return
            } finally {
                ModelGenerationGate.release(owner)
            }
        }
    }

    private suspend fun generate(
        db: AppDatabase, repository: ProactiveRepository, prepared: ProactiveRepository.Prepared
    ) {
        val snapshot = prepared.snapshot
        val store = RoomRequestStore(db)
        val started = SystemClock.elapsedRealtime()
        fun elapsed() = SystemClock.elapsedRealtime() - started
        var first = -1L
        val content = StringBuilder()
        var sent = false
        val completedText: String
        suspend fun abort(state: MessageState, error: String) = withContext(NonCancellable) {
            if (sent) repository.finish(prepared, content.toString(), state, error, first, elapsed())
            else repository.discardBeforeNetwork(prepared)
        }
        try {
            currentCoroutineContext().ensureActive()
            if (!permitted(prepared)) throw CancellationException()
            store.update(snapshot, "", MessageState.WAITING, "", first, elapsed())
            val key = CredentialVault(context).read(snapshot.config.credentialRef, snapshot.config.endpoint)
            if (!repository.canStart(prepared, preferences.dailyLimit(), System.currentTimeMillis(), ZoneId.systemDefault()) ||
                !permitted(prepared) || !context.hasModelNetwork()) throw CancellationException()
            currentCoroutineContext().ensureActive()
            sent = true
            OpenAIProvider().sendEvents(snapshot, key).collect { event ->
                when (event) {
                    is ChatStreamEvent.Text -> {
                        // 自主计时的原始 JSON 即使在中途取消时也不能出现在聊天中。
                        if (first < 0) {
                            first = elapsed()
                            store.update(snapshot, "", MessageState.GENERATING, "", first, elapsed())
                        }
                        content.append(event.value)
                    }
                    is ChatStreamEvent.Reasoning, is ChatStreamEvent.RoundEnd -> Unit
                }
            }
            currentCoroutineContext().ensureActive()
            if (!permitted(prepared) || quiet(prepared.setting)) throw CancellationException()
            completedText = withContext(NonCancellable) {
                repository.finish(prepared, content.toString(), MessageState.COMPLETE, "", first, elapsed())
            }
        } catch (e: CancellationException) {
            abort(MessageState.CANCELLED, "")
            throw e
        } catch (e: ChatFailure) {
            abort(MessageState.FAILED, e.code)
            if (!sent) throw e
            return
        } catch (e: Exception) {
            abort(MessageState.FAILED, "STORAGE")
            throw e
        }
        // 通知失败不能再次结算已完成的请求。前台消息由当前 Room 观察者直接显示。
        if (surface == ContactSurface.BACKGROUND && permitted(prepared) && !quiet(prepared.setting)) {
            currentCoroutineContext().ensureActive()
            val row = prepared.request
            val portrait = if (preferences.showDetails()) db.dao().portrait(row.roleId, row.spaceId, "role").first()?.image else null
            if (!permitted(prepared)) return
            ProactiveScheduler.post(context, snapshot.role.name, completedText, portrait)
            if (db.proactive().markNotified(row.requestId, row.roleId, row.spaceId) != 1) {
                Log.e("Proactive", "未能记录主动消息的通知状态")
            }
        }
    }

    private fun quiet(setting: ProactiveRoleSetting) = ProactiveMessages.quiet(
        System.currentTimeMillis(), ZoneId.systemDefault(), setting.quietStartMinute, setting.quietEndMinute
    )
}
