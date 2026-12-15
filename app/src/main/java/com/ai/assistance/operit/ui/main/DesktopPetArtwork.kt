package com.ai.assistance.operit.ui.main

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer

internal enum class DesktopPetShape(val widthDp: Int, val heightDp: Int) {
    AVATAR(68, 68),
    ILLUSTRATION(88, 108)
}

internal class DesktopPetArtwork(val bitmap: Bitmap, val shape: DesktopPetShape)

internal val desktopPetImageTypes = setOf("image/png", "image/jpeg", "image/webp")
private const val MAX_FILE_BYTES = 8 * 1024 * 1024
private const val MAX_EDGE = 512

// 壁纸处理会把透明区域合成白底。立绘只解码一次静态像素，不保存文件、元数据或 URI。
internal suspend fun readDesktopPetArtwork(resolver: ContentResolver, uri: Uri): DesktopPetArtwork {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return requireNotNull(resolver.openInputStream(uri)).use { decodeDesktopPetArtwork(it) }
}

internal suspend fun decodeDesktopPetArtwork(input: InputStream): DesktopPetArtwork {
    val job = currentCoroutineContext()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        job.ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        require(count > 0 && output.size() + count <= MAX_FILE_BYTES)
        output.write(buffer, 0, count)
    }
    val bytes = output.toByteArray()
    try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val mime = requireNotNull(options.outMimeType)
        require(mime in desktopPetImageTypes)
        requireStaticPicture(bytes, mime)
        val width = options.outWidth
        val height = options.outHeight
        require(width in 1..16384 && height in 1..16384 && width.toLong() * height <= 40_000_000)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(width, height) > MAX_EDGE * options.inSampleSize) options.inSampleSize *= 2
        job.ensureActive()
        val decoded = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        val bitmap = if (mime == "image/jpeg") orientJpeg(bytes, decoded) else decoded
        return DesktopPetArtwork(bitmap, DesktopPetShape.ILLUSTRATION)
    } finally {
        bytes.fill(0)
    }
}

// BitmapFactory 会把动图当作单帧读取。检查容器的动画标记，避免预览与用户选择的内容不符。
private fun requireStaticPicture(bytes: ByteArray, mime: String) {
    val header = ByteBuffer.wrap(bytes)
    when (mime) {
        "image/webp" -> {
            // WebP 扩展头 VP8X 中的动画标志位。
            require(bytes.size > 20)
            if (header.getInt(12) == 0x56503858) require((bytes[20].toInt() and 2) == 0)
        }
        "image/png" -> {
            // APNG 的 acTL 必须出现在首个 IDAT 之前。按块长度前进，不搜索压缩像素里的字串。
            var offset = 8
            while (offset <= bytes.size - 12) {
                val length = header.getInt(offset)
                require(length in 0..(bytes.size - offset - 12))
                when (header.getInt(offset + 4)) {
                    0x6163544C -> throw IllegalArgumentException("请选择静态立绘")
                    0x49444154 -> return
                }
                offset += length + 12
            }
            throw IllegalArgumentException("图片缺少像素数据")
        }
    }
}

private fun orientJpeg(bytes: ByteArray, bitmap: Bitmap): Bitmap {
    val exif = ExifInterface(ByteArrayInputStream(bytes))
    val matrix = Matrix()
    when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
    }
    if (matrix.isIdentity) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}
