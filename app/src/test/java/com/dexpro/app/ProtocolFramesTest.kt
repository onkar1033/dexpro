package com.dexpro.app

import com.dexpro.app.stream.ProtocolFrames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolFramesTest {

    @Test
    fun encodeAndDecodeVideoFrame_roundTripsFlagsAndPts() {
        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x42)
        val pts = 123_456_789_012L
        val packet = ProtocolFrames.encodeVideoFrame(
            payload = payload,
            ptsUs = pts,
            isKeyframe = true,
            isConfig = false,
            isHevc = true
        )

        assertEquals(ProtocolFrames.TYPE_VIDEO, packet[0])
        val decoded = ProtocolFrames.decodeVideoFrame(packet)
        assertNotNull(decoded)
        assertTrue(decoded!!.isKeyframe)
        assertEquals(false, decoded.isConfig)
        assertTrue(decoded.isHevc)
        assertEquals(pts, decoded.ptsUs)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun encodeAndDecodeConfigFrame_setsConfigFlag() {
        val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x64, 0x00, 0x2A)
        val packet = ProtocolFrames.encodeVideoFrame(sps, 0L, isKeyframe = false, isConfig = true, isHevc = false)
        val decoded = ProtocolFrames.decodeVideoFrame(packet)!!
        assertTrue(decoded.isConfig)
        assertEquals(false, decoded.isKeyframe)
        assertEquals(false, decoded.isHevc)
        assertArrayEquals(sps, decoded.payload)
    }

    @Test
    fun encodeAndDecodeAudioFrame_roundTripsStereo48kHz() {
        val pcm = ByteArray(16) { it.toByte() }
        val packet = ProtocolFrames.encodeAudioFrame(pcm, length = 12, channels = 2, sampleRateHz = 48000)
        val decoded = ProtocolFrames.decodeAudioFrame(packet)
        assertNotNull(decoded)
        assertEquals(2, decoded!!.channels)
        assertEquals(48000, decoded.sampleRateHz)
        assertEquals(12, decoded.pcmPayload.size)
        assertArrayEquals(pcm.copyOf(12), decoded.pcmPayload)
    }

    @Test
    fun decodeRejectsShortOrWrongTypePackets() {
        assertNull(ProtocolFrames.decodeVideoFrame(byteArrayOf(0x01, 0x00)))
        assertNull(ProtocolFrames.decodeVideoFrame(ByteArray(12) { 0x02 }))
        assertNull(ProtocolFrames.decodeAudioFrame(byteArrayOf(0x02, 0x02)))
        assertNull(ProtocolFrames.decodeAudioFrame(ByteArray(10) { 0x01 }))
    }
}
