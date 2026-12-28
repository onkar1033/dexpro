package com.dexpro.app.desktop

/**
 * Pure-Kotlin window geometry & bounds helper for the DexPro 1080p desktop shell.
 * Keeps dragged/resized floating windows safely inside the desktop canvas above the taskbar.
 */
object DesktopWindowGeometry {

    data class WindowBounds(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    fun cascadeOrigin(windowIndex: Int, desktopW: Int, desktopH: Int, taskbarH: Int): Pair<Int, Int> {
        val baseX = (desktopW * 0.14f).toInt()
        val baseY = (desktopH * 0.08f).toInt()
        val step = (windowIndex % 6) * 34
        val usableH = (desktopH - taskbarH).coerceAtLeast(300)
        val x = (baseX + step).coerceIn(16, (desktopW - 360).coerceAtLeast(16))
        val y = (baseY + step).coerceIn(12, (usableH - 220).coerceAtLeast(12))
        return x to y
    }

    fun clampWindowBounds(
        bounds: WindowBounds,
        desktopW: Int,
        desktopH: Int,
        taskbarH: Int,
        minWidth: Int = 360,
        minHeight: Int = 240
    ): WindowBounds {
        val usableH = (desktopH - taskbarH).coerceAtLeast(minHeight)
        val w = bounds.width.coerceIn(minWidth, desktopW.coerceAtLeast(minWidth))
        val h = bounds.height.coerceIn(minHeight, usableH)
        val x = bounds.x.coerceIn(0, (desktopW - 120).coerceAtLeast(0))
        val y = bounds.y.coerceIn(0, (usableH - 64).coerceAtLeast(0))
        return WindowBounds(x = x, y = y, width = w, height = h)
    }

    fun maximizeBounds(desktopW: Int, desktopH: Int, taskbarH: Int): WindowBounds =
        WindowBounds(
            x = 0,
            y = 0,
            width = desktopW.coerceAtLeast(320),
            height = (desktopH - taskbarH).coerceAtLeast(240)
        )
}
