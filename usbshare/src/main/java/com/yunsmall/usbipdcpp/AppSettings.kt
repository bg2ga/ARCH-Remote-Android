package com.yunsmall.usbipdcpp

import android.content.Context
import java.util.UUID

data class RelayConfig(
    val callsign: String,
    val host: String,
    val port: Int,
    val token: String,
    val autoConnect: Boolean,
    val deviceId: String = ""
)

/**
 * 应用级设置。设备历史记录和服务器连接设置分开存储。
 */
class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 曾共享过的设备重新插入时是否自动绑定；默认开启 */
    var autoBindRememberedDevices: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BIND_REMEMBERED_DEVICES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_BIND_REMEMBERED_DEVICES, value).apply()
        }

    /** 客户端呼号，例如 BG2GA-1，用于区分手机和其他树莓派。 */
    var relayCallsign: String
        get() = prefs.getString(KEY_RELAY_CALLSIGN, DEFAULT_RELAY_CALLSIGN) ?: DEFAULT_RELAY_CALLSIGN
        set(value) {
            prefs.edit().putString(KEY_RELAY_CALLSIGN, value.trim()).apply()
        }

    /** ARCH USB 中继地址。 */
    var relayHost: String
        get() = normalizeHost(prefs.getString(KEY_RELAY_HOST, DEFAULT_RELAY_HOST) ?: DEFAULT_RELAY_HOST)
        set(value) {
            prefs.edit().putString(KEY_RELAY_HOST, normalizeHost(value)).apply()
        }

    var relayPort: Int
        get() = prefs.getInt(KEY_RELAY_PORT, DEFAULT_RELAY_PORT)
        set(value) {
            prefs.edit().putInt(KEY_RELAY_PORT, value).apply()
        }

    /** 短期中继票据，只存在于当前授权会话。 */
    var relayToken: String
        get() = prefs.getString(KEY_RELAY_TOKEN, DEFAULT_RELAY_TOKEN) ?: DEFAULT_RELAY_TOKEN
        set(value) {
            prefs.edit().putString(KEY_RELAY_TOKEN, value.trim()).apply()
        }

    var relayAutoConnect: Boolean
        get() = prefs.getBoolean(KEY_RELAY_AUTO_CONNECT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_RELAY_AUTO_CONNECT, value).apply()
        }

    /** 设备身份必须持久化，手动重连和进程重建后继续使用同一设备 ID。 */
    var relayDeviceId: String
        get() = prefs.getString(KEY_RELAY_DEVICE_ID, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_RELAY_DEVICE_ID, value.trim()).apply()
        }

    /** 用户启动过 USB 服务后，进程被系统回收并由 START_STICKY 重建时恢复服务。 */
    var usbServerDesired: Boolean
        get() = prefs.getBoolean(KEY_USB_SERVER_DESIRED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_USB_SERVER_DESIRED, value).apply()
        }

    var usbServerPort: Int
        get() = prefs.getInt(KEY_USB_SERVER_PORT, 3240)
        set(value) {
            prefs.edit().putInt(KEY_USB_SERVER_PORT, value).apply()
        }

    /** 稳定客户端 ID，用于 服务端区分设备；首次启动生成后不再变化。 */
    val relayClientId: String
        get() {
            val existing = prefs.getString(KEY_RELAY_CLIENT_ID, null)
            if (!existing.isNullOrBlank()) return existing
            val created = "arch-usb-" + UUID.randomUUID().toString().replace("-", "").take(16)
            prefs.edit().putString(KEY_RELAY_CLIENT_ID, created).apply()
            return created
        }

    fun relayConfig(): RelayConfig = RelayConfig(
        callsign = relayCallsign.trim(),
        host = normalizeHost(relayHost),
        port = relayPort,
        token = relayToken,
        autoConnect = relayAutoConnect,
        deviceId = relayDeviceId
    )

    private fun normalizeHost(value: String): String =
        value.trim()
            .removePrefix("wss://")
            .removePrefix("ws://")
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .trimEnd('.')

    private companion object {
        const val PREFS_NAME = "app_settings"
        const val KEY_AUTO_BIND_REMEMBERED_DEVICES = "auto_bind_remembered_devices"
        const val KEY_RELAY_CALLSIGN = "relay_callsign"
        const val KEY_RELAY_HOST = "relay_host"
        const val KEY_RELAY_PORT = "relay_port"
        const val KEY_RELAY_TOKEN = "relay_token"
        const val KEY_RELAY_AUTO_CONNECT = "relay_auto_connect"
        const val KEY_RELAY_CLIENT_ID = "relay_client_id"
        const val KEY_RELAY_DEVICE_ID = "relay_device_id"
        const val KEY_USB_SERVER_DESIRED = "usb_server_desired"
        const val KEY_USB_SERVER_PORT = "usb_server_port"
        const val DEFAULT_RELAY_CALLSIGN = "手机"
        const val DEFAULT_RELAY_HOST = "mlcia.cn"
        const val DEFAULT_RELAY_PORT = 3241
        const val DEFAULT_RELAY_TOKEN = ""
    }
}
