package com.dexpro.app

import com.dexpro.app.desktop.DesktopWindowGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopWindowGeometryTest {

    @Test
    fun cascadeOrigin_stepsCleanlyInside1080pWorkspace() {
        val (x0, y0) = DesktopWindowGeometry.cascadeOrigin(0, 1920, 1080, 64)
        val (x1, y1) = DesktopWindowGeometry.cascadeOrigin(1, 1920, 1080, 64)
        assertTrue(x1 > x0)
        assertTrue(y1 > y0)
        assertTrue(x1 < 1920 - 300)
        assertTrue(y1 < 1080 - 64 - 200)
    }

    @Test
    fun clampWindowBounds_keepsTitlebarReachableAboveTaskbar() {
        val clamped = DesktopWindowGeometry.clampWindowBounds(
            DesktopWindowGeometry.WindowBounds(x = 9999, y = 9999, width = 200, height = 100),
            desktopW = 1920,
            desktopH = 1080,
            taskbarH = 64
        )
        assertEquals(360, clamped.width)
        assertEquals(240, clamped.height)
        assertTrue(clamped.x <= 1800)
        assertTrue(clamped.y <= 1080 - 64 - 64)
    }

    @Test
    fun maximizeBounds_fillsDesktopAboveTaskbarExactly() {
        val max = DesktopWindowGeometry.maximizeBounds(1920, 1080, 64)
        assertEquals(0, max.x)
        assertEquals(0, max.y)
        assertEquals(1920, max.width)
        assertEquals(1016, max.height)
    }
}
