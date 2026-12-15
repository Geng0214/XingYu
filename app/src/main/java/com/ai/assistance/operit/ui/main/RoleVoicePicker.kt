package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.api.audio.RoleSpeechVoice
import com.ai.assistance.operit.api.audio.RoleVoicePreferences
import com.ai.assistance.operit.api.audio.resolveRoleVoice
import com.ai.assistance.operit.api.audio.roleVoiceValue
import com.ai.assistance.operit.api.audio.validVoiceId
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.SpeechServiceConfig
import com.ai.assistance.operit.data.model.SpeechServices

internal class RoleVoicePickerState(
    val role: RoleEntity,
    val services: List<SpeechServiceConfig>,
    private val preferences: RoleVoicePreferences
) {
    private val scope = role.scope()
    private var saved by mutableStateOf(preferences.read(scope))
    val bound by derivedStateOf { saved?.let { resolveRoleVoice(scope, it, services) } }
    val hasBinding get() = saved != null
    var selected by mutableStateOf(bound?.service)
        private set
    var voiceId by mutableStateOf(bound?.voice.orEmpty())
    val choice: RoleSpeechVoice?
        get() {
            val service = selected ?: return null
            if (!validVoiceId(voiceId)) return null
            return RoleSpeechVoice(scope, service, voiceId)
        }

    fun choose(service: SpeechServiceConfig) {
        selected = service
        voiceId = service.voice
    }

    fun save() {
        val confirmed = requireNotNull(choice)
        preferences.save(confirmed)
        saved = roleVoiceValue(confirmed)
    }

    fun clear() {
        preferences.clear(scope)
        saved = null
        selected = null
        voiceId = ""
    }
}

@Composable
internal fun rememberRoleVoicePicker(role: RoleEntity, configs: List<SpeechServiceConfig>): RoleVoicePickerState {
    val context = LocalContext.current
    val services = remember(configs) { configs.filter { it.kind == SpeechServices.SYNTHESIS } }
    return remember(context, role, services) {
        RoleVoicePickerState(role, services, RoleVoicePreferences(context))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoleVoicePicker(picker: RoleVoicePickerState) {
    val bound = picker.bound
    val name = picker.role.name
    Text("$name 的专属音色", style = MaterialTheme.typography.titleSmall)
    if (bound != null) {
        Text("已保存 · ${bound.service.model} · ${bound.voice}", color = MaterialTheme.colorScheme.primary)
        if (picker.choice != bound) {
            TextButton(onClick = { picker.choose(bound.service); picker.voiceId = bound.voice }) {
                Text("选用已保存的音色")
            }
        }
    } else if (picker.hasBinding) {
        Text("原合成服务已变更或移除，请重新选择并保存。", color = MaterialTheme.colorScheme.error)
    }
    if (picker.services.isEmpty()) {
        Text("请先在语音服务中保存文字转语音配置。")
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            picker.services.forEach { service ->
                FilterChip(
                    selected = service == picker.selected,
                    onClick = { picker.choose(service) },
                    label = { Text("${service.name} · ${service.voice}") }
                )
            }
        }
        picker.selected?.let { service ->
            Text(service.endpoint, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = picker.voiceId,
                onValueChange = { if (it.length <= 100) picker.voiceId = it },
                label = { Text("音色标识") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = picker.choice == null,
                supportingText = { Text("填写该模型支持的音色标识，最多 100 个字符。服务原音色为 ${service.voice}。") }
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (picker.services.isNotEmpty()) {
            OutlinedButton(onClick = picker::save, enabled = picker.choice != null && picker.choice != bound) {
                Text("设为专属音色")
            }
        }
        if (picker.hasBinding) TextButton(onClick = picker::clear) { Text("解除绑定") }
    }
    Text(
        "专属音色仅保存在本机，供这个角色的消息朗读和语音通话使用。修改后需点「设为专属音色」才会记住。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoleVoiceSettings(state: CompanionState) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = state.roles.isNotEmpty() && !state.working) {
        Text("设置角色专属音色")
    }
    if (!open) return
    var scope by remember { mutableStateOf(state.scope) }
    val role = state.roles.singleOrNull { it.scope() == scope }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("角色专属音色") },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("选择要设置音色的角色")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.roles.forEach { item ->
                        FilterChip(item.scope() == scope, { scope = item.scope() }, label = { Text(item.name) })
                    }
                }
                if (role != null) RoleVoicePicker(rememberRoleVoicePicker(role, state.speechServiceConfigs))
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } }
    )
}
