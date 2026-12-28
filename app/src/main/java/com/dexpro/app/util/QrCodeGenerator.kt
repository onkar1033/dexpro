package com.dexpro.app.util

/**
 * Pure-Kotlin, zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level L, Versions 1–4).
 * Encodes local casting URLs up to 78 bytes (e.g. `http://192.168.1.42:8080/tv`) into a scannable
 * boolean matrix so any laptop, tablet, or camera can connect with one scan — zero typing.
 */
object QrCodeGenerator {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val totalDataCodewords: Int,
        val ecCodewords: Int,
        val alignmentCenters: IntArray
    )

    // ISO/IEC 18004 single-block specs for ECC Level L (Versions 1..4)
    private val SPECS = arrayOf(
        VersionSpec(1, 21, 19, 7, intArrayOf()),
        VersionSpec(2, 25, 34, 10, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, intArrayOf(6, 26))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    /**
     * Generates a QR matrix (size × size, true = dark module) without quiet zone.
     * Returns null only if text exceeds 78 UTF-8 bytes.
     */
    fun encode(text: String): Array<BooleanArray>? {
        val dataBytes = text.toByteArray(Charsets.UTF_8)
        // Byte mode overhead: 4-bit mode + 8-bit length = 12 bits + 4-bit terminator = 2 bytes max
        val spec = SPECS.firstOrNull { dataBytes.size + 2 <= it.totalDataCodewords } ?: return null

        val bits = StringBuilder(spec.totalDataCodewords * 8)
        bits.append("0100") // Byte mode indicator
        bits.append(dataBytes.size.toString(2).padStart(8, '0'))
        for (b in dataBytes) {
            bits.append((b.toInt() and 0xFF).toString(2).padStart(8, '0'))
        }
        val maxBits = spec.totalDataCodewords * 8
        val terminatorLen = minOf(4, maxBits - bits.length)
        repeat(terminatorLen) { bits.append('0') }
        while (bits.length % 8 != 0) bits.append('0')

        val dataCodewords = IntArray(spec.totalDataCodewords)
        var cwIdx = 0
        var bitPos = 0
        while (bitPos < bits.length && cwIdx < spec.totalDataCodewords) {
            dataCodewords[cwIdx++] = bits.substring(bitPos, bitPos + 8).toInt(2)
            bitPos += 8
        }
        val padBytes = intArrayOf(0xEC, 0x11)
        var pIdx = 0
        while (cwIdx < spec.totalDataCodewords) {
            dataCodewords[cwIdx++] = padBytes[pIdx and 1]
            pIdx++
        }

        val ecCodewords = computeReedSolomon(dataCodewords, spec.ecCodewords)
        val allCodewords = dataCodewords + ecCodewords

        val size = spec.size
        val matrix = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        drawFinderPattern(matrix, isFunction, 0, 0)
        drawFinderPattern(matrix, isFunction, size - 7, 0)
        drawFinderPattern(matrix, isFunction, 0, size - 7)

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2 == 0)
            matrix[6][i] = dark
            isFunction[6][i] = true
            matrix[i][6] = dark
            isFunction[i][6] = true
        }

        // Alignment patterns (Versions 2..4)
        if (spec.alignmentCenters.isNotEmpty()) {
            for (r in spec.alignmentCenters) {
                for (c in spec.alignmentCenters) {
                    if ((r == 6 && c == 6) || (r == 6 && c == size - 7) || (r == size - 7 && c == 6)) continue
                    drawAlignmentPattern(matrix, isFunction, r, c)
                }
            }
        }

        // Reserve format info strips + mandatory dark module
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in 0..7) {
            isFunction[8][size - 1 - i] = true
            isFunction[size - 1 - i][8] = true
        }
        matrix[4 * spec.version + 9][8] = true
        isFunction[4 * spec.version + 9][8] = true

        // Place data + EC bits in standard upward/downward 2-column zigzag
        var totalBitIdx = 0
        val totalBits = allCodewords.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing column
            val rowRange = if (upward) (size - 1 downTo 0) else (0 until size)
            for (r in rowRange) {
                for (dx in 0..1) {
                    val c = col - dx
                    if (isFunction[r][c]) continue
                    val bit = if (totalBitIdx < totalBits) {
                        val cw = allCodewords[totalBitIdx ushr 3]
                        ((cw ushr (7 - (totalBitIdx and 7))) and 1) == 1
                    } else {
                        false
                    }
                    totalBitIdx++
                    matrix[r][c] = bit
                }
            }
            col -= 2
            upward = !upward
        }

        // Pick best mask pattern (0..7) using penalty score (finder + balance + runs)
        var bestMask = 0
        var bestScore = Int.MAX_VALUE
        for (mask in 0..7) {
            val candidate = Array(size) { r -> matrix[r].copyOf() }
            applyMask(candidate, isFunction, mask)
            writeFormatBits(candidate, mask)
            val score = computePenalty(candidate)
            if (score < bestScore) {
                bestScore = score
                bestMask = mask
            }
        }

        applyMask(matrix, isFunction, bestMask)
        writeFormatBits(matrix, bestMask)
        return matrix
    }

    private fun drawFinderPattern(m: Array<BooleanArray>, fn: Array<BooleanArray>, top: Int, left: Int) {
        val size = m.size
        for (dr in -1..7) {
            for (dc in -1..7) {
                val r = top + dr
                val c = left + dc
                if (r !in 0 until size || c !in 0 until size) continue
                val dark = dr in 0..6 && dc in 0..6 && (
                    dr == 0 || dr == 6 || dc == 0 || dc == 6 ||
                        (dr in 2..4 && dc in 2..4)
                    )
                m[r][c] = dark
                fn[r][c] = true
            }
        }
    }

    private fun drawAlignmentPattern(m: Array<BooleanArray>, fn: Array<BooleanArray>, centerR: Int, centerC: Int) {
        for (dr in -2..2) {
            for (dc in -2..2) {
                val r = centerR + dr
                val c = centerC + dc
                val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                m[r][c] = (dist == 0 || dist == 2)
                fn[r][c] = true
            }
        }
    }

    private fun applyMask(m: Array<BooleanArray>, fn: Array<BooleanArray>, mask: Int) {
        val size = m.size
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (fn[r][c]) continue
                val flip = when (mask) {
                    0 -> (r + c) % 2 == 0
                    1 -> r % 2 == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> ((r / 2) + (c / 3)) % 2 == 0
                    5 -> ((r * c) % 2) + ((r * c) % 3) == 0
                    6 -> (((r * c) % 2) + ((r * c) % 3)) % 2 == 0
                    else -> (((r + c) % 2) + ((r * c) % 3)) % 2 == 0
                }
                if (flip) m[r][c] = !m[r][c]
            }
        }
    }

    private fun writeFormatBits(m: Array<BooleanArray>, mask: Int) {
        // ECC Level L = 01 (bits 4..3), mask = 0..7 (bits 2..0)
        val data = (0b01 shl 3) or (mask and 0x7)
        var rem = data shl 10
        val gen = 0b10100110111
        for (i in 4 downTo 0) {
            if ((rem and (1 shl (i + 10))) != 0) {
                rem = rem xor (gen shl i)
            }
        }
        val format = ((data shl 10) or rem) xor 0b101010000010010
        val size = m.size

        // Top-left strips
        for (i in 0..5) m[8][i] = bitAt(format, 14 - i)
        m[8][7] = bitAt(format, 8)
        m[8][8] = bitAt(format, 7)
        m[7][8] = bitAt(format, 6)
        for (i in 0..5) m[5 - i][8] = bitAt(format, 5 - i)

        // Bottom-left + top-right strips
        for (i in 0..6) m[size - 1 - i][8] = bitAt(format, 14 - i)
        for (i in 0..7) m[8][size - 8 + i] = bitAt(format, 7 - i)
    }

    private fun bitAt(value: Int, pos: Int): Boolean = ((value ushr pos) and 1) == 1

    private fun computePenalty(m: Array<BooleanArray>): Int {
        val n = m.size
        var penalty = 0
        // Runs in rows & cols
        for (r in 0 until n) {
            var run = 1
            for (c in 1 until n) {
                if (m[r][c] == m[r][c - 1]) run++ else {
                    if (run >= 5) penalty += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) penalty += 3 + (run - 5)
        }
        for (c in 0 until n) {
            var run = 1
            for (r in 1 until n) {
                if (m[r][c] == m[r - 1][c]) run++ else {
                    if (run >= 5) penalty += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) penalty += 3 + (run - 5)
        }
        // Dark module ratio balance
        var darkCount = 0
        for (row in m) for (v in row) if (v) darkCount++
        val pct = (darkCount * 100) / (n * n)
        penalty += (kotlin.math.abs(pct - 50) / 5) * 10
        return penalty
    }

    private fun computeReedSolomon(data: IntArray, ecLen: Int): IntArray {
        val gen = rsGeneratorPoly(ecLen)
        val ec = IntArray(ecLen)
        for (byteVal in data) {
            val factor = byteVal xor ec[0]
            System.arraycopy(ec, 1, ec, 0, ecLen - 1)
            ec[ecLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecLen) {
                    ec[i] = ec[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return ec
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }
}
