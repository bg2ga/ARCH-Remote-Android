package cn.arch.remote

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

class RemoteControlAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        instance = this
        super.onServiceConnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    fun handleControl(payload: JSONObject) {
        main.post {
            when (payload.optString("type")) {
                "pointer" -> if (payload.optString("action") == "up") dispatchPointer(payload)
                "gesture" -> if (payload.optString("action") == "doubleTap") doubleTap(payload)
                "command" -> performCommand(payload.optString("action"))
                "text" -> setFocusedText(payload.optString("text"))
            }
        }
    }

    private fun dispatchPointer(payload: JSONObject) {
        if (BuildConfig.DEBUG) Log.d("ARCHAccess", "dispatch pointer")
        val pathData = payload.optJSONArray("path")
        val points = mutableListOf<Pair<Float, Float>>()
        if (pathData != null && pathData.length() > 0) {
            for (i in 0 until min(pathData.length(), 160)) {
                val item = pathData.optJSONObject(i) ?: continue
                points += normalizedX(item.optDouble("x", 0.0)) to normalizedY(item.optDouble("y", 0.0))
            }
        }
        if (points.isEmpty()) points += normalizedX(payload.optDouble("x", 0.0)) to normalizedY(payload.optDouble("y", 0.0))
        val duration = payload.optLong("duration", 80L).coerceIn(60L, 1800L)
        dispatchPath(points, duration)
    }

    private fun doubleTap(payload: JSONObject) {
        val x = normalizedX(payload.optDouble("x", 0.0)); val y = normalizedY(payload.optDouble("y", 0.0))
        dispatchPath(listOf(x to y), 60L)
        main.postDelayed({ dispatchPath(listOf(x to y), 60L) }, 110L)
    }

    private fun dispatchPath(points: List<Pair<Float, Float>>, duration: Long) {
        if (points.isEmpty()) return
        val path = Path().apply { moveTo(points.first().first, points.first().second) }
        if (points.size == 1) {
            path.lineTo(points.first().first + 1f, points.first().second + 1f)
        } else {
            for (index in 1 until points.size) path.lineTo(points[index].first, points[index].second)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, max(40L, duration))
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performCommand(action: String) {
        when (action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recent" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quickSettings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        }
    }

    private fun setFocusedText(text: String) {
        if (text.isEmpty() || text.length > 4000) return
        val node: AccessibilityNodeInfo = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun width(): Int = resources.displayMetrics.widthPixels
    private fun height(): Int = resources.displayMetrics.heightPixels
    private fun normalizedX(value: Double): Float = value.coerceIn(0.0, 1.0).toFloat() * width()
    private fun normalizedY(value: Double): Float = value.coerceIn(0.0, 1.0).toFloat() * height()

    companion object {
        @Volatile var instance: RemoteControlAccessibilityService? = null
            private set
    }
}
