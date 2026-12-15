package com.ai.assistance.operit.proactive

import android.content.Context
import com.ai.assistance.operit.data.model.ModelConfigData
import com.ai.assistance.operit.data.model.ProactiveRoleSetting
import com.ai.assistance.operit.data.model.RoleAccessScope
import java.security.MessageDigest

/** 本机授权独立于备份。键不包含角色名、对话标题、模型地址、密钥或聊天内容。 */
class ProactivePreferences(context: Context) {
    private val values = context.applicationContext.getSharedPreferences("proactive-control", Context.MODE_PRIVATE)

    fun enabled() = values.getBoolean("master-enabled", false)
    fun showDetails() = values.getBoolean("lockscreen-details", false)
    fun setDetails(enabled: Boolean) {
        values.edit().putBoolean("lockscreen-details", enabled).apply()
    }
    fun dailyLimit() = values.getInt("global-daily-limit", 3).also { require(it in 1..10) }

    fun set(enabled: Boolean, dailyLimit: Int) {
        require(dailyLimit in 1..10)
        values.edit().putBoolean("master-enabled", enabled).putInt("global-daily-limit", dailyLimit).apply()
        if (!enabled) ProactiveRuntime.cancel()
    }

    fun timeAwarenessEnabled(scope: RoleAccessScope) = values.getBoolean("${key(scope)}.time", false)

    fun setTimeAwareness(scope: RoleAccessScope, enabled: Boolean) {
        values.edit().putBoolean("${key(scope)}.time", enabled).apply()
    }

    internal fun contact(scope: RoleAccessScope): ContactOptions {
        val prefix = key(scope)
        val defaults = ContactOptions()
        return ContactOptions(
            foreground = values.getBoolean("$prefix.foreground", false),
            background = values.getBoolean("$prefix.background", false),
            stopOnExit = values.getBoolean("$prefix.stopOnExit", false),
            roleChooses = values.getBoolean("$prefix.roleChooses", false),
            foregroundIdleMinutes = values.getInt("$prefix.foregroundIdle", defaults.foregroundIdleMinutes),
            backgroundIdleMinutes = values.getInt("$prefix.backgroundIdle", defaults.backgroundIdleMinutes)
        )
    }

    internal fun saveContact(
        scope: RoleAccessScope, enabled: Boolean, chatId: String, config: ModelConfigData, options: ContactOptions
    ) {
        require(!enabled || options.foreground || options.background)
        val prefix = key(scope)
        val edit = values.edit()
            .putBoolean("$prefix.foreground", options.foreground)
            .putBoolean("$prefix.background", options.background)
            .putBoolean("$prefix.stopOnExit", options.stopOnExit)
            .putBoolean("$prefix.roleChooses", options.roleChooses)
            .putInt("$prefix.foregroundIdle", options.foregroundIdleMinutes)
            .putInt("$prefix.backgroundIdle", options.backgroundIdleMinutes)
        if (enabled) edit.putString("$prefix.destination", destination(chatId, config))
        else edit.remove("$prefix.destination")
        edit.apply()
        ProactiveRuntime.cancel(scope)
    }

    internal fun hasContacts(surface: ContactSurface): Boolean {
        val suffix = when (surface) {
            ContactSurface.FOREGROUND -> ".foreground"
            ContactSurface.BACKGROUND -> ".background"
        }
        val saved = values.all
        return saved.any { (key, value) ->
            value == true && key.endsWith(suffix) && saved.containsKey(key.removeSuffix(suffix) + ".destination")
        }
    }

    // 服务编辑会增加版本号。原来同意的地址不能给同一 ID 下的新服务授权。
    internal fun authorized(setting: ProactiveRoleSetting, config: ModelConfigData): Boolean {
        if (!setting.enabled || setting.configId != config.id) return false
        val prefix = key(RoleAccessScope(setting.roleId, setting.spaceId))
        return values.getString("$prefix.destination", null) == destination(setting.chatId, config)
    }

    fun clearContact(scope: RoleAccessScope) {
        val prefix = key(scope)
        val editor = values.edit()
        values.all.keys.filter { it.startsWith("$prefix.") && it != "$prefix.time" }.forEach { editor.remove(it) }
        editor.apply()
        ProactiveRuntime.cancel(scope)
    }

    fun clearRole(scope: RoleAccessScope) {
        clearContact(scope)
        values.edit().remove("${key(scope)}.time").apply()
    }

    private fun key(scope: RoleAccessScope) = fingerprint(scope.roleId, scope.spaceId)

    private fun destination(chatId: String, config: ModelConfigData) =
        fingerprint(chatId, config.id, config.version.toString(), config.endpoint, config.model)

    private fun fingerprint(vararg fields: String): String {
        val bytes = fields.joinToString("") { "${it.length}:$it" }.toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
