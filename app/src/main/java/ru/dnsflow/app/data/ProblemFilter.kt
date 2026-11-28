package ru.dnsflow.app.data

/** Narrowing the problem list to one acceptance (the latest one by default) and to a search. */
object ProblemFilter {
    /** Selection that shows the problems of every acceptance. */
    const val ALL_ACCEPTANCES = 0L

    /**
     * Acceptances to pick from: the latest one first, even without problems (it is what was just
     * received), then the older ones that have problems. [summaries] are newest first.
     */
    fun choices(summaries: List<SessionSummary>): List<SessionSummary> =
        summaries.take(1) + summaries.drop(1).filter { it.problemCount > 0 }

    /** The acceptance shown when nothing was chosen: the latest one, or all if there are none. */
    fun defaultSelection(summaries: List<SessionSummary>): Long =
        summaries.firstOrNull()?.session?.id ?: ALL_ACCEPTANCES

    fun ofAcceptance(rows: List<ProblemRow>, sessionId: Long): List<ProblemRow> =
        if (sessionId == ALL_ACCEPTANCES) rows else rows.filter { it.place.sessionId == sessionId }

    fun search(rows: List<ProblemRow>, products: Map<String, Product>, query: SearchQuery): List<ProblemRow> =
        rows.filter { Search.matches(it.place, it.place.ean?.let(products::get), query) }

    fun openCount(rows: List<ProblemRow>): Int = rows.count { !it.place.problemResolved }
}
