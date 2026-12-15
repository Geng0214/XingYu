package com.ai.assistance.operit.api.image

import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.TextMaterials
import com.ai.assistance.operit.data.security.LocalWallpaper
import com.ai.assistance.operit.data.security.PreparedMessageImage
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** 仅接收用户在私聊弹窗中确认的公开图片直链。独立的连接不附带模型服务或浏览器凭据。 */
internal object PublicImageSource {
    private val formats = setOf("image/jpeg", "image/png", "image/webp")
    private val domain = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
    private val localSuffixes = setOf(".local", ".localhost", ".internal", ".home.arpa", ".lan", ".onion")

    fun parse(text: String): HttpUrl? {
        if (text.length > TextMaterials.MAX_URL || text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        if (!text.startsWith("https://", ignoreCase = true) || '@' in text.drop(8).substringBefore('/')) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.fragment != null || !domain.matches(url.host) || localSuffixes.any(url.host::endsWith)) return null
        return url
    }

    internal fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address.map { it.toInt() and 255 }
        val (a, b, c) = bytes
        return when (bytes.size) {
            4 -> a in 1..223 && !(a == 100 && b in 64..127) &&
                !(a == 192 && (b == 0 || b == 88 && c == 99)) &&
                !(a == 198 && (b in 18..19 || b == 51 && c == 100)) &&
                !(a == 203 && b == 0 && c == 113)
            16 -> a in 0x20..0x3f && !(a == 0x20 && b == 0x02) &&
                !(a == 0x20 && b == 0x01 && (c == 0 || c == 1 || c == 0x0d && bytes[3] == 0xb8)) &&
                !(a == 0x3f && b == 0xff && c < 0x10)
            else -> false
        }
    }

    // 校验用于实际连接的同一批地址，避免校验与连接分别解析出不同目标。
    internal class PublicDns(private val resolver: Dns) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val answers = resolver.lookup(hostname)
            if (answers.isEmpty() || !answers.all(::publicAddress)) throw UnknownHostException()
            return answers
        }
    }

    private val client by lazy {
        OkHttpClient.Builder().dns(PublicDns(Dns.SYSTEM)).proxy(Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(25, TimeUnit.SECONDS).build()
    }

    suspend fun prepare(text: String): PreparedMessageImage {
        val url = parse(text) ?: throw ChatFailure("IMAGE_LINK_URL")
        val request = Request.Builder().url(url).header("Accept", formats.joinToString(", ")).build()
        return suspendCancellableCoroutine { pending ->
            val call = client.newCall(request)
            pending.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    pending.resumeWithException(ChatFailure(when (e) {
                        is UnknownHostException -> "IMAGE_LINK_URL"
                        is SocketTimeoutException -> "TIMEOUT"
                        else -> "NETWORK"
                    }))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val picture = response.use {
                            if (it.code in 300..399) throw ChatFailure("LINK_REDIRECT")
                            if (it.code != 200) throw ChatFailure("LINK_HTTP")
                            val body = it.body ?: throw ChatFailure("IMAGE")
                            val type = body.contentType() ?: throw ChatFailure("IMAGE")
                            if ("${type.type}/${type.subtype}" !in formats || body.contentLength() > LocalWallpaper.MAX_INPUT)
                                throw ChatFailure("IMAGE")
                            // 文件流和未知长度响应也会在解码前由同一图片读取器限长。
                            LocalWallpaper.message(body.byteStream())
                        }
                        pending.resume(picture)
                    } catch (e: ChatFailure) {
                        pending.resumeWithException(e)
                    } catch (_: IOException) {
                        pending.resumeWithException(ChatFailure("NETWORK"))
                    } catch (_: Exception) {
                        pending.resumeWithException(ChatFailure("IMAGE"))
                    }
                }
            })
        }
    }
}
