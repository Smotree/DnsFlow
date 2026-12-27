package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.Marking

class MarkingTest {
    private val gs = Marking.GS
    private val first = MarkingSamples.FIRST
    private val second = MarkingSamples.SECOND

    @Test fun readsProductAndUnit() {
        val a = Marking.parse(first)!!
        assertEquals(MarkingSamples.GTIN, a.gtin)
        assertEquals(MarkingSamples.EAN, a.ean)
        assertEquals(MarkingSamples.FIRST_SERIAL, a.serial)
        val b = Marking.parse(second)!!
        assertEquals(a.ean, b.ean)
        assertEquals(MarkingSamples.SECOND_SERIAL, b.serial)
    }

    @Test fun normalizedKeepsSeparatorsButNotTheLeadingOne() {
        val n = Marking.normalize(first)
        assertTrue(n.startsWith("0104680553280744"))
        assertEquals(2, n.count { it == gs })
        assertEquals(n, Marking.normalize("]d2$first"))
        assertEquals(n, Marking.normalize(n))
    }

    @Test fun otherCodesAreNotMarkings() {
        assertTrue(Marking.isMarking(first, "DATA_MATRIX"))
        assertFalse(Marking.isMarking(first, "QR_CODE"))
        assertNull(Marking.parse("mst301020261140050045771277"))
        assertNull(Marking.parse("4680553280744"))
        assertNull(Marking.parse("0104680553280744")) // no serial
        assertNull(Marking.parse("01ABCDEFGHIJKLMN21x"))
    }

    @Test fun ean8Gtin() {
        assertEquals("46012345", Marking.parse("010000004601234521abc")!!.ean)
    }

    @Test fun stripsStrayControlCharsAndDuplicateOrTrailingGs() {
        val clean = Marking.normalize(first)
        val dirty = "$gs]d2${gs}${clean.replace("$gs", "$gs$gs")}\u0000\u001E\r\n\uFFFD$gs"
        assertTrue(Marking.hasStrayChars(dirty))
        assertEquals(clean, Marking.normalize(dirty))
        assertFalse(Marking.hasStrayChars(clean))
        assertEquals(MarkingSamples.FIRST_SERIAL, Marking.parse(dirty)!!.serial)
    }
}
