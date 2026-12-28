package com.dexpro.app.model

enum class StreamMode(val label: String, val subtitle: String) {
    DESKTOP(
        label = "DeX Desktop",
        subtitle = "Independent 1080p landscape workspace • Phone stays free"
    ),
    MIRROR(
        label = "Mirror Screen",
        subtitle = "Mirrors your phone screen directly + internal audio"
    )
}

enum class VideoCodec(val mimeType: String, val label: String, val shortLabel: String) {
    H264("video/avc", "H.264 (AVC) — Universal", "H.264"),
    HEVC("video/hevc", "H.265 (HEVC) — High Efficiency", "HEVC")
}

enum class QualityPreset(
    val label: String,
    val subtitle: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateMbps: Int,
    val minBitrateMbps: Int
) {
    USB_TURBO(
        label = "1080p60 USB Turbo",
        subtitle = "20 Mbps · Lowest latency · Crisp text",
        width = 1920,
        height = 1080,
        fps = 60,
        bitrateMbps = 20,
        minBitrateMbps = 10
    ),
    WIFI_CRISP(
        label = "1080p60 Crisp Wi-Fi",
        subtitle = "14 Mbps · 5GHz / Wi-Fi 6+",
        width = 1920,
        height = 1080,
        fps = 60,
        bitrateMbps = 14,
        minBitrateMbps = 6
    ),
    WIFI_BALANCED(
        label = "1080p60 Balanced",
        subtitle = "8 Mbps · Stable everyday Wi-Fi",
        width = 1920,
        height = 1080,
        fps = 60,
        bitrateMbps = 8,
        minBitrateMbps = 4
    ),
    WIFI_STABLE_30(
        label = "1080p30 Rock Solid",
        subtitle = "6 Mbps · Long range / weak signal",
        width = 1920,
        height = 1080,
        fps = 30,
        bitrateMbps = 6,
        minBitrateMbps = 3
    ),
    FALLBACK_720(
        label = "720p60 Emergency",
        subtitle = "4 Mbps · Congested hotspots only",
        width = 1280,
        height = 720,
        fps = 60,
        bitrateMbps = 4,
        minBitrateMbps = 2
    );

    companion object {
        fun fromName(name: String): QualityPreset =
            entries.firstOrNull { it.name == name } ?: WIFI_CRISP
    }
}

enum class BitrateMode(val label: String) {
    CBR("CBR (Constant — steadier frame pacing)"),
    VBR("VBR (Variable — sharper static text)")
}

data class StreamConfig(
    val streamMode: StreamMode = StreamMode.DESKTOP,
    val preset: QualityPreset = QualityPreset.WIFI_CRISP,
    val codec: VideoCodec = VideoCodec.H264,
    val lockResolution1080p: Boolean = true,
    val targetWidth: Int = 1920,
    val targetHeight: Int = 1080,
    val targetFps: Int = 60,
    val targetBitrateMbps: Int = 14,
    val minBitrateMbps: Int = 6,
    val bitrateMode: BitrateMode = BitrateMode.CBR,
    val keyframeIntervalSec: Int = 1,
    val adaptiveBitrate: Boolean = true,
    val captureAudio: Boolean = true,
    val serverPort: Int = 8080,
    val requirePin: Boolean = false,
    val sessionPin: String = "",
    val autoLaunchExternalDisplay: Boolean = true,
    val externalDisplayDpi: Int = 240,
    val keepScreenAwake: Boolean = true,
    val landscapeDesktopLock: Boolean = true,
    val shizukuBoostEnabled: Boolean = false
)

enum class StreamState {
    IDLE,
    STARTING,
    STREAMING,
    RECONNECTING,
    ERROR
}

data class StreamTelemetry(
    val state: StreamState = StreamState.IDLE,
    val streamMode: StreamMode = StreamMode.DESKTOP,
    val virtualDisplayId: Int = -1,
    val errorMessage: String? = null,
    val width: Int = 1920,
    val height: Int = 1080,
    val actualFps: Int = 0,
    val targetFps: Int = 60,
    val actualBitrateMbps: Float = 0f,
    val targetBitrateMbps: Int = 14,
    val codecLabel: String = "H.264",
    val encoderName: String = "Initializing…",
    val rttMs: Long = 0L,
    val keyframesSent: Long = 0L,
    val framesSent: Long = 0L,
    val droppedFrames: Long = 0L,
    val connectedClients: Int = 0,
    val audioActive: Boolean = false,
    val uptimeSeconds: Long = 0L,
    val serverUrl: String = "",
    val usbUrl: String = "http://127.0.0.1:8080",
    val localIps: List<String> = emptyList(),
    val externalDisplayConnected: Boolean = false,
    val externalDisplayName: String? = null,
    val externalDisplayResolution: String? = null,
    val resolutionLocked: Boolean = true,
    val transportLabel: String = "Idle"
)

data class LogEntry(
    val timestampMs: Long,
    val tag: String,
    val message: String,
    val isError: Boolean = false
)

data class DesktopAppInfo(
    val packageName: String,
    val label: String,
    val category: String = "App"
)

data class CodecCapabilityInfo(
    val name: String,
    val mimeType: String,
    val isHardwareAccelerated: Boolean,
    val supports1080p60: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateMbps: Int
)

data class DisplaySummary(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val isExternal: Boolean
)

data class ShizukuStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean = false,
    val detail: String = "Not installed (standard non-root mode active)"
)
