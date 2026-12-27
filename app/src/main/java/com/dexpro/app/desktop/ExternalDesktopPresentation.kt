package com.dexpro.app.desktop

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dexpro.app.model.DesktopAppInfo
import com.dexpro.app.util.AppCatalog
import com.dexpro.app.util.DexEventBus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * True external monitor desktop shell displayed via Android Presentation when a
 * USB-C / HDMI display is connected. Features a dark DeX-style wallpaper, live
 * system tray (clock, battery, stream status), pinned dock, and searchable Start Menu.
 */
class ExternalDesktopPresentation(
    outerContext: Context,
    display: Display,
    private val pinnedPackagesProvider: () -> List<String>
) : Presentation(outerContext, display) {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var clockView: TextView
    private lateinit var trayStatusView: TextView
    private lateinit var startMenuOverlay: FrameLayout
    private var apps: List<DesktopAppInfo> = emptyList()

    private val clockTicker = object : Runnable {
        override fun run() {
            updateTray()
            handler.postDelayed(this, 10_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        apps = AppCatalog.loadLaunchableApps(context)

        val root = FrameLayout(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#050A14"),
                    Color.parseColor("#0B162C"),
                    Color.parseColor("#071220")
                )
            )
        }

        // Center hero banner + desktop quick-shortcut grid
        val workspace = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(40), dp(36), dp(40), dp(92))
        }

        val heroTitle = TextView(context).apply {
            text = "DexPro Desktop"
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 28f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val mode = display.mode
        val heroSub = TextView(context).apply {
            text = "${display.name}  •  ${mode.physicalWidth}×${mode.physicalHeight} @ ${mode.refreshRate.toInt()} Hz  •  Zero-Drop Mode"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 13f
            setPadding(0, dp(6), 0, dp(24))
        }
        workspace.addView(heroTitle)
        workspace.addView(heroSub)

        // Shortcut cards grid on desktop canvas
        val quickApps = pickQuickApps(8)
        val grid = GridLayout(context).apply {
            columnCount = 4
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        quickApps.forEach { app ->
            grid.addView(buildDesktopCard(app))
        }
        workspace.addView(grid)
        root.addView(
            workspace,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Start Menu drawer overlay (hidden by default)
        startMenuOverlay = buildStartMenuOverlay()
        startMenuOverlay.visibility = View.GONE
        root.addView(
            startMenuOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Bottom DeX-style Taskbar
        val taskbar = buildTaskbar(quickApps)
        root.addView(
            taskbar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(62),
                Gravity.BOTTOM
            )
        )

        setContentView(root)
        updateTray()
        handler.post(clockTicker)
        DexEventBus.log("Display", "External Desktop launched on ${display.name} (${mode.physicalWidth}x${mode.physicalHeight})")
    }

    override fun onStop() {
        handler.removeCallbacks(clockTicker)
        super.onStop()
    }

    private fun pickQuickApps(limit: Int): List<DesktopAppInfo> {
        val pinned = pinnedPackagesProvider().mapNotNull { pkg ->
            apps.firstOrNull { it.packageName == pkg }
        }
        val combined = (pinned + apps).distinctBy { it.packageName }
        return combined.take(limit)
    }

    private fun buildDesktopCard(app: DesktopAppInfo): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC101B2E"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#3322D3EE"))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
            }
        }
        val monogram = TextView(context).apply {
            text = app.label.take(2).uppercase()
            setTextColor(Color.parseColor("#0B1120"))
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#22D3EE"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val title = TextView(context).apply {
            text = app.label
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            maxLines = 1
            setPadding(0, dp(10), 0, 0)
        }
        val cat = TextView(context).apply {
            text = app.category
            setTextColor(Color.parseColor("#64748B"))
            textSize = 10f
        }
        card.addView(monogram)
        card.addView(title)
        card.addView(cat)

        val lp = GridLayout.LayoutParams().apply {
            width = dp(156)
            height = dp(122)
            setMargins(dp(10), dp(10), dp(10), dp(10))
        }
        card.layoutParams = lp
        return card
    }

    private fun buildStartMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#AA040812"))
            setOnClickListener { visibility = View.GONE }
        }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F00E1729"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#4494A3B8"))
            }
            isClickable = true
        }
        val heading = TextView(context).apply {
            text = "All Applications (${apps.size})"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(12))
        }
        panel.addView(heading)

        val scroll = ScrollView(context)
        val grid = GridLayout(context).apply {
            columnCount = 4
        }
        apps.forEach { app ->
            val chip = TextView(context).apply {
                text = app.label
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 12f
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    overlay.visibility = View.GONE
                    AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
                }
            }
            chip.layoutParams = GridLayout.LayoutParams().apply {
                width = dp(165)
                setMargins(dp(5), dp(5), dp(5), dp(5))
            }
            grid.addView(chip)
        }
        scroll.addView(grid)
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        overlay.addView(
            panel,
            FrameLayout.LayoutParams(dp(740), dp(460), Gravity.BOTTOM or Gravity.START).apply {
                setMargins(dp(16), dp(16), dp(16), dp(74))
            }
        )
        return overlay
    }

    private fun buildTaskbar(dockApps: List<DesktopAppInfo>): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60A1120"))
                setStroke(dp(1), Color.parseColor("#3394A3B8"))
            }
        }

        val startBtn = TextView(context).apply {
            text = "⊞ Apps"
            setTextColor(Color.parseColor("#0B1120"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener {
                startMenuOverlay.visibility =
                    if (startMenuOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        bar.addView(startBtn)

        val dockScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(14), 0, dp(14), 0)
        }
        val dockRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dockApps.take(6).forEach { app ->
            val btn = TextView(context).apply {
                text = app.label.take(12)
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 12f
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1B2842"))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
                }
            }
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            dockRow.addView(btn)
        }
        dockScroll.addView(dockRow)
        bar.addView(dockScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        trayStatusView = TextView(context).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
            setPadding(0, 0, dp(14), 0)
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

    private fun updateTray() {
        val fmt = SimpleDateFormat("HH:mm  EEE d MMM", Locale.getDefault())
        clockView.text = fmt.format(Date())
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val t = DexEventBus.telemetry.value
        val streamTag = if (t.connectedClients > 0) "${t.actualFps}fps • " else ""
        trayStatusView.text = "${streamTag}BAT ${pct}%"
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
