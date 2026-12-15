package com.ai.assistance.operit.api.client

import com.ai.assistance.operit.data.security.PrivacyGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

internal const val REVIEW_SECONDS = 60

internal sealed interface ClientState {
    data object Starting : ClientState
    class Ready(val connection: LocalClientProtocol, val notice: String) : ClientState
    class Review(val plan: ClientPlan) : ClientState {
        // 每个按钮只持有自己那次请求的决定。超时后的点击无法放行新请求。
        private val decision = CompletableDeferred<Boolean>()
        private val claimed = AtomicBoolean()
        fun answer(allow: Boolean) { decision.complete(allow) }

        suspend fun awaitApproval() {
            if (!claimed.compareAndSet(false, true)) ClientError.DENIED.fail()
            try {
                val approved = withTimeoutOrNull(REVIEW_SECONDS * 1000L) { decision.await() }
                    ?: ClientError.EXPIRED.fail()
                if (!approved) ClientError.DENIED.fail()
            } finally {
                decision.cancel()
            }
        }
    }
    data object Generating : ClientState
    class Closed(val reason: String) : ClientState
}

/** 仅由串行 accept 循环使用，鉴权失败和占用中的连接同样计数。 */
internal class ClientRateLimit {
    private val arrivals = ArrayDeque<Long>()

    fun admit(nowNanos: Long): Boolean {
        while (arrivals.isNotEmpty() && nowNanos - arrivals.first() >= 60_000_000_000L) arrivals.removeFirst()
        if (arrivals.size >= 30) return false
        arrivals.addLast(nowNanos)
        return true
    }
}

private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

private fun Closeable.closeSocket() {
    try {
        close()
    } catch (_: IOException) {
        // 生命周期、断连和读写期限可能同时关闭同一连接，仍须释放其余资源。
    }
}

// 同时限制整次读写的时长，避免逐字节慢发或拒收响应的客户端长期占用唯一名额。
private suspend fun <T> Socket.timedIo(block: () -> T): T = coroutineScope {
    val timeout = launch {
        delay(5_000)
        closeSocket()
    }
    try {
        block()
    } finally {
        timeout.cancel()
    }
}

/** 一次显式点击对应一个实例。离页后永不重启，不注册 Android 服务或后台任务。 */
internal class LocalClientSession(
    val options: ClientOptions,
    private val models: LocalClientModels,
    private val privacy: PrivacyGate
) : Closeable {
    private val epoch = privacy.state.value.epoch
    private val lifetime = Job()
    private val scope = CoroutineScope(lifetime + Dispatchers.IO)
    private val mutable = MutableStateFlow<ClientState>(ClientState.Starting)
    val state = mutable.asStateFlow()
    private val lock = Any()
    private var listener: ServerSocket? = null
    private var peer: Socket? = null

    init {
        // 即使隐私锁未启用，退到后台也会失去本页的前台许可。上锁时不等待下一次重组。
        scope.launch(Dispatchers.Unconfined) {
            privacy.state.first { !it.canAccess || !it.foreground || it.epoch != epoch }
            close()
        }
        scope.launch {
            try {
                listen()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                stop("无法继续本机接入，请检查应用是否处于前台。")
            } finally {
                close()
            }
        }
    }

    override fun close() = stop("本机接入已关闭，临时密钥已失效。")

    private fun stop(reason: String) {
        val sockets = synchronized(lock) {
            if (mutable.value is ClientState.Closed) return
            mutable.value = ClientState.Closed(reason)
            listener to peer
        }
        lifetime.cancel()
        // 取消协程不能打断阻塞的 accept/read，必须同步关闭监听端和已接收端。
        sockets.first?.closeSocket()
        sockets.second?.closeSocket()
    }

    private fun publish(value: ClientState) = privacy.withForegroundPermit(epoch) {
        synchronized(lock) {
            if (mutable.value is ClientState.Closed) throw CancellationException()
            mutable.value = value
        }
    }

    private fun listen() {
        val server = privacy.withForegroundPermit(epoch) {
            synchronized(lock) {
                if (mutable.value is ClientState.Closed) throw CancellationException()
                ServerSocket(0, 1, loopback).also { listener = it }
            }
        }
        val protocol = LocalClientProtocol(server.localPort)
        val limit = ClientRateLimit()
        publish(ClientState.Ready(protocol, "等待本机客户端连接"))
        while (lifetime.isActive) {
            val socket = server.accept()
            if (socket.inetAddress != loopback) {
                socket.closeSocket()
                continue
            }
            val accepted = synchronized(lock) {
                if (mutable.value is ClientState.Closed || !limit.admit(System.nanoTime()) || peer != null) false
                else {
                    peer = socket
                    true
                }
            }
            if (!accepted) {
                try {
                    if (lifetime.isActive) ClientReply.error(ClientError.BUSY).write(socket.getOutputStream())
                } catch (_: IOException) {
                    // 对端可以随时断开，拒绝的连接不会占用请求协程。
                } finally {
                    socket.closeSocket()
                }
                continue
            }
            scope.launch {
                var notice = "客户端已断开"
                try {
                    notice = exchange(socket, protocol)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice = if (options.sync) "连接已中断，再次发送前请核对私聊记录。" else "本次连接已中断"
                } finally {
                    socket.closeSocket()
                    synchronized(lock) {
                        peer = null
                        if (mutable.value !is ClientState.Closed) mutable.value = ClientState.Ready(protocol, notice)
                    }
                }
            }
        }
    }

    private suspend fun exchange(socket: Socket, protocol: LocalClientProtocol): String = coroutineScope {
        val requestJob = coroutineContext.job
        fun checkAccess() {
            requestJob.ensureActive()
            privacy.withForegroundPermit(epoch) {
                lifetime.ensureActive()
                if (mutable.value is ClientState.Closed) throw CancellationException()
            }
        }
        val input = socket.getInputStream().buffered()
        var monitor: Job? = null
        var notice: String
        try {
            val reply = try {
                checkAccess()
                val request = socket.timedIo { protocol.read(input) }
                if (input.available() != 0) ClientError.BAD_REQUEST.fail()
                checkAccess()
                when (request) {
                    ClientRequest.Models -> {
                        notice = "已返回本机模型别名"
                        ClientReply.models()
                    }
                    is ClientRequest.Chat -> {
                        // 正文已经完整收取。此后任何输入、EOF 或断连都要取消待确认项和上游调用。
                        monitor = launch {
                            try {
                                input.read()
                            } catch (_: IOException) {
                                // 连接关闭后没有可交付回复的接收端。
                            }
                            if (isActive) requestJob.cancel()
                        }
                        val plan = models.prepare(options, request)
                        checkAccess()
                        val review = ClientState.Review(plan)
                        publish(review)
                        val result = models.generate(review, ::checkAccess) { publish(ClientState.Generating) }
                        notice = if (options.sync) "已回复并同步到私聊" else "已回复，未写入私聊"
                        ClientReply.completion(result, request.stream)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ClientFailure) {
                notice = failure.problem.hint
                ClientReply.error(failure.problem)
            } catch (_: Exception) {
                notice = ClientError.FAILED.hint
                ClientReply.error(ClientError.FAILED)
            }
            checkAccess()
            socket.timedIo { reply.write(socket.getOutputStream()) }
            notice
        } finally {
            monitor?.cancel()
            socket.closeSocket()
        }
    }
}
