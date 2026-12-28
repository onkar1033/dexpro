package com.dexpro.app.desktop

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.dexpro.app.model.DesktopAppInfo
import com.dexpro.app.shizuku.ShizukuBridge
import com.dexpro.app.util.AppCatalog
import com.dexpro.app.util.DexEventBus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Flagship, hardware-accelerated Samsung DeX / One UI 7–style desktop workspace.
 * Shared identically by:
 * - Fullscreen landscape phone / Miracast / Smart View projector mode (DexDesktopActivity — 120Hz zero lag!)
 * - Streamed 1080p60 virtual desktop (laptop, PC, TV, projector over Wi-Fi or USB)
 * - Physical HDMI / USB-C external monitors (DexDesktopPresentation)
 */
@SuppressLint("ViewConstructor")
class DexDesktopView(
    context: Context,
    private val targetDisplay: Display,
    private var desktopW: Int,
    private var desktopH: Int,
    private val isOnPhoneMiracastMode: Boolean,
    private val wallpaperGetter: () -> Int,
    private val wallpaperSetter: (Int) -> Unit,
    private val notesGetter: () -> String,
    private val notesSetter: (String) -> Unit,
    private val onExitRequested: (() -> Unit)? = null
) : FrameLayout(context), DexEventBus.DesktopInputSink {

    private val handler = Handler(Looper.getMainLooper())
    private val scaleUnit: Float = (minOf(desktopW, desktopH).coerceAtLeast(600) / 720f).coerceIn(0.85f, 1.85f)
    private fun px(dp: Int): Int = (dp * scaleUnit).toInt().coerceAtLeast(1)

    private val taskbarHeight = px(52)
    private val dockMarginBottom = px(10)
    private val effectiveTaskbarArea = taskbarHeight + dockMarginBottom + px(6)

    private lateinit var wallpaperBg: View
    private lateinit var windowLayer: FrameLayout
    private lateinit var snapPreview: View
    private lateinit var dockCenterRow: LinearLayout
    private lateinit var startMenuOverlay: FrameLayout
    private lateinit var contextMenuOverlay: FrameLayout
    private lateinit var cursorView: CursorOverlayView
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var batteryView: TextView

    private val windows = mutableListOf<DesktopWindow>()
    private var nextWindowId = 1
    private var activeBrowserWebView: WebView? = null
    private var focusedEditText: EditText? = null
    private var apps: List<DesktopAppInfo> = emptyList()

    private var pointerDownTime = 0L
    private var isPointerDown = false
    private var lastCursorX = desktopW / 2f
    private var lastCursorY = desktopH / 2f

    // Presentation stopwatch state
    private var stopwatchRunning = false
    private var stopwatchElapsedMs = 0L
    private var stopwatchStartTs = 0L

    private val wallpapers = listOf(
        WallpaperSpec("Midnight Aurora", intArrayOf(0xFF040812.toInt(), 0xFF0B1F3A.toInt(), 0xFF15193B.toInt(), 0xFF071120.toInt())),
        WallpaperSpec("One UI Dusk", intArrayOf(0xFF0A0F2C.toInt(), 0xFF1B2358.toInt(), 0xFF3A1D5E.toInt(), 0xFF0D1330.toInt())),
        WallpaperSpec("Emerald Nebula", intArrayOf(0xFF061116.toInt(), 0xFF0B2E36.toInt(), 0xFF0D3B38.toInt(), 0xFF050E12.toInt())),
        WallpaperSpec("Matte Graphite", intArrayOf(0xFF0C0F14.toInt(), 0xFF161B22.toInt(), 0xFF1F2630.toInt(), 0xFF0A0D11.toInt()))
    )

    private data class WallpaperSpec(val name: String, val colors: IntArray)

    private data class DesktopWindow(
        val id: Int,
        val kind: String,
        val title: String,
        val iconEmoji: String,
        val container: FrameLayout,
        var savedBounds: DesktopWindowGeometry.WindowBounds,
        var maximized: Boolean = false,
        var minimized: Boolean = false,
        val onRefresh: (() -> Unit)? = null
    )

    private val uiTicker = object : Runnable {
        override fun run() {
            updateTray()
            windows.filter { !it.minimized && (it.kind == "monitor" || it.kind == "clock") }
                .forEach { it.onRefresh?.invoke() }
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        setLayerType(View.LAYER_TYPE_NONE, null)
        apps = AppCatalog.loadLaunchableApps(context)
        buildWorkspace()
        updateTray()
        handler.post(uiTicker)
        // Open Monitor / Launchpad cleanly so desktop feels immediately alive & premium
        openControlCenterWindow()
    }

    fun updateSize(newW: Int, newH: Int) {
        if (newW <= 100 || newH <= 100) return
        if (newW == desktopW && newH == desktopH) return
        desktopW = newW
        desktopH = newH
        windows.forEach { w ->
            val lp = w.container.layoutParams as FrameLayout.LayoutParams
            val clamped = if (w.maximized) {
                DesktopWindowGeometry.maximizeBounds(desktopW, desktopH, effectiveTaskbarArea)
            } else {
                DesktopWindowGeometry.clampWindowBounds(w.savedBounds, desktopW, desktopH, effectiveTaskbarArea)
            }
            lp.leftMargin = clamped.x
            lp.topMargin = clamped.y
            lp.width = clamped.width
            lp.height = clamped.height
            w.container.layoutParams = lp
        }
    }

    fun attachAsInputSink() {
        DexEventBus.attachDesktopInputSink(this)
    }

    fun detach() {
        handler.removeCallbacks(uiTicker)
        if (DexEventBus.activeInputSink === this) {
            DexEventBus.attachDesktopInputSink(null)
        }
        windows.forEach { destroyWebViews(it.container) }
    }

    private fun destroyWebViews(v: View) {
        if (v is WebView) {
            try {
                v.stopLoading()
                v.destroy()
            } catch (_: Exception) {
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) destroyWebViews(v.getChildAt(i))
        }
    }

    private fun buildWorkspace() {
        // 1. Hardware-rendered aurora wallpaper
        wallpaperBg = View(context)
        applyWallpaper(wallpaperGetter())
        addView(wallpaperBg, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 2. Subtle frosted ambient desktop orb (pure draw layer, zero bitmap memory!)
        addView(AmbientGlowView(context), LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 3. Desktop watermark
        val brand = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = 0.22f
        }
        brand.addView(TextView(context).apply {
            text = "DexPro"
            setTextColor(Color.WHITE)
            textSize = 28f * (scaleUnit / 1.15f)
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        brand.addView(TextView(context).apply {
            text = if (isOnPhoneMiracastMode) "Desktop Mode  •  Ready for Projector / Smart View"
            else "1080p60 Desktop  •  Display #${targetDisplay.displayId}"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 10.5f * (scaleUnit / 1.05f)
            gravity = Gravity.CENTER
        })
        addView(brand, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        // 4. Left desktop icons column (Samsung DeX layout!)
        addView(
            buildDesktopIcons(),
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.TOP
            ).apply {
                setMargins(px(14), px(14), 0, effectiveTaskbarArea)
            }
        )

        // 5. Window snap preview highlight (visible while dragging to edge)
        snapPreview = View(context).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2A22D3EE"))
                cornerRadius = px(14).toFloat()
                setStroke(px(2), Color.parseColor("#CC22D3EE"))
            }
        }
        addView(snapPreview, LayoutParams(100, 100))

        // 6. Floating window layer
        windowLayer = FrameLayout(context)
        addView(windowLayer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 7. Start Menu frosted drawer
        startMenuOverlay = buildStartMenuOverlay()
        startMenuOverlay.visibility = View.GONE
        addView(startMenuOverlay, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 8. Right-click / long-press Context Menu
        contextMenuOverlay = buildContextMenuOverlay()
        contextMenuOverlay.visibility = View.GONE
        addView(contextMenuOverlay, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 9. Floating glassmorphic Samsung One UI 7 / DeX Taskbar Pill
        addView(
            buildFloatingTaskbar(),
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                taskbarHeight,
                Gravity.BOTTOM
            ).apply {
                setMargins(px(12), 0, px(12), dockMarginBottom)
            }
        )

        // 10. Live crisp cursor overlay (only visible when driven by laptop mouse / trackpad)
        cursorView = CursorOverlayView(context).apply {
            visibility = if (isOnPhoneMiracastMode) View.GONE else View.VISIBLE
            isClickable = false
            isFocusable = false
        }
        addView(cursorView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        cursorView.setCursor(lastCursorX, lastCursorY)
    }

    private fun applyWallpaper(index: Int) {
        val spec = wallpapers[index.coerceIn(0, wallpapers.lastIndex)]
        wallpaperBg.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, spec.colors)
        wallpaperSetter(index.coerceIn(0, wallpapers.lastIndex))
    }

    private fun buildDesktopIcons(): View {
        val wrap = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val items = listOf(
            Triple("🌐", "Browser") { openBrowserWindow("https://www.google.com") },
            Triple("▶", "YouTube") { openBrowserWindow("https://www.youtube.com") },
            Triple("📁", "My Files") { openFilesWindow() },
            Triple("📝", "Notes") { openNotesWindow() },
            Triple("🧮", "Calculator") { openCalculatorWindow() },
            Triple("⏱", "Clock") { openClockWindow() },
            Triple("📊", "Monitor") { openControlCenterWindow() },
            Triple("⚙", "Settings") { openSettingsWindow() }
        )
        items.forEach { (emoji, label, cb) ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(px(6), px(7), px(6), px(7))
                layoutParams = LinearLayout.LayoutParams(px(68), px(66)).apply { bottomMargin = px(6) }
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2A0F1A2E"))
                    cornerRadius = px(12).toFloat()
                    setStroke(1, Color.parseColor("#22FFFFFF"))
                }
                setOnClickListener { cb() }
            }
            tile.addView(TextView(context).apply {
                text = emoji
                textSize = 18f
                gravity = Gravity.CENTER
            })
            tile.addView(TextView(context).apply {
                text = label
                textSize = 9.5f
                setTextColor(Color.parseColor("#F1F5F9"))
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, px(2), 0, 0)
            })
            col.addView(tile)
        }
        wrap.addView(col)
        return wrap
    }

    private fun buildFloatingTaskbar(): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(10), px(4), px(12), px(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60B1222"))
                cornerRadius = px(18).toFloat()
                setStroke(px(1), Color.parseColor("#3D94A3B8"))
            }
            elevation = px(14).toFloat()
        }

        // Start / App Drawer button
        val startBtn = TextView(context).apply {
            text = "⊞"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#04101B"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = px(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(px(38), px(36)).apply { marginEnd = px(6) }
            setOnClickListener { toggleStartMenu() }
        }
        bar.addView(startBtn)

        // Show Desktop / Home button
        val homeBtn = TextView(context).apply {
            text = "⌂"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E2E8F0"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#331E293B"))
                cornerRadius = px(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(8) }
            setOnClickListener { minimizeAllWindows() }
        }
        bar.addView(homeBtn)

        // Center Dock + Running Window Indicators
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        dockCenterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(dockCenterRow)
        bar.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        rebuildDock()

        // Cast / Smart View button
        val castBtn = TextView(context).apply {
            text = "CAST"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#22D3EE"))
            gravity = Gravity.CENTER
            setPadding(px(9), px(5), px(9), px(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2222D3EE"))
                cornerRadius = px(9).toFloat()
                setStroke(1, Color.parseColor("#6622D3EE"))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = px(6); marginEnd = px(6)
            }
            setOnClickListener { openCastPicker() }
        }
        bar.addView(castBtn)

        // Battery pill
        batteryView = TextView(context).apply {
            textSize = 10f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(px(6), 0, px(6), 0)
        }
        bar.addView(batteryView)

        // Clock + date stack
        val clockCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(px(6), 0, px(4), 0)
            setOnClickListener { openClockWindow() }
        }
        clockView = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
        }
        dateView = TextView(context).apply {
            textSize = 8.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        clockCol.addView(clockView)
        clockCol.addView(dateView)
        bar.addView(clockCol)

        if (onExitRequested != null) {
            val exitBtn = TextView(context).apply {
                text = "✕"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#FDA4AF"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33F43F5E"))
                    cornerRadius = px(9).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(px(28), px(28)).apply { marginStart = px(6) }
                setOnClickListener { onExitRequested.invoke() }
            }
            bar.addView(exitBtn)
        }

        return bar
    }

    private fun rebuildDock() {
        if (!::dockCenterRow.isInitialized) return
        dockCenterRow.removeAllViews()

        val pinned = listOf(
            Triple("browser", "🌐", "Browser") to { openBrowserWindow("https://www.google.com") },
            Triple("files", "📁", "Files") to { openFilesWindow() },
            Triple("notes", "📝", "Notes") to { openNotesWindow() },
            Triple("calc", "🧮", "Calc") to { openCalculatorWindow() },
            Triple("clock", "⏱", "Clock") to { openClockWindow() },
            Triple("monitor", "📊", "Monitor") to { openControlCenterWindow() },
            Triple("settings", "⚙", "Settings") to { openSettingsWindow() }
        )
        pinned.forEach { (meta, openFn) ->
            val (kind, emoji, _) = meta
            val openWins = windows.filter { it.kind == kind }
            val isActive = openWins.any { !it.minimized }
            val isRunning = openWins.isNotEmpty()

            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(4) }
                background = GradientDrawable().apply {
                    setColor(if (isActive) Color.parseColor("#4422D3EE") else Color.parseColor("#1AFFFFFF"))
                    cornerRadius = px(11).toFloat()
                    if (isActive) setStroke(1, Color.parseColor("#8822D3EE"))
                }
                setOnClickListener {
                    if (openWins.isNotEmpty()) {
                        val w = openWins.last()
                        if (!w.minimized && windowLayer.getChildAt(windowLayer.childCount - 1) === w.container) {
                            w.minimized = true
                            w.container.visibility = View.GONE
                        } else {
                            w.minimized = false
                            w.container.visibility = View.VISIBLE
                            bringWindowToFront(w)
                        }
                        rebuildDock()
                    } else {
                        openFn()
                    }
                }
            }
            btn.addView(TextView(context).apply {
                text = emoji
                textSize = 15f
                gravity = Gravity.CENTER
            })
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(if (isActive) px(12) else px(5), px(2)).apply { topMargin = px(1) }
                background = GradientDrawable().apply {
                    setColor(
                        when {
                            isActive -> Color.parseColor("#22D3EE")
                            isRunning -> Color.parseColor("#94A3B8")
                            else -> Color.TRANSPARENT
                        }
                    )
                    cornerRadius = px(2).toFloat()
                }
            }
            btn.addView(dot)
            dockCenterRow.addView(btn)
        }
    }

    private fun openCastPicker() {
        try {
            val intent = Intent(Settings.ACTION_CAST_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Open Quick Settings → Smart View / Cast", Toast.LENGTH_SHORT).show()
        }
    }

    // -------------------------------------------------------------------------
    // Floating Window Manager (Hardware-Accelerated Drag + Edge Snap + Resize!)
    // -------------------------------------------------------------------------

    private fun bringWindowToFront(win: DesktopWindow) {
        win.container.bringToFront()
        startMenuOverlay.bringToFront()
        contextMenuOverlay.bringToFront()
        if (startMenuOverlay.visibility != View.VISIBLE && contextMenuOverlay.visibility != View.VISIBLE) {
            cursorView.bringToFront()
        }
        rebuildDock()
    }

    private fun createWindow(
        kind: String,
        emoji: String,
        title: String,
        widthFrac: Float,
        heightFrac: Float,
        contentView: View,
        onRefresh: (() -> Unit)? = null
    ) {
        val id = nextWindowId++
        val prefW = (desktopW * widthFrac).toInt().coerceIn(px(280), desktopW - px(40))
        val prefH = (desktopH * heightFrac).toInt().coerceIn(px(200), desktopH - effectiveTaskbarArea - px(20))
        val (ox, oy) = DesktopWindowGeometry.cascadeOrigin(windows.size, desktopW, desktopH, effectiveTaskbarArea)
        val bounds = DesktopWindowGeometry.clampWindowBounds(
            DesktopWindowGeometry.WindowBounds(ox, oy, prefW, prefH),
            desktopW,
            desktopH,
            effectiveTaskbarArea,
            minWidth = px(260),
            minHeight = px(180)
        )

        val container = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50C1425"))
                cornerRadius = px(14).toFloat()
                setStroke(px(1), Color.parseColor("#6622D3EE"))
            }
            clipToOutline = true
            elevation = px(10).toFloat()
        }

        val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val titleBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), 0, px(8), 0)
            setBackgroundColor(Color.parseColor("#FF13203A"))
        }
        titleBar.addView(TextView(context).apply {
            text = "$emoji  $title"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F1F5F9"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })

        lateinit var win: DesktopWindow
        var dragStartX = 0f
        var dragStartY = 0f
        var startLeft = 0
        var startTop = 0
        var activeSnap = DesktopWindowGeometry.SnapZone.NONE

        titleBar.setOnTouchListener { _, ev ->
            val lp = container.layoutParams as LayoutParams
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    container.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    win.container.bringToFront()
                    cursorView.bringToFront()
                    dragStartX = ev.rawX
                    dragStartY = ev.rawY
                    startLeft = lp.leftMargin
                    startTop = lp.topMargin
                    activeSnap = DesktopWindowGeometry.SnapZone.NONE
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (win.maximized) {
                        val restoreW = win.savedBounds.width
                        val restoreH = win.savedBounds.height
                        lp.width = restoreW
                        lp.height = restoreH
                        win.maximized = false
                        startLeft = (ev.rawX - restoreW / 2f).toInt().coerceAtLeast(0)
                    }
                    val nx = (startLeft + (ev.rawX - dragStartX)).toInt()
                    val ny = (startTop + (ev.rawY - dragStartY)).toInt()
                    val clamped = DesktopWindowGeometry.clampWindowBounds(
                        DesktopWindowGeometry.WindowBounds(nx, ny, lp.width, lp.height),
                        desktopW, desktopH, effectiveTaskbarArea,
                        minWidth = px(260), minHeight = px(180)
                    )
                    lp.leftMargin = clamped.x
                    lp.topMargin = clamped.y
                    container.layoutParams = lp
                    win.savedBounds = clamped

                    activeSnap = DesktopWindowGeometry.detectSnapZone(ev.rawX, ev.rawY, desktopW)
                    if (activeSnap != DesktopWindowGeometry.SnapZone.NONE) {
                        val sb = DesktopWindowGeometry.boundsForSnapZone(activeSnap, desktopW, desktopH, effectiveTaskbarArea)
                        val spLp = snapPreview.layoutParams as LayoutParams
                        spLp.leftMargin = sb.x
                        spLp.topMargin = sb.y
                        spLp.width = sb.width
                        spLp.height = sb.height
                        snapPreview.layoutParams = spLp
                        snapPreview.visibility = View.VISIBLE
                    } else {
                        snapPreview.visibility = View.GONE
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    container.setLayerType(View.LAYER_TYPE_NONE, null)
                    snapPreview.visibility = View.GONE
                    if (activeSnap != DesktopWindowGeometry.SnapZone.NONE) {
                        val sb = DesktopWindowGeometry.boundsForSnapZone(activeSnap, desktopW, desktopH, effectiveTaskbarArea)
                        lp.leftMargin = sb.x
                        lp.topMargin = sb.y
                        lp.width = sb.width
                        lp.height = sb.height
                        container.layoutParams = lp
                        win.maximized = (activeSnap == DesktopWindowGeometry.SnapZone.MAXIMIZE)
                        activeSnap = DesktopWindowGeometry.SnapZone.NONE
                    }
                    true
                }
                else -> false
            }
        }

        // Window control dots (Minimize, Maximize, Close)
        titleBar.addView(winDotBtn("—", "#F59E0B") {
            win.minimized = true
            container.visibility = View.GONE
            rebuildDock()
        })
        titleBar.addView(winDotBtn("□", "#10B981") {
            val lp = container.layoutParams as LayoutParams
            if (!win.maximized) {
                win.savedBounds = DesktopWindowGeometry.WindowBounds(lp.leftMargin, lp.topMargin, lp.width, lp.height)
                val max = DesktopWindowGeometry.maximizeBounds(desktopW, desktopH, effectiveTaskbarArea)
                lp.leftMargin = max.x; lp.topMargin = max.y; lp.width = max.width; lp.height = max.height
                win.maximized = true
            } else {
                lp.leftMargin = win.savedBounds.x; lp.topMargin = win.savedBounds.y
                lp.width = win.savedBounds.width; lp.height = win.savedBounds.height
                win.maximized = false
            }
            container.layoutParams = lp
            bringWindowToFront(win)
        })
        titleBar.addView(winDotBtn("✕", "#F43F5E") {
            destroyWebViews(container)
            windowLayer.removeView(container)
            windows.remove(win)
            rebuildDock()
        })

        inner.addView(titleBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(34)))
        inner.addView(contentView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        container.addView(inner, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Corner resize grip handle
        val resizeHandle = TextView(context).apply {
            text = "◢"
            textSize = 10f
            setTextColor(Color.parseColor("#8822D3EE"))
            gravity = Gravity.CENTER
        }
        var rStartX = 0f; var rStartY = 0f; var rStartW = 0; var rStartH = 0
        resizeHandle.setOnTouchListener { _, ev ->
            val lp = container.layoutParams as LayoutParams
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    container.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    rStartX = ev.rawX; rStartY = ev.rawY; rStartW = lp.width; rStartH = lp.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val nw = (rStartW + (ev.rawX - rStartX)).toInt()
                    val nh = (rStartH + (ev.rawY - rStartY)).toInt()
                    val clamped = DesktopWindowGeometry.clampWindowBounds(
                        DesktopWindowGeometry.WindowBounds(lp.leftMargin, lp.topMargin, nw, nh),
                        desktopW, desktopH, effectiveTaskbarArea,
                        minWidth = px(260), minHeight = px(180)
                    )
                    lp.width = clamped.width; lp.height = clamped.height
                    container.layoutParams = lp
                    win.savedBounds = clamped
                    win.maximized = false
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    container.setLayerType(View.LAYER_TYPE_NONE, null)
                    true
                }
                else -> false
            }
        }
        container.addView(
            resizeHandle,
            LayoutParams(px(22), px(22), Gravity.BOTTOM or Gravity.END)
        )

        win = DesktopWindow(id, kind, title, emoji, container, bounds, onRefresh = onRefresh)
        windows.add(win)

        val lp = LayoutParams(bounds.width, bounds.height).apply {
            leftMargin = bounds.x
            topMargin = bounds.y
        }
        windowLayer.addView(container, lp)
        bringWindowToFront(win)
    }

    private fun winDotBtn(symbol: String, hex: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = symbol
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(hex))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#26FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(5) }
            setOnClickListener { onClick() }
        }

    // -------------------------------------------------------------------------
    // Built-In Flagship Desktop Apps
    // -------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun openBrowserWindow(initialUrl: String) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val navBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(8), px(5), px(8), px(5))
            setBackgroundColor(Color.parseColor("#FF0B1322"))
        }

        val urlInput = EditText(context).apply {
            setText(initialUrl)
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            hint = "Search or enter URL…"
            textSize = 11.5f
            isSingleLine = true
            setPadding(px(10), px(5), px(10), px(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF162338"))
                cornerRadius = px(8).toFloat()
            }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedEditText = this }
            setOnClickListener { focusedEditText = this }
        }

        val webView = WebView(context).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.userAgentString =
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url != null) urlInput.setText(url)
                }
            }
            webChromeClient = WebChromeClient()
            loadUrl(initialUrl)
        }
        activeBrowserWebView = webView

        val go: () -> Unit = {
            val raw = urlInput.text.toString().trim()
            val target = when {
                raw.startsWith("http://") || raw.startsWith("https://") -> raw
                raw.contains(".") && !raw.contains(" ") -> "https://$raw"
                else -> "https://www.google.com/search?q=${android.net.Uri.encode(raw)}"
            }
            webView.loadUrl(target)
        }
        urlInput.setOnKeyListener { _, keyCode, ev ->
            if (keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_UP) { go(); true } else false
        }

        navBar.addView(chipBtn("◀") { if (webView.canGoBack()) webView.goBack() })
        navBar.addView(chipBtn("▶") { if (webView.canGoForward()) webView.goForward() })
        navBar.addView(chipBtn("↻") { webView.reload() })
        navBar.addView(urlInput, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(5); marginEnd = px(5) })
        navBar.addView(chipBtn("Go") { go() })

        val bmRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(8), px(3), px(8), px(3))
            setBackgroundColor(Color.parseColor("#FF0F1A2D"))
        }
        listOf(
            "Google" to "https://www.google.com",
            "YouTube" to "https://www.youtube.com",
            "Wikipedia" to "https://www.wikipedia.org",
            "GitHub" to "https://github.com",
            "Gmail" to "https://mail.google.com"
        ).forEach { (n, u) ->
            bmRow.addView(TextView(context).apply {
                text = n; textSize = 10f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(px(8), px(2), px(8), px(2))
                setOnClickListener { webView.loadUrl(u) }
            })
        }

        content.addView(navBar)
        content.addView(bmRow)
        content.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        createWindow("browser", "🌐", "DeX Browser", 0.72f, 0.78f, content)
    }

    private fun openFilesWindow() {
        val listLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(10), px(12), px(10))
        }
        var activeDirName = "DexPro"
        val refresh: () -> Unit = {
            listLayout.removeAllViews()
            val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = when (activeDirName) {
                "DexPro" -> File(dl, "DexPro")
                "Downloads" -> dl
                else -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            }
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty().take(50)
            if (files.isEmpty()) {
                listLayout.addView(TextView(context).apply {
                    text = "No files in ${dir.name} yet."
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
            } else {
                files.forEach { f ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(px(10), px(8), px(10), px(8))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#FF152238"))
                            cornerRadius = px(8).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = px(5)
                        }
                    }
                    row.addView(TextView(context).apply {
                        text = if (f.isDirectory) "📂 ${f.name}" else "📄 ${f.name}"
                        textSize = 11f
                        setTextColor(Color.parseColor("#F1F5F9"))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        maxLines = 1
                    })
                    row.addView(TextView(context).apply {
                        text = if (f.isDirectory) "Folder" else "${(f.length() / 1024).coerceAtLeast(1)} KB"
                        textSize = 10f
                        setTextColor(Color.parseColor("#94A3B8"))
                    })
                    listLayout.addView(row)
                }
            }
        }
        refresh()

        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(8), px(5), px(8), px(5))
            setBackgroundColor(Color.parseColor("#FF0B1322"))
        }
        listOf("DexPro", "Downloads", "Documents").forEach { tab ->
            bar.addView(chipBtn(tab) { activeDirName = tab; refresh() })
        }
        bar.addView(chipBtn("↻") { refresh() })
        root.addView(bar)
        root.addView(ScrollView(context).apply { addView(listLayout) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        createWindow("files", "📁", "My Files", 0.50f, 0.62f, root, onRefresh = refresh)
    }

    private fun openNotesWindow() {
        val statusBar = TextView(context).apply {
            textSize = 10f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(px(12), px(4), px(12), px(4))
            setBackgroundColor(Color.parseColor("#FF0B1322"))
        }
        val editor = EditText(context).apply {
            setText(notesGetter())
            hint = "Write presentation notes or quick drafts — auto-saved…"
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            gravity = Gravity.TOP or Gravity.START
            setPadding(px(14), px(12), px(14), px(12))
            setBackgroundColor(Color.parseColor("#FF0C1526"))
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedEditText = this }
            setOnClickListener { focusedEditText = this }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val txt = s?.toString().orEmpty()
                    notesSetter(txt)
                    val words = txt.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                    statusBar.text = "$words words  •  ${txt.length} chars  •  Auto-saved"
                }
            })
        }
        val initial = editor.text.toString()
        val initWords = initial.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        statusBar.text = "$initWords words  •  ${initial.length} chars  •  Auto-saved"

        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(statusBar)
        focusedEditText = editor
        createWindow("notes", "📝", "Notes Studio", 0.44f, 0.58f, root)
    }

    private fun openCalculatorWindow() {
        var expr = ""
        val displayTxt = TextView(context).apply {
            text = "0"
            textSize = 26f
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(px(14), px(12), px(14), px(10))
            setBackgroundColor(Color.parseColor("#FF09111F"))
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FF0E1729"))
        }
        root.addView(displayTxt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(64)))

        val rows = listOf(
            listOf("C", "⌫", "%", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("0", ".", "=")
        )
        rows.forEach { keys ->
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(px(6), px(3), px(6), px(3))
            }
            keys.forEach { k ->
                val isOp = k in listOf("÷", "×", "−", "+", "=")
                val weight = if (k == "0") 2f else 1f
                val btn = TextView(context).apply {
                    text = k
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(if (k == "=") Color.parseColor("#04101B") else Color.parseColor("#F1F5F9"))
                    background = GradientDrawable().apply {
                        setColor(
                            when {
                                k == "=" -> Color.parseColor("#22D3EE")
                                isOp -> Color.parseColor("#FF253759")
                                else -> Color.parseColor("#FF18243A")
                            }
                        )
                        cornerRadius = px(10).toFloat()
                    }
                    setOnClickListener {
                        when (k) {
                            "C" -> { expr = ""; displayTxt.text = "0" }
                            "⌫" -> { expr = expr.dropLast(1); displayTxt.text = expr.ifEmpty { "0" } }
                            "=" -> {
                                val res = DesktopCalculatorEngine.evaluate(expr)
                                expr = if (res == "Error") "" else res
                                displayTxt.text = res
                            }
                            else -> {
                                expr += k
                                displayTxt.text = expr
                            }
                        }
                    }
                }
                r.addView(btn, LinearLayout.LayoutParams(0, px(40), weight).apply { setMargins(px(3), 0, px(3), 0) })
            }
            root.addView(r)
        }
        createWindow("calc", "🧮", "Calculator", 0.30f, 0.56f, root)
    }

    private fun openClockWindow() {
        val bigClock = TextView(context).apply {
            textSize = 40f
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val dateLbl = TextView(context).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        val swLbl = TextView(context).apply {
            textSize = 20f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#10B981"))
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, px(8))
        }
        val refresh: () -> Unit = {
            bigClock.text = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            dateLbl.text = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())
            val ms = if (stopwatchRunning) stopwatchElapsedMs + (SystemClock.elapsedRealtime() - stopwatchStartTs) else stopwatchElapsedMs
            val sec = ms / 1000L
            swLbl.text = "Timer  %02d:%02d:%02d".format(sec / 3600, (sec % 3600) / 60, sec % 60)
        }
        refresh()

        val btns = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        btns.addView(primaryBtn("Start / Pause") {
            if (stopwatchRunning) {
                stopwatchElapsedMs += SystemClock.elapsedRealtime() - stopwatchStartTs
                stopwatchRunning = false
            } else {
                stopwatchStartTs = SystemClock.elapsedRealtime()
                stopwatchRunning = true
            }
            refresh()
        })
        btns.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(px(10), 1) })
        btns.addView(chipBtn("Reset") {
            stopwatchRunning = false; stopwatchElapsedMs = 0L; refresh()
        })

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(16), px(16), px(16), px(16))
            setBackgroundColor(Color.parseColor("#EE0A1324"))
        }
        root.addView(bigClock)
        root.addView(dateLbl)
        root.addView(swLbl)
        root.addView(btns)
        createWindow("clock", "⏱", "Clock & Presentation Timer", 0.42f, 0.50f, root, onRefresh = refresh)
    }

    private fun openControlCenterWindow() {
        val existing = windows.firstOrNull { it.kind == "monitor" }
        if (existing != null) {
            existing.minimized = false
            existing.container.visibility = View.VISIBLE
            bringWindowToFront(existing)
            return
        }

        val info = TextView(context).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(px(16), px(12), px(16), px(10))
            setLineSpacing(4f, 1.15f)
        }
        val refresh: () -> Unit = {
            val t = DexEventBus.telemetry.value
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val ramUsed = ((mi.totalMem - mi.availMem) / (1024 * 1024))
            val ramTotal = (mi.totalMem / (1024 * 1024))
            info.text = buildString {
                appendLine("DEXPRO 2.0  •  DESKTOP WORKSPACE")
                appendLine("─────────────────────────────────")
                appendLine("Device   : ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                appendLine("Display  : ${desktopW}×${desktopH} @ ${targetDisplay.refreshRate.toInt()} Hz")
                appendLine("Memory   : ${ramUsed} / ${ramTotal} MB   Battery: ${pct}%")
                if (t.connectedClients > 0 || t.actualFps > 0) {
                    appendLine("Stream   : ${t.actualFps} fps • ${"%.1f".format(t.actualBitrateMbps)} Mbps • ${t.rttMs} ms")
                    appendLine("Laptop   : ${t.serverUrl}")
                    appendLine("TV/Proj  : ${t.serverUrl}/tv")
                } else {
                    appendLine("Mode     : Zero-Lag Local / Miracast Ready")
                    appendLine("Tip      : Tap CAST below to project to TV/Projector")
                }
            }
        }
        refresh()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(px(10), px(4), px(10), px(14))
        }
        row.addView(primaryBtn("🌐 Browser") { openBrowserWindow("https://www.google.com") })
        row.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(px(8), 1) })
        row.addView(primaryBtn("▶ YouTube") { openBrowserWindow("https://www.youtube.com") })
        row.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(px(8), 1) })
        row.addView(primaryBtn("📡 Cast") { openCastPicker() })

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE0A1324"))
        }
        root.addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(row)
        createWindow("monitor", "📊", "System Monitor", 0.56f, 0.56f, root, onRefresh = refresh)
    }

    private fun openSettingsWindow() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(14))
            setBackgroundColor(Color.parseColor("#EE0B1424"))
        }
        root.addView(TextView(context).apply {
            text = "Desktop Wallpaper"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, px(8))
        })
        val wpRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        wallpapers.forEachIndexed { idx, spec ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(px(8), px(12), px(8), px(12))
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, spec.colors).apply {
                    cornerRadius = px(10).toFloat()
                    setStroke(px(1), Color.parseColor("#66FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(0, px(54), 1f).apply { marginEnd = px(6) }
                setOnClickListener { applyWallpaper(idx) }
            }
            card.addView(TextView(context).apply {
                text = spec.name.split(" ").first()
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            wpRow.addView(card)
        }
        root.addView(wpRow)

        root.addView(TextView(context).apply {
            text = "Quick Actions"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, px(16), 0, px(8))
        })
        val actRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(primaryBtn("Cast to TV / Projector") { openCastPicker() })
        actRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(px(8), 1) })
        actRow.addView(chipBtn("Show Desktop") { minimizeAllWindows() })
        if (onExitRequested != null) {
            actRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(px(8), 1) })
            actRow.addView(chipBtn("Exit DeX") { onExitRequested.invoke() })
        }
        root.addView(actRow)
        createWindow("settings", "⚙", "DeX Settings", 0.54f, 0.46f, root)
    }

    // -------------------------------------------------------------------------
    // Start Menu & Context Menu
    // -------------------------------------------------------------------------

    private fun buildStartMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#7703060E"))
            setOnClickListener { visibility = View.GONE }
        }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50D1628"))
                cornerRadius = px(18).toFloat()
                setStroke(px(1), Color.parseColor("#5522D3EE"))
            }
            isClickable = true
        }
        val search = EditText(context).apply {
            hint = "Search desktop & phone apps…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 12f
            isSingleLine = true
            setPadding(px(12), px(8), px(12), px(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF16233A"))
                cornerRadius = px(10).toFloat()
            }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedEditText = this }
            setOnClickListener { focusedEditText = this }
        }
        panel.addView(search)

        val grid = GridLayout(context).apply { columnCount = 4 }
        val renderApps: (String) -> Unit = { q ->
            grid.removeAllViews()
            apps.filter { q.isBlank() || it.label.contains(q, ignoreCase = true) }
                .take(40)
                .forEach { app ->
                    val tile = TextView(context).apply {
                        text = app.label
                        textSize = 10.5f
                        maxLines = 1
                        setTextColor(Color.parseColor("#E2E8F0"))
                        setPadding(px(10), px(8), px(10), px(8))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#FF192640"))
                            cornerRadius = px(9).toFloat()
                        }
                        setOnClickListener {
                            overlay.visibility = View.GONE
                            launchPhoneApp(app)
                        }
                    }
                    tile.layoutParams = GridLayout.LayoutParams().apply {
                        width = px(130)
                        setMargins(px(4), px(4), px(4), px(4))
                    }
                    grid.addView(tile)
                }
        }
        renderApps("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { renderApps(s?.toString().orEmpty()) }
        })

        panel.addView(
            ScrollView(context).apply { addView(grid) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = px(10) }
        )
        overlay.addView(
            panel,
            LayoutParams((desktopW * 0.62f).toInt().coerceAtMost(px(620)), (desktopH * 0.66f).toInt().coerceAtMost(px(420)), Gravity.BOTTOM or Gravity.START).apply {
                setMargins(px(14), px(10), px(10), effectiveTaskbarArea)
            }
        )
        return overlay
    }

    private fun buildContextMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(context).apply { setOnClickListener { visibility = View.GONE } }
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(6), px(6), px(6), px(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50E1729"))
                cornerRadius = px(12).toFloat()
                setStroke(1, Color.parseColor("#5522D3EE"))
            }
            tag = "menu"
        }
        listOf(
            "🌐  New Browser" to { openBrowserWindow("https://www.google.com") },
            "📁  My Files" to { openFilesWindow() },
            "📝  Notes Studio" to { openNotesWindow() },
            "🧮  Calculator" to { openCalculatorWindow() },
            "⏱  Presentation Clock" to { openClockWindow() },
            "🎨  Next Wallpaper" to { applyWallpaper((wallpaperGetter() + 1) % wallpapers.size) },
            "📡  Cast / Smart View" to { openCastPicker() },
            "⌂   Show Desktop" to { minimizeAllWindows() }
        ).forEach { (label, fn) ->
            menu.addView(TextView(context).apply {
                text = label
                textSize = 11f
                setTextColor(Color.parseColor("#F1F5F9"))
                setPadding(px(12), px(8), px(16), px(8))
                setOnClickListener { overlay.visibility = View.GONE; fn() }
            })
        }
        overlay.addView(menu, LayoutParams(px(210), ViewGroup.LayoutParams.WRAP_CONTENT))
        return overlay
    }

    private fun showContextMenuAt(x: Float, y: Float) {
        val menu = contextMenuOverlay.findViewWithTag<View>("menu") ?: return
        val lp = menu.layoutParams as LayoutParams
        lp.leftMargin = x.toInt().coerceIn(8, (desktopW - px(220)).coerceAtLeast(8))
        lp.topMargin = y.toInt().coerceIn(8, (desktopH - effectiveTaskbarArea - px(260)).coerceAtLeast(8))
        menu.layoutParams = lp
        contextMenuOverlay.visibility = View.VISIBLE
        contextMenuOverlay.bringToFront()
        cursorView.bringToFront()
    }

    private fun toggleStartMenu() {
        startMenuOverlay.visibility = if (startMenuOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (startMenuOverlay.visibility == View.VISIBLE) {
            startMenuOverlay.bringToFront()
            cursorView.bringToFront()
        }
    }

    private fun minimizeAllWindows() {
        windows.forEach { it.minimized = true; it.container.visibility = View.GONE }
        startMenuOverlay.visibility = View.GONE
        contextMenuOverlay.visibility = View.GONE
        rebuildDock()
    }

    private fun launchPhoneApp(app: DesktopAppInfo) {
        val shizukuStatus = ShizukuBridge.inspectStatus(context)
        if (shizukuStatus.permissionGranted && targetDisplay.displayId != Display.DEFAULT_DISPLAY) {
            val comp = context.packageManager.getLaunchIntentForPackage(app.packageName)?.component?.flattenToShortString()
            if (comp != null && ShizukuBridge.executeShell("am start --display ${targetDisplay.displayId} -n $comp").isSuccess) {
                return
            }
        }
        AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
    }

    private fun updateTray() {
        clockView.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        dateView.text = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date())
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        batteryView.text = "🔋 $pct%"
    }

    // -------------------------------------------------------------------------
    // DesktopInputSink — driven directly by Laptop Mouse / Trackpad (ZERO AccessibilityService!)
    // -------------------------------------------------------------------------

    override fun onMove(normX: Float, normY: Float) {
        handler.post {
            cursorView.visibility = View.VISIBLE
            lastCursorX = (normX.coerceIn(0f, 1f) * (desktopW - 1))
            lastCursorY = (normY.coerceIn(0f, 1f) * (desktopH - 1))
            cursorView.setCursor(lastCursorX, lastCursorY)
            if (isPointerDown) dispatchSyntheticMotion(MotionEvent.ACTION_MOVE, lastCursorX, lastCursorY)
        }
    }

    override fun onDown(normX: Float, normY: Float, button: Int) {
        handler.post {
            cursorView.visibility = View.VISIBLE
            lastCursorX = (normX.coerceIn(0f, 1f) * (desktopW - 1))
            lastCursorY = (normY.coerceIn(0f, 1f) * (desktopH - 1))
            cursorView.setCursor(lastCursorX, lastCursorY)
            if (button == 2) { showContextMenuAt(lastCursorX, lastCursorY); return@post }
            if (button == 1) { minimizeAllWindows(); return@post }
            contextMenuOverlay.visibility = View.GONE
            isPointerDown = true
            pointerDownTime = SystemClock.uptimeMillis()
            dispatchSyntheticMotion(MotionEvent.ACTION_DOWN, lastCursorX, lastCursorY)
        }
    }

    override fun onUp(normX: Float, normY: Float) {
        handler.post {
            lastCursorX = (normX.coerceIn(0f, 1f) * (desktopW - 1))
            lastCursorY = (normY.coerceIn(0f, 1f) * (desktopH - 1))
            cursorView.setCursor(lastCursorX, lastCursorY)
            if (isPointerDown) {
                dispatchSyntheticMotion(MotionEvent.ACTION_UP, lastCursorX, lastCursorY)
                isPointerDown = false
            }
        }
    }

    override fun onTap(normX: Float, normY: Float) {
        onDown(normX, normY, 0)
        handler.postDelayed({ onUp(normX, normY) }, 35L)
    }

    override fun onScroll(normX: Float, normY: Float, dy: Float) {
        handler.post {
            val sx = (normX.coerceIn(0f, 1f) * (desktopW - 1))
            val sy = (normY.coerceIn(0f, 1f) * (desktopH - 1))
            val ey = (sy + dy * desktopH * 0.42f).coerceIn(20f, (desktopH - effectiveTaskbarArea).toFloat())
            val ts = SystemClock.uptimeMillis()
            MotionEvent.obtain(ts, ts, MotionEvent.ACTION_DOWN, sx, sy, 0).also { dispatchTouchEvent(it); it.recycle() }
            for (s in 1..4) {
                val f = s / 4f
                MotionEvent.obtain(ts, ts + s * 16L, MotionEvent.ACTION_MOVE, sx, sy + (ey - sy) * f, 0).also { dispatchTouchEvent(it); it.recycle() }
            }
            MotionEvent.obtain(ts, ts + 72L, MotionEvent.ACTION_UP, sx, ey, 0).also { dispatchTouchEvent(it); it.recycle() }
        }
    }

    override fun onText(text: String) {
        handler.post {
            val target = focusedEditText
            if (target != null && target.isAttachedToWindow) target.append(text)
            else activeBrowserWebView?.evaluateJavascript(
                "(function(){var a=document.activeElement;if(a&&(a.tagName==='INPUT'||a.tagName==='TEXTAREA')){a.value+='${text.replace("'", "\\'")}';a.dispatchEvent(new Event('input',{bubbles:true}));}})();",
                null
            )
        }
    }

    override fun onKey(key: String) {
        handler.post {
            val target = focusedEditText
            when (key.uppercase()) {
                "BACKSPACE" -> if (target != null && target.text.isNotEmpty()) target.text.delete(target.text.length - 1, target.text.length)
                "ENTER" -> target?.let {
                    it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
        }
    }

    override fun onAction(action: String) {
        handler.post {
            when (action.lowercase()) {
                "back" -> when {
                    startMenuOverlay.visibility == View.VISIBLE -> startMenuOverlay.visibility = View.GONE
                    contextMenuOverlay.visibility == View.VISIBLE -> contextMenuOverlay.visibility = View.GONE
                    activeBrowserWebView?.canGoBack() == true -> activeBrowserWebView?.goBack()
                }
                "home" -> minimizeAllWindows()
                "recents" -> toggleStartMenu()
            }
        }
    }

    private fun dispatchSyntheticMotion(action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(pointerDownTime, SystemClock.uptimeMillis(), action, x, y, 0)
        dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun chipBtn(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 11f
        setTextColor(Color.parseColor("#E2E8F0"))
        setPadding(px(10), px(5), px(10), px(5))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#FF1C2C49"))
            cornerRadius = px(7).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = px(4) }
        setOnClickListener { onClick() }
    }

    private fun primaryBtn(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#04101B"))
        setPadding(px(12), px(7), px(12), px(7))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#22D3EE"))
            cornerRadius = px(9).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private class AmbientGlowView(context: Context) : View(context) {
        private val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1822D3EE") }
        private val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1A6366F1") }
        override fun onDraw(canvas: Canvas) {
            canvas.drawCircle(width * 0.22f, height * 0.25f, width * 0.28f, p1)
            canvas.drawCircle(width * 0.78f, height * 0.72f, width * 0.30f, p2)
        }
    }

    private class CursorOverlayView(context: Context) : View(context) {
        private var cx = 0f; private var cy = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#06B6D4"); style = Paint.Style.STROKE; strokeWidth = 2.4f }
        private val path = Path()
        fun setCursor(x: Float, y: Float) { cx = x; cy = y; invalidate() }
        override fun onDraw(canvas: Canvas) {
            path.reset()
            path.moveTo(cx, cy); path.lineTo(cx, cy + 22f); path.lineTo(cx + 6f, cy + 17f)
            path.lineTo(cx + 13f, cy + 20f); path.lineTo(cx + 15f, cy + 16f); path.lineTo(cx + 8f, cy + 13f)
            path.lineTo(cx + 15f, cy + 11f); path.close()
            canvas.drawPath(path, fill); canvas.drawPath(path, stroke)
        }
    }
}
