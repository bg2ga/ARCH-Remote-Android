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
    private var activeSession = ""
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
            stopAssistance("用户已停止共享")
            return START_NOT_STICKY
        }
        startForegroundCompat("正在检查协助参数")
        val url = intent?.getStringExtra(EXTRA_URL).orEmpty()
        val token = intent?.getStringExtra(EXTRA_TOKEN).orEmpty()
        activeSession = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        scopes = try { JSONObject(intent?.getStringExtra(EXTRA_SCOPES).orEmpty()) } catch (_: Exception) { JSONObject() }
        val projectionData = projectionIntent(intent)
        if (url.isBlank() || token.isBlank() || projectionData == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(); return START_NOT_STICKY
        }
        connectAndShare(url, token, projectionData)
        return START_NOT_STICKY
    }

    private fun connectAndShare(url: String, token: String, projectionData: Intent) {
        scope.launch {
            try {
                val value = LiveKit.create(applicationContext, RoomOptions(adaptiveStream = true, dynacast = true))
                room = value
                eventJob = scope.launch { value.events.collect { event -> handleRoomEvent(event) } }
                value.connect(url = url, token = token)
                value.localParticipant.setScreenShareEnabled(true, ScreenCaptureParams(projectionData))
                updateNotification("正在向已授权用户共享屏幕")
            } catch (error: Throwable) {
                stopAssistance("屏幕共享连接失败")
            }
        }
    }

    private fun handleRoomEvent(event: RoomEvent) {
        if (event is RoomEvent.ParticipantDisconnected && event.participant.identity?.value?.startsWith("viewer:") == true) {
            stopAssistance("对方已结束协助")
            return
        }
        if (event is RoomEvent.Disconnected) {
            stopAssistance("协助连接已断开")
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

    private fun stopAssistance(reason: String) {
        val sessionId = activeSession
        if (sessionId.isNotBlank()) {
            Thread {
                try { api?.closeAndroidTarget(sessionId) } catch (_: Exception) { }
            }.start()
        }
        scope.launch {
            try { room?.disconnect() } catch (_: Throwable) { }
        }
        eventJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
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

