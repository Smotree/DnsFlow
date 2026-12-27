package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.ListImportParser

class ListImportParserTest {
    @Test fun parsesPickingListKeepingDuplicatesAndIgnoringOrderNumber() {
        val sample = """
            6A-015919941 19.12.2026 - 16:24:18
            5400137 Снегоуборщик аккумуляторный FinePower SRMB30
            5066855 Бумага SvetoCopy Classic
            5066855 Бумага SvetoCopy Classic
            5066855 Бумага SvetoCopy Classic
            5320715 Домкрат гидравлический
        """.trimIndent()
        val items = ListImportParser.parsePickItems(sample)
        assertEquals(listOf("5400137", "5066855", "5066855", "5066855", "5320715"), items.map { it.code })
        assertEquals("Снегоуборщик аккумуляторный FinePower SRMB30", items.first().name)
        assertEquals("6A-015919941", ListImportParser.extractOrderNumber(sample))
    }

    @Test fun parsesTransitListFromMstFullAndShortNumbers() {
        val sample = """
            mst121020261810460000581000
            000581042 Холодильник
            581099
            581000
        """.trimIndent()
        val items = ListImportParser.parseTransitItems(sample)
        assertEquals(listOf("000581000", "000581042", "581099"), items.map { it.placeNumber })
    }

    @Test fun matchesPlaceNumberByExactOrSuffix() {
        assertTrue(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "0000581000")) // 10 digits
        assertTrue(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "000581000")) // 9 digits
        assertTrue(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "581000")) // 6 digits
        assertTrue(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "1000")) // 4 digits
        assertTrue(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "000")) // 3 digits
        assertFalse(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "00")) // too short
        assertFalse(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "581001"))
        assertFalse(ListImportParser.matchPlaceNumber("mst121020261810460000581000", "0001581000")) // 10-digit mismatch
        assertEquals("5400137", ListImportParser.localCodeOf("54001379"))
        assertEquals("5400137", ListImportParser.localCodeOf("5400137"))
    }
}
