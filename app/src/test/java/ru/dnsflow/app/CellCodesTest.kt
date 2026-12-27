package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.CellCodes
import ru.dnsflow.app.data.StorageZone

class CellCodesTest {
    @Test
    fun encodesAndParsesQr() {
        val qr = CellCodes.encodeQr("s a1 2")
        assertEquals("CELL:S-A1-2", qr)
        assertTrue(CellCodes.isCellCode(qr))
        assertEquals("S-A1-2", CellCodes.parseQr("cell:s-a1-2"))
    }

    @Test
    fun rejectsNonCellPayloads() {
        assertFalse(CellCodes.isCellCode("mst121020261810460000581000"))
        assertFalse(CellCodes.isCellCode("4601234567890"))
        assertNull(CellCodes.parseQr("CELL:X-01"))
        assertNull(CellCodes.parseQr("CELL:"))
    }

    @Test
    fun buildsRangesForThermalLabels() {
        val range = CellCodes.buildRange(StorageZone.WAREHOUSE, "a1", 1, 3)
        assertEquals(listOf("S-A1-01", "S-A1-02", "S-A1-03"), range)

        val glass = CellCodes.buildRange(StorageZone.GLASS, "", 9, 10)
        assertEquals(listOf("G-09", "G-10"), glass)

        val tent = CellCodes.buildRange(StorageZone.TENT, "B", 1, 2)
        assertEquals(listOf("T-B-01", "T-B-02"), tent)
    }

    @Test
    fun detectsZoneFromCellCode() {
        assertEquals(StorageZone.WAREHOUSE, StorageZone.fromCellCode("S-A1-01"))
        assertEquals(StorageZone.GLASS, StorageZone.fromCellCode("G-04"))
        assertEquals(StorageZone.TENT, StorageZone.fromCellCode("T-02-01"))
        assertNull(StorageZone.fromCellCode("Z-01"))
    }
}
