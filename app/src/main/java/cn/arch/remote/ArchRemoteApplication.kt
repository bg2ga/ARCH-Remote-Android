package cn.arch.remote

import android.app.Application
import io.livekit.android.LiveKit
import io.livekit.android.util.LoggingLevel

class ArchRemoteApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LiveKit.init(this)
        LiveKit.loggingLevel = LoggingLevel.INFO
    }
}
