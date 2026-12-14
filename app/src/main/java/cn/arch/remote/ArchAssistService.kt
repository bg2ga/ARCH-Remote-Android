package cn.arch.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.room.Room
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import io.livekit.android.events.collect
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

class ArchAssistService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var room: Room? = null
    private var eventJob: Job? = null
    private var reconnectJob: Job? = null
    private var activeSession = ""
    private var liveUrl = ""
    private var liveToken = ""
    private var projectionDataRef: Intent? = null
    private var stopping = false
    private var scopes = JSONObject()
    private var api: ArchApi? = null
    private var heartbeatJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        api = ArchApi(applicationContext)
        heartbeatJob = scope.launch {
            while (isActive) {
                try {
                    val result = api?.androidHeartbeat(BuildConfig.VERSION_NAME, 12)
                    if (result != null && !result.ok() && result.code in listOf(401, 403)) {
                        stopAssistance("设备授权已失效")
                        return@launch
                    }
                    val revoked = result?.json?.optJSONArray("revokedAndroidSessions")
                    if (revoked != null && activeSession.isNotBlank()) {
                        for (index in 0 until revoked.length()) {
                            if (revoked.optString(index) == activeSession) {
                                stopAssistance("协助权限已撤销")
                                return@launch
                            }
                        }
                    }
                } catch (_: Exception) { }
                delay(45_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopping = true
            stopAssistance("用户已停止共享")
            return START_NOT_STICKY
        }
        startForegroundCompat("正在检查协助参数")
        val url = intent?.getStringExtra(EXTRA_URL).orEmpty()
        val token = intent?.getStringExtra(EXTRA_TOKEN).orEmpty()
        val nextSession = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val projectionData = projectionIntent(intent)
        if (url.isBlank() || token.isBlank() || projectionData == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(); return START_NOT_STICKY
        }
        if (nextSession == activeSession && (room != null || reconnectJob?.isActive == true)) return START_NOT_STICKY
        stopping = false
        reconnectJob?.cancel()
        reconnectJob = null
        discardRoom()
        activeSession = nextSession
        liveUrl = url
        liveToken = token
        projectionDataRef = projectionData
        scopes = try { JSONObject(intent?.getStringExtra(EXTRA_SCOPES).orEmpty()) } catch (_: Exception) { JSONObject() }
        connectAndShare()
        return START_NOT_STICKY
    }

    private fun connectAndShare() {
        scope.launch {
            try {
                val value = LiveKit.create(applicationContext, RoomOptions(adaptiveStream = true, dynacast = true))
                room = value
                eventJob?.cancel()
                eventJob = scope.launch { value.events.collect { event -> handleRoomEvent(event) } }
                value.connect(url = liveUrl, token = liveToken)
                val projectionData = projectionDataRef ?: throw IllegalStateException("缺少屏幕共享授权")
                value.localParticipant.setScreenShareEnabled(true, ScreenCaptureParams(projectionData))
                updateNotification("正在向已授权用户共享屏幕")
            } catch (error: Throwable) {
                discardRoom()
                if (!stopping) scheduleReconnect("屏幕共享连接失败，正在重试")
            }
        }
    }

    private fun scheduleReconnect(message: String) {
        if (stopping || reconnectJob?.isActive == true || activeSession.isBlank()) return
        updateNotification(message)
        reconnectJob = scope.launch {
            var backoff = 1_200L
            for (attempt in 1..8) {
                if (stopping) return@launch
                delay(backoff)
                backoff = (backoff * 1.7).toLong().coerceAtMost(12_000L)
                try {
                    val result = api?.refreshAndroidTargetToken(activeSession) ?: continue
                    if (!result.ok()) {
                        if (result.code in listOf(401, 403, 404, 410)) {
                            stopAssistance("协助会话已结束")
                            return@launch
                        }
                        continue
                    }
                    val json = result.json ?: continue
                    liveUrl = json.optString("url", liveUrl)
                    liveToken = json.optString("token", liveToken)
                    if (liveUrl.isBlank() || liveToken.isBlank()) continue
                    val value = room ?: LiveKit.create(applicationContext, RoomOptions(adaptiveStream = true, dynacast = true)).also {
                        room = it
                        eventJob?.cancel()
                        eventJob = scope.launch { it.events.collect { event -> handleRoomEvent(event) } }
                    }
                    value.connect(url = liveUrl, token = liveToken)
                    delay(450)
                    if (value.localParticipant.getTrackPublication(Track.Source.SCREEN_SHARE)?.track == null) {
                        val projectionData = projectionDataRef ?: throw IllegalStateException("缺少屏幕共享授权")
                        value.localParticipant.setScreenShareEnabled(true, ScreenCaptureParams(projectionData))
                    }
                    updateNotification("正在向已授权用户共享屏幕")
                    return@launch
                } catch (_: Throwable) {
                    discardRoom()
                }
            }
            if (!stopping) stopAssistance("屏幕共享连接失败")
        }
    }

    private fun handleRoomEvent(event: RoomEvent) {
        if (event is RoomEvent.ParticipantDisconnected && event.participant.identity?.value?.startsWith("viewer:") == true) {
            stopAssistance("对方已结束协助")
            return
        }
        if (event is RoomEvent.Disconnected) {
            if (!stopping) scheduleReconnect("连接中断，正在自动恢复")
            return
        }
        if (event is RoomEvent.DataReceived) {
            if (event.topic != CONTROL_TOPIC || event.data.isEmpty() || event.data.size > MAX_CONTROL_BYTES) return
            if (event.participant?.identity?.value?.startsWith("viewer:") != true) return
            try {
                val payload = JSONObject(String(event.data, Charsets.UTF_8))
                if (payload.optString("sessionId") != activeSession) return
                val type = payload.optString("type")
                val inputAllowed = scopes.optBoolean("input", false)
                if ((type == "pointer" || type == "gesture" || type == "command" || type == "text") && !inputAllowed) return
                if (type == "clipboard" && !scopes.optBoolean("clipboard", false)) return
                if (type == "file" && !scopes.optBoolean("files", false)) return
                if (BuildConfig.DEBUG) Log.d("ARCHAssist", "control ${payload.optString("type")} ${payload.optString("action")}")
                RemoteControlAccessibilityService.instance?.handleControl(payload)
                if (type == "command" && payload.optString("action") == "stop") stopAssistance("对方已结束协助")
            } catch (_: Exception) { }
        }
    }

    private fun projectionIntent(intent: Intent?): Intent? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
    }

    private fun discardRoom() {
        eventJob?.cancel()
        eventJob = null
        val current = room
        room = null
        if (current != null) {
            try { current.disconnect() } catch (_: Throwable) { }
            try { current.release() } catch (_: Throwable) { }
        }
    }

    private fun stopAssistance(reason: String) {
        stopping = true
        reconnectJob?.cancel()
        reconnectJob = null
        val sessionId = activeSession
        if (sessionId.isNotBlank()) {
            Thread {
                try { api?.closeAndroidTarget(sessionId) } catch (_: Exception) { }
            }.start()
        }
        scope.launch { discardRoom() }
        updateNotification(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        eventJob?.cancel()
        room = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(text: String) {
        val notification = notification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.arch_logo)
        .setContentTitle("ARCH远程 · 手机协助")
        .setContentText(text)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(PendingIntent.getActivity(
            this, 0, Intent(this, AndroidAssistActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "停止共享", PendingIntent.getService(
            this, 1, Intent(this, ArchAssistService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "手机协助", NotificationManager.IMPORTANCE_LOW).apply {
            description = "屏幕共享和远程协助期间显示"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_STOP = "cn.arch.remote.STOP_ASSIST"
        const val EXTRA_URL = "url"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_SCOPES = "scopes"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        private const val CHANNEL = "arch_mobile_assist"
        private const val NOTIFICATION_ID = 4217
        private const val CONTROL_TOPIC = "arch.control"
        private const val MAX_CONTROL_BYTES = 16 * 1024
    }
}

