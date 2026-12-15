package com.ai.assistance.operit.api

import com.ai.assistance.operit.data.model.StrictJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject

internal sealed interface UpdateStatus {
    data object Unconfigured : UpdateStatus
    data object Checking : UpdateStatus
    data object Current : UpdateStatus
    data class Available(val name: String) : UpdateStatus
    data object Invalid : UpdateStatus
    data object Unreachable : UpdateStatus
}

/** 由用户手动发起。客户端与聊天、工具服务隔离，只读取公开版本号。 */
internal class AppUpdateCheck(client: () -> OkHttpClient = { OkHttpClient() }) {
    private val http by lazy {
        client().newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS).build()
    }

    suspend fun check(endpoint: String, installedCode: Int): UpdateStatus {
        if (endpoint.isBlank()) return UpdateStatus.Unconfigured
        val url = try {
            ServiceEndpoint.parse(endpoint)
        } catch (_: IllegalArgumentException) {
            return UpdateStatus.Invalid
        }
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.success(UpdateStatus.Unreachable))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (!it.isSuccessful) return@use UpdateStatus.Unreachable
                            val source = it.body?.source() ?: return@use UpdateStatus.Invalid
                            if (source.request(16 * 1024L + 1)) return@use UpdateStatus.Invalid
                            parse(source.readUtf8(), installedCode)
                        }
                    } catch (_: IOException) {
                        UpdateStatus.Unreachable
                    }
                    continuation.resumeWith(Result.success(result))
                }
            })
        }
    }

    private fun parse(text: String, installedCode: Int): UpdateStatus {
        try {
            StrictJson(text).validate()
            val json = JSONObject(text)
            val code = json.get("versionCode")
            val name = json.get("versionName")
            if (code !is Int || code <= 0 || name !is String || name.isBlank() ||
                name.length > 64 || name.any { it.isISOControl() }) return UpdateStatus.Invalid
            return if (code > installedCode) UpdateStatus.Available(name) else UpdateStatus.Current
        } catch (_: IllegalArgumentException) {
            return UpdateStatus.Invalid
        } catch (_: IllegalStateException) {
            // StrictJson 对未闭合的字符串使用 error，不能让截断响应终止网络回调。
            return UpdateStatus.Invalid
        } catch (_: JSONException) {
            return UpdateStatus.Invalid
        }
    }
}
