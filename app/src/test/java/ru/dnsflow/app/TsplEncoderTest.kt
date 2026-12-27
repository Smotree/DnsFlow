package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.export.LabelSize
import ru.dnsflow.app.export.TsplEncoder

class TsplEncoderTest {
    @Test
    fun packsZeroAsBlackAndOneAsWhiteMsbFirst() {
        // 8x2 bitmap: row 0 leftmost pixel black (0x7F), row 1 rightmost pixel black (0xFE)
        val packed = TsplEncoder.packBitmap(8, 2) { x, y -> (y == 0 && x == 0) || (y == 1 && x == 7) }
        assertEquals(2, packed.size)
        assertEquals(0x7F.toByte(), packed[0])
        assertEquals(0xFE.toByte(), packed[1])
    }

    @Test
    fun emitsValidTsplHeaderAndPrintFooter() {
        val job = TsplEncoder.encodeLabel(43, 25, 16, 2, gapMm = 2) { _, _ -> false }
        val text = job.toString(Charsets.US_ASCII)
        assertTrue(text.startsWith("SIZE 43 mm, 25 mm\r\nGAP 2 mm, 0 mm\r\nDIRECTION 1,0\r\nREFERENCE 0,0\r\nSET TEAR ON\r\nCLS\r\nBITMAP 0,0,2,2,0,"))
        assertTrue(text.endsWith("\r\nPRINT 1,1\r\n"))
    }

    @Test
    fun rotatesLargeLabelFor72mmMobilePrinter() {
        assertFalse(TsplEncoder.needsRotation(LabelSize.SMALL_43x25))
        assertTrue(TsplEncoder.needsRotation(LabelSize.LARGE_100x70))
    }
}
