package com.ai.assistance.operit.proactive

import android.content.Context
import android.util.Log
import com.ai.assistance.operit.api.chat.ModelGenerationGate
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.security.CredentialVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

object ProactiveRuntime {
    private val database = AtomicReference<AppDatabase?>()
    private val running = Mutex()
    private val lock = Any()
    private var screenOwner: Any? = null
    @Volatile private var screen = ContactScreen()
    private var active: Active? = null

    private data class Active(
        val job: Job, val surface: ContactSurface, val scope: RoleAccessScope? = null,
        val chatId: String? = null, val stopOnExit: Boolean = false
    )

    // 和冷启动后台任务串行。前台用同一个 Room 实例，消息列表的观察者才能收到写入通知。
    suspend fun attach(db: AppDatabase, owner: CoroutineScope) {
        running.withLock {
            db.recoverInterruptedRequests()
            database.set(db)
            owner.coroutineContext.job.invokeOnCompletion { database.compareAndSet(db, null) }
        }
    }

    internal fun show(owner: Any, value: ContactScreen) = synchronized(lock) {
        screenOwner = owner
        updateScreen(value)
    }

    internal fun hide(owner: Any) = synchronized(lock) {
        if (screenOwner === owner) {
            screenOwner = null
            updateScreen(ContactScreen())
        }
    }

    private fun updateScreen(value: ContactScreen) {
        screen = value
        val request = active ?: return
        val leftChat = request.stopOnExit && (value.scope != request.scope || value.chatId != request.chatId)
        if (leftChat || !value.permits(request.surface)) request.job.cancel()
    }

    fun cancel(scope: RoleAccessScope? = null) {
        synchronized(lock) {
            active?.takeIf { scope == null || it.scope == null || it.scope == scope }?.job?.cancel()
        }
    }

    internal fun bind(scope: RoleAccessScope, chatId: String, options: ContactOptions) = synchronized(lock) {
        active = checkNotNull(active).copy(scope = scope, chatId = chatId, stopOnExit = options.stopOnExit)
    }

    internal fun permits(surface: ContactSurface, options: ContactOptions, scope: RoleAccessScope, chatId: String) =
        options.permits(surface, screen, scope, chatId)

    internal suspend fun checkContacts(context: Context, surface: ContactSurface) {
        val prefs = ProactivePreferences(context)
        if (!prefs.enabled() || !screen.permits(surface) || ModelGenerationGate.busy()) return
        if (!prefs.hasContacts(surface)) return
        if (!running.tryLock()) return
        try {
            val job = currentCoroutineContext().job
            synchronized(lock) {
                if (!screen.permits(surface)) return
                active = Active(job, surface)
            }
            val shared = database.get()
            val engine = ProactiveEngine(context, prefs, surface)
            if (shared != null) {
                engine.runOnce(shared)
            } else if (surface == ContactSurface.BACKGROUND) {
                // 系统可只启动 JobService。此时没有界面拥有数据库，也没有打开的私聊。
                val cold = AppDatabase.open(context, CredentialVault(context))
                try { engine.runOnce(cold) } finally { cold.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChatFailure) {
            Log.e("Proactive", "主动联系检查失败，错误码 ${e.code}")
        } catch (e: Exception) {
            Log.e("Proactive", "主动联系检查失败，异常类型 ${e.javaClass.simpleName}")
        } finally {
            synchronized(lock) { active = null }
            running.unlock()
        }
    }
}
