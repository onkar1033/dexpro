package com.dexpro.app

import com.dexpro.app.server.WebSocketProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WebSocketProtocolTest {

    @Test
    fun computeAcceptKey_matchesRfc6455OfficialTestVector() {
        val clientKey = "dGhlIHNhbXBsZSBub25jZQ=="
        val expected = "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
        assertEquals(expected, WebSocketProtocol.computeAcceptKey(clientKey))
    }

    @Test
    fun encodeAndReadUnmaskedServerFrame_smallAndMediumPayloads() {
        for (size in listOf(0, 5, 125, 126, 2048, 70_000)) {
            val payload = ByteArray(size) { (it * 31).toByte() }
            val encoded = WebSocketProtocol.encodeServerFrame(WebSocketProtocol.OPCODE_BINARY, payload)
            val decoded = WebSocketProtocol.readFrame(ByteArrayInputStream(encoded))
            assertNotNull("Failed for size $size", decoded)
            assertTrue(decoded!!.fin)
            assertEquals(WebSocketProtocol.OPCODE_BINARY, decoded.opcode)
            assertArrayEquals(payload, decoded.payload)
        }
    }

    @Test
    fun readMaskedClientFrame_unmasksCorrectly() {
        val text = "{\"type\":\"ping\",\"ts\":42}".toByteArray(Charsets.UTF_8)
        val mask = byteArrayOf(0x37, 0xFA.toByte(), 0x21, 0x3D)
        val out = ByteArrayOutputStream()
        out.write(0x80 or WebSocketProtocol.OPCODE_TEXT)
        out.write(0x80 or text.size)
        out.write(mask)
        for (i in text.indices) {
            out.write((text[i].toInt() xor mask[i and 3].toInt()) and 0xFF)
        }

        val frame = WebSocketProtocol.readFrame(ByteArrayInputStream(out.toByteArray()))!!
        assertEquals(WebSocketProtocol.OPCODE_TEXT, frame.opcode)
        assertArrayEquals(text, frame.payload)
    }
}
