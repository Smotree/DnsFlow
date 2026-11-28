package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.ProblemFilter
import ru.dnsflow.app.data.ProblemRow
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.data.SessionSummary

class ProblemFilterTest {
    private val latest = SessionSummary(Session(id = 3, title = "Сегодня", createdAt = 300), placeCount = 10, eanCount = 0, problemCount = 0)
    private val older = SessionSummary(Session(id = 2, title = "Вчера", createdAt = 200), placeCount = 10, eanCount = 0, problemCount = 2)
    private val clean = SessionSummary(Session(id = 1, title = "Позавчера", createdAt = 100), placeCount = 10, eanCount = 0, problemCount = 0)

    private fun row(id: Long, sessionId: Long, raw: String, resolved: Boolean = false) = ProblemRow(
        Place(id = id, sessionId = sessionId, position = id.toInt(), raw = raw, format = "QR_CODE", scannedAt = 0, problem = true, problemResolved = resolved),
        sessionTitle = "t$sessionId", sessionCreatedAt = sessionId * 100,
    )

    @Test fun latestAcceptanceIsShownFirstEvenWithoutProblems() {
        val summaries = listOf(latest, older, clean)
        assertEquals(3L, ProblemFilter.defaultSelection(summaries))
        // Older acceptances only when they have problems.
        assertEquals(listOf(3L, 2L), ProblemFilter.choices(summaries).map { it.session.id })
        assertEquals(ProblemFilter.ALL_ACCEPTANCES, ProblemFilter.defaultSelection(emptyList()))
    }

    @Test fun narrowsToAnAcceptanceAndSearch() {
        val rows = listOf(row(1, 3, "mst301020261140050045771277"), row(2, 2, "mst301020261140050000581000"), row(3, 2, "123456789", resolved = true))
        assertEquals(listOf(1L), ProblemFilter.ofAcceptance(rows, 3).map { it.place.id })
        assertEquals(3, ProblemFilter.ofAcceptance(rows, ProblemFilter.ALL_ACCEPTANCES).size)
        assertEquals(listOf(2L), ProblemFilter.search(rows, emptyMap(), SearchQuery.of("581000")).map { it.place.id })
        assertEquals(2, ProblemFilter.openCount(rows))
    }
}
