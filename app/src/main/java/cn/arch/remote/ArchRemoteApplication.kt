package cn.arch.remote

import android.app.Application
import com.yunsmall.usbipdcpp.AppSettings
import com.yunsmall.usbipdcpp.RelayTokenProvider
import io.livekit.android.LiveKit
import io.livekit.android.util.LoggingLevel

class ArchRemoteApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LiveKit.init(this)
        LiveKit.loggingLevel = LoggingLevel.INFO
        RelayTokenProvider.setProvider(this) {
            try {
                val api = ArchApi(this)
                if (!api.hasSession()) return@setProvider null
                val ticket = api.androidUsbTicket()
                if (!ticket.ok() || ticket.json == null) return@setProvider null
                val value = ticket.json.optString("ticket", "").trim()
                if (value.isEmpty()) return@setProvider null
                AppSettings(this).relayToken = value
                value
            } catch (_: Exception) {
                null
            }
        }
    }
}
