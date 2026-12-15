package com.ai.assistance.operit.proactive

import android.Manifest
import android.app.*
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.ai.assistance.operit.data.security.LocalWallpaper
import android.content.pm.PackageManager
import android.os.Build
import com.ai.assistance.operit.R
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.ui.main.MainActivity
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicReference

object ProactiveScheduler {
    private const val JOB_ID=0x434F4D50
    private const val PERIOD_MS = 15 * 60_000L
    private const val CHANNEL="local_proactive_messages"
    internal fun notificationChannelEnabled(context:Context):Boolean? {
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.O)return null
        val channel=requireNotNull(context.getSystemService(NotificationManager::class.java)).getNotificationChannel(CHANNEL)
        return channel?.importance?.let {it!=NotificationManager.IMPORTANCE_NONE}
    }
    fun sync(context:Context,enabled:Boolean) {
        val scheduler=requireNotNull(context.getSystemService(JobScheduler::class.java))
        if(!enabled){scheduler.cancel(JOB_ID);ProactiveRuntime.cancel();return}
        if (!ProactivePreferences(context).hasContacts(ContactSurface.BACKGROUND)) {
            scheduler.cancel(JOB_ID)
            return
        }
        // 打开应用和保存其他角色时不要重置已有周期，否则频繁进入应用会一直推迟检查。
        if (scheduler.getPendingJob(JOB_ID)?.intervalMillis == PERIOD_MS) return
        val info=JobInfo.Builder(JOB_ID,ComponentName(context,ProactiveJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true).setPersisted(true)
            .setPeriodic(PERIOD_MS).build()
        if(scheduler.schedule(info)!=JobScheduler.RESULT_SUCCESS)throw ChatFailure("STORAGE")
    }
    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return requireNotNull(context.getSystemService(NotificationManager::class.java)).areNotificationsEnabled() &&
            notificationChannelEnabled(context) != false
    }
    @Synchronized fun setDetails(context: Context, enabled: Boolean) {
        ProactivePreferences(context).setDetails(enabled)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        manager.cancel(JOB_ID + 1)
        if (!enabled) manager.cancel(JOB_ID)
    }

    private fun avatar(name: String, image: ByteArray?): Bitmap {
        if (image != null) return Bitmap.createScaledBitmap(LocalWallpaper.decode(image), 144, 144, true)
        val icon = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        canvas.drawColor(0xff485688.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 74f
        }
        canvas.drawText(name.substring(0, name.offsetByCodePoints(0, 1)), 72f, 72f - (paint.ascent() + paint.descent()) / 2, paint)
        return icon
    }

    @Synchronized internal fun post(context:Context, name:String, text:String, image:ByteArray?, preview:Boolean=false) {
        if(!hasNotificationPermission(context))throw ChatFailure("PROACTIVE_DISABLED")
        val manager=requireNotNull(context.getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"主动消息",NotificationManager.IMPORTANCE_DEFAULT).apply {
            description="角色主动联系时提示，锁屏详情由星语和系统通知设置控制。"
        })
        val open=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_xingyu_notification)
            .setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true).setContentIntent(open)
        if (ProactivePreferences(context).showDetails()) {
            builder.setVisibility(Notification.VISIBILITY_PUBLIC).setContentTitle(name)
                .setContentText(text).setLargeIcon(avatar(name, image))
                .setStyle(Notification.BigTextStyle().bigText(text))
        } else {
            builder.setContentTitle("星语有新消息").setContentText("解锁应用查看").setVisibility(Notification.VISIBILITY_SECRET)
        }
        manager.notify(if(preview)JOB_ID+1 else JOB_ID,builder.build())
    }
}

class ProactiveJobService : JobService() {
    private val task = AtomicReference<Job?>()

    override fun onStartJob(params: JobParameters): Boolean {
        val created = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
            ProactiveRuntime.checkContacts(applicationContext, ContactSurface.BACKGROUND)
        }
        if (!task.compareAndSet(null, created)) {
            created.cancel()
            return false
        }
        created.invokeOnCompletion {
            if (task.compareAndSet(created, null)) jobFinished(params, false)
        }
        created.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task.getAndSet(null)?.cancel()
        return false
    }
}
