package com.dexpro.app.desktop

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dexpro.app.DexProApp
import com.dexpro.app.util.DexEventBus

/**
 * Fullscreen landscape Samsung DeX-style desktop activity designed specifically for:
 * - Casting to ANY projector or Smart TV via Miracast / Smart View / Google Cast with ZERO lag
 * - Using your phone directly in desktop mode at native 60/120 Hz hardware speed!
 */
class DexDesktopActivity : ComponentActivity() {

    private var desktopView: DexDesktopView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Fullscreen sticky immersive landscape + keep screen awake + unlock highest refresh rate (120Hz!)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        enableHighestRefreshRate()

        val prefs = (application as DexProApp).preferences
        val metrics = resources.displayMetrics
        val displayObj = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display ?: windowManager.defaultDisplay
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }

        val view = DexDesktopView(
            context = this,
            targetDisplay = displayObj,
            desktopW = maxOf(metrics.widthPixels, metrics.heightPixels),
            desktopH = minOf(metrics.widthPixels, metrics.heightPixels),
            isOnPhoneMiracastMode = true,
            wallpaperGetter = { prefs.getWallpaperIndex() },
            wallpaperSetter = { prefs.setWallpaperIndex(it) },
            notesGetter = { prefs.getDesktopNotes() },
            notesSetter = { prefs.setDesktopNotes(it) },
            onExitRequested = { finish() }
        )

        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            val w = right - left
            val h = bottom - top
            if (w != oldR - oldL || h != oldB - oldT) {
                view.updateSize(w, h)
            }
        }

        desktopView = view
        setContentView(view)
        view.attachAsInputSink()
        DexEventBus.log("Desktop", "Launched fullscreen DeX Desktop (ready for Miracast / Projector)")
    }

    override fun onResume() {
        super.onResume()
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        insets.hide(WindowInsetsCompat.Type.systemBars())
        desktopView?.attachAsInputSink()
    }

    override fun onDestroy() {
        desktopView?.detach()
        desktopView = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Intercept back cleanly inside desktop shell instead of accidentally closing mid-presentation
        desktopView?.onAction("back")
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> {
                    desktopView?.onAction("back")
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun enableHighestRefreshRate() {
        try {
            val d = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val modes = d?.supportedModes ?: return
            val best = modes.maxByOrNull { it.refreshRate } ?: return
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = best.modeId
            }
        } catch (_: Exception) {
        }
    }
}
