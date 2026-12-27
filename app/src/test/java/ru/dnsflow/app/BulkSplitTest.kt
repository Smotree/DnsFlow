package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.BulkSplit
import ru.dnsflow.app.data.LookupStatus
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product

class BulkSplitTest {
    private fun place(id: Long, ean: String? = null, mark: String? = null, comment: String = "") = Place(
        id = id,
        sessionId = 1,
        position = id.toInt(),
        raw = "mst1210202618104600005810$id",
        format = "QR_CODE",
        ean = ean,
        markCode = mark,
        comment = comment,
        scannedAt = id * 1000,
    )

    private fun prod(ean: String, name: String) = Product(ean = ean, status = LookupStatus.FOUND, code = ean.takeLast(7), name = name)

    @Test fun classifiesBulkyAppliances() {
        assertEquals(BulkSplit.KbtCategory.FRIDGE, BulkSplit.classify(place(1, "1"), prod("1", "Холодильник Атлант XM-4012")))
        assertEquals(BulkSplit.KbtCategory.FRIDGE, BulkSplit.classify(place(2, "2"), prod("2", "Морозильный ларь DEXP")))
        assertEquals(BulkSplit.KbtCategory.WASHER, BulkSplit.classify(place(3, "3"), prod("3", "Стиральная машина LG")))
        assertEquals(BulkSplit.KbtCategory.STOVE, BulkSplit.classify(place(4, "4"), prod("4", "Газовая плита Gefest")))
        assertEquals(BulkSplit.KbtCategory.STOVE, BulkSplit.classify(place(5, "5"), prod("5", "Печь мини Aceline")))
        assertEquals(BulkSplit.KbtCategory.TV, BulkSplit.classify(place(6, "6"), prod("6", "Телевизор 55\" (138 см) Samsung")))
        assertEquals(BulkSplit.KbtCategory.OTHER, BulkSplit.classify(place(7, "7"), prod("7", "Водонагреватель газовый Electrolux")))
        assertNull(BulkSplit.classify(place(8, "8"), prod("8", "Бумага SvetoCopy Classic A4")))
        assertNull(BulkSplit.classify(place(9, "9"), prod("9", "Мышь беспроводная Logitech")))
        // Comment fallback when product isn't looked up yet.
        assertEquals(BulkSplit.KbtCategory.FRIDGE, BulkSplit.classify(place(10, comment = "большой холодильник"), null))
    }

    @Test fun spreadsKbtEvenlyPerCategoryAndTotal() {
        val products = mapOf(
            "f1" to prod("f1", "Холодильник 1"),
            "w1" to prod("w1", "Стиральная машина 1"),
            "s1" to prod("s1", "Газовая плита 1"),
            "b1" to prod("b1", "Бумага A4"),
        )
        val places = listOf(
            // 4 fridges in a row at the start!
            place(1, "f1"), place(2, "f1"), place(3, "f1"), place(4, "f1"),
            // 2 washers
            place(5, "w1"), place(6, "w1"),
            // 2 stoves
            place(7, "s1"), place(8, "s1"),
            // 4 regular items (2 with EAN, 2 without)
            place(9, "b1"), place(10, "b1"), place(11), place(12),
        )
        val assign = BulkSplit.assignParts(places, products, parts = 2, codesFirst = true, balanceKbt = true)
        val p1 = places.filter { assign[it.id] == 1 }
        val p2 = places.filter { assign[it.id] == 2 }
        assertEquals(6, p1.size)
        assertEquals(6, p2.size)
        assertEquals(2, p1.count { it.ean == "f1" })
        assertEquals(2, p2.count { it.ean == "f1" })
        assertEquals(1, p1.count { it.ean == "w1" })
        assertEquals(1, p2.count { it.ean == "w1" })
        assertEquals(1, p1.count { it.ean == "s1" })
        assertEquals(1, p2.count { it.ean == "s1" })
        assertTrue(BulkSplit.kbtPerPart(places, products, assign).values.all { it == 4 })
    }

    @Test fun withoutBalanceMatchesClassicConsecutiveSplit() {
        val places = (1L..10L).map { place(it, ean = "e$it") }
        val assign = BulkSplit.assignParts(places, emptyMap(), parts = 3, codesFirst = false, balanceKbt = false)
        assertEquals(listOf(1, 1, 1, 1, 2, 2, 2, 3, 3, 3), places.map { assign[it.id] })
    }
}
