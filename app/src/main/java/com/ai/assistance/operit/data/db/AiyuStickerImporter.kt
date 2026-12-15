package com.ai.assistance.operit.data.db

import androidx.room.withTransaction
import com.ai.assistance.operit.data.model.AiyuStickerKey
import com.ai.assistance.operit.data.model.AiyuStickerSelection
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.PromptSticker
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.StickerAsset
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

internal class AiyuStickerImporter(private val db: AppDatabase) {
    suspend fun commit(scope: RoleAccessScope, stickers: List<PromptSticker>, checkAccess: () -> Unit) {
        // 解码和文件访问已在事务外结束。在同一写事务中重新核对所属空间、容量和重复项。
        db.withTransaction {
            checkAccess()
            RoleRepository(db).requireRole(scope)
            val existing = db.dao().stickerAssets(scope.roleId, scope.spaceId).first()
            AiyuStickerSelection.validate(stickers.map { AiyuStickerKey(it.displayName, it.sha256) }, existing, scope)
            val now = System.currentTimeMillis()
            stickers.forEachIndexed { index, sticker ->
                currentCoroutineContext().ensureActive()
                checkAccess()
                if (sticker.sourceAssetId != null) throw ChatFailure("ACCESS")
                sticker.validate()
                // 素材库按创建时间倒序，批内保持清单顺序。文件名、原图、URI 都不进入数据库。
                db.dao().insertStickerAsset(StickerAsset(
                    id = UUID.randomUUID().toString(), roleId = scope.roleId, spaceId = scope.spaceId,
                    displayName = sticker.displayName, mimeType = sticker.mimeType, width = sticker.width,
                    height = sticker.height, sha256 = sticker.sha256, data = sticker.data, createdAt = now - index
                ))
            }
            currentCoroutineContext().ensureActive()
            checkAccess()
        }
    }
}
