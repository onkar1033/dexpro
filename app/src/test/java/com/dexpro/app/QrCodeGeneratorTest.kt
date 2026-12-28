package com.dexpro.app

import com.dexpro.app.util.QrCodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeGeneratorTest {

    @Test
    fun encode_shortUrlUsesVersion2AndHasValidFinderPatterns() {
        val m = QrCodeGenerator.encode("http://192.168.1.42:8080")
        assertNotNull(m)
        val size = m!!.size
        assertEquals(25, size) // Version 2 (24 bytes fits in v2 ECC-L 34 codewords)

        // Verify top-left, top-right, bottom-left finder corners are dark
        assertTrue(m[0][0] && m[0][6] && m[6][0] && m[6][6] && m[3][3])
        assertTrue(m[0][size - 1] && m[6][size - 7] && m[3][size - 4])
        assertTrue(m[size - 1][0] && m[size - 7][6] && m[size - 4][3])

        // Mandatory dark module for Version 2: (4*2 + 9, 8) = (17, 8)
        assertTrue(m[17][8])
    }

    @Test
    fun encode_rejectsOversizedPayloadGracefully() {
        val tooLong = "http://example.com/" + "a".repeat(120)
        assertNull(QrCodeGenerator.encode(tooLong))
    }
}
