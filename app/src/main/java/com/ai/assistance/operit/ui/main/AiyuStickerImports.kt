package com.ai.assistance.operit.ui.main

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.viewModelScope
import com.ai.assistance.operit.data.db.AiyuStickerImporter
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.AiyuFormat
import com.ai.assistance.operit.data.model.AiyuStickerPack
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.errorText
import com.ai.assistance.operit.data.security.AiyuStickerDocuments
import com.ai.assistance.operit.data.security.AiyuStickerPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 旋转时保留勾选和编辑结果，锁屏或切换角色时随预览一起释放，不写入可持久化的界面状态。
internal class AiyuStickerDraft(val preview: AiyuStickerPreview) {
    val names = mutableStateOf(preview.rows.associate { it.entry.fileName to it.entry.suggestedName })
    val selected = mutableStateOf(emptySet<String>())
    val query = mutableStateOf("")
    val groupIndex = mutableIntStateOf(-1)
    val onlySelected = mutableStateOf(false)
}

internal data class AiyuStickerPage(
    val scope: RoleAccessScope,
    val pack: AiyuStickerPack? = null,
    val reading: String? = null,
    val draft: AiyuStickerDraft? = null,
    val error: String? = null,
    val imported: Int = 0
)

internal class AiyuStickerImports(
    private val vm: CompanionViewModel,
    private val database: () -> AppDatabase,
    private val action: (suspend () -> Unit) -> Unit
) {
    private val documents = AiyuStickerDocuments(vm.getApplication<Application>().contentResolver)
    private val current = MutableStateFlow<AiyuStickerPage?>(null)
    val page = current.asStateFlow()
    private var reading: Job? = null
    private var picking: AiyuStickerPage? = null

    init {
        vm.viewModelScope.launch {
            combine(vm.state.map { it.scope }.distinctUntilChanged(), vm.privacy.state) { scope, privacy ->
                scope to privacy.canAccess
            }.collect { (scope, unlocked) ->
                if (picking?.scope != scope) picking = null
                if (!unlocked || current.value?.scope != scope) {
                    reading?.cancel()
                    current.value = null
                }
            }
        }
    }

    fun open(scope: RoleAccessScope) {
        if (vm.privacy.state.value.canAccess && vm.state.value.scope == scope) current.value = AiyuStickerPage(scope)
    }

    fun close() {
        reading?.cancel()
        current.value = null
        picking = null
    }

    fun pick(images: Boolean, launch: () -> Unit) {
        val source = current.value ?: return
        if (picking != null || source.reading != null || vm.state.value.working ||
            !vm.privacy.state.value.canAccess || vm.state.value.scope != source.scope) return
        // 选择器会触发隐私锁。仅保留这次请求的目标和匹配所需清单，不携带上一批预览或勾选。
        picking = AiyuStickerPage(source.scope, if (images) requireNotNull(source.pack) else null)
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            picking = null
            current.value = source.copy(error = "系统文件选择器不可用。")
        } catch (_: SecurityException) {
            picking = null
            current.value = source.copy(error = "系统未允许打开文件选择器。")
        }
    }

    fun result(uris: List<Uri>) {
        val target = picking ?: return
        picking = null
        if (uris.isEmpty()) return
        vm.receiveExternalResult {
            if (vm.state.value.scope != target.scope) return@receiveExternalResult
            val pack = target.pack
            current.value = target.copy(reading = if (pack == null) "正在读取表情清单" else "正在匹配文件名")
            reading = vm.viewModelScope.launch {
                try {
                    val permit = vm.privacy.permit()
                    val result = withContext(Dispatchers.IO) {
                        checkAccess(target.scope, permit)
                        if (pack == null) {
                            target.copy(pack = documents.manifest(uris.single()))
                        } else {
                            val preview = documents.preview(target.scope, pack, uris, { checkAccess(target.scope, permit) }) { n, total ->
                                vm.privacy.requirePermit(permit)
                                val active = current.value
                                if (active?.scope == target.scope && active.reading != null) {
                                    current.compareAndSet(active, active.copy(reading = "正在处理表情 $n / $total"))
                                }
                            }
                            target.copy(draft = AiyuStickerDraft(preview))
                        }
                    }
                    checkAccess(target.scope, permit)
                    current.value = result
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (vm.privacy.state.value.canAccess && vm.state.value.scope == target.scope) {
                        current.value = target.copy(error = error.messageForUser("所选文件读取失败，请确认是本机文件并重新选择。"))
                    }
                }
            }
        }
    }

    fun save(draft: AiyuStickerDraft) {
        val source = current.value ?: return
        if (draft !== source.draft || draft.preview.scope != source.scope || vm.state.value.working) return
        val chosen = draft.selected.value.associateWith { draft.names.value.getValue(it) }
        action {
            val permit = vm.privacy.permit()
            fun verify() {
                checkAccess(source.scope, permit)
                if (current.value?.draft !== draft) throw ChatFailure("ACCESS")
            }
            try {
                verify()
                val selected = draft.preview.selected(chosen, vm.state.value.stickerAssets)
                val stickers = documents.prepare(selected, ::verify)
                AiyuStickerImporter(database()).commit(source.scope, stickers, ::verify)
                current.compareAndSet(source, AiyuStickerPage(source.scope, imported = stickers.size))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                current.compareAndSet(source, source.copy(error = error.messageForUser("导入失败，本批未写入。请检查图片和可用存储空间。")))
            }
        }
    }

    private fun checkAccess(scope: RoleAccessScope, permit: Long) {
        vm.privacy.requirePermit(permit)
        if (vm.state.value.scope != scope) throw ChatFailure("ACCESS")
    }

    private fun Exception.messageForUser(problem: String): String = when (this) {
        is AiyuFormat -> reason
        is ChatFailure -> errorText(code)
        is SecurityException -> "所选文件已不可访问，请重新选择。"
        else -> problem
    }
}

private class LocalStickerImages : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal class AiyuStickerPicker(
    val imports: AiyuStickerImports,
    val manifest: () -> Unit,
    val pictures: () -> Unit
)

internal val LocalAiyuStickerPicker = staticCompositionLocalOf<AiyuStickerPicker> {
    error("未注册爱语表情包文件选择器")
}

// 在应用根部注册，隐私锁替换聊天页面或旋转屏幕时仍能收到系统返回的选择结果。
@Composable
internal fun rememberAiyuStickerPicker(imports: AiyuStickerImports): AiyuStickerPicker {
    val manifest = rememberLauncherForActivityResult(LocalImagePicker()) { imports.result(listOfNotNull(it)) }
    val pictures = rememberLauncherForActivityResult(LocalStickerImages(), imports::result)
    return remember(imports, manifest, pictures) {
        AiyuStickerPicker(imports,
            manifest = { imports.pick(false) { manifest.launch(arrayOf("*/*")) } },
            pictures = {
                imports.pick(true) { pictures.launch(arrayOf("image/jpeg", "image/png", "image/webp", "image/gif")) }
            }
        )
    }
}
