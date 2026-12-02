package ru.dnsflow.app.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A search string as the user typed it, normalized once and then matched against many records:
 * case and repeated spaces do not matter, a leading "№" is allowed before a number.
 */
class SearchQuery private constructor(val text: String) {
    val isBlank: Boolean get() = text.isEmpty()

    /** Set when the query is a number: cargo-place number, position, EAN or product code. */
    val digits: String? = text.removePrefix(NUMBER_SIGN).trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

    companion object {
        private const val NUMBER_SIGN = "№"
        private val SPACES = Regex("""\s+""")

        val EMPTY = SearchQuery("")

        fun of(raw: String): SearchQuery = SearchQuery(normalize(raw))

        internal fun normalize(s: String): String = s.trim().lowercase().replace(SPACES, " ")
    }
}

/** Finding places and acceptances by what is written on the box or shown in the app. */
object Search {
    /** How an acceptance date is typed when searching: "28.11" or "28.11.2026". */
    private const val DATE_PATTERN = "dd.MM.yyyy"
    /** Shortest piece of a marking serial number that is searched for. */
    private const val MIN_SERIAL_QUERY = 6

    fun matches(place: Place, product: Product?, query: String): Boolean = matches(place, product, SearchQuery.of(query))

    /**
     * Digits match the cargo-place number (any part of it, e.g. the last digits), the place's
     * position "№", an EAN (box or separate pieces) or the DNS product code (a marking code holds
     * the same EAN) or digits in the comment (a local code typed by hand); words match the product
     * name, the problem note, the comment or the marking serial number.
     */
    fun matches(place: Place, product: Product?, query: SearchQuery): Boolean {
        if (query.isBlank) return true
        query.digits?.let { d ->
            return d == place.position.toString() ||
                Codes.parsePlace(place.raw).number.contains(d) || place.raw.contains(d) ||
                place.ean?.contains(d) == true || place.extraEans.contains(d) ||
                product?.code?.contains(d) == true || place.comment.contains(d)
        }
        return product?.name?.let { SearchQuery.normalize(it).contains(query.text) } == true ||
            SearchQuery.normalize(place.problemNote).contains(query.text) ||
            SearchQuery.normalize(place.comment).contains(query.text) ||
            matchesSerial(place, query)
    }

    /**
     * The marking serial number, typed off the box or copied: it is random letters and digits,
     * so only a long enough piece of it counts, or every short query would find something.
     */
    private fun matchesSerial(place: Place, query: SearchQuery): Boolean {
        if (query.text.length < MIN_SERIAL_QUERY) return false
        val serial = place.markCode?.let(Marking::parse)?.serial ?: return false
        return SearchQuery.normalize(serial).contains(query.text)
    }

    /** An acceptance by its own title or the day it was started. */
    fun matchesSession(session: Session, query: SearchQuery): Boolean {
        if (query.isBlank) return true
        return SearchQuery.normalize(session.title).contains(query.text) ||
            dateOf(session.createdAt).contains(query.text)
    }

    /**
     * Acceptances that match [query] by themselves or hold matching places, newest first as given.
     * A blank query keeps every acceptance with no place hits.
     */
    fun sessions(
        summaries: List<SessionSummary>,
        places: List<Place>,
        products: Map<String, Product>,
        query: SearchQuery,
    ): List<SessionHit> {
        if (query.isBlank) return summaries.map { SessionHit(it, emptyList()) }
        val hitsBySession = places
            .filter { matches(it, it.ean?.let(products::get), query) }
            .groupBy { it.sessionId }
        return summaries.mapNotNull { s ->
            val hits = hitsBySession[s.session.id].orEmpty().sortedBy { it.position }
            if (hits.isNotEmpty() || matchesSession(s.session, query)) SessionHit(s, hits) else null
        }
    }

    private fun dateOf(ms: Long): String = SimpleDateFormat(DATE_PATTERN, Locale.ROOT).format(Date(ms))
}

/** An acceptance found by a search, with the places in it that matched (empty: matched by title or date). */
data class SessionHit(val summary: SessionSummary, val places: List<Place>)
