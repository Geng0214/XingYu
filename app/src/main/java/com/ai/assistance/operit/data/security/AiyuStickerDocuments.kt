package com.ai.assistance.operit.data.security

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.ai.assistance.operit.data.model.AiyuFormat
import com.ai.assistance.operit.data.model.AiyuStickerEntry
import com.ai.assistance.operit.data.model.AiyuStickerKey
import com.ai.assistance.operit.data.model.AiyuStickerPack
import com.ai.assistance.operit.data.model.AiyuStickerSelection
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.PromptSticker
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.StickerAsset
import com.ai.assistance.operit.data.model.StickerAssets
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface AiyuStickerRow {
    val entry: AiyuStickerEntry

    data class Picture(
        override val entry: AiyuStickerEntry,
        val uri: Uri,
        val thumbnail: Bitmap,
        val sha256: String
    ) : AiyuStickerRow

    data class Unavailable(override val entry: AiyuStickerEntry, val reason: String) : AiyuStickerRow
}

internal class AiyuStickerPreview(
    val scope: RoleAccessScope,
    val rows: List<AiyuStickerRow>,
    val unrelated: Int
) {
    val pictures = rows.filterIsInstance<AiyuStickerRow.Picture>()

    fun selected(names: Map<String, String>, existing: List<StickerAsset>): List<Pair<AiyuStickerRow.Picture, String>> {
        val chosen = pictures.filter { it.entry.fileName in names }
        if (chosen.size != names.size) throw AiyuFormat("勾选项与本次预览不一致，请重新选择。")
        val items = chosen.map { it to names.getValue(it.entry.fileName).trim() }
        AiyuStickerSelection.validate(items.map { (picture, name) -> AiyuStickerKey(name, picture.sha256) }, existing, scope)
        return items
    }
}

private fun ContentResolver.stickerFileName(uri: Uri): String {
    val cursor = query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?: throw AiyuFormat("无法取得所选文件的名称。")
    return cursor.use {
        val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (column < 0 || !it.moveToFirst() || it.isNull(column)) throw AiyuFormat("所选文件缺少显示名称。")
        val name = it.getString(column)
        if (name.isBlank() || it.moveToNext()) throw AiyuFormat("未能确定所选文件的唯一名称。")
        name
    }
}

/** 只接收本次系统文件选择器授予的内容地址，清单没有提供读取地址的能力。 */
internal class AiyuStickerDocuments(
    private val displayName: (Uri) -> String,
    private val open: (Uri) -> InputStream?
) {
    constructor(resolver: ContentResolver) : this(resolver::stickerFileName, resolver::openInputStream)

    private fun nameOf(uri: Uri): String {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) {
            throw AiyuFormat("请通过系统文件选择器选择本机文件。")
        }
        return displayName(uri)
    }

    fun manifest(uri: Uri): AiyuStickerPack {
        if (nameOf(uri) != AiyuStickerPack.MANIFEST) throw AiyuFormat("请选择 custom_stickers.json 表情清单。")
        val input = open(uri) ?: throw AiyuFormat("无法打开表情清单，请重新选择。")
        return input.use { AiyuStickerPack.read(it) }
    }

    suspend fun preview(
        scope: RoleAccessScope,
        pack: AiyuStickerPack,
        uris: List<Uri>,
        checkAccess: () -> Unit,
        progress: (Int, Int) -> Unit
    ): AiyuStickerPreview {
        if (uris.size !in 1..AiyuStickerPack.MAX_FILES || uris.distinct().size != uris.size) {
            throw AiyuFormat("请一次选择 1～${AiyuStickerPack.MAX_FILES} 张不同的本机图片。")
        }
        val selected = uris.map { uri ->
            currentCoroutineContext().ensureActive()
            checkAccess()
            nameOf(uri) to uri
        }
        val matches = pack.match(selected)
        val rows = matches.rows.mapIndexed { index, (entry, files) ->
            currentCoroutineContext().ensureActive()
            checkAccess()
            progress(index + 1, matches.rows.size)
            when (files.size) {
                0 -> AiyuStickerRow.Unavailable(entry, "未选中同名图片")
                1 -> previewImage(entry, files.single())
                else -> AiyuStickerRow.Unavailable(entry, "选中了多张同名图片，请只选一张")
            }
        }
        return AiyuStickerPreview(scope, rows, matches.unrelated)
    }

    private fun image(uri: Uri): PreparedMessageImage {
        val stream = open(uri) ?: throw IOException()
        return stream.use(LocalWallpaper::sticker)
    }

    private fun previewImage(entry: AiyuStickerEntry, uri: Uri): AiyuStickerRow = try {
        val prepared = image(uri)
        // 数百张表情只保留小图和重编码摘要。确认后再逐张处理勾选项，避免整包原图常驻内存。
        val source = prepared.bitmap
        val edge = maxOf(source.width, source.height)
        val thumbnail = if (edge > 96) {
            try {
                Bitmap.createScaledBitmap(source, maxOf(1, source.width * 96 / edge),
                    maxOf(1, source.height * 96 / edge), true)
            } finally {
                source.recycle()
            }
        } else source
        AiyuStickerRow.Picture(entry, uri, thumbnail, prepared.sha256)
    } catch (_: ChatFailure) {
        AiyuStickerRow.Unavailable(entry, "图片无效或超出限制")
    } catch (_: IOException) {
        AiyuStickerRow.Unavailable(entry, "图片读取失败，请重新选择")
    } catch (_: SecurityException) {
        AiyuStickerRow.Unavailable(entry, "没有这张图片的读取权限")
    }

    suspend fun prepare(
        selected: List<Pair<AiyuStickerRow.Picture, String>>,
        checkAccess: () -> Unit
    ): List<PromptSticker> = selected.map { (picture, name) ->
        currentCoroutineContext().ensureActive()
        checkAccess()
        val fileName = picture.entry.fileName
        // 文件提供方可能在预览与确认之间替换内容，不允许把未预览的像素写入素材库。
        if (nameOf(picture.uri) != fileName) throw AiyuFormat("“$fileName”的名称已变化，请重新预览。")
        val image = try {
            image(picture.uri)
        } catch (_: ChatFailure) {
            throw AiyuFormat("“$fileName”无法解码，请重新预览。")
        }
        image.bitmap.recycle()
        if (image.sha256 != picture.sha256) throw AiyuFormat("“$fileName”的图片已变化，请重新预览。")
        PromptSticker(null, name, StickerAssets.MIME_TYPE, image.width, image.height, image.sha256, image.bytes)
    }
}
