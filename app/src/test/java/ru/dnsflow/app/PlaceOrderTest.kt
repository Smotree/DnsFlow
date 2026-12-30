package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.LookupStatus
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.PlaceOrder
import ru.dnsflow.app.data.Product

class PlaceOrderTest {
    private fun place(
        id: Long,
        ean: String? = null,
        mark: String? = null,
        extraEans: String = "",
        format: String = "QR_CODE",
        manual: Boolean = false,
        problemNote: String = "",
    ) = Place(
        id = id,
        sessionId = 1,
        position = id.toInt(),
        raw = "mst12102026181046000058100$id",
        format = format,
        manual = manual,
        ean = ean,
        markCode = mark,
        extraEans = extraEans,
        problemNote = problemNote,
        scannedAt = id * 1000,
    )

    @Test fun hasCodeChecksMarkEanAndExtraEans() {
        assertFalse(PlaceOrder.hasCode(place(1)))
        assertTrue(PlaceOrder.hasCode(place(2, ean = "4600000000001")))
        assertTrue(PlaceOrder.hasCode(place(3, mark = "010468055328074421abc")))
        assertTrue(PlaceOrder.hasCode(place(4, extraEans = "4600000000002")))
    }

    @Test fun sortsCodedPlacesFirstStably() {
        val list = listOf(
            place(1),
            place(2, ean = "111"),
            place(3),
            place(4, mark = "010468055328074421abc"),
            place(5, extraEans = "222"),
            place(6),
        )
        val sorted = PlaceOrder.sort(list, codesFirst = true)
        assertEquals(listOf(2L, 4L, 5L, 1L, 3L, 6L), sorted.map { it.id })
    }

    @Test fun pushesMultiCodeAndBrokenManualPlacesToEnd() {
        val products = mapOf(
            "4814032015637" to Product(
                ean = "4814032015637",
                status = LookupStatus.FOUND,
                code = "9385367 / 5661214",
                name = "TV A / TV B",
            ),
            "4600000000001" to Product(
                ean = "4600000000001",
                status = LookupStatus.FOUND,
                code = "1234567",
                name = "Normal",
            ),
        )
        val list = listOf(
            place(1, ean = "4630120710792", format = "CODE_128", problemNote = "Этикетка повреждена, QR не восстановлен — ввести номер 045774312 в 1С вручную"),
            place(2, ean = "4814032015637"),
            place(3),
            place(4, ean = "4600000000001"),
            place(5, ean = "4814032015637", mark = "010481403201563721abc"),
            place(6, ean = "4600000000001", manual = true),
        )
        val sorted = PlaceOrder.sort(list, codesFirst = true, products = products)
        // Normal single-code (4) & marked (5) -> multi-code (2) -> no-code (3) -> broken/manual (1, 6)
        assertEquals(listOf(4L, 5L, 2L, 3L, 1L, 6L), sorted.map { it.id })
    }

    @Test fun keepsOriginalOrderWhenDisabled() {
        val list = listOf(place(1), place(2, ean = "111"), place(3))
        assertEquals(listOf(1L, 2L, 3L), PlaceOrder.sort(list, codesFirst = false).map { it.id })
    }
}
