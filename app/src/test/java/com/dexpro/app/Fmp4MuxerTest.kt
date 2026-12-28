package com.dexpro.app

import com.dexpro.app.stream.Fmp4Muxer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Fmp4MuxerTest {

    private val sampleSps = byteArrayOf(0x67, 0x64, 0x00, 0x2A, 0xAC.toByte(), 0xD9.toByte(), 0x40, 0x78)
    private val samplePps = byteArrayOf(0x68, 0xEB.toByte(), 0xE3.toByte(), 0xCB.toByte(), 0x22, 0xC0.toByte())

    private fun annexB(vararg nals: ByteArray): ByteArray {
        val total = nals.sumOf { 4 + it.size }
        val out = ByteArray(total)
        var pos = 0
        for (nal in nals) {
            out[pos] = 0; out[pos + 1] = 0; out[pos + 2] = 0; out[pos + 3] = 1
            System.arraycopy(nal, 0, out, pos + 4, nal.size)
            pos += 4 + nal.size
        }
        return out
    }

    @Test
    fun splitAnnexBNals_handlesThreeAndFourByteStartCodes() {
        val stream = byteArrayOf(
            0, 0, 0, 1, 0x67, 0x64, 0x00, 0x2A,
            0, 0, 1, 0x68, 0xEE.toByte(), 0x3C,
            0, 0, 0, 1, 0x65, 0x88.toByte()
        )
        val nals = Fmp4Muxer.splitAnnexBNals(stream)
        assertEquals(3, nals.size)
        assertEquals(0x67, nals[0][0].toInt() and 0xFF)
        assertEquals(0x68, nals[1][0].toInt() and 0xFF)
        assertEquals(0x65, nals[2][0].toInt() and 0xFF)
    }

    @Test
    fun onCodecConfig_buildsValidFtypMoovInitSegmentAndCodecString() {
        val muxer = Fmp4Muxer(width = 1920, height = 1080, targetFps = 60)
        assertNull(muxer.getInitSegment())

        val init = muxer.onCodecConfig(annexB(sampleSps, samplePps))
        assertNotNull(init)
        assertEquals("avc1.64002a", muxer.getCodecString())
        assertEquals("ftyp", String(init!!, 4, 4, Charsets.US_ASCII))
        val ftypSize = ByteBuffer.wrap(init, 0, 4).order(ByteOrder.BIG_ENDIAN).getInt()
        assertEquals("moov", String(init, ftypSize + 4, 4, Charsets.US_ASCII))
    }

    @Test
    fun muxVideoSample_buildsValidMoofMdatWithExactDataOffset() {
        val muxer = Fmp4Muxer(width = 1920, height = 1080, targetFps = 60)
        muxer.onCodecConfig(annexB(sampleSps, samplePps))

        val idr = byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte(), 0x01, 0x02, 0x03)
        val seg = muxer.muxVideoSample(annexB(idr), ptsUs = 16_666L, isKeyframe = true)
        assertNotNull(seg)
        assertEquals("moof", String(seg!!, 4, 4, Charsets.US_ASCII))
        val moofSize = ByteBuffer.wrap(seg, 0, 4).order(ByteOrder.BIG_ENDIAN).getInt()
        assertEquals("mdat", String(seg, moofSize + 4, 4, Charsets.US_ASCII))

        // Verify AVCC 4-byte length prefix inside mdat matches raw IDR NAL length
        val mdatLen = ByteBuffer.wrap(seg, moofSize, 4).order(ByteOrder.BIG_ENDIAN).getInt()
        assertEquals(8 + 4 + idr.size, mdatLen)
        val nalLen = ByteBuffer.wrap(seg, moofSize + 8, 4).order(ByteOrder.BIG_ENDIAN).getInt()
        assertEquals(idr.size, nalLen)
        assertTrue(seg.size == moofSize + mdatLen)
    }

    @Test
    fun muxVideoSample_detectsIdrNalAndCachesEvenWhenFlagIsFalse() {
        val muxer = Fmp4Muxer(width = 1920, height = 1080, targetFps = 60)
        muxer.onCodecConfig(annexB(sampleSps, samplePps))
        assertNull(muxer.getLastKeyframeSegment())

        val idr = byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte(), 0x09)
        val seg = muxer.muxVideoSample(annexB(idr), ptsUs = 33_333L, isKeyframe = false)
        assertNotNull(seg)
        assertNotNull(muxer.getLastKeyframeSegment())
        assertEquals(seg!!.size, muxer.getLastKeyframeSegment()!!.size)
    }
}
