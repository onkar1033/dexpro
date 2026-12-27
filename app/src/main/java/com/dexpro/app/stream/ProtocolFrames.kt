package com.dexpro.app.stream

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Low-latency binary wire protocol shared between Android server and WebCodecs receiver.
 *
 * Frame layout:
 * - Video (0x01): [type:1][flags:1][ptsUs:8 big-endian][Annex-B NAL payload]
 *     flags bit0 (0x01) = keyframe / IDR
 *     flags bit1 (0x02) = codec config (SPS/PPS/VPS)
 *     flags bit2 (0x04) = HEVC (0 = H.264/AVC)
 * - Audio (0x02): [type:1][channels:1][sampleRateHz:4 big-endian][PCM16 LE samples]
 * - Control (0x03): UTF-8 JSON (sent as standard WebSocket text frame for direct inspection)
 */
object ProtocolFrames {

    const val TYPE_VIDEO: Byte = 0x01
    const val TYPE_AUDIO: Byte = 0x02

    const val FLAG_KEYFRAME: Int = 0x01
    const val FLAG_CONFIG: Int = 0x02
    const val FLAG_HEVC: Int = 0x04

    const val VIDEO_HEADER_SIZE = 10
    const val AUDIO_HEADER_SIZE = 6

    data class DecodedVideoFrame(
        val isKeyframe: Boolean,
        val isConfig: Boolean,
        val isHevc: Boolean,
        val ptsUs: Long,
        val payload: ByteArray
    )

    data class DecodedAudioFrame(
        val channels: Int,
        val sampleRateHz: Int,
        val pcmPayload: ByteArray
    )

    fun encodeVideoFrame(
        payload: ByteArray,
        ptsUs: Long,
        isKeyframe: Boolean,
        isConfig: Boolean,
        isHevc: Boolean
    ): ByteArray {
        val out = ByteArray(VIDEO_HEADER_SIZE + payload.size)
        var flags = 0
        if (isKeyframe) flags = flags or FLAG_KEYFRAME
        if (isConfig) flags = flags or FLAG_CONFIG
        if (isHevc) flags = flags or FLAG_HEVC

        out[0] = TYPE_VIDEO
        out[1] = flags.toByte()
        ByteBuffer.wrap(out, 2, 8).order(ByteOrder.BIG_ENDIAN).putLong(ptsUs)
        System.arraycopy(payload, 0, out, VIDEO_HEADER_SIZE, payload.size)
        return out
    }

    fun decodeVideoFrame(packet: ByteArray): DecodedVideoFrame? {
        if (packet.size < VIDEO_HEADER_SIZE || packet[0] != TYPE_VIDEO) return null
        val flags = packet[1].toInt() and 0xFF
        val ptsUs = ByteBuffer.wrap(packet, 2, 8).order(ByteOrder.BIG_ENDIAN).getLong()
        val payload = packet.copyOfRange(VIDEO_HEADER_SIZE, packet.size)
        return DecodedVideoFrame(
            isKeyframe = (flags and FLAG_KEYFRAME) != 0,
            isConfig = (flags and FLAG_CONFIG) != 0,
            isHevc = (flags and FLAG_HEVC) != 0,
            ptsUs = ptsUs,
            payload = payload
        )
    }

    fun encodeAudioFrame(
        pcmPayload: ByteArray,
        length: Int = pcmPayload.size,
        channels: Int = 2,
        sampleRateHz: Int = 48000
    ): ByteArray {
        val safeLen = length.coerceIn(0, pcmPayload.size)
        val out = ByteArray(AUDIO_HEADER_SIZE + safeLen)
        out[0] = TYPE_AUDIO
        out[1] = channels.toByte()
        ByteBuffer.wrap(out, 2, 4).order(ByteOrder.BIG_ENDIAN).putInt(sampleRateHz)
        System.arraycopy(pcmPayload, 0, out, AUDIO_HEADER_SIZE, safeLen)
        return out
    }

    fun decodeAudioFrame(packet: ByteArray): DecodedAudioFrame? {
        if (packet.size < AUDIO_HEADER_SIZE || packet[0] != TYPE_AUDIO) return null
        val channels = packet[1].toInt() and 0xFF
        val sampleRate = ByteBuffer.wrap(packet, 2, 4).order(ByteOrder.BIG_ENDIAN).getInt()
        val payload = packet.copyOfRange(AUDIO_HEADER_SIZE, packet.size)
        return DecodedAudioFrame(channels = channels, sampleRateHz = sampleRate, pcmPayload = payload)
    }
}
