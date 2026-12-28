package com.dexpro.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import androidx.core.app.NotificationCompat
import com.dexpro.app.DexProApp
import com.dexpro.app.MainActivity
import com.dexpro.app.R
import com.dexpro.app.desktop.DexDesktopPresentation
import com.dexpro.app.input.DexAccessibilityService
import com.dexpro.app.model.QualityPreset
import com.dexpro.app.model.StreamMode
import com.dexpro.app.model.StreamState
import com.dexpro.app.server.DexWebServer
import com.dexpro.app.stream.AdaptiveBitrateController
import com.dexpro.app.stream.AudioStreamCapture
import com.dexpro.app.stream.Fmp4Muxer
import com.dexpro.app.stream.VideoStreamEncoder
import com.dexpro.app.util.AppCatalog
import com.dexpro.app.util.CoordinateMapper
import com.dexpro.app.util.DexEventBus
import com.dexpro.app.util.NetworkAndDeviceUtils
import com.dexpro.app.util.NsdAdvertiser
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Keep-alive foreground service powering BOTH:
 * - Independent 1080p60 DeX Desktop Mode (private VirtualDisplay + DexDesktopPresentation — NO phone mirroring!)
 * - Mirror Phone Screen Mode (MediaProjection + internal audio)
 * - Physical HDMI / USB-C External Monitor Desktop Mode
 * - Universal HTTP/MSE fMP4 + WebCodecs + /tv + /live.mp4 server
 */
class DexForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var videoEncoder: VideoStreamEncoder? = null
    private var audioCapture: AudioStreamCapture? = null
    private var webServer: DexWebServer? = null
    private var virtualDesktopPresentation: DexDesktopPresentation? = null
    private var externalPresentation: DexDesktopPresentation? = null
    private var fmp4Muxer: Fmp4Muxer? = null
    private var nsdAdvertiser: NsdAdvertiser? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var displayManager: DisplayManager? = null
    private var connectivityManager: ConnectivityManager? = null

    private lateinit var abrController: AdaptiveBitrateController
    private val droppedFrames = AtomicLong(0)
    private val droppedInWindow = AtomicLong(0)
    private var startTimestampMs = 0L
    private var activeStreamMode: StreamMode = StreamMode.DESKTOP

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshExternalDisplay()
        override fun onDisplayRemoved(displayId: Int) = refreshExternalDisplay()
        override fun onDisplayChanged(displayId: Int) = refreshExternalDisplay()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNetworkUrls()
        override fun onLost(network: Network) = refreshNetworkUrls()
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            val t = DexEventBus.telemetry.value
            if (t.state == StreamState.STREAMING || t.state == StreamState.STARTING) {
                val uptime = ((System.currentTimeMillis() - startTimestampMs) / 1000L).coerceAtLeast(0L)
                val dropsNow = droppedInWindow.getAndSet(0).toInt()
                val newBps = abrController.onWindowSample(t.rttMs, dropsNow)
                if (newBps != null) {
                    videoEncoder?.setDynamicBitrate(newBps)
                    DexEventBus.log("ABR", "Smoothed bitrate to ${newBps / 1_000_000f} Mbps (1080p locked)")
                }

                val ips = NetworkAndDeviceUtils.getLocalIpv4Addresses()
                val cfg = (application as DexProApp).preferences.config.value
                val url = if (ips.isNotEmpty()) "http://${ips.first()}:${cfg.serverPort}" else "http://127.0.0.1:${cfg.serverPort}"

                DexEventBus.updateTelemetry {
                    it.copy(
                        uptimeSeconds = uptime,
                        localIps = ips,
                        serverUrl = url,
                        usbUrl = "http://127.0.0.1:${cfg.serverPort}",
                        targetBitrateMbps = abrController.getCurrentBitrateMbps().toInt(),
                        droppedFrames = droppedFrames.get()
                    )
                }

                webServer?.broadcastControl(JSONObject().apply {
                    put("type", "telemetry")
                    put("droppedFrames", droppedFrames.get())
                    put("bitrateMbps", abrController.getCurrentBitrateMbps())
                    put("streamMode", activeStreamMode.name)
                })

                updateNotification(url, t.width, t.height, t.actualFps, t.connectedClients)
            }
            mainHandler.postDelayed(this, 1500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayManager?.registerDisplayListener(displayListener, mainHandler)

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }

        nsdAdvertiser = NsdAdvertiser(this)

        val cfg = (application as DexProApp).preferences.config.value
        abrController = AdaptiveBitrateController(
            maxBitrateMbps = cfg.targetBitrateMbps,
            minBitrateMbps = cfg.minBitrateMbps,
            enabled = cfg.adaptiveBitrate
        )
        refreshExternalDisplay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_DESKTOP_STREAM -> {
                startForegroundSafe(hasProjection = false)
                beginStreaming(mode = StreamMode.DESKTOP, resultCode = Activity.RESULT_CANCELED, resultData = null)
            }
            ACTION_START_STREAM -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                startForegroundSafe(hasProjection = true)
                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    beginStreaming(mode = StreamMode.MIRROR, resultCode = resultCode, resultData = resultData)
                } else {
                    DexEventBus.updateTelemetry {
                        it.copy(state = StreamState.ERROR, errorMessage = "Screen capture permission was denied.")
                    }
                    stopSelf()
                }
            }
            ACTION_START_EXTERNAL_DESKTOP -> {
                startForegroundSafe(hasProjection = false)
                refreshExternalDisplay(forceLaunch = true)
            }
            ACTION_STOP_STREAM -> {
                stopStreaming()
                stopSelf()
            }
            ACTION_REQUEST_KEYFRAME -> {
                videoEncoder?.requestKeyframe()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopStreaming()
        dismissExternalPresentation()
        displayManager?.unregisterDisplayListener(displayListener)
        try {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun refreshNetworkUrls() {
        mainHandler.post {
            val ips = NetworkAndDeviceUtils.getLocalIpv4Addresses()
            val cfg = (application as DexProApp).preferences.config.value
            val url = if (ips.isNotEmpty()) "http://${ips.first()}:${cfg.serverPort}" else "http://127.0.0.1:${cfg.serverPort}"
            DexEventBus.updateTelemetry {
                it.copy(localIps = ips, serverUrl = url, usbUrl = "http://127.0.0.1:${cfg.serverPort}")
            }
        }
    }

    private fun startForegroundSafe(hasProjection: Boolean) {
        val notification = buildNotification("Starting DexPro 1080p60…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (hasProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (hasProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun beginStreaming(mode: StreamMode, resultCode: Int, resultData: Intent?) {
        stopStreaming()
        activeStreamMode = mode
        val prefs = (application as DexProApp).preferences
        val cfg = prefs.config.value

        acquireLocks()
        startTimestampMs = System.currentTimeMillis()
        droppedFrames.set(0)
        droppedInWindow.set(0)
        abrController.configure(cfg.targetBitrateMbps, cfg.minBitrateMbps, cfg.adaptiveBitrate)

        val dm = resources.displayMetrics
        // DeX Desktop Mode is ALWAYS crisp 1920×1080 (or target preset) landscape!
        val (streamW, streamH) = if (mode == StreamMode.DESKTOP) {
            if (cfg.lockResolution1080p || cfg.targetWidth >= 1920) 1920 to 1080 else 1280 to 720
        } else {
            CoordinateMapper.computeAlignedStreamSize(
                sourceWidth = dm.widthPixels,
                sourceHeight = dm.heightPixels,
                maxWidth = cfg.targetWidth,
                maxHeight = cfg.targetHeight,
                lockExactLandscape1080p = cfg.lockResolution1080p
            )
        }

        val muxer = Fmp4Muxer(width = streamW, height = streamH, targetFps = cfg.targetFps)
        fmp4Muxer = muxer

        val ips = NetworkAndDeviceUtils.getLocalIpv4Addresses()
        val url = if (ips.isNotEmpty()) "http://${ips.first()}:${cfg.serverPort}" else "http://127.0.0.1:${cfg.serverPort}"

        DexEventBus.updateTelemetry {
            it.copy(
                state = StreamState.STARTING,
                streamMode = mode,
                virtualDisplayId = -1,
                errorMessage = null,
                localIps = ips,
                serverUrl = url,
                usbUrl = "http://127.0.0.1:${cfg.serverPort}",
                width = streamW,
                height = streamH,
                targetFps = cfg.targetFps,
                targetBitrateMbps = cfg.targetBitrateMbps,
                codecLabel = cfg.codec.shortLabel,
                resolutionLocked = cfg.lockResolution1080p,
                transportLabel = if (mode == StreamMode.DESKTOP) "DeX Desktop Ready" else "Mirror Ready"
            )
        }

        val server = DexWebServer(
            context = this,
            config = cfg,
            onClientCountChanged = { count ->
                DexEventBus.updateTelemetry {
                    it.copy(
                        connectedClients = count,
                        transportLabel = if (count > 0) "${mode.label} Live ($count)" else "Waiting for device"
                    )
                }
            },
            onClientJoined = { videoEncoder?.getCachedConfigPacket() },
            onMseInitSegment = { muxer.getInitSegment() },
            onRequestKeyframe = { videoEncoder?.requestKeyframe() },
            onControlMessage = { json, session -> handleControlMessage(json, session) },
            onFrameDropped = {
                droppedFrames.incrementAndGet()
                droppedInWindow.incrementAndGet()
            },
            onRttMeasured = { rtt ->
                DexEventBus.updateTelemetry { it.copy(rttMs = rtt) }
            },
            getAppsJson = {
                JSONArray().apply {
                    AppCatalog.loadLaunchableApps(this@DexForegroundService).forEach { app ->
                        put(JSONObject().apply {
                            put("packageName", app.packageName)
                            put("label", app.label)
                            put("category", app.category)
                        })
                    }
                }
            },
            getStatusJson = {
                val t = DexEventBus.telemetry.value
                val liveCfg = prefs.config.value
                JSONObject().apply {
                    put("app", "DexPro")
                    put("model", Build.MODEL)
                    put("streamMode", activeStreamMode.name)
                    put("virtualDisplayId", t.virtualDisplayId)
                    put("width", t.width)
                    put("height", t.height)
                    put("fps", t.actualFps)
                    put("targetFps", liveCfg.targetFps)
                    put("codec", t.codecLabel)
                    put("mseCodec", muxer.getCodecString())
                    put("preset", liveCfg.preset.name)
                    put("requirePin", liveCfg.requirePin)
                    put("droppedFrames", t.droppedFrames)
                    put("resolutionLocked", liveCfg.lockResolution1080p)
                }
            },
            onLog = { tag, msg, isErr -> DexEventBus.log(tag, msg, isErr) }
        )

        if (!server.start()) {
            DexEventBus.updateTelemetry {
                it.copy(state = StreamState.ERROR, errorMessage = "Port ${cfg.serverPort} is already in use.")
            }
            releaseLocks()
            return
        }
        webServer = server
        server.updateStreamSize(streamW, streamH)
        nsdAdvertiser?.start(cfg.serverPort)

        var projection: MediaProjection? = null
        if (mode == StreamMode.MIRROR) {
            val projectionMgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = try {
                if (resultData != null) projectionMgr.getMediaProjection(resultCode, resultData) else null
            } catch (e: Exception) {
                Log.e(TAG, "getMediaProjection failed", e)
                null
            }
            if (projection == null) {
                DexEventBus.updateTelemetry {
                    it.copy(state = StreamState.ERROR, errorMessage = "Unable to obtain MediaProjection token.")
                }
                server.stop()
                webServer = null
                releaseLocks()
                return
            }
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    DexEventBus.log("Projection", "System stopped MediaProjection session")
                    mainHandler.post {
                        stopStreaming()
                        stopSelf()
                    }
                }
            }, mainHandler)
            mediaProjection = projection
        }

        val density = if (mode == StreamMode.DESKTOP) cfg.externalDisplayDpi.coerceIn(140, 320) else dm.densityDpi

        val encoder = VideoStreamEncoder(
            projection = projection,
            displayManager = displayManager,
            config = cfg,
            displayDensityDpi = density,
            streamWidth = streamW,
            streamHeight = streamH,
            onEncodedPacket = { packet, isKey, isCfg ->
                server.broadcastVideo(packet, isKey, isCfg)
            },
            onRawAnnexB = { bytes, ptsUs, isKey, isCfg, isHevc ->
                if (!isHevc) {
                    if (isCfg) {
                        muxer.onCodecConfig(bytes)?.let { initSeg -> server.broadcastFmp4Init(initSeg) }
                    } else {
                        val prevInit = muxer.getInitSegment()
                        muxer.muxVideoSample(bytes, ptsUs, isKey)?.let { seg ->
                            val curInit = muxer.getInitSegment()
                            if (curInit != null && curInit !== prevInit) {
                                server.broadcastFmp4Init(curInit)
                            }
                            server.broadcastFmp4Segment(seg, isKey)
                        }
                    }
                }
            },
            onVirtualDisplayReady = { display ->
                if (mode == StreamMode.DESKTOP) {
                    DexEventBus.updateTelemetry { it.copy(virtualDisplayId = display.displayId) }
                    mainHandler.post { showVirtualDesktopPresentation(display) }
                }
            },
            onCodecReady = { name, w, h, activeCodec ->
                muxer.configureSize(w, h, cfg.targetFps)
                DexEventBus.log("Encoder", "${mode.label} locked ${w}×${h} @ ${cfg.targetFps}fps via $name (${activeCodec.shortLabel})")
                DexEventBus.updateTelemetry {
                    it.copy(
                        state = StreamState.STREAMING,
                        width = w,
                        height = h,
                        encoderName = name,
                        codecLabel = activeCodec.shortLabel
                    )
                }
            },
            onStatsSample = { fps, mbps, keyframes, frames ->
                DexEventBus.updateTelemetry {
                    it.copy(
                        actualFps = fps,
                        actualBitrateMbps = mbps,
                        keyframesSent = keyframes,
                        framesSent = frames
                    )
                }
            },
            onError = { err ->
                DexEventBus.log("Encoder", err, isError = true)
                DexEventBus.updateTelemetry {
                    it.copy(state = StreamState.ERROR, errorMessage = err)
                }
            }
        )
        videoEncoder = encoder
        encoder.start()

        // Internal audio capture requires MediaProjection (Mirror mode)
        if (mode == StreamMode.MIRROR && projection != null && cfg.captureAudio) {
            val audio = AudioStreamCapture(
                projection = projection,
                onAudioPacket = { pkt -> server.broadcastAudio(pkt) },
                onStatusChanged = { active ->
                    DexEventBus.updateTelemetry { it.copy(audioActive = active) }
                }
            )
            audioCapture = audio
            if (audio.start()) {
                DexEventBus.log("Audio", "Internal 48kHz stereo capture active")
            }
        }

        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.post(watchdogRunnable)
    }

    private fun handleControlMessage(json: JSONObject, session: DexWebServer.ClientSession) {
        val type = json.optString("type")
        val desktop = if (activeStreamMode == StreamMode.DESKTOP) virtualDesktopPresentation else null
        val a11y = DexAccessibilityService.instance

        when (type) {
            "request_keyframe" -> videoEncoder?.requestKeyframe()

            // Smooth DeX desktop cursor & floating window drag (ZERO AccessibilityService required!)
            "move" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                desktop?.injectCursorMove(x, y)
            }
            "mousedown" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                val btn = json.optInt("button", 0)
                if (desktop != null) {
                    desktop.injectPointerDown(x, y, btn)
                } else if (btn == 2) {
                    a11y?.performGlobal("back")
                } else if (btn == 1) {
                    a11y?.performGlobal("home")
                }
            }
            "mouseup" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                desktop?.injectPointerUp(x, y)
            }
            "scroll" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                val dy = json.optDouble("dy", -0.18).toFloat()
                if (desktop != null) {
                    desktop.injectScroll(x, y, dy)
                } else {
                    val sy = x.let { y.coerceIn(0.15f, 0.85f) }
                    a11y?.performSwipeNormalized(x, sy, x, (sy + dy).coerceIn(0.05f, 0.95f), 140L)
                }
            }
            "tap" -> {
                val x = json.optDouble("x", 0.5).toFloat()
                val y = json.optDouble("y", 0.5).toFloat()
                val dur = json.optLong("durationMs", 45L)
                if (desktop != null) desktop.injectTap(x, y) else a11y?.performTapNormalized(x, y, dur)
            }
            "swipe" -> {
                val x1 = json.optDouble("x1", 0.5).toFloat()
                val y1 = json.optDouble("y1", 0.5).toFloat()
                val x2 = json.optDouble("x2", 0.5).toFloat()
                val y2 = json.optDouble("y2", 0.5).toFloat()
                val dur = json.optLong("durationMs", 160L)
                if (desktop != null) {
                    desktop.injectScroll(x1, y1, (y2 - y1))
                } else {
                    a11y?.performSwipeNormalized(x1, y1, x2, y2, dur)
                }
            }
            "action" -> {
                val action = json.optString("action")
                if (desktop != null) desktop.handleGlobalAction(action) else a11y?.performGlobal(action)
            }
            "text" -> {
                val text = json.optString("text")
                if (text.isNotEmpty()) {
                    if (desktop != null) desktop.injectText(text) else a11y?.injectText(text)
                }
            }
            "key" -> {
                val key = json.optString("key")
                if (desktop != null) desktop.injectKey(key) else a11y?.handleSpecialKey(key)
            }
            "launch_app" -> {
                val pkg = json.optString("package")
                val adjacent = json.optBoolean("adjacent", true)
                if (pkg.isNotBlank()) {
                    mainHandler.post {
                        AppCatalog.launchApp(this, pkg, adjacentWindow = adjacent)
                        DexEventBus.log("Desktop", "Launched $pkg")
                    }
                }
            }
            "preset" -> {
                val preset = QualityPreset.fromName(json.optString("preset"))
                val prefs = (application as DexProApp).preferences
                prefs.applyPreset(preset)
                abrController.configure(preset.bitrateMbps, preset.minBitrateMbps, prefs.config.value.adaptiveBitrate)
                videoEncoder?.setDynamicBitrate(preset.bitrateMbps * 1_000_000)
                videoEncoder?.requestKeyframe()
                DexEventBus.updateTelemetry {
                    it.copy(targetBitrateMbps = preset.bitrateMbps, targetFps = preset.fps)
                }
                DexEventBus.log("Quality", "Switched to ${preset.label}")
            }
            "clipboard_push" -> {
                val text = json.optString("text")
                mainHandler.post {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("DexPro", text))
                    desktop?.injectText(text)
                    DexEventBus.log("Clipboard", "Received ${text.length} chars from PC")
                }
            }
            "clipboard_pull" -> {
                mainHandler.post {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    session.sendJson(JSONObject().put("type", "clipboard").put("text", txt))
                }
            }
        }
    }

    private fun showVirtualDesktopPresentation(display: Display) {
        dismissVirtualDesktopPresentation()
        try {
            val prefs = (application as DexProApp).preferences
            val pres = DexDesktopPresentation(
                outerContext = this,
                display = display,
                pinnedPackagesProvider = { prefs.getPinnedPackages() },
                notesGetter = { prefs.getDesktopNotes() },
                notesSetter = { prefs.setDesktopNotes(it) }
            )
            pres.show()
            virtualDesktopPresentation = pres
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show Virtual Desktop presentation", e)
            DexEventBus.log("Desktop", "Virtual desktop launch failed: ${e.message}", isError = true)
        }
    }

    private fun dismissVirtualDesktopPresentation() {
        try {
            virtualDesktopPresentation?.dismiss()
        } catch (_: Exception) {
        }
        virtualDesktopPresentation = null
    }

    private fun refreshExternalDisplay(forceLaunch: Boolean = false) {
        val ext = NetworkAndDeviceUtils.getFirstExternalDisplay(this)
        val cfg = (application as DexProApp).preferences.config.value
        if (ext != null) {
            val mode = ext.mode
            DexEventBus.updateTelemetry {
                it.copy(
                    externalDisplayConnected = true,
                    externalDisplayName = ext.name,
                    externalDisplayResolution = "${mode.physicalWidth}×${mode.physicalHeight} @ ${mode.refreshRate.toInt()}Hz"
                )
            }
            if ((cfg.autoLaunchExternalDisplay || forceLaunch) &&
                (externalPresentation == null || externalPresentation?.display?.displayId != ext.displayId)
            ) {
                showExternalPresentation(ext)
            }
        } else {
            dismissExternalPresentation()
            DexEventBus.updateTelemetry {
                it.copy(
                    externalDisplayConnected = false,
                    externalDisplayName = null,
                    externalDisplayResolution = null
                )
            }
        }
    }

    private fun showExternalPresentation(display: Display) {
        dismissExternalPresentation()
        try {
            val prefs = (application as DexProApp).preferences
            val pres = DexDesktopPresentation(
                outerContext = this,
                display = display,
                pinnedPackagesProvider = { prefs.getPinnedPackages() },
                notesGetter = { prefs.getDesktopNotes() },
                notesSetter = { prefs.setDesktopNotes(it) }
            )
            pres.show()
            externalPresentation = pres
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show External Desktop", e)
            DexEventBus.log("Display", "External desktop launch failed: ${e.message}", isError = true)
        }
    }

    private fun dismissExternalPresentation() {
        try {
            externalPresentation?.dismiss()
        } catch (_: Exception) {
        }
        externalPresentation = null
    }

    private fun stopStreaming() {
        mainHandler.removeCallbacks(watchdogRunnable)
        nsdAdvertiser?.stop()
        dismissVirtualDesktopPresentation()
        audioCapture?.stop()
        audioCapture = null
        videoEncoder?.stop()
        videoEncoder = null
        fmp4Muxer?.reset()
        fmp4Muxer = null
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
        webServer?.stop()
        webServer = null
        releaseLocks()
        DexEventBus.updateTelemetry {
            it.copy(
                state = StreamState.IDLE,
                virtualDisplayId = -1,
                actualFps = 0,
                actualBitrateMbps = 0f,
                connectedClients = 0,
                audioActive = false,
                transportLabel = "Idle"
            )
        }
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DexPro::StreamWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "DexPro::LowLatencyWifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DexForegroundService::class.java).apply { action = ACTION_STOP_STREAM },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (activeStreamMode == StreamMode.DESKTOP) {
            "DexPro 1080p60 DeX Desktop Active"
        } else {
            "DexPro 1080p60 Mirror Active"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification(url: String, w: Int, h: Int, fps: Int, clients: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification("$url • ${w}×${h}@${fps} • $clients device(s)"))
    }

    companion object {
        private const val TAG = "DexForegroundService"
        private const val CHANNEL_ID = "dexpro_stream_channel"
        private const val NOTIFICATION_ID = 4201

        const val ACTION_START_DESKTOP_STREAM = "com.dexpro.app.ACTION_START_DESKTOP_STREAM"
        const val ACTION_START_STREAM = "com.dexpro.app.ACTION_START_STREAM"
        const val ACTION_STOP_STREAM = "com.dexpro.app.ACTION_STOP_STREAM"
        const val ACTION_START_EXTERNAL_DESKTOP = "com.dexpro.app.ACTION_START_EXTERNAL_DESKTOP"
        const val ACTION_REQUEST_KEYFRAME = "com.dexpro.app.ACTION_REQUEST_KEYFRAME"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}
