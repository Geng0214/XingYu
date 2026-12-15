package com.ai.assistance.operit.core.application

import android.app.Application
import com.ai.assistance.operit.api.chat.llmprovider.ModelUsage

// Background model access is scheduled only after the user enables proactive messages in the UI.
class OperitApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // 已移除自动合养。清掉系统保留的任务和本机授权，避免更新后仍持有旧授权信息。
        val oldPetAccess = "rain-pet-access"
        if (getSharedPreferences(oldPetAccess, MODE_PRIVATE).all.isNotEmpty()) {
            requireNotNull(getSystemService(android.app.job.JobScheduler::class.java)).cancel(0x50455443)
            deleteSharedPreferences(oldPetAccess)
        }
        ModelUsage.initialize(this)
    }
}
