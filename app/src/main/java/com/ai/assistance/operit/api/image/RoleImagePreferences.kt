package com.ai.assistance.operit.api.image

import android.content.Context
import com.ai.assistance.operit.data.model.ImageGenerationConfig
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.TextMaterials

internal fun imageBinding(scope: RoleAccessScope, config: ImageGenerationConfig): String =
    TextMaterials.sha256(listOf(scope.roleId, scope.spaceId, config.id, config.version.toString(),
        config.endpoint, config.model, config.size).joinToString("") { "${it.length}:$it" })

internal class RoleImagePreferences(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("role-image-service", Context.MODE_PRIVATE)
    private fun key(scope: RoleAccessScope) = TextMaterials.sha256("${scope.roleId.length}:${scope.roleId}${scope.spaceId}")

    fun read(scope: RoleAccessScope): String? = store.getString(key(scope), null)
    fun save(scope: RoleAccessScope, config: ImageGenerationConfig) {
        store.edit().putString(key(scope), imageBinding(scope, config)).apply()
    }
    fun clear(scope: RoleAccessScope) {
        store.edit().remove(key(scope)).apply()
    }
}
