package com.dexpro.app.desktop

/**
 * Pure-Kotlin window geometry, snapping, and bounds helper for the DexPro flagship desktop shell.
 * Supports cascade placement, left/right half snap, top maximize snap, corner resize clamping,
 * and keeping dragged windows safely reachable above the taskbar.
 */
object DesktopWindowGeometry {

    data class WindowBounds(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    enum class SnapZone { NONE, LEFT_HALF, RIGHT_HALF, MAXIMIZE }

    fun cascadeOrigin(windowIndex: Int, desktopW: Int, desktopH: Int, taskbarH: Int): Pair<Int, Int> {
        val baseX = (desktopW * 0.12f).toInt().coerceAtLeast(16)
        val baseY = (desktopH * 0.06f).toInt().coerceAtLeast(12)
        val step = (windowIndex % 6) * 32
        val usableH = (desktopH - taskbarH).coerceAtLeast(280)
        val x = (baseX + step).coerceIn(16, (desktopW - 340).coerceAtLeast(16))
        val y = (baseY + step).coerceIn(12, (usableH - 200).coerceAtLeast(12))
        return x to y
    }

    fun clampWindowBounds(
        bounds: WindowBounds,
        desktopW: Int,
        desktopH: Int,
        taskbarH: Int,
        minWidth: Int = 340,
        minHeight: Int = 220
    ): WindowBounds {
        val usableH = (desktopH - taskbarH).coerceAtLeast(minHeight)
        val safeMinW = minWidth.coerceAtMost(desktopW.coerceAtLeast(240))
        val safeMinH = minHeight.coerceAtMost(usableH)
        val w = bounds.width.coerceIn(safeMinW, desktopW.coerceAtLeast(safeMinW))
        val h = bounds.height.coerceIn(safeMinH, usableH)
        val x = bounds.x.coerceIn(0, (desktopW - 100).coerceAtLeast(0))
        val y = bounds.y.coerceIn(0, (usableH - 56).coerceAtLeast(0))
        return WindowBounds(x = x, y = y, width = w, height = h)
    }

    fun maximizeBounds(desktopW: Int, desktopH: Int, taskbarH: Int): WindowBounds =
        WindowBounds(
            x = 0,
            y = 0,
            width = desktopW.coerceAtLeast(320),
            height = (desktopH - taskbarH).coerceAtLeast(220)
        )

    fun detectSnapZone(pointerX: Float, pointerY: Float, desktopW: Int): SnapZone {
        val edge = (desktopW * 0.025f).coerceIn(16f, 48f)
        return when {
            pointerY <= 18f -> SnapZone.MAXIMIZE
            pointerX <= edge -> SnapZone.LEFT_HALF
            pointerX >= desktopW - edge -> SnapZone.RIGHT_HALF
            else -> SnapZone.NONE
        }
    }

    fun boundsForSnapZone(zone: SnapZone, desktopW: Int, desktopH: Int, taskbarH: Int): WindowBounds {
        val usableH = (desktopH - taskbarH).coerceAtLeast(220)
        val halfW = (desktopW / 2).coerceAtLeast(200)
        return when (zone) {
            SnapZone.LEFT_HALF -> WindowBounds(0, 0, halfW, usableH)
            SnapZone.RIGHT_HALF -> WindowBounds(halfW, 0, desktopW - halfW, usableH)
            SnapZone.MAXIMIZE -> maximizeBounds(desktopW, desktopH, taskbarH)
            SnapZone.NONE -> maximizeBounds(desktopW, desktopH, taskbarH)
        }
    }
}
