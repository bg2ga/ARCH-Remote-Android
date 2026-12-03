package cn.arch.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.Executors

class AndroidAssistActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var api: ArchApi
    private lateinit var statusTitle: TextView
    private lateinit var statusCopy: TextView
    private lateinit var permissionCopy: TextView
    private lateinit var permissionButton: Button
    private lateinit var shareButton: Button
    private lateinit var loadingProgress: ProgressBar
    private var pendingDialog: AlertDialog? = null
    private var pendingApproval: JSONObject? = null
    private var sharing = false
    private var activeSessionId = ""
    private var activeScopes = JSONObject()
    private var pollCount = 0

    private val poll = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            pollPending()
            main.postDelayed(this, 3000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        api = ArchApi(this)
        if (!api.hasSession()) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        buildUi()
        registerTarget()
        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionState()
        main.removeCallbacks(poll)
        main.postDelayed(poll, 700L)
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        pendingDialog?.dismiss()
        io.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val screen = FrameLayout(this)
        screen.setBackgroundColor(BG)
        val scroll = ScrollView(this).apply { setFillViewport(true) }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(30))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = text("‹", 34, TEXT).apply {
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
            contentDescription = "返回"
            setBackground(roundBg(SURFACE_HI, 14, HAIRLINE, 1))
        }
        top.addView(back, LinearLayout.LayoutParams(dp(46), dp(46)))
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        heading.addView(text("手机协助", 25, TEXT).apply { setTypeface(Typeface.DEFAULT_BOLD) })
        heading.addView(text("由你确认每一次控制请求", 11, MUTED))
        top.addView(heading, LinearLayout.LayoutParams(0, WRAP, 1f))
        page.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            setBackground(roundBg(SURFACE, 18, HAIRLINE, 1))
        }
        val badge = text("设备就绪后保持在线", 10, TEAL).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setBackground(roundBg(Color.argb(30, 45, 212, 191), 20, Color.argb(60, 45, 212, 191), 1))
        }
        hero.addView(badge, LinearLayout.LayoutParams(WRAP, WRAP))
        statusTitle = text("正在连接协助服务", 19, TEXT).apply {
            setTypeface(Typeface.DEFAULT_BOLD); setPadding(0, dp(18), 0, dp(4))
        }
        hero.addView(statusTitle)
        statusCopy = text("正在注册这台手机并检查安全权限…", 12, MUTED).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        hero.addView(statusCopy)
        loadingProgress = ProgressBar(this).apply { isIndeterminate = true }
        hero.addView(loadingProgress, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(16) })
        page.addView(hero, marginParams(20))

        val permissions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(17), dp(18), dp(17))
            setBackground(roundBg(SURFACE, 16, HAIRLINE, 1))
        }
        permissions.addView(text("协助权限", 15, TEXT).apply { setTypeface(Typeface.DEFAULT_BOLD) })
        permissionCopy = text("触控控制需要你手动开启无障碍权限。ARCH远程只会在你批准的会话中执行操作。", 12, MUTED).apply {
            setPadding(0, dp(8), 0, dp(12)); setLineSpacing(dp(3).toFloat(), 1f)
        }
        permissions.addView(permissionCopy)
        permissionButton = actionButton("开启触控权限", false)
        permissions.addView(permissionButton, LinearLayout.LayoutParams(MATCH, dp(48)))
        page.addView(permissions, marginParams(12))

        val sharingCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(17), dp(18), dp(17))
            setBackground(roundBg(SURFACE, 16, HAIRLINE, 1))
        }
        sharingCard.addView(text("屏幕与隐私", 15, TEXT).apply { setTypeface(Typeface.DEFAULT_BOLD) })
        sharingCard.addView(text("开始协助时，系统会再次要求你确认屏幕共享。锁屏、支付和受保护页面不会绕过系统安全限制。", 12, MUTED).apply {
            setPadding(0, dp(8), 0, dp(12)); setLineSpacing(dp(3).toFloat(), 1f)
        })
        shareButton = actionButton("停止协助", false).apply {
            setTextColor(DANGER)
            visibility = View.GONE
        }
        sharingCard.addView(shareButton, LinearLayout.LayoutParams(MATCH, dp(48)))
        page.addView(sharingCard, marginParams(12))

        permissionButton.setOnClickListener { openAccessibilitySettings() }
        shareButton.setOnClickListener { stopAssistance() }
        scroll.addView(page, ViewGroup.LayoutParams(MATCH, WRAP))
        screen.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(screen)
    }

    private fun registerTarget() {
        io.execute {
            try {
                val name = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "我的手机" }
                val result = api.ensureAndroidTarget(name, Build.MODEL ?: "Android", BuildConfig.VERSION_NAME)
                if (!result.ok()) throw IllegalStateException(result.errorMessage)
                api.androidHeartbeat(BuildConfig.VERSION_NAME, 12)
                runOnUiThread {
                    loadingProgress.visibility = View.GONE
                    statusTitle.text = "可以接收协助"
                    statusCopy.text = "这台手机已安全加入当前账号。有人请求协助时，你会在这里看到确认提示。"
                }
            } catch (error: Exception) {
                runOnUiThread {
                    loadingProgress.visibility = View.GONE
                    statusTitle.text = "暂时无法连接"
                    statusCopy.text = safeMessage(error)
                }
            }
        }
    }

    private fun pollPending() {
        if (sharing) return
        io.execute {
            try {
                pollCount++
                if (pollCount % 5 == 0) api.androidHeartbeat(BuildConfig.VERSION_NAME, 12)
                val result = api.androidPending()
                if (!result.ok()) throw IllegalStateException(result.errorMessage)
                val requests = result.json?.optJSONArray("requests")
                val first = if (requests != null && requests.length() > 0) requests.optJSONObject(0) else null
                runOnUiThread { if (first != null) showApproval(first) }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!sharing) {
                        statusTitle.text = "连接正在恢复"
                        statusCopy.text = safeMessage(error)
                    }
                }
            }
        }
    }

    private fun showApproval(request: JSONObject) {
        if (pendingDialog?.isShowing == true || sharing) return
        if (!accessibilityEnabled()) {
            statusTitle.text = "需要先开启触控权限"
            statusCopy.text = "为避免只能观看却无法操作，请先开启无障碍权限后再处理协助请求。"
            return
        }
        val requester = request.optString("requesterName", "ARCH 用户")
        pendingApproval = request
        pendingDialog = AlertDialog.Builder(this)
            .setTitle("收到手机协助请求")
            .setMessage("$requester 请求查看并操作这台手机。\n\n允许后系统还会要求你确认屏幕共享。你可以随时从通知栏停止。")
            .setNegativeButton("拒绝") { _, _ -> denyRequest(request.optString("id")) }
            .setPositiveButton("允许一次") { _, _ -> approveRequest(request) }
            .setOnDismissListener { pendingDialog = null }
            .show()
    }

    private fun approveRequest(request: JSONObject) {
        val id = request.optString("id")
        io.execute {
            try {
                val result = api.approveAndroidRequest(id, true, true, false, false)
                if (!result.ok()) throw IllegalStateException(result.errorMessage)
                approvedSession = result.json ?: JSONObject()
                runOnUiThread { requestScreenCapture(approvedSession ?: JSONObject()) }
            } catch (error: Exception) {
                runOnUiThread { Toast.makeText(this, safeMessage(error), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun denyRequest(id: String) {
        io.execute { try { api.denyAndroidRequest(id) } catch (_: Exception) { } }
    }

    private fun requestScreenCapture(session: JSONObject) {
        pendingApproval = null
        activeSessionId = session.optString("sessionId")
        activeScopes = session.optJSONObject("scopes") ?: JSONObject()
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION)
        statusTitle.text = "等待系统确认屏幕共享"
        statusCopy.text = "请在系统弹窗中选择“立即开始”，共享期间会持续显示通知。"
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PROJECTION) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "未开始屏幕共享", Toast.LENGTH_SHORT).show()
            val id = activeSessionId
            if (id.isNotBlank()) io.execute { try { api.closeAndroidTarget(id) } catch (_: Exception) { } }
            activeSessionId = ""
            startActivity(Intent(this, AndroidAssistActivity::class.java))
            return
        }
        val session = lastApprovedSession()
        if (session == null || activeSessionId.isBlank()) return
        val intent = Intent(this, ArchAssistService::class.java).apply {
            putExtra(ArchAssistService.EXTRA_URL, session.optString("url"))
            putExtra(ArchAssistService.EXTRA_TOKEN, session.optString("token"))
            putExtra(ArchAssistService.EXTRA_SESSION_ID, activeSessionId)
            putExtra(ArchAssistService.EXTRA_SCOPES, activeScopes.toString())
            putExtra(ArchAssistService.EXTRA_PROJECTION_DATA, data)
        }
        ContextCompat.startForegroundService(this, intent)
        sharing = true
        statusTitle.text = "正在共享这台手机"
        statusCopy.text = "对方可以查看屏幕并在你批准的范围内操作。结束后请点击停止协助。"
        shareButton.visibility = View.VISIBLE
    }

    private fun stopAssistance() {
        stopService(Intent(this, ArchAssistService::class.java))
        val id = activeSessionId
        if (id.isNotBlank()) io.execute { try { api.closeAndroidTarget(id) } catch (_: Exception) { } }
        sharing = false
        activeSessionId = ""
        shareButton.visibility = View.GONE
        statusTitle.text = "可以接收协助"
        statusCopy.text = "手机协助已停止，屏幕不会继续共享。"
    }

    private fun updatePermissionState() {
        if (!::permissionCopy.isInitialized) return
        val enabled = accessibilityEnabled()
        permissionCopy.text = if (enabled)
            "触控权限已开启。ARCH远程只会在你明确批准的协助会话中执行点击、滑动和文字输入。"
        else
            "触控控制需要你手动开启无障碍权限。ARCH远程不会在未授权时执行任何操作。"
        permissionButton.text = if (enabled) "触控权限已开启" else "开启触控权限"
        permissionButton.isEnabled = !enabled
        permissionCopy.setTextColor(if (enabled) SUCCESS else MUTED)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun accessibilityEnabled(): Boolean {
        val expected = ComponentName(this, RemoteControlAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        while (splitter.hasNext()) if (splitter.next().equals(expected, true)) return true
        return false
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 21)
        }
    }

    private fun lastApprovedSession(): JSONObject? = approvedSession

    private var approvedSession: JSONObject? = null

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun actionButton(label: String, primary: Boolean) = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(if (primary) INK else TEXT)
        background = roundBg(if (primary) TEAL else SURFACE_HI, 12, if (primary) TEAL else HAIRLINE, 1)
    }

    private fun text(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
    }

    private fun roundBg(color: Int, radius: Int, stroke: Int, strokeWidth: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(strokeWidth), stroke)
        }

    private fun marginParams(top: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun safeMessage(error: Throwable) = error.message?.takeIf { it.isNotBlank() } ?: "请检查网络后重试"

    companion object {
        private const val BG = 0xFF081015.toInt()
        private const val SURFACE = 0xFF101B21.toInt()
        private const val SURFACE_HI = 0xFF17262E.toInt()
        private const val HAIRLINE = 0xFF29404A.toInt()
        private const val TEAL = 0xFF2DD4BF.toInt()
        private const val INK = 0xFF052522.toInt()
        private const val TEXT = 0xFFEEF6F8.toInt()
        private const val MUTED = 0xFF9EB2B9.toInt()
        private const val SUCCESS = 0xFF53D69A.toInt()
        private const val DANGER = 0xFFFF7373.toInt()
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val REQUEST_PROJECTION = 7311
    }
}
