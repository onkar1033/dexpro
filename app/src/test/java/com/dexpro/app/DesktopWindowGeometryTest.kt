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
        assertEquals(340, clamped.width)
        assertEquals(220, clamped.height)
        assertTrue(clamped.x <= 1820)
        assertTrue(clamped.y <= 1080 - 64 - 56)
    }

    @Test
    fun maximizeBounds_fillsDesktopAboveTaskbarExactly() {
        val max = DesktopWindowGeometry.maximizeBounds(1920, 1080, 64)
        assertEquals(0, max.x)
        assertEquals(0, max.y)
        assertEquals(1920, max.width)
        assertEquals(1016, max.height)
    }

    @Test
    fun detectAndComputeSnapZones_matchesEdgesAndTop() {
        assertEquals(DesktopWindowGeometry.SnapZone.LEFT_HALF, DesktopWindowGeometry.detectSnapZone(5f, 300f, 1920))
        assertEquals(DesktopWindowGeometry.SnapZone.RIGHT_HALF, DesktopWindowGeometry.detectSnapZone(1910f, 300f, 1920))
        assertEquals(DesktopWindowGeometry.SnapZone.MAXIMIZE, DesktopWindowGeometry.detectSnapZone(960f, 5f, 1920))
        assertEquals(DesktopWindowGeometry.SnapZone.NONE, DesktopWindowGeometry.detectSnapZone(960f, 300f, 1920))

        val left = DesktopWindowGeometry.boundsForSnapZone(DesktopWindowGeometry.SnapZone.LEFT_HALF, 1920, 1080, 64)
        val right = DesktopWindowGeometry.boundsForSnapZone(DesktopWindowGeometry.SnapZone.RIGHT_HALF, 1920, 1080, 64)
        assertEquals(0, left.x)
        assertEquals(960, left.width)
        assertEquals(960, right.x)
        assertEquals(960, right.width)
        assertEquals(1016, left.height)
    }
}
