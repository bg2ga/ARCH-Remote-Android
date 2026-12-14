package com.yunsmall.usbipdcpp

import android.util.Log
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

/**
 * 手机主动连接 ARCH 中继。控制连接只传 open/hello；USB/IP 的每个 TCP 连接
 * 由 94 通知手机另开一条数据 WebSocket，从而无需手机侧公网 IP。
 */
class UsbTunnelClient(
    private val config: RelayConfig,
    private val clientId: String,
    private val localUsbPort: Int,
    private val onState: (RelayState) -> Unit,
    private val onLog: (String) -> Unit
) {
    companion object {
        private const val TAG = "UsbTunnelClient"
        private const val SPKI_SHA256 = "03a5f3c63da49c1cf015dbbcad60b66b0dbf63c8e3827fa759a8d99c7ddf5d8d"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val streams = ConcurrentHashMap<String, DataStream>()
    private val reconnectScheduled = AtomicBoolean(false)
    private var reconnectAttempt = 0
    private var activeClientId = clientId
    private var controlSocket: WebSocket? = null
    private var lastBoundCount = 0
    private var lastDevices: String = ""
    @Volatile private var relayToken: String = config.token

    private val callsign = config.callsign.trim().ifBlank { clientId }
    private val normalizedHost = config.host.trim().removePrefix("wss://").removePrefix("ws://").substringBefore("/").trimEnd('.')
    private val endpoint = "wss://${normalizedHost}:${config.port}"

    private val httpClient: OkHttpClient by lazy { buildPinnedClient() }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        onState(
            RelayState(
                phase = RelayPhase.CONNECTING,
                endpoint = endpoint,
                callsign = callsign,
                clientId = clientId,
                message = "正在建立安全连接…"
            )
        )
        onLog("中继目标 $endpoint")
        connectControl("首次连接")
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        controlSocket?.cancel()
        controlSocket = null
        streams.values.forEach { it.close() }
        streams.clear()
        scope.cancel()
        onState(
            RelayState(
                phase = RelayPhase.STOPPED,
                endpoint = endpoint,
                callsign = callsign,
                clientId = clientId,
                message = "中继连接已断开"
            )
        )
        onLog("中继连接已断开")
    }

    fun updateBoundDevices(boundCount: Int, devices: String) {
        lastBoundCount = boundCount
        lastDevices = devices
        sendStatus()
    }

    private fun sendStatus() {
        if (!running.get()) return
        val ws = controlSocket ?: return
        val payload = JSONObject()
            .put("type", "status")
            .put("bound_devices", lastBoundCount)
            .put("devices", lastDevices)
            .put("app", "ARCH-USB")
            .put("version", BuildConfig.VERSION_NAME)
            .put("name", callsign)
        ws.send(payload.toString())
    }

    private fun connectControl(reason: String) {
        if (!running.get()) return
        reconnectScheduled.set(false)
        onLog("连接中继：$reason")
        val url = "${endpoint}/arch-usb/control"
        val request = Request.Builder().url(url).header("Authorization", "Bearer $relayToken").build()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!running.get()) {
                    webSocket.close(1000, "stopped")
                    return
                }
                controlSocket = webSocket
                onLog("TLS 通道已建立，等待服务器确认")
                onState(
                    RelayState(
                        phase = RelayPhase.CONNECTING,
                        endpoint = endpoint,
                        callsign = callsign,
                        clientId = clientId,
                        message = "TLS 已连接，等待中继确认…",
                        activeStreams = streams.size
                    )
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "hello" -> {
                            if (!json.optBoolean("ok", false)) {
                                fail("服务器拒绝连接")
                                return
                            }
                            reconnectAttempt = 0
                            activeClientId = json.optString("client_id", "").ifBlank { clientId }
                            onState(
                                RelayState(
                                    phase = RelayPhase.CONNECTED,
                                    endpoint = endpoint,
                                    callsign = callsign,
                                    clientId = activeClientId,
                                    message = "安全连接已建立，等待设备访问",
                                    activeStreams = streams.size,
                                    connectedSince = System.currentTimeMillis()
                                )
                            )
                            onLog("ARCH 中继连接成功")
                            sendStatus()
                        }
                        "open" -> {
                            val streamId = json.optString("stream_id")
                            val dataToken = json.optString("data_token")
                            if (streamId.isNotBlank() && dataToken.isNotBlank()) {
                                openDataStream(streamId, dataToken)
                            }
                        }
                        "pong" -> Unit
                    }
                } catch (e: Exception) {
                    onLog("中继消息解析失败：${e.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (controlSocket === webSocket) controlSocket = null
                if (running.get()) {
                    if (response?.code == 401) refreshRelayToken()
                    onLog("中继连接失败：${t.message ?: t.javaClass.simpleName}")
                    scheduleReconnect(t.message ?: "网络错误")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (controlSocket === webSocket) controlSocket = null
                if (running.get()) {
                    if (code == 4401 || code == 4003) refreshRelayToken()
                    onLog("中继连接关闭：$code ${reason}")
                    scheduleReconnect(if (reason.isBlank()) "连接关闭" else reason)
                }
            }
        }
        controlSocket = httpClient.newWebSocket(request, listener)
    }

    private fun refreshRelayToken(): Boolean {
        val next = RelayTokenProvider.refresh() ?: return false
        if (next == relayToken) return false
        relayToken = next
        onLog("已刷新 USB 共享授权票据")
        return true
    }

    private fun scheduleReconnect(reason: String) {
        if (!running.get()) return
        if (!reconnectScheduled.compareAndSet(false, true)) return
        val waitSeconds = when (++reconnectAttempt) {
            1 -> 2L
            2 -> 5L
            3 -> 10L
            4 -> 20L
            else -> 30L
        }
        onState(
            RelayState(
                phase = RelayPhase.RECONNECTING,
                endpoint = endpoint,
                callsign = callsign,
                clientId = clientId,
                message = "连接中断，${waitSeconds} 秒后重试：$reason",
                activeStreams = streams.size
            )
        )
        scope.launch {
            delay(waitSeconds * 1000L)
            if (running.get()) connectControl("自动重连")
        }
    }

    private fun openDataStream(streamId: String, dataToken: String) {
        val stream = DataStream(streamId)
        if (streams.putIfAbsent(streamId, stream) != null) return
        publishActiveStreams()
        onLog("服务器请求 USB/IP 数据流 $streamId")
        val url = "${endpoint}/arch-usb/data?client_id=${enc(activeClientId)}&stream_id=${enc(streamId)}&data_token=${enc(dataToken)}"
        val request = Request.Builder().url(url).build()
        stream.webSocket = httpClient.newWebSocket(request, stream.listener)
    }

    private fun publishActiveStreams() {
        val count = streams.size
        onState(
            RelayState(
                phase = RelayPhase.CONNECTED,
                endpoint = endpoint,
                callsign = callsign,
                clientId = clientId,
                message = if (count > 0) "正在使用 $count 个连接" else "安全连接已建立，等待设备访问",
                activeStreams = count,
                connectedSince = 0L
            )
        )
    }

    private fun fail(message: String) {
        onLog(message)
        onState(
            RelayState(
                phase = RelayPhase.ERROR,
                endpoint = endpoint,
                callsign = callsign,
                clientId = clientId,
                message = message,
                activeStreams = streams.size
            )
        )
    }

    private inner class DataStream(val streamId: String) {
        val closed = AtomicBoolean(false)
        @Volatile var socket: Socket? = null
        @Volatile var webSocket: WebSocket? = null
        private val incoming = Channel<ByteString>(capacity = 64)
        private var jobs = emptyList<Job>()

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                webSocket = ws
                jobs = listOf(scope.launch { runSocket(ws) })
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (!incoming.trySend(bytes).isSuccess) {
                    onLog("数据流 $streamId 接收队列已满，关闭")
                    close()
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                close()
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                onLog("数据流 $streamId 失败：${t.message}")
                close()
            }
        }

        private suspend fun runSocket(ws: WebSocket) {
            var s: Socket? = null
            try {
                s = Socket().apply {
                    connect(InetSocketAddress("127.0.0.1", localUsbPort), 5000)
                    tcpNoDelay = true
                    soTimeout = 0
                }
                socket = s
                val out = s.getOutputStream()
                val input = s.getInputStream()
                coroutineScope {
                    val writer = launch {
                        for (message in incoming) {
                            out.write(message.toByteArray())
                            out.flush()
                        }
                    }
                    val reader = launch {
                        val buffer = ByteArray(65536)
                        while (!closed.get()) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n > 0 && !ws.send(ByteString.of(*buffer.copyOf(n)))) break
                        }
                    }
                    try { reader.join() } finally { writer.cancel() }
                }
            } catch (e: Exception) {
                if (!closed.get()) onLog("本地 USB/IP 数据流失败：${e.message}")
            } finally {
                close()
                try { ws.close(1000, "stream closed") } catch (_: Exception) {}
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            incoming.close()
            webSocket?.cancel()
            try { socket?.close() } catch (_: Exception) {}
            jobs.forEach { it.cancel() }
            streams.remove(streamId, this)
            if (running.get()) publishActiveStreams()
        }
    }

    private fun buildPinnedClient(): OkHttpClient {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw CertificateException("服务器未提供证书")
                val cert = chain[0]
                cert.checkValidity()
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
                val actual = digest.joinToString("") { "%02x".format(it) }
                if (!MessageDigest.isEqual(actual.toByteArray(), SPKI_SHA256.toByteArray())) {
                    throw CertificateException("安全连接证书校验失败")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())
        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { hostname, session ->
                HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, session)
            }
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
