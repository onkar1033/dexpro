package com.dexpro.app.util

import android.app.Activity
import com.dexpro.app.model.LogEntry
import com.dexpro.app.model.StreamTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

/**
 * Process-wide reactive hub connecting DexForegroundService, DexDesktopActivity,
 * DexDesktopPresentation, and Compose UI with zero leaks and zero AccessibilityService dependency.
 *
 * Also holds a WeakReference to the current Activity so Presentation windows on private
 * VirtualDisplays always receive a valid WindowToken (fixing BadTokenException / 0-frame output!).
 */
object DexEventBus {

    interface DesktopInputSink {
        fun onMove(normX: Float, normY: Float)
        fun onDown(normX: Float, normY: Float, button: Int)
        fun onUp(normX: Float, normY: Float)
        fun onTap(normX: Float, normY: Float)
        fun onScroll(normX: Float, normY: Float, dy: Float)
        fun onText(text: String)
        fun onKey(key: String)
        fun onAction(action: String)
    }

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _activeDesktopAttached = MutableStateFlow(false)
    val activeDesktopAttached: StateFlow<Boolean> = _activeDesktopAttached.asStateFlow()

    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    @Volatile
    var activeInputSink: DesktopInputSink? = null
        private set

    fun setCurrentActivity(activity: Activity?) {
        activityRef = if (activity != null) WeakReference(activity) else null
    }

    fun getCurrentActivity(): Activity? {
        val act = activityRef?.get() ?: return null
        return if (!act.isFinishing && !act.isDestroyed) act else null
    }

    fun attachDesktopInputSink(sink: DesktopInputSink?) {
        activeInputSink = sink
        _activeDesktopAttached.value = sink != null
    }

    fun updateTelemetry(transform: (StreamTelemetry) -> StreamTelemetry) {
        _telemetry.update(transform)
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        val entry = LogEntry(System.currentTimeMillis(), tag, message, isError)
        _logs.update { current -> (listOf(entry) + current).take(120) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
