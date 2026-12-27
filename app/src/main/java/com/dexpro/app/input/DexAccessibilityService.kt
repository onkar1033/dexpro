package com.dexpro.app.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.dexpro.app.util.CoordinateMapper
import com.dexpro.app.util.DexEventBus

/**
 * Standard non-root input engine enabling desktop mouse clicks, drags, scrolling,
 * keyboard text entry, and global Android navigation from any PC browser or the
 * built-in DexPro phone trackpad.
 */
class DexAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DexEventBus.setAccessibilityActive(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events intentionally lightweight; gestures/actions are driven on demand.
    }

    override fun onInterrupt() {
        // No continuous feedback active.
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
            DexEventBus.setAccessibilityActive(false)
        }
    }

    fun performTapNormalized(normX: Float, normY: Float, durationMs: Long = 45L): Boolean {
        val dm = resources.displayMetrics
        val pt = CoordinateMapper.mapNormalizedToDisplay(normX, normY, dm.widthPixels, dm.heightPixels)
        return performTapPx(pt.x, pt.y, durationMs)
    }

    fun performTapPx(x: Float, y: Float, durationMs: Long = 45L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(15L, 1200L))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performSwipeNormalized(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 160L
    ): Boolean {
        val dm = resources.displayMetrics
        val p1 = CoordinateMapper.mapNormalizedToDisplay(x1, y1, dm.widthPixels, dm.heightPixels)
        val p2 = CoordinateMapper.mapNormalizedToDisplay(x2, y2, dm.widthPixels, dm.heightPixels)
        val path = Path().apply {
            moveTo(p1.x, p1.y)
            lineTo(p2.x, p2.y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 1500L))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performGlobal(action: String): Boolean {
        val code = when (action.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
            else -> return false
        }
        return performGlobalAction(code)
    }

    fun injectText(text: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            val existing = focused.text?.toString() ?: ""
            // Avoid accidentally copying hint text on some Android skins
            val isHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText
            val base = if (isHint) "" else existing
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, base + text)
            }
            val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            focused.recycle()
            if (ok) return true
        }
        return false
    }

    fun handleSpecialKey(key: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return try {
            when (key.uppercase()) {
                "BACKSPACE" -> {
                    val isHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText
                    val current = if (isHint) "" else focused.text?.toString().orEmpty()
                    if (current.isNotEmpty()) {
                        val args = Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                current.dropLast(1)
                            )
                        }
                        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    } else false
                }
                "ENTER" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    } else {
                        false
                    }
                }
                else -> false
            }
        } finally {
            focused.recycle()
        }
    }

    companion object {
        @Volatile
        var instance: DexAccessibilityService? = null
            private set
    }
}
