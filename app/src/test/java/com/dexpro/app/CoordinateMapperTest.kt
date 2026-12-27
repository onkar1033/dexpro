package com.dexpro.app

import com.dexpro.app.util.CoordinateMapper
import org.junit.Assert.assertEquals
import org.junit.Test

class CoordinateMapperTest {

    @Test
    fun mapNormalizedToDisplay_clampsSafelyToBounds() {
        val pMin = CoordinateMapper.mapNormalizedToDisplay(-0.5f, -1f, 1920, 1080)
        assertEquals(0f, pMin.x, 0.01f)
        assertEquals(0f, pMin.y, 0.01f)

        val pMax = CoordinateMapper.mapNormalizedToDisplay(1.5f, 2f, 1920, 1080)
        assertEquals(1919f, pMax.x, 0.01f)
        assertEquals(1079f, pMax.y, 0.01f)

        val pMid = CoordinateMapper.mapNormalizedToDisplay(0.5f, 0.5f, 1920, 1080)
        assertEquals(959.5f, pMid.x, 0.1f)
        assertEquals(539.5f, pMid.y, 0.1f)
    }

    @Test
    fun computeAlignedStreamSize_locksTrue1080pLandscape() {
        val (w, h) = CoordinateMapper.computeAlignedStreamSize(
            sourceWidth = 3120,
            sourceHeight = 1440,
            maxWidth = 1920,
            maxHeight = 1080,
            lockExactLandscape1080p = true
        )
        assertEquals(1920, w)
        assertEquals(1080, h)
    }

    @Test
    fun computeAlignedStreamSize_preserves1080ShortEdgePortraitAndAligns16() {
        val (w, h) = CoordinateMapper.computeAlignedStreamSize(
            sourceWidth = 1440,
            sourceHeight = 3120,
            maxWidth = 1920,
            maxHeight = 1080,
            lockExactLandscape1080p = true
        )
        assertEquals(1080, w)
        assertEquals(0, h % 16)
    }
}
