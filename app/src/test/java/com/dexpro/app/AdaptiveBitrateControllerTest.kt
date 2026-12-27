package com.dexpro.app

import com.dexpro.app.stream.AdaptiveBitrateController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBitrateControllerTest {

    @Test
    fun severeCongestion_backsOffWithoutDroppingBelowFloor() {
        val abr = AdaptiveBitrateController(maxBitrateMbps = 14, minBitrateMbps = 6, enabled = true)
        var lastBps: Int? = null
        repeat(6) {
            abr.onWindowSample(rttMs = 220L, droppedInWindow = 5)?.let { lastBps = it }
        }
        assertNotNull(lastBps)
        assertTrue("Bitrate must never drop below floor 6 Mbps", abr.getCurrentBitrateMbps() >= 6f)
        assertEquals(6f, abr.getCurrentBitrateMbps(), 0.01f)
    }

    @Test
    fun healthyLink_rampsSmoothlyBackToTarget() {
        val abr = AdaptiveBitrateController(maxBitrateMbps = 14, minBitrateMbps = 6, enabled = true)
        abr.onWindowSample(rttMs = 200L, droppedInWindow = 6)
        assertTrue(abr.getCurrentBitrateMbps() < 14f)

        repeat(10) {
            abr.onWindowSample(rttMs = 18L, droppedInWindow = 0)
        }
        assertEquals(14f, abr.getCurrentBitrateMbps(), 0.01f)
    }

    @Test
    fun disabledAbr_neverAdjustsBitrate() {
        val abr = AdaptiveBitrateController(maxBitrateMbps = 20, minBitrateMbps = 10, enabled = false)
        assertNull(abr.onWindowSample(rttMs = 500L, droppedInWindow = 20))
        assertEquals(20f, abr.getCurrentBitrateMbps(), 0.01f)
    }
}
