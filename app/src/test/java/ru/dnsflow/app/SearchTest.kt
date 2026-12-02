package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.LookupStatus
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.data.SessionSummary
import java.util.Calendar

class SearchTest {
    private val place = Place(
        sessionId = 1, position = 5, raw = "mst301020261140050045771277", format = "QR_CODE",
        ean = "4680553029077", scannedAt = 1, extraEans = "4600000000017",
    )
    private val product = Product("4680553029077", LookupStatus.FOUND, code = "1277546", name = "Чайник для плиты Aceline TS-305 серебристый")

    @Test fun findsByWhatIsOnTheBoxOrInTheApp() {
        for (q in listOf("045771277", "771277", "1277546", "4680553029077", "4600000000017", "5", "№5", "№ 5", "чайник", "aceline ts", "  ACELINE   TS ")) {
            assertTrue(q, Search.matches(place, product, q))
        }
        for (q in listOf("999999", "88888", "монитор")) assertFalse(q, Search.matches(place, product, q))
        assertTrue(Search.matches(place, product, "  "))
    }

    @Test fun findsByProblemNote() {
        val problem = place.copy(problem = true, problemNote = "Коробка вскрыта; нет пломбы")
        assertTrue(Search.matches(problem, null, "вскрыта"))
        assertFalse(Search.matches(place, null, "вскрыта"))
    }

    @Test fun queryIsNormalizedOnce() {
        assertEquals("aceline ts", SearchQuery.of("  ACELINE   TS ").text)
        assertEquals("5", SearchQuery.of("№ 5").digits)
        assertNull(SearchQuery.of("ts 305").digits)
        assertTrue(SearchQuery.of(" ").isBlank)
    }

    @Test fun historyFindsTheAcceptanceThatHoldsAPlace() {
        val createdAt = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 28, 10, 0) }.timeInMillis
        val truck1 = summary(Session(id = 1, title = "Машина А123", createdAt = createdAt))
        val truck2 = summary(Session(id = 2, title = "Машина В456", createdAt = createdAt))
        val other = place.copy(id = 2, sessionId = 2, position = 1, raw = "mst301020261140050000581000", ean = null, extraEans = "")
        val places = listOf(place.copy(id = 1), other)
        val products = mapOf(product.ean to product)

        // A cargo-place number finds the acceptance it was received in, with the matching place.
        val byNumber = Search.sessions(listOf(truck1, truck2), places, products, SearchQuery.of("771277"))
        assertEquals(listOf(1L), byNumber.map { it.summary.session.id })
        assertEquals(listOf(1L), byNumber.single().places.map { it.id })

        // The product name too.
        assertEquals(listOf(1L), Search.sessions(listOf(truck1, truck2), places, products, SearchQuery.of("чайник")).map { it.summary.session.id })

        // The acceptance's own title or date: no place hits.
        val byTitle = Search.sessions(listOf(truck1, truck2), places, products, SearchQuery.of("в456"))
        assertEquals(listOf(2L), byTitle.map { it.summary.session.id })
        assertTrue(byTitle.single().places.isEmpty())
        assertEquals(2, Search.sessions(listOf(truck1, truck2), places, products, SearchQuery.of("28.11")).size)

        // Blank: everything, in the given order.
        assertEquals(listOf(1L, 2L), Search.sessions(listOf(truck1, truck2), places, products, SearchQuery.EMPTY).map { it.summary.session.id })
    }

    private fun summary(s: Session) = SessionSummary(s, placeCount = 0, eanCount = 0, problemCount = 0)

    @Test fun findsByAPieceOfTheMarkingSerial() {
        val marked = place.copy(markCode = Marking.normalize(MarkingSamples.FIRST))
        assertTrue(Search.matches(marked, product, "symhe6"))
        assertFalse("too short to mean anything", Search.matches(marked, product, "symh"))
        // The signature and key are not something anyone types.
        assertFalse(Search.matches(marked, product, "k6seqymctk"))
    }
}
