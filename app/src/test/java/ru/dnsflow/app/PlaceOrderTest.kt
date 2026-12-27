package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.PlaceOrder

class PlaceOrderTest {
    private fun place(id: Long, ean: String? = null, mark: String? = null, extraEans: String = "") = Place(
        id = id,
        sessionId = 1,
        position = id.toInt(),
        raw = "mst12102026181046000058100$id",
        format = "QR_CODE",
        ean = ean,
        markCode = mark,
        extraEans = extraEans,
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

    @Test fun keepsOriginalOrderWhenDisabled() {
        val list = listOf(place(1), place(2, ean = "111"), place(3))
        assertEquals(listOf(1L, 2L, 3L), PlaceOrder.sort(list, codesFirst = false).map { it.id })
    }
}
