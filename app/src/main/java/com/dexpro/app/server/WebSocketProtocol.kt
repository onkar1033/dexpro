package com.dexpro.app.server

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure-Kotlin RFC 6455 WebSocket protocol codec (zero third-party dependencies).
 * Shared by DexWebServer and verified directly in JUnit tests.
 */
object WebSocketProtocol {

    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    const val OPCODE_CONTINUATION = 0x0
    const val OPCODE_TEXT = 0x1
    const val OPCODE_BINARY = 0x2
    const val OPCODE_CLOSE = 0x8
    const val OPCODE_PING = 0x9
    const val OPCODE_PONG = 0xA

    data class WsFrame(
        val fin: Boolean,
        val opcode: Int,
        val payload: ByteArray
    )

    fun computeAcceptKey(secWebSocketKey: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((secWebSocketKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    fun encodeServerFrame(opcode: Int, payload: ByteArray, fin: Boolean = true): ByteArray {
        val len = payload.size
        val headerSize = when {
            len <= 125 -> 2
            len <= 65535 -> 4
            else -> 10
        }
        val out = ByteArray(headerSize + len)
        out[0] = ((if (fin) 0x80 else 0x00) or (opcode and 0x0F)).toByte()
        when {
            len <= 125 -> {
                out[1] = len.toByte()
            }
            len <= 65535 -> {
                out[1] = 126.toByte()
                out[2] = ((len ushr 8) and 0xFF).toByte()
                out[3] = (len and 0xFF).toByte()
            }
            else -> {
                out[1] = 127.toByte()
                val l = len.toLong()
                for (i in 0 until 8) {
                    out[2 + i] = ((l ushr ((7 - i) * 8)) and 0xFFL).toByte()
                }
            }
        }
        if (len > 0) {
            System.arraycopy(payload, 0, out, headerSize, len)
        }
        return out
    }

    fun writeServerFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        val frame = encodeServerFrame(opcode, payload, fin = true)
        output.write(frame)
        output.flush()
    }

    fun readFrame(input: InputStream, maxPayloadBytes: Int = 8 * 1024 * 1024): WsFrame? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) return null

        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()

        when (length) {
            126L -> {
                val lenBytes = readExact(input, 2)
                length = (((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)).toLong()
            }
            127L -> {
                val lenBytes = readExact(input, 8)
                length = 0L
                for (i in 0 until 8) {
                    length = (length shl 8) or (lenBytes[i].toLong() and 0xFFL)
                }
            }
        }

        if (length < 0 || length > maxPayloadBytes) {
            throw IllegalArgumentException("WebSocket payload too large: $length")
        }

        val maskKey = if (masked) readExact(input, 4) else null
        val payload = if (length > 0) readExact(input, length.toInt()) else ByteArray(0)
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
            }
        }
        return WsFrame(fin = fin, opcode = opcode, payload = payload)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buf, read, count - read)
            if (n < 0) throw EOFException("Unexpected EOF while reading WebSocket frame")
            read += n
        }
        return buf
    }
}
