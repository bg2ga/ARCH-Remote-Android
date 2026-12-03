package com.yunsmall.usbipdcpp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** ARCH-USB 在线升级：读取 Cloudflare 清单、校验 SHA-256、交给系统安装器。 */
object Updater {
    const val VERSION_URL = "https://arch.hljrsa.cn/downloads/arch-usb-version.json"
    private const val USER_AGENT = "ARCH-USB-Android"
    private val checking = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun check(activity: Activity, silent: Boolean) {
        if (!checking.compareAndSet(false, true)) return
        Thread({
            var error: String? = null
            var json: JSONObject? = null
            try {
                json = fetchJson()
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            } finally {
                checking.set(false)
            }
            val result = json
            val failure = error
            mainHandler.post {
                if (result == null) {
                    if (!silent) toast(activity, "检查更新失败：$failure")
                    return@post
                }
                handleManifest(activity, result, silent)
            }
        }, "arch-usb-update-check").start()
    }

    private fun fetchJson(): JSONObject {
        val connection = URL(VERSION_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP ${connection.responseCode}")
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun handleManifest(activity: Activity, json: JSONObject, silent: Boolean) {
        val code = json.optInt("versionCode", 0)
        val name = json.optString("versionName", code.toString())
        val url = json.optString("apkUrl")
        val sha = json.optString("sha256")
        val notes = json.optString("notes")
        if (code <= BuildConfig.VERSION_CODE) {
            if (!silent) toast(activity, "当前已是最新版本 ${BuildConfig.VERSION_NAME}")
            return
        }
        if (url.isBlank()) {
            if (!silent) toast(activity, "最新版本缺少 APK 下载地址")
            return
        }
        val message = buildString {
            append("当前版本：${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）\n")
            append("最新版本：$name（$code）\n")
            if (notes.isNotBlank()) append("\n更新内容：\n$notes\n")
            append("\n是否现在下载并安装？")
        }
        AlertDialog.Builder(activity)
            .setTitle("发现新版本 $name")
            .setMessage(message)
            .setNegativeButton("以后再说", null)
            .setPositiveButton("下载并安装") { _, _ -> download(activity, url, sha) }
            .show()
    }

    private fun download(activity: Activity, url: String, expectedSha: String) {
        val dir = File(activity.cacheDir, "upgrade")
        if (!dir.exists() && !dir.mkdirs()) {
            toast(activity, "无法创建升级下载目录")
            return
        }
        var filename = url.substringAfterLast('/').ifBlank { "ARCH-USB-update.apk" }
        if (!filename.endsWith(".apk", ignoreCase = true)) filename = "ARCH-USB-update.apk"
        val output = File(dir, filename)

        val progress = TextView(activity).apply {
            setPadding(52, 42, 52, 42)
            textSize = 15f
            text = "正在下载…"
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("正在下载新版本")
            .setView(progress)
            .setCancelable(false)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()

        Thread({
            var error: String? = null
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 60000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.instanceFollowRedirects = true
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException("HTTP ${connection.responseCode}")
                }
                val total = connection.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                connection.inputStream.use { input ->
                    FileOutputStream(output).use { file ->
                        val buffer = ByteArray(65536)
                        var received = 0L
                        var lastUpdate = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count <= 0) break
                            file.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            received += count
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate >= 250) {
                                lastUpdate = now
                                val pct = if (total > 0) received * 100 / total else -1
                                mainHandler.post {
                                    progress.text = if (pct >= 0) "正在下载… $pct%" else "正在下载… ${received / 1024} KB"
                                }
                            }
                        }
                    }
                }
                connection.disconnect()
                if (expectedSha.length == 64) {
                    val actual = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        output.delete()
                        throw IllegalStateException("安装包校验失败（SHA-256 不一致）")
                    }
                }
                val archive = activity.packageManager.getPackageArchiveInfo(output.absolutePath, 0)
                if (archive == null || archive.packageName != activity.packageName) {
                    output.delete()
                    throw IllegalStateException("安装包包名不匹配")
                }
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
                output.delete()
            }
            val failure = error
            mainHandler.post {
                if (dialog.isShowing) dialog.dismiss()
                if (failure != null) {
                    toast(activity, "下载失败：$failure")
                } else {
                    install(activity, output)
                }
            }
        }, "arch-usb-update-download").start()
    }

    private fun install(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("需要安装权限")
                .setMessage("请允许 ARCH-USB 安装应用，然后返回再次点击“在线升级”。")
                .setPositiveButton("去设置") { _, _ ->
                    runCatching {
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                        )
                    }.onFailure { toast(activity, "请到系统设置中允许安装未知应用") }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        runCatching {
            val uri = Uri.parse("content://${ApkProvider.AUTHORITY}/${Uri.encode(apk.name)}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }.onFailure { toast(activity, "无法启动安装器：${it.message}") }
    }

    private fun toast(activity: Activity, text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }
}
