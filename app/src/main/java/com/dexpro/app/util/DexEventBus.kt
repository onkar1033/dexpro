package com.dexpro.app.util

import com.dexpro.app.model.LogEntry
import com.dexpro.app.model.StreamTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide reactive state hub shared cleanly between DexForegroundService,
 * DexAccessibilityService, ExternalDesktopPresentation, and Compose UI.
 */
object DexEventBus {

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _accessibilityActive = MutableStateFlow(false)
    val accessibilityActive: StateFlow<Boolean> = _accessibilityActive.asStateFlow()

    private val _trackpadRequested = MutableStateFlow(false)
    val trackpadRequested: StateFlow<Boolean> = _trackpadRequested.asStateFlow()

    fun updateTelemetry(transform: (StreamTelemetry) -> StreamTelemetry) {
        _telemetry.update(transform)
    }

    fun setAccessibilityActive(active: Boolean) {
        _accessibilityActive.value = active
        log("Input", if (active) "Accessibility input service connected" else "Accessibility input service disconnected")
    }

    fun requestTrackpad(open: Boolean) {
        _trackpadRequested.value = open
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        val entry = LogEntry(System.currentTimeMillis(), tag, message, isError)
        _logs.update { current -> (listOf(entry) + current).take(120) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
