package com.dexpro.app.stream

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin, zero-dependency ISO-BMFF fragmented MP4 (fMP4) muxer for H.264/AVC.
 *
 * Enables TRUE 1080p60 hardware-decoded casting over plain HTTP LAN IPs
 * (http://<phone-ip>:8080) to EVERY device without `adb`, HTTPS, or browser flags:
 * - Windows / macOS / Linux (Chrome, Edge, Firefox, Safari)
 * - Smart TVs (Android TV, Samsung Tizen, LG webOS, Fire TV)
 * - Projectors & tablets / iPads (MSE WebSocket AND direct `/live.mp4` HTTP stream for VLC/players)
 */
class Fmp4Muxer(
    private var width: Int = 1920,
    private var height: Int = 1080,
    private var targetFps: Int = 60
) {
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var initSegment: ByteArray? = null
    private var lastKeyframeSegment: ByteArray? = null
    private var codecString: String = "avc1.64002a"
    private var sequenceNumber: Int = 1
    private var decodeTimeTicks: Long = 0L
    private var lastPtsUs: Long = -1L

    private val lock = Any()

    fun configureSize(width: Int, height: Int, targetFps: Int) {
        synchronized(lock) {
            if (this.width != width || this.height != height || this.targetFps != targetFps) {
                this.width = width
                this.height = height
                this.targetFps = targetFps.coerceIn(15, 120)
                if (sps != null && pps != null) {
                    initSegment = buildInitSegment(sps!!, pps!!, this.width, this.height)
                }
            }
        }
    }

    fun getCodecString(): String = synchronized(lock) { codecString }

    fun getInitSegment(): ByteArray? = synchronized(lock) { initSegment }

    fun getLastKeyframeSegment(): ByteArray? = synchronized(lock) { lastKeyframeSegment }

    /**
     * Feeds Annex-B codec config bytes (SPS + PPS). Returns the newly built fMP4 init
     * segment (`ftyp` + `moov`) once both SPS and PPS are available.
     */
    fun onCodecConfig(annexB: ByteArray): ByteArray? = synchronized(lock) {
        val nals = splitAnnexBNals(annexB)
        var updated = false
        for (nal in nals) {
            if (nal.isEmpty()) continue
            when (nal[0].toInt() and 0x1F) {
                7 -> {
                    sps = nal
                    if (nal.size >= 4) {
                        val p = "%02x".format(nal[1].toInt() and 0xFF)
                        val c = "%02x".format(nal[2].toInt() and 0xFF)
                        val l = "%02x".format(nal[3].toInt() and 0xFF)
                        codecString = "avc1.$p$c$l"
                    }
                    updated = true
                }
                8 -> {
                    pps = nal
                    updated = true
                }
            }
        }
        val curSps = sps
        val curPps = pps
        if (updated && curSps != null && curPps != null) {
            initSegment = buildInitSegment(curSps, curPps, width, height)
            return initSegment
        }
        return null
    }

    /**
     * Converts a single Annex-B H.264 encoded video frame into a self-contained
     * fMP4 media segment (`moof` + `mdat`). Automatically extracts embedded SPS/PPS
     * if present inside IDR keyframes.
     */
    fun muxVideoSample(annexB: ByteArray, ptsUs: Long, isKeyframe: Boolean): ByteArray? = synchronized(lock) {
        val nals = splitAnnexBNals(annexB)
        if (nals.isEmpty()) return null

        val avccStream = ByteArrayOutputStream(annexB.size + 16)
        var configChanged = false
        var hasIdrNal = isKeyframe

        for (nal in nals) {
            if (nal.isEmpty()) continue
            val nalType = nal[0].toInt() and 0x1F
            when (nalType) {
                7 -> {
                    if (sps == null || !sps.contentEquals(nal)) {
                        sps = nal
                        if (nal.size >= 4) {
                            codecString = "avc1.%02x%02x%02x".format(
                                nal[1].toInt() and 0xFF,
                                nal[2].toInt() and 0xFF,
                                nal[3].toInt() and 0xFF
                            )
                        }
                        configChanged = true
                    }
                }
                8 -> {
                    if (pps == null || !pps.contentEquals(nal)) {
                        pps = nal
                        configChanged = true
                    }
                }
                9 -> {
                    // Skip Access Unit Delimiter (AUD) to stay lean
                }
                else -> {
                    if (nalType == 5) hasIdrNal = true
                    avccStream.write((nal.size ushr 24) and 0xFF)
                    avccStream.write((nal.size ushr 16) and 0xFF)
                    avccStream.write((nal.size ushr 8) and 0xFF)
                    avccStream.write(nal.size and 0xFF)
                    avccStream.write(nal)
                }
            }
        }

        if (configChanged && sps != null && pps != null) {
            initSegment = buildInitSegment(sps!!, pps!!, width, height)
        }

        if (initSegment == null) return null
        val avccData = avccStream.toByteArray()
        if (avccData.isEmpty()) return null

        val defaultDurTicks = (TIMESCALE / targetFps.coerceIn(15, 120)).coerceAtLeast(750)
        val durationTicks = if (lastPtsUs >= 0L && ptsUs > lastPtsUs) {
            val deltaUs = ptsUs - lastPtsUs
            val ticks = ((deltaUs * TIMESCALE) / 1_000_000L).toInt()
            ticks.coerceIn(defaultDurTicks / 2, TIMESCALE / 5) // clamp 0.5 frame .. 200ms
        } else {
            defaultDurTicks
        }
        lastPtsUs = ptsUs

        val seq = sequenceNumber++
        val tfdt = decodeTimeTicks
        decodeTimeTicks += durationTicks.toLong()

        val moof = buildMoof(
            sequenceNumber = seq,
            baseMediaDecodeTime = tfdt,
            sampleDuration = durationTicks,
            sampleSize = avccData.size,
            isKeyframe = hasIdrNal
        )
        val mdat = box("mdat", avccData)

        val segment = ByteArray(moof.size + mdat.size).also {
            System.arraycopy(moof, 0, it, 0, moof.size)
            System.arraycopy(mdat, 0, it, moof.size, mdat.size)
        }
        if (hasIdrNal) {
            lastKeyframeSegment = segment
        }
        return segment
    }

    fun reset() {
        synchronized(lock) {
            sps = null
            pps = null
            initSegment = null
            lastKeyframeSegment = null
            sequenceNumber = 1
            decodeTimeTicks = 0L
            lastPtsUs = -1L
        }
    }

    private fun buildInitSegment(spsBytes: ByteArray, ppsBytes: ByteArray, w: Int, h: Int): ByteArray {
        val ftyp = box(
            "ftyp",
            concat(
                ascii("isom"),
                uint32(512),
                ascii("isom"),
                ascii("iso6"),
                ascii("avc1"),
                ascii("mp41")
            )
        )

        val mvhd = fullBox(
            "mvhd", 0, 0,
            concat(
                uint32(0), // creation_time
                uint32(0), // modification_time
                uint32(TIMESCALE),
                uint32(0), // duration
                uint32(0x00010000), // rate 1.0
                uint16(0x0100), // volume 1.0
                ByteArray(10), // reserved
                identityMatrix(),
                ByteArray(24), // pre_defined
                uint32(2) // next_track_ID
            )
        )

        val tkhd = fullBox(
            "tkhd", 0, 3, // enabled | in_movie
            concat(
                uint32(0), // creation_time
                uint32(0), // modification_time
                uint32(1), // track_ID
                uint32(0), // reserved
                uint32(0), // duration
                ByteArray(8), // reserved
                uint16(0), // layer
                uint16(0), // alternate_group
                uint16(0), // volume
                uint16(0), // reserved
                identityMatrix(),
                uint32(w shl 16), // width 16.16
                uint32(h shl 16)  // height 16.16
            )
        )

        val mdhd = fullBox(
            "mdhd", 0, 0,
            concat(
                uint32(0),
                uint32(0),
                uint32(TIMESCALE),
                uint32(0),
                uint16(0x55C4), // 'und' language
                uint16(0)
            )
        )

        val hdlr = fullBox(
            "hdlr", 0, 0,
            concat(
                uint32(0),
                ascii("vide"),
                ByteArray(12),
                ascii("DexPro Video\u0000")
            )
        )

        val vmhd = fullBox("vmhd", 0, 1, ByteArray(8))
        val urlBox = fullBox("url ", 0, 1, ByteArray(0))
        val dref = fullBox("dref", 0, 0, concat(uint32(1), urlBox))
        val dinf = box("dinf", dref)

        val profileIdc = if (spsBytes.size >= 4) spsBytes[1] else 0x64.toByte()
        val profileCompat = if (spsBytes.size >= 4) spsBytes[2] else 0x00.toByte()
        val levelIdc = if (spsBytes.size >= 4) spsBytes[3] else 0x2A.toByte()

        val avcC = box(
            "avcC",
            concat(
                byteArrayOf(1, profileIdc, profileCompat, levelIdc, 0xFF.toByte(), 0xE1.toByte()),
                uint16(spsBytes.size),
                spsBytes,
                byteArrayOf(1),
                uint16(ppsBytes.size),
                ppsBytes
            )
        )

        val avc1 = box(
            "avc1",
            concat(
                ByteArray(6), // reserved
                uint16(1), // data_reference_index
                ByteArray(16), // pre_defined + reserved
                uint16(w),
                uint16(h),
                uint32(0x00480000), // horizresolution 72 dpi
                uint32(0x00480000), // vertresolution 72 dpi
                uint32(0), // reserved
                uint16(1), // frame_count
                ByteArray(32), // compressorname
                uint16(0x0018), // depth 24
                uint16(0xFFFF), // pre_defined -1
                avcC
            )
        )

        val stsd = fullBox("stsd", 0, 0, concat(uint32(1), avc1))
        val stts = fullBox("stts", 0, 0, uint32(0))
        val stsc = fullBox("stsc", 0, 0, uint32(0))
        val stsz = fullBox("stsz", 0, 0, concat(uint32(0), uint32(0)))
        val stco = fullBox("stco", 0, 0, uint32(0))
        val stbl = box("stbl", concat(stsd, stts, stsc, stsz, stco))
        val minf = box("minf", concat(vmhd, dinf, stbl))
        val mdia = box("mdia", concat(mdhd, hdlr, minf))
        val trak = box("trak", concat(tkhd, mdia))

        val trex = fullBox(
            "trex", 0, 0,
            concat(
                uint32(1), // track_ID
                uint32(1), // default_sample_description_index
                uint32(0), // default_sample_duration
                uint32(0), // default_sample_size
                uint32(0)  // default_sample_flags
            )
        )
        val mvex = box("mvex", trex)
        val moov = box("moov", concat(mvhd, trak, mvex))
        return concat(ftyp, moov)
    }

    private fun buildMoof(
        sequenceNumber: Int,
        baseMediaDecodeTime: Long,
        sampleDuration: Int,
        sampleSize: Int,
        isKeyframe: Boolean
    ): ByteArray {
        val mfhd = fullBox("mfhd", 0, 0, uint32(sequenceNumber))
        // tfhd flag 0x020000 = default-base-is-moof
        val tfhd = fullBox("tfhd", 0, 0x020000, uint32(1))
        val tfdt = fullBox("tfdt", 1, 0, uint64(baseMediaDecodeTime))

        val sampleFlags = if (isKeyframe) 0x02000000 else 0x01010000
        // trun flags: 0x000001 (data-offset) | 0x000100 (duration) | 0x000200 (size) | 0x000400 (flags)
        val trunFlags = 0x000701

        // Build placeholder first to compute exact moof size for data_offset
        val trunPayloadSize = 4 + 4 + 4 + 4 + 4 // count + offset + dur + size + flags
        val trunBoxSize = 12 + trunPayloadSize
        val trafSize = 8 + tfhd.size + tfdt.size + trunBoxSize
        val moofSize = 8 + mfhd.size + trafSize
        val dataOffset = moofSize + 8 // skips mdat box header (size + 'mdat')

        val trun = fullBox(
            "trun", 0, trunFlags,
            concat(
                uint32(1), // sample_count
                uint32(dataOffset),
                uint32(sampleDuration),
                uint32(sampleSize),
                uint32(sampleFlags)
            )
        )
        val traf = box("traf", concat(tfhd, tfdt, trun))
        return box("moof", concat(mfhd, traf))
    }

    companion object {
        const val TIMESCALE = 90_000

        /**
         * Splits an Annex-B byte stream (supporting both 3-byte `00 00 01` and 4-byte `00 00 00 01`
         * start codes) into raw NAL units without start-code prefixes.
         */
        fun splitAnnexBNals(data: ByteArray): List<ByteArray> {
            val starts = mutableListOf<Pair<Int, Int>>() // (nalStartIndex, startCodePos)
            var i = 0
            while (i + 3 <= data.size) {
                if (i + 4 <= data.size &&
                    data[i].toInt() == 0 &&
                    data[i + 1].toInt() == 0 &&
                    data[i + 2].toInt() == 0 &&
                    data[i + 3].toInt() == 1
                ) {
                    starts.add((i + 4) to i)
                    i += 4
                } else if (data[i].toInt() == 0 &&
                    data[i + 1].toInt() == 0 &&
                    data[i + 2].toInt() == 1
                ) {
                    starts.add((i + 3) to i)
                    i += 3
                } else {
                    i++
                }
            }
            if (starts.isEmpty()) return emptyList()
            val out = ArrayList<ByteArray>(starts.size)
            for (idx in starts.indices) {
                val nalStart = starts[idx].first
                val nalEnd = if (idx + 1 < starts.size) starts[idx + 1].second else data.size
                if (nalEnd > nalStart) {
                    out.add(data.copyOfRange(nalStart, nalEnd))
                }
            }
            return out
        }

        private fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArray(8 + payload.size)
            ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).putInt(out.size)
            val t = type.toByteArray(Charsets.US_ASCII)
            System.arraycopy(t, 0, out, 4, 4)
            System.arraycopy(payload, 0, out, 8, payload.size)
            return out
        }

        private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray {
            val inner = ByteArray(4 + payload.size)
            val vf = ((version and 0xFF) shl 24) or (flags and 0x00FFFFFF)
            ByteBuffer.wrap(inner).order(ByteOrder.BIG_ENDIAN).putInt(vf)
            System.arraycopy(payload, 0, inner, 4, payload.size)
            return box(type, inner)
        }

        private fun uint16(v: Int): ByteArray =
            byteArrayOf(((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte())

        private fun uint32(v: Int): ByteArray =
            ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()

        private fun uint64(v: Long): ByteArray =
            ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array()

        private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.US_ASCII)

        private fun identityMatrix(): ByteArray = concat(
            uint32(0x00010000), uint32(0), uint32(0),
            uint32(0), uint32(0x00010000), uint32(0),
            uint32(0), uint32(0), uint32(0x40000000)
        )

        private fun concat(vararg arrays: ByteArray): ByteArray {
            val total = arrays.sumOf { it.size }
            val out = ByteArray(total)
            var pos = 0
            for (a in arrays) {
                System.arraycopy(a, 0, out, pos, a.size)
                pos += a.size
            }
            return out
        }
    }
}
