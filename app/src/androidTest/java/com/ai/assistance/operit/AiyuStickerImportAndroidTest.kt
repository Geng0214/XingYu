package com.ai.assistance.operit

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.ai.assistance.operit.data.db.AiyuStickerImporter
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.AiyuFormat
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.PromptSticker
import com.ai.assistance.operit.data.model.RoleAccessScope
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.StickerAssets
import com.ai.assistance.operit.data.security.AiyuStickerDocuments
import com.ai.assistance.operit.data.security.AiyuStickerRow
import com.ai.assistance.operit.data.security.LocalWallpaper
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiyuStickerImportAndroidTest {
    private val a = RoleEntity("a", "同名", "角色甲", spaceId = "space-a")
    private val b = RoleEntity("b", "同名", "角色乙", spaceId = "space-b")

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        bitmap.recycle()
        return output.toByteArray()
    }

    private suspend inline fun <reified E : Exception> rejected(block: suspend () -> Unit) {
        try {
            block()
            fail("应拒绝导入")
        } catch (error: Exception) {
            if (error !is E) throw error
        }
    }

    @Test fun previewOpensOnlyUnambiguousPickedDocumentsAndCommitsOnlyCheckedPixels() = runBlocking {
        fun uri(id: Int) = Uri.parse("content://stickers.test/doc/$id")
        val names = mutableMapOf(uri(0) to "custom_stickers.json", uri(1) to "a.png", uri(2) to "b.png",
            uri(3) to "c.png", uri(4) to "c.png", uri(5) to "other.png", uri(6) to "bad.png")
        val json = """[
            {"fileName":"a.png","description":"早安","group":"打招呼","path":"content://stickers.test/doc/88"},
            {"fileName":"b.png","description":"晚安"},
            {"fileName":"missing.png","description":"缺图"},
            {"fileName":"c.png","description":"同名冲突"},
            {"fileName":"bad.png","description":"损坏"}
        ]"""
        val content = mutableMapOf(uri(0) to json.toByteArray(), uri(1) to png(Color.RED),
            uri(2) to png(Color.BLUE), uri(6) to byteArrayOf(1, 2))
        val opened = mutableListOf<Uri>()
        val documents = AiyuStickerDocuments(names::getValue) { source ->
            opened.add(source)
            content.getValue(source).inputStream()
        }
        rejected<AiyuFormat> { documents.manifest(Uri.parse("file:///not-selected.json")) }
        rejected<AiyuFormat> { documents.manifest(uri(1)) }
        assertTrue(opened.isEmpty())
        val pack = documents.manifest(uri(0))
        val preview = documents.preview(a.scope(), pack, (6 downTo 1).map(::uri), {}, { _, _ -> })
        assertEquals(listOf(uri(0), uri(1), uri(2), uri(6)), opened)
        assertEquals(1, preview.unrelated)
        assertEquals(3, preview.rows.filterIsInstance<AiyuStickerRow.Unavailable>().size)
        assertEquals(listOf("【打招呼】早安", "晚安"), preview.pictures.map { it.entry.suggestedName })
        assertTrue(preview.pictures.all { maxOf(it.thumbnail.width, it.thumbnail.height) <= 96 })
        rejected<AiyuFormat> { preview.selected(mapOf("c.png" to "冲突"), emptyList()) }
        rejected<AiyuFormat> { preview.selected(mapOf("other.png" to "无关"), emptyList()) }
        val selected = preview.selected(mapOf("a.png" to " 自定名称 "), emptyList())
        opened.clear()
        val prepared = documents.prepare(selected) {}.single()
        assertEquals(listOf(uri(1)), opened)
        assertEquals("自定名称", prepared.displayName)
        assertEquals(preview.pictures.first().sha256, prepared.sha256)
        assertEquals("image/jpeg", prepared.mimeType)
        prepared.validate()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.dao().saveRole(a)
            AiyuStickerImporter(db).commit(preview.scope, listOf(prepared)) {}
            val saved = db.dao().stickerAssets(a.id, a.spaceId).first().single()
            assertEquals("自定名称", saved.displayName)
            assertArrayEquals(prepared.data, saved.data)
        } finally {
            db.close()
        }
        content[uri(1)] = png(Color.YELLOW)
        rejected<AiyuFormat> { documents.prepare(selected) {} }
        names[uri(1)] = "renamed.png"
        opened.clear()
        rejected<AiyuFormat> { documents.prepare(selected) {} }
        assertTrue(opened.isEmpty())
    }

    @Test fun transactionRechecksCapacityOwnershipAndRevocationWithoutPartialWrites() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.saveRole(a)
            dao.saveRole(b)
            val importer = AiyuStickerImporter(db)
            val image = LocalWallpaper.sticker(png(Color.MAGENTA).inputStream())
            image.bitmap.recycle()
            fun sticker(name: String) = PromptSticker(null, name, StickerAssets.MIME_TYPE,
                image.width, image.height, image.sha256, image.bytes)
            val pair = listOf(sticker("【打招呼】早安"), sticker("晚安"))
            rejected<ChatFailure> { importer.commit(RoleAccessScope(a.id, b.spaceId), pair) {} }
            rejected<IllegalArgumentException> { importer.commit(a.scope(), listOf(pair[0], pair[1].copy(sha256 = "坏摘要"))) {} }
            assertEquals(0, dao.stickerAssetCount(a.id, a.spaceId))
            var checks = 0
            rejected<ChatFailure> {
                importer.commit(a.scope(), pair) {
                    if (++checks == 3) throw ChatFailure("LOCKED")
                }
            }
            assertEquals(0, dao.stickerAssetCount(a.id, a.spaceId))
            importer.commit(a.scope(), pair) {}
            val saved = dao.stickerAssets(a.id, a.spaceId).first()
            assertEquals(pair.map { it.displayName }, saved.map { it.displayName })
            assertTrue(saved.all { it.roleId == a.id && it.spaceId == a.spaceId && !it.favorite })
            assertEquals(0, dao.stickerAssetCount(b.id, b.spaceId))
            rejected<AiyuFormat> { importer.commit(a.scope(), pair) {} }
            assertEquals(2, dao.stickerAssetCount(a.id, a.spaceId))
            importer.commit(b.scope(), pair) {}
            val remaining = StickerAssets.MAX_PER_ROLE - pair.size
            val more = List(remaining) { sticker("新表情 $it") }
            importer.commit(b.scope(), more.take(1)) {}
            rejected<AiyuFormat> { importer.commit(b.scope(), more.drop(1) + sticker("额外")) {} }
            assertEquals(3, dao.stickerAssetCount(b.id, b.spaceId))
            importer.commit(b.scope(), more.drop(1)) {}
            assertEquals(StickerAssets.MAX_PER_ROLE, dao.stickerAssetCount(b.id, b.spaceId))
            assertEquals(2, dao.stickerAssetCount(a.id, a.spaceId))
        } finally {
            db.close()
        }
    }
}
