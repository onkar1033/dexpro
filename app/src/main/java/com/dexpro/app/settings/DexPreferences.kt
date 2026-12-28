package com.dexpro.app.settings

import android.content.Context
import android.content.SharedPreferences
import com.dexpro.app.model.BitrateMode
import com.dexpro.app.model.QualityPreset
import com.dexpro.app.model.StreamConfig
import com.dexpro.app.model.StreamMode
import com.dexpro.app.model.VideoCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

class DexPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("dexpro_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<StreamConfig> = _config.asStateFlow()

    private fun load(): StreamConfig {
        val streamMode = StreamMode.entries.firstOrNull {
            it.name == prefs.getString("stream_mode", StreamMode.DESKTOP.name)
        } ?: StreamMode.DESKTOP
        val preset = QualityPreset.fromName(
            prefs.getString("preset", QualityPreset.WIFI_CRISP.name) ?: QualityPreset.WIFI_CRISP.name
        )
        val codec = VideoCodec.entries.firstOrNull {
            it.name == prefs.getString("codec", VideoCodec.H264.name)
        } ?: VideoCodec.H264
        val bitrateMode = BitrateMode.entries.firstOrNull {
            it.name == prefs.getString("bitrate_mode", BitrateMode.CBR.name)
        } ?: BitrateMode.CBR
        val savedPin = prefs.getString("session_pin", "") ?: ""
        val pin = if (savedPin.length == 6 && savedPin.all { it.isDigit() }) {
            savedPin
        } else {
            generatePin().also { prefs.edit().putString("session_pin", it).apply() }
        }
        return StreamConfig(
            streamMode = streamMode,
            preset = preset,
            codec = codec,
            lockResolution1080p = prefs.getBoolean("lock_1080p", true),
            targetWidth = prefs.getInt("width", preset.width),
            targetHeight = prefs.getInt("height", preset.height),
            targetFps = prefs.getInt("fps", preset.fps),
            targetBitrateMbps = prefs.getInt("bitrate_mbps", preset.bitrateMbps),
            minBitrateMbps = prefs.getInt("min_bitrate_mbps", preset.minBitrateMbps),
            bitrateMode = bitrateMode,
            keyframeIntervalSec = prefs.getInt("keyframe_sec", 1),
            adaptiveBitrate = prefs.getBoolean("adaptive_bitrate", true),
            captureAudio = prefs.getBoolean("capture_audio", true),
            serverPort = prefs.getInt("port", 8080).coerceIn(1024, 65535),
            requirePin = prefs.getBoolean("require_pin", false),
            sessionPin = pin,
            autoLaunchExternalDisplay = prefs.getBoolean("auto_external_display", true),
            externalDisplayDpi = prefs.getInt("external_dpi", 220).coerceIn(140, 420),
            keepScreenAwake = prefs.getBoolean("keep_awake", true),
            landscapeDesktopLock = prefs.getBoolean("landscape_lock", true),
            shizukuBoostEnabled = prefs.getBoolean("shizuku_boost", false)
        )
    }

    fun update(transform: (StreamConfig) -> StreamConfig) {
        val next = transform(_config.value)
        _config.value = next
        save(next)
    }

    fun applyPreset(preset: QualityPreset) {
        update {
            it.copy(
                preset = preset,
                targetWidth = preset.width,
                targetHeight = preset.height,
                targetFps = preset.fps,
                targetBitrateMbps = preset.bitrateMbps,
                minBitrateMbps = preset.minBitrateMbps,
                lockResolution1080p = preset.height >= 1080
            )
        }
    }

    fun regeneratePin(): String {
        val pin = generatePin()
        update { it.copy(sessionPin = pin) }
        return pin
    }

    fun getPinnedPackages(): List<String> {
        val raw = prefs.getString("pinned_apps", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setPinnedPackages(packages: List<String>) {
        prefs.edit().putString("pinned_apps", packages.distinct().joinToString(",")).apply()
    }

    fun getDesktopNotes(): String = prefs.getString("desktop_notes", "") ?: ""

    fun setDesktopNotes(text: String) {
        prefs.edit().putString("desktop_notes", text).apply()
    }

    fun getWallpaperIndex(): Int = prefs.getInt("wallpaper_idx", 0).coerceIn(0, 3)

    fun setWallpaperIndex(index: Int) {
        prefs.edit().putInt("wallpaper_idx", index.coerceIn(0, 3)).apply()
    }

    private fun save(c: StreamConfig) {
        prefs.edit()
            .putString("stream_mode", c.streamMode.name)
            .putString("preset", c.preset.name)
            .putString("codec", c.codec.name)
            .putBoolean("lock_1080p", c.lockResolution1080p)
            .putInt("width", c.targetWidth)
            .putInt("height", c.targetHeight)
            .putInt("fps", c.targetFps)
            .putInt("bitrate_mbps", c.targetBitrateMbps)
            .putInt("min_bitrate_mbps", c.minBitrateMbps)
            .putString("bitrate_mode", c.bitrateMode.name)
            .putInt("keyframe_sec", c.keyframeIntervalSec)
            .putBoolean("adaptive_bitrate", c.adaptiveBitrate)
            .putBoolean("capture_audio", c.captureAudio)
            .putInt("port", c.serverPort)
            .putBoolean("require_pin", c.requirePin)
            .putString("session_pin", c.sessionPin)
            .putBoolean("auto_external_display", c.autoLaunchExternalDisplay)
            .putInt("external_dpi", c.externalDisplayDpi)
            .putBoolean("keep_awake", c.keepScreenAwake)
            .putBoolean("landscape_lock", c.landscapeDesktopLock)
            .putBoolean("shizuku_boost", c.shizukuBoostEnabled)
            .apply()
    }

    companion object {
        private fun generatePin(): String = "%06d".format(Random.nextInt(0, 1_000_000))
    }
}
