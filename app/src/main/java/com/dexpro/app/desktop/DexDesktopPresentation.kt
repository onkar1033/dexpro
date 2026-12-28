package com.dexpro.app.desktop

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display

/**
 * Thin Android Presentation host rendering the flagship DexDesktopView onto either:
 * - Streamed 1920×1080 virtual desktop display (laptop, PC, Smart TV, projector over Wi-Fi / USB)
 * - Physical HDMI / USB-C external monitor
 */
class DexDesktopPresentation(
    outerContext: Context,
    display: Display,
    private val wallpaperGetter: () -> Int,
    private val wallpaperSetter: (Int) -> Unit,
    private val notesGetter: () -> String,
    private val notesSetter: (String) -> Unit
) : Presentation(outerContext, display) {

    private var desktopView: DexDesktopView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = display.mode
        val view = DexDesktopView(
            context = context,
            display = display,
            desktopW = mode.physicalWidth.coerceAtLeast(800),
            desktopH = mode.physicalHeight.coerceAtLeast(600),
            isOnPhoneMiracastMode = false,
            wallpaperGetter = wallpaperGetter,
            wallpaperSetter = wallpaperSetter,
            notesGetter = notesGetter,
            notesSetter = notesSetter,
            onExitRequested = null
        )
        desktopView = view
        setContentView(view)
        view.attachAsInputSink()
    }

    override fun onStop() {
        desktopView?.detach()
        desktopView = null
        super.onStop()
    }

    fun injectCursorMove(normX: Float, normY: Float) { desktopView?.onMove(normX, normY) }
    fun injectPointerDown(normX: Float, normY: Float, button: Int = 0) { desktopView?.onDown(normX, normY, button) }
    fun injectPointerUp(normX: Float, normY: Float) { desktopView?.onUp(normX, normY) }
    fun injectTap(normX: Float, normY: Float) { desktopView?.onTap(normX, normY) }
    fun injectScroll(normX: Float, normY: Float, deltaY: Float) { desktopView?.onScroll(normX, normY, deltaY) }
    fun injectText(text: String) { desktopView?.onText(text) }
    fun injectKey(key: String) { desktopView?.onKey(key) }
    fun handleGlobalAction(action: String) { desktopView?.onAction(action) }
}
