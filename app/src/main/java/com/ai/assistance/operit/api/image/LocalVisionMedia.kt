package com.ai.assistance.operit.api.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.ai.assistance.operit.api.audio.AndroidMediaSource
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.LocalMusic
import com.ai.assistance.operit.data.model.MessageImages
import com.ai.assistance.operit.data.model.PromptImage
import com.ai.assistance.operit.data.security.LocalWallpaper
import com.ai.assistance.operit.data.security.PreparedMessageImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal class VisionPicture(val image: PreparedMessageImage, val positionMs: Long? = null) {
    fun prompt() = PromptImage(MessageImages.MIME_TYPE, image.width, image.height, image.sha256, image.bytes)
}

internal class VisionFrame(val picture: VisionPicture, val durationMs: Long)

internal object LocalVisionMedia {
    suspend fun photos(resolver: ContentResolver, uris: List<Uri>, checkAccess: () -> Unit): List<VisionPicture> =
        withContext(Dispatchers.IO) {
            if (uris.size !in 1..AuxiliaryVision.MAX_IMAGES) throw ChatFailure("VISION_COUNT")
            uris.map { uri ->
                currentCoroutineContext().ensureActive()
                checkAccess()
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw ChatFailure("IMAGE")
                val image = resolver.openInputStream(uri)?.use(LocalWallpaper::message) ?: throw ChatFailure("IMAGE")
                VisionPicture(image)
            }
        }

    // 一次选取只打开一个可随机读取的本机文件。拖动时复用已校验的源，结束读帧任务即释放。
    fun frames(
        resolver: ContentResolver,
        uri: Uri,
        positions: Flow<Long>,
        checkAccess: () -> Unit
    ): Flow<VisionFrame> = flow {
        checkAccess()
        val source = AndroidMediaSource.open(resolver, uri, "video")
        try {
            checkAccess()
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(source)
                fun metadata(key: Int) = reader.extractMetadata(key)?.toLongOrNull() ?: throw ChatFailure("MUSIC_FORMAT")
                if (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") {
                    throw ChatFailure("MUSIC_FORMAT")
                }
                val duration = metadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val width = metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val height = metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                if (duration !in 1..LocalMusic.MAX_DURATION_MS) throw ChatFailure("MUSIC_LIMIT")
                // getFrameAtTime 会先分配原尺寸位图，解码前限制单帧像素数。
                if (width !in 1..4096L || height !in 1..4096L || width * height > 4096L * 2160) {
                    throw ChatFailure("VISION_SIZE")
                }
                positions.collect { position ->
                    currentCoroutineContext().ensureActive()
                    checkAccess()
                    if (position !in 0 until duration) throw ChatFailure("INPUT")
                    val bitmap = reader.getFrameAtTime(position * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: throw ChatFailure("VISION_FRAME")
                    val bytes = try {
                        source.failure?.let { throw ChatFailure(it) }
                        currentCoroutineContext().ensureActive()
                        checkAccess()
                        encodeFrame(bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                    checkAccess()
                    // 原分辨率帧释放后再解码预览，避免多份大位图同时常驻。预览就是待发送的 JPEG。
                    val preview = LocalWallpaper.decode(bytes)
                    val prepared = PreparedMessageImage(bytes, preview, preview.width, preview.height, MessageImages.sha256(bytes))
                    emit(VisionFrame(VisionPicture(prepared, position), duration))
                }
            } finally {
                reader.release()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ChatFailure) {
            throw error
        } catch (_: RuntimeException) {
            throw ChatFailure("VISION_FRAME")
        } catch (_: OutOfMemoryError) {
            throw ChatFailure("VISION_SIZE")
        } finally {
            source.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun encodeFrame(frame: Bitmap): ByteArray {
        val edge = maxOf(frame.width, frame.height)
        val ratio = minOf(1f, MessageImages.MAX_EDGE.toFloat() / edge)
        val scaled = Bitmap.createScaledBitmap(
            frame, (frame.width * ratio).roundToInt().coerceAtLeast(1),
            (frame.height * ratio).roundToInt().coerceAtLeast(1), true
        )
        val encoded = ByteArrayOutputStream()
        try {
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 85, encoded)) throw ChatFailure("VISION_FRAME")
            if (encoded.size() !in 1..MessageImages.MAX_STORED) throw ChatFailure("VISION_BYTES")
            return encoded.toByteArray()
        } finally {
            if (scaled !== frame) scaled.recycle()
        }
    }
}
