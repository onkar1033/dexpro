package com.dexpro.app.desktop

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dexpro.app.model.DesktopAppInfo
import com.dexpro.app.shizuku.ShizukuBridge
import com.dexpro.app.util.AppCatalog
import com.dexpro.app.util.DexEventBus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full 1920×1080 landscape Samsung DeX-style windowed desktop shell rendered directly on:
 * - Streamed private VirtualDisplay (laptop, PC, Smart TV, projector — phone stays completely free!)
 * - Physical USB-C / HDMI external monitors
 *
 * Includes real floating/draggable/minimizable/maximizable windows:
 * - Desktop Browser (desktop WebView + bookmarks + URL bar)
 * - Files Explorer (`Downloads/DexPro`)
 * - Persistent Notes Scratchpad
 * - Live System Monitor (FPS, Mbps, RTT, Display ID, Battery, URLs)
 * - Searchable All-Apps Start Menu (uses Shizuku `--display <id>` when authorized!)
 * - Smooth software mouse cursor + right-click context menu (works with ZERO AccessibilityService!)
 */
class DexDesktopPresentation(
    outerContext: Context,
    display: Display,
    private val pinnedPackagesProvider: () -> List<String>,
    private val notesGetter: () -> String,
    private val notesSetter: (String) -> Unit
) : Presentation(outerContext, display) {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var rootFrame: FrameLayout
    private lateinit var windowLayer: FrameLayout
    private lateinit var taskbarWindowRow: LinearLayout
    private lateinit var startMenuOverlay: FrameLayout
    private lateinit var contextMenuOverlay: FrameLayout
    private lateinit var cursorView: CursorOverlayView
    private lateinit var clockView: TextView
    private lateinit var trayStatusView: TextView

    private val windows = mutableListOf<DesktopWindow>()
    private var nextWindowId = 1
    private var activeBrowserWebView: WebView? = null
    private var focusedEditText: EditText? = null
    private var apps: List<DesktopAppInfo> = emptyList()

    private var pointerDownTime = 0L
    private var isPointerDown = false
    private var lastCursorX = 0f
    private var lastCursorY = 0f
    private var desktopW = 1920
    private var desktopH = 1080

    private val taskbarHeightPx = 64

    private data class DesktopWindow(
        val id: Int,
        val kind: String,
        val title: String,
        val container: FrameLayout,
        var savedBounds: DesktopWindowGeometry.WindowBounds,
        var maximized: Boolean = false,
        var minimized: Boolean = false,
        val onRefresh: (() -> Unit)? = null
    )

    private val uiTicker = object : Runnable {
        override fun run() {
            updateTray()
            windows.filter { it.kind == "monitor" && !it.minimized }.forEach { it.onRefresh?.invoke() }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        apps = AppCatalog.loadLaunchableApps(context)

        val mode = display.mode
        desktopW = mode.physicalWidth.coerceAtLeast(800)
        desktopH = mode.physicalHeight.coerceAtLeast(600)
        lastCursorX = desktopW / 2f
        lastCursorY = desktopH / 2f

        rootFrame = FrameLayout(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#040914"),
                    Color.parseColor("#0B1D38"),
                    Color.parseColor("#081427"),
                    Color.parseColor("#060D1B")
                )
            )
        }

        // Subtle center branding watermark behind windows
        val watermark = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        watermark.addView(TextView(context).apply {
            text = "DexPro"
            setTextColor(Color.parseColor("#26FFFFFF"))
            textSize = 42f
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        watermark.addView(TextView(context).apply {
            text = "1080p60 Desktop Workspace  •  Display #${display.displayId}"
            setTextColor(Color.parseColor("#3322D3EE"))
            textSize = 13f
            gravity = Gravity.CENTER
        })
        rootFrame.addView(
            watermark,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        // Left-side Desktop Icons Column
        rootFrame.addView(
            buildDesktopIcons(),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.TOP
            ).apply {
                setMargins(22, 22, 0, taskbarHeightPx + 14)
            }
        )

        // Floating window layer
        windowLayer = FrameLayout(context)
        rootFrame.addView(
            windowLayer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Start Menu Overlay
        startMenuOverlay = buildStartMenuOverlay()
        startMenuOverlay.visibility = View.GONE
        rootFrame.addView(
            startMenuOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Right-Click Context Menu Overlay
        contextMenuOverlay = buildContextMenuOverlay()
        contextMenuOverlay.visibility = View.GONE
        rootFrame.addView(
            contextMenuOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Bottom DeX Taskbar
        rootFrame.addView(
            buildTaskbar(),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                taskbarHeightPx,
                Gravity.BOTTOM
            )
        )

        // Live crisp mouse cursor overlay (topmost z-order)
        cursorView = CursorOverlayView(context).apply {
            isClickable = false
            isFocusable = false
        }
        rootFrame.addView(
            cursorView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        cursorView.setCursor(lastCursorX, lastCursorY)

        setContentView(rootFrame)
        updateTray()

        // Open System Monitor immediately so laptops/TVs see an unmistakable live DeX workspace!
        openSystemMonitorWindow()
        handler.post(uiTicker)
        DexEventBus.log(
            "Desktop",
            "DexPro Desktop ready on Display #${display.displayId} (${desktopW}×${desktopH})"
        )
    }

    override fun onStop() {
        handler.removeCallbacks(uiTicker)
        windows.forEach { w ->
            destroyWebViews(w.container)
        }
        super.onStop()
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

    // -------------------------------------------------------------------------
    // Public Pointer / Keyboard Injection API (zero AccessibilityService needed!)
    // -------------------------------------------------------------------------

    fun injectCursorMove(normX: Float, normY: Float) {
        handler.post {
            val px = (normX.coerceIn(0f, 1f) * (desktopW - 1)).coerceIn(0f, (desktopW - 1).toFloat())
            val py = (normY.coerceIn(0f, 1f) * (desktopH - 1)).coerceIn(0f, (desktopH - 1).toFloat())
            lastCursorX = px
            lastCursorY = py
            cursorView.setCursor(px, py)
            if (isPointerDown) {
                dispatchSyntheticMotion(MotionEvent.ACTION_MOVE, px, py)
            }
        }
    }

    fun injectPointerDown(normX: Float, normY: Float, button: Int = 0) {
        handler.post {
            val px = (normX.coerceIn(0f, 1f) * (desktopW - 1)).coerceIn(0f, (desktopW - 1).toFloat())
            val py = (normY.coerceIn(0f, 1f) * (desktopH - 1)).coerceIn(0f, (desktopH - 1).toFloat())
            lastCursorX = px
            lastCursorY = py
            cursorView.setCursor(px, py)
            if (button == 2) {
                showContextMenuAt(px, py)
                return@post
            }
            if (button == 1) {
                minimizeAllWindows()
                return@post
            }
            contextMenuOverlay.visibility = View.GONE
            isPointerDown = true
            pointerDownTime = SystemClock.uptimeMillis()
            dispatchSyntheticMotion(MotionEvent.ACTION_DOWN, px, py)
        }
    }

    fun injectPointerUp(normX: Float, normY: Float) {
        handler.post {
            val px = (normX.coerceIn(0f, 1f) * (desktopW - 1)).coerceIn(0f, (desktopW - 1).toFloat())
            val py = (normY.coerceIn(0f, 1f) * (desktopH - 1)).coerceIn(0f, (desktopH - 1).toFloat())
            lastCursorX = px
            lastCursorY = py
            cursorView.setCursor(px, py)
            if (isPointerDown) {
                dispatchSyntheticMotion(MotionEvent.ACTION_UP, px, py)
                isPointerDown = false
            }
        }
    }

    fun injectTap(normX: Float, normY: Float) {
        handler.post {
            val px = (normX.coerceIn(0f, 1f) * (desktopW - 1)).coerceIn(0f, (desktopW - 1).toFloat())
            val py = (normY.coerceIn(0f, 1f) * (desktopH - 1)).coerceIn(0f, (desktopH - 1).toFloat())
            lastCursorX = px
            lastCursorY = py
            cursorView.setCursor(px, py)
            contextMenuOverlay.visibility = View.GONE
            pointerDownTime = SystemClock.uptimeMillis()
            dispatchSyntheticMotion(MotionEvent.ACTION_DOWN, px, py)
            handler.postDelayed({
                dispatchSyntheticMotion(MotionEvent.ACTION_UP, px, py)
            }, 35L)
        }
    }

    fun injectScroll(normX: Float, normY: Float, deltaY: Float) {
        handler.post {
            val px = (normX.coerceIn(0f, 1f) * (desktopW - 1))
            val py = (normY.coerceIn(0f, 1f) * (desktopH - 1))
            val downTs = SystemClock.uptimeMillis()
            val endY = (py + deltaY * desktopH * 0.45f).coerceIn(20f, (desktopH - 80).toFloat())
            val evDown = MotionEvent.obtain(downTs, downTs, MotionEvent.ACTION_DOWN, px, py, 0)
            rootFrame.dispatchTouchEvent(evDown)
            evDown.recycle()
            val steps = 4
            for (s in 1..steps) {
                val frac = s.toFloat() / steps
                val evMove = MotionEvent.obtain(downTs, downTs + s * 16L, MotionEvent.ACTION_MOVE, px, py + (endY - py) * frac, 0)
                rootFrame.dispatchTouchEvent(evMove)
                evMove.recycle()
            }
            val evUp = MotionEvent.obtain(downTs, downTs + steps * 16L + 8L, MotionEvent.ACTION_UP, px, endY, 0)
            rootFrame.dispatchTouchEvent(evUp)
            evUp.recycle()
        }
    }

    fun injectText(text: String) {
        handler.post {
            val target = focusedEditText
            if (target != null && target.isAttachedToWindow) {
                target.append(text)
            } else {
                val wv = activeBrowserWebView
                if (wv != null && wv.isAttachedToWindow) {
                    val escaped = text.replace("\\", "\\\\").replace("'", "\\'")
                    wv.evaluateJavascript(
                        "(function(){var a=document.activeElement;if(a&&(a.tagName==='INPUT'||a.tagName==='TEXTAREA')){a.value+='$escaped';a.dispatchEvent(new Event('input',{bubbles:true}));}})();",
                        null
                    )
                }
            }
        }
    }

    fun injectKey(key: String) {
        handler.post {
            when (key.uppercase()) {
                "BACKSPACE" -> {
                    val target = focusedEditText
                    if (target != null && target.isAttachedToWindow && target.text.isNotEmpty()) {
                        target.text.delete(target.text.length - 1, target.text.length)
                    } else {
                        activeBrowserWebView?.evaluateJavascript(
                            "(function(){var a=document.activeElement;if(a&&(a.tagName==='INPUT'||a.tagName==='TEXTAREA')){a.value=a.value.slice(0,-1);a.dispatchEvent(new Event('input',{bubbles:true}));}})();",
                            null
                        )
                    }
                }
                "ENTER" -> {
                    val target = focusedEditText
                    if (target != null && target.isAttachedToWindow) {
                        target.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                        target.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                    } else {
                        activeBrowserWebView?.evaluateJavascript(
                            "(function(){var a=document.activeElement;if(a&&a.form){a.form.submit();}})();",
                            null
                        )
                    }
                }
            }
        }
    }

    fun handleGlobalAction(action: String) {
        handler.post {
            when (action.lowercase()) {
                "back" -> {
                    val wv = activeBrowserWebView
                    if (startMenuOverlay.visibility == View.VISIBLE) {
                        startMenuOverlay.visibility = View.GONE
                    } else if (contextMenuOverlay.visibility == View.VISIBLE) {
                        contextMenuOverlay.visibility = View.GONE
                    } else if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    }
                }
                "home" -> minimizeAllWindows()
                "recents" -> {
                    // Toggle Start Menu as quick overview
                    startMenuOverlay.visibility =
                        if (startMenuOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun dispatchSyntheticMotion(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(pointerDownTime, now, action, x, y, 0)
        rootFrame.dispatchTouchEvent(ev)
        ev.recycle()
    }

    // -------------------------------------------------------------------------
    // Desktop Icons & Context Menu
    // -------------------------------------------------------------------------

    private fun buildDesktopIcons(): View {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val items = listOf(
            Triple("🌐", "Browser") { openBrowserWindow("https://www.google.com") },
            Triple("▶", "YouTube") { openBrowserWindow("https://www.youtube.com") },
            Triple("📁", "Files") { openFilesWindow() },
            Triple("📝", "Notes") { openNotesWindow() },
            Triple("📊", "Monitor") { openSystemMonitorWindow() },
            Triple("⊞", "All Apps") { toggleStartMenu() }
        )
        items.forEach { (emoji, label, onClick) ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(10, 10, 10, 10)
                layoutParams = LinearLayout.LayoutParams(98, 94).apply { bottomMargin = 10 }
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#330E1A2E"))
                    cornerRadius = 14f
                    setStroke(1, Color.parseColor("#2294A3B8"))
                }
                setOnClickListener { onClick() }
            }
            tile.addView(TextView(context).apply {
                text = emoji
                textSize = 24f
                gravity = Gravity.CENTER
            })
            tile.addView(TextView(context).apply {
                text = label
                textSize = 11f
                setTextColor(Color.parseColor("#E2E8F0"))
                gravity = Gravity.CENTER
                setPadding(0, 4, 0, 0)
            })
            col.addView(tile)
        }
        return col
    }

    private fun buildContextMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(context).apply {
            setOnClickListener { visibility = View.GONE }
        }
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50F1A2E"))
                cornerRadius = 12f
                setStroke(1, Color.parseColor("#5522D3EE"))
            }
            tag = "menu"
        }
        val actions = listOf(
            "Open Desktop Browser" to { openBrowserWindow("https://www.google.com") },
            "Open YouTube (Web)" to { openBrowserWindow("https://www.youtube.com") },
            "Open Files (Downloads/DexPro)" to { openFilesWindow() },
            "Open Notes" to { openNotesWindow() },
            "Open System Monitor" to { openSystemMonitorWindow() },
            "Minimize All (Show Desktop)" to { minimizeAllWindows() }
        )
        actions.forEach { (title, cb) ->
            menu.addView(TextView(context).apply {
                text = title
                textSize = 12f
                setTextColor(Color.parseColor("#F1F5F9"))
                setPadding(16, 11, 20, 11)
                setOnClickListener {
                    overlay.visibility = View.GONE
                    cb()
                }
            })
        }
        overlay.addView(menu, FrameLayout.LayoutParams(260, ViewGroup.LayoutParams.WRAP_CONTENT))
        return overlay
    }

    private fun showContextMenuAt(x: Float, y: Float) {
        val menu = contextMenuOverlay.findViewWithTag<View>("menu") ?: return
        val lp = menu.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = x.toInt().coerceIn(8, (desktopW - 280).coerceAtLeast(8))
        lp.topMargin = y.toInt().coerceIn(8, (desktopH - taskbarHeightPx - 260).coerceAtLeast(8))
        menu.layoutParams = lp
        contextMenuOverlay.visibility = View.VISIBLE
        contextMenuOverlay.bringToFront()
        cursorView.bringToFront()
    }

    // -------------------------------------------------------------------------
    // Built-In Floating Desktop Windows
    // -------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun openBrowserWindow(initialUrl: String) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val navBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 8, 6)
            setBackgroundColor(Color.parseColor("#FF0B1322"))
        }

        val urlInput = EditText(context).apply {
            setText(initialUrl)
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            hint = "Search Google or type URL…"
            textSize = 12f
            isSingleLine = true
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF162338"))
                cornerRadius = 8f
            }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedEditText = this }
            setOnClickListener { focusedEditText = this }
        }

        val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Desktop Chrome UA so sites load full desktop web apps (YouTube, Docs, Gmail, etc.)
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

        val goAction: () -> Unit = {
            val raw = urlInput.text.toString().trim()
            val target = when {
                raw.startsWith("http://") || raw.startsWith("https://") -> raw
                raw.contains(".") && !raw.contains(" ") -> "https://$raw"
                else -> "https://www.google.com/search?q=${android.net.Uri.encode(raw)}"
            }
            webView.loadUrl(target)
            activeBrowserWebView = webView
        }

        urlInput.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP) {
                goAction()
                true
            } else false
        }

        navBar.addView(toolbarBtn("◀") { if (webView.canGoBack()) webView.goBack() })
        navBar.addView(toolbarBtn("▶") { if (webView.canGoForward()) webView.goForward() })
        navBar.addView(toolbarBtn("↻") { webView.reload() })
        navBar.addView(urlInput, LinearLayout.LayoutParams(0, 38, 1f).apply { marginStart = 6; marginEnd = 6 })
        navBar.addView(toolbarBtn("Go") { goAction() })

        // Quick bookmarks row
        val bookmarks = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 4, 8, 4)
            setBackgroundColor(Color.parseColor("#FF0F1A2D"))
        }
        listOf(
            "Google" to "https://www.google.com",
            "YouTube" to "https://www.youtube.com",
            "GitHub" to "https://github.com",
            "Gmail" to "https://mail.google.com",
            "Wikipedia" to "https://www.wikipedia.org"
        ).forEach { (name, url) ->
            bookmarks.addView(TextView(context).apply {
                text = name
                textSize = 11f
                setTextColor(Color.parseColor("#22D3EE"))
                setPadding(12, 4, 12, 4)
                setOnClickListener { webView.loadUrl(url) }
            })
        }

        content.addView(navBar)
        content.addView(bookmarks)
        content.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        createWindow("browser", "Desktop Browser", 1220, 760, content)
    }

    private fun openFilesWindow() {
        val listLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
        }
        val refresh: () -> Unit = {
            listLayout.removeAllViews()
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "DexPro"
            )
            listLayout.addView(TextView(context).apply {
                text = "📁  Downloads/DexPro  (drop files on laptop browser to upload here)"
                textSize = 11f
                setTextColor(Color.parseColor("#22D3EE"))
                setPadding(0, 0, 0, 10)
            })
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            if (files.isEmpty()) {
                listLayout.addView(TextView(context).apply {
                    text = "No files yet. Drag & drop any file onto the DexPro laptop page to send it straight here."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
            } else {
                files.forEach { f ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(12, 10, 12, 10)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#FF142138"))
                            cornerRadius = 10f
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 6 }
                    }
                    row.addView(TextView(context).apply {
                        text = f.name
                        textSize = 12f
                        setTextColor(Color.parseColor("#F1F5F9"))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    row.addView(TextView(context).apply {
                        text = "${(f.length() / 1024).coerceAtLeast(1)} KB"
                        textSize = 11f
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
            setPadding(10, 6, 10, 6)
            setBackgroundColor(Color.parseColor("#FF0B1322"))
        }
        bar.addView(toolbarBtn("↻ Refresh") { refresh() })
        root.addView(bar)
        val scroll = ScrollView(context).apply { addView(listLayout) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        createWindow("files", "Files — Downloads/DexPro", 760, 520, root, onRefresh = refresh)
    }

    private fun openNotesWindow() {
        val editor = EditText(context).apply {
            setText(notesGetter())
            hint = "Write desktop notes here — auto-saved on your phone…"
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            setPadding(18, 16, 18, 16)
            setBackgroundColor(Color.parseColor("#FF0C1526"))
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedEditText = this }
            setOnClickListener { focusedEditText = this }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    notesSetter(s?.toString().orEmpty())
                }
            })
        }
        focusedEditText = editor
        createWindow("notes", "Desktop Notes (Auto-Saved)", 640, 480, editor)
    }

    private fun openSystemMonitorWindow() {
        val existing = windows.firstOrNull { it.kind == "monitor" }
        if (existing != null) {
            existing.minimized = false
            existing.container.visibility = View.VISIBLE
            existing.container.bringToFront()
            cursorView.bringToFront()
            rebuildTaskbarWindows()
            return
        }

        val infoText = TextView(context).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(22, 18, 22, 18)
            setLineSpacing(6f, 1.15f)
        }
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(16, 8, 16, 18)
        }
        quickRow.addView(primaryBtn("🌐 Open Browser") { openBrowserWindow("https://www.google.com") })
        quickRow.addView(Space(context).apply { layoutParams = LinearLayout.LayoutParams(12, 1) })
        quickRow.addView(primaryBtn("▶ YouTube") { openBrowserWindow("https://www.youtube.com") })
        quickRow.addView(Space(context).apply { layoutParams = LinearLayout.LayoutParams(12, 1) })
        quickRow.addView(primaryBtn("📁 Files") { openFilesWindow() })
        quickRow.addView(Space(context).apply { layoutParams = LinearLayout.LayoutParams(12, 1) })
        quickRow.addView(primaryBtn("📝 Notes") { openNotesWindow() })

        val updateStats: () -> Unit = {
            val t = DexEventBus.telemetry.value
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            infoText.text = buildString {
                appendLine("DEXPRO 1080p60 DESKTOP WORKSPACE")
                appendLine("────────────────────────────────────────")
                appendLine("Device      : ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                appendLine("Display     : #${display.displayId}  (${desktopW}×${desktopH} landscape)")
                appendLine("Stream      : ${t.actualFps} fps  •  ${"%.1f".format(t.actualBitrateMbps)} Mbps  •  RTT ${t.rttMs} ms")
                appendLine("Codec       : ${t.codecLabel}  •  Dropped ${t.droppedFrames} frames")
                appendLine("Clients     : ${t.connectedClients} connected  •  Battery ${pct}%")
                appendLine("────────────────────────────────────────")
                appendLine("Laptop URL  : ${t.serverUrl.ifBlank { "http://<phone-ip>:8080" }}")
                appendLine("TV/Proj URL : ${t.serverUrl.ifBlank { "http://<phone-ip>:8080" }}/tv")
                appendLine("Right-click anywhere for quick menu.")
            }
        }
        updateStats()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE0B1424"))
        }
        root.addView(infoText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(quickRow)

        createWindow("monitor", "DexPro Desktop Control Center", 780, 440, root, onRefresh = updateStats)
    }

    private fun createWindow(
        kind: String,
        title: String,
        prefW: Int,
        prefH: Int,
        contentView: View,
        onRefresh: (() -> Unit)? = null
    ) {
        val id = nextWindowId++
        val (ox, oy) = DesktopWindowGeometry.cascadeOrigin(windows.size, desktopW, desktopH, taskbarHeightPx)
        val bounds = DesktopWindowGeometry.clampWindowBounds(
            DesktopWindowGeometry.WindowBounds(ox, oy, prefW.coerceAtMost(desktopW - 140), prefH.coerceAtMost(desktopH - taskbarHeightPx - 40)),
            desktopW,
            desktopH,
            taskbarHeightPx
        )

        val container = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F40D1628"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#6622D3EE"))
            }
            clipToOutline = true
        }
        val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Titlebar with drag-to-move
        val titleBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 0, 8, 0)
            setBackgroundColor(Color.parseColor("#FF13203A"))
        }
        val titleText = TextView(context).apply {
            text = title
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F1F5F9"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBar.addView(titleText)

        var dragStartX = 0f
        var dragStartY = 0f
        var startLeft = 0
        var startTop = 0

        lateinit var win: DesktopWindow
        titleBar.setOnTouchListener { _, ev ->
            if (win.maximized) return@setOnTouchListener false
            val lp = container.layoutParams as FrameLayout.LayoutParams
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    container.bringToFront()
                    cursorView.bringToFront()
                    dragStartX = ev.rawX
                    dragStartY = ev.rawY
                    startLeft = lp.leftMargin
                    startTop = lp.topMargin
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val clamped = DesktopWindowGeometry.clampWindowBounds(
                        DesktopWindowGeometry.WindowBounds(
                            (startLeft + (ev.rawX - dragStartX)).toInt(),
                            (startTop + (ev.rawY - dragStartY)).toInt(),
                            lp.width,
                            lp.height
                        ),
                        desktopW,
                        desktopH,
                        taskbarHeightPx
                    )
                    lp.leftMargin = clamped.x
                    lp.topMargin = clamped.y
                    container.layoutParams = lp
                    win.savedBounds = clamped
                    true
                }
                else -> true
            }
        }

        val minBtn = titleBarBtn("—", "#94A3B8") {
            win.minimized = true
            container.visibility = View.GONE
            rebuildTaskbarWindows()
        }
        val maxBtn = titleBarBtn("□", "#22D3EE") {
            val lp = container.layoutParams as FrameLayout.LayoutParams
            if (!win.maximized) {
                win.savedBounds = DesktopWindowGeometry.WindowBounds(lp.leftMargin, lp.topMargin, lp.width, lp.height)
                val max = DesktopWindowGeometry.maximizeBounds(desktopW, desktopH, taskbarHeightPx)
                lp.leftMargin = max.x
                lp.topMargin = max.y
                lp.width = max.width
                lp.height = max.height
                win.maximized = true
            } else {
                lp.leftMargin = win.savedBounds.x
                lp.topMargin = win.savedBounds.y
                lp.width = win.savedBounds.width
                lp.height = win.savedBounds.height
                win.maximized = false
            }
            container.layoutParams = lp
            container.bringToFront()
            cursorView.bringToFront()
        }
        val closeBtn = titleBarBtn("✕", "#F43F5E") {
            destroyWebViews(container)
            windowLayer.removeView(container)
            windows.remove(win)
            rebuildTaskbarWindows()
        }
        titleBar.addView(minBtn)
        titleBar.addView(maxBtn)
        titleBar.addView(closeBtn)

        inner.addView(titleBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 42))
        inner.addView(contentView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        container.addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        win = DesktopWindow(id, kind, title, container, bounds, onRefresh = onRefresh)
        windows.add(win)

        val lp = FrameLayout.LayoutParams(bounds.width, bounds.height).apply {
            leftMargin = bounds.x
            topMargin = bounds.y
        }
        windowLayer.addView(container, lp)
        container.bringToFront()
        cursorView.bringToFront()
        rebuildTaskbarWindows()
    }

    private fun minimizeAllWindows() {
        windows.forEach {
            it.minimized = true
            it.container.visibility = View.GONE
        }
        startMenuOverlay.visibility = View.GONE
        contextMenuOverlay.visibility = View.GONE
        rebuildTaskbarWindows()
    }

    private fun toggleStartMenu() {
        startMenuOverlay.visibility =
            if (startMenuOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (startMenuOverlay.visibility == View.VISIBLE) {
            startMenuOverlay.bringToFront()
            cursorView.bringToFront()
        }
    }

    // -------------------------------------------------------------------------
    // Start Menu & Bottom Taskbar
    // -------------------------------------------------------------------------

    private fun buildStartMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#88040812"))
            setOnClickListener { visibility = View.GONE }
        }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 18, 22, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50E1729"))
                cornerRadius = 18f
                setStroke(1, Color.parseColor("#5522D3EE"))
            }
            isClickable = true
        }
        panel.addView(TextView(context).apply {
            text = "DexPro Start Menu  •  Built-in Desktop Apps + Phone Apps"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 10)
        })

        // Built-in desktop app quick strip
        val builtInRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 12)
        }
        listOf(
            "🌐 Browser" to { openBrowserWindow("https://www.google.com") },
            "📁 Files" to { openFilesWindow() },
            "📝 Notes" to { openNotesWindow() },
            "📊 Monitor" to { openSystemMonitorWindow() }
        ).forEach { (label, fn) ->
            builtInRow.addView(primaryBtn(label) {
                overlay.visibility = View.GONE
                fn()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 10 }
            })
        }
        panel.addView(builtInRow)

        val scroll = ScrollView(context)
        val grid = android.widget.GridLayout(context).apply { columnCount = 4 }
        apps.forEach { app ->
            val chip = TextView(context).apply {
                text = app.label
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 12f
                maxLines = 1
                setPadding(12, 10, 12, 10)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FF1B2942"))
                    cornerRadius = 10f
                }
                setOnClickListener {
                    overlay.visibility = View.GONE
                    launchPhoneApp(app)
                }
            }
            chip.layoutParams = android.widget.GridLayout.LayoutParams().apply {
                width = 188
                setMargins(5, 5, 5, 5)
            }
            grid.addView(chip)
        }
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        overlay.addView(
            panel,
            FrameLayout.LayoutParams(820, 520, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(16, 16, 16, taskbarHeightPx + 12)
            }
        )
        return overlay
    }

    private fun launchPhoneApp(app: DesktopAppInfo) {
        // When Shizuku is active, launch directly onto THIS Virtual/External Display!
        val shizukuStatus = ShizukuBridge.inspectStatus(context)
        if (shizukuStatus.permissionGranted && display.displayId != Display.DEFAULT_DISPLAY) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            val comp = launchIntent?.component?.flattenToShortString()
            if (comp != null) {
                val res = ShizukuBridge.executeShell("am start --display ${display.displayId} -n $comp")
                if (res.isSuccess) {
                    DexEventBus.log("Desktop", "Launched ${app.label} on Display #${display.displayId}")
                    return
                }
            }
        }
        AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
    }

    private fun buildTaskbar(): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 6, 18, 6)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EC09101E"))
                setStroke(1, Color.parseColor("#3394A3B8"))
            }
        }

        val startBtn = TextView(context).apply {
            text = "⊞ Apps"
            setTextColor(Color.parseColor("#04101B"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(16, 9, 16, 9)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = 12f
            }
            setOnClickListener { toggleStartMenu() }
        }
        bar.addView(startBtn)

        // Open windows strip
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(14, 0, 14, 0)
        }
        taskbarWindowRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(taskbarWindowRow)
        bar.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Right system tray
        trayStatusView = TextView(context).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
            setPadding(0, 0, 14, 0)
        }
        clockView = TextView(context).apply {
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        bar.addView(trayStatusView)
        bar.addView(clockView)
        return bar
    }

    private fun rebuildTaskbarWindows() {
        if (!::taskbarWindowRow.isInitialized) return
        taskbarWindowRow.removeAllViews()
        windows.forEach { win ->
            val pill = TextView(context).apply {
                text = win.title.take(18)
                textSize = 11f
                setTextColor(Color.parseColor("#F1F5F9"))
                setPadding(14, 8, 14, 8)
                background = GradientDrawable().apply {
                    setColor(if (win.minimized) Color.parseColor("#FF142034") else Color.parseColor("#FF1F3557"))
                    cornerRadius = 10f
                    setStroke(1, if (win.minimized) Color.parseColor("#3394A3B8") else Color.parseColor("#AA22D3EE"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener {
                    win.minimized = false
                    win.container.visibility = View.VISIBLE
                    win.container.bringToFront()
                    cursorView.bringToFront()
                    rebuildTaskbarWindows()
                }
            }
            taskbarWindowRow.addView(pill)
        }
    }

    private fun updateTray() {
        clockView.text = SimpleDateFormat("HH:mm  EEE d MMM", Locale.getDefault()).format(Date())
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val t = DexEventBus.telemetry.value
        trayStatusView.text = "${desktopW}×${desktopH}  •  ${t.actualFps}fps  •  BAT ${pct}%"
    }

    private fun toolbarBtn(label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(12, 6, 12, 6)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF1C2C49"))
                cornerRadius = 8f
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 4 }
            setOnClickListener { onClick() }
        }

    private fun primaryBtn(label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#04101B"))
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = 10f
            }
            setOnClickListener { onClick() }
        }

    private fun titleBarBtn(symbol: String, hexColor: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = symbol
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(hexColor))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(36, 32)
            setOnClickListener { onClick() }
        }

    private class Space(context: Context) : View(context)

    private class CursorOverlayView(context: Context) : View(context) {
        private var cx = 960f
        private var cy = 540f
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#06B6D4")
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            strokeJoin = Paint.Join.ROUND
        }
        private val arrowPath = Path()

        fun setCursor(x: Float, y: Float) {
            cx = x
            cy = y
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            arrowPath.reset()
            arrowPath.moveTo(cx, cy)
            arrowPath.lineTo(cx, cy + 24f)
            arrowPath.lineTo(cx + 6f, cy + 18f)
            arrowPath.lineTo(cx + 14f, cy + 21f)
            arrowPath.lineTo(cx + 16f, cy + 17f)
            arrowPath.lineTo(cx + 9f, cy + 14f)
            arrowPath.lineTo(cx + 16f, cy + 12f)
            arrowPath.close()
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
        }
    }
}
