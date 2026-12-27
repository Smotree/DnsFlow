package ru.dnsflow.app.data

/**
 * Pure helpers for merging and formatting the list of users/phones connected to an acceptance.
 * Combines explicitly recorded connected peers (`Session.participants`) with names found on
 * scanned places (`Place.scannedBy`) so older acceptances and silent observers are both shown.
 */
object SessionParticipants {
    /** Parses a stored newline- or comma-separated participant string into unique non-blank names. */
    fun parse(raw: String): List<String> = raw
        .split('\n', ',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** Serializes names back to the canonical newline-separated storage format. */
    fun serialize(names: Collection<String>): String = names
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString("\n")

    /** Merges newly seen names into an existing stored string, preserving order without duplicates. */
    fun merge(existingRaw: String, newNames: Collection<String>): String =
        serialize(parse(existingRaw) + newNames)

    /**
     * Effective participants for displaying an acceptance:
     * combines recorded connected peers with `Place.scannedBy` values.
     */
    fun of(session: Session, places: List<Place>): List<String> {
        val fromSession = parse(session.participants)
        val fromPlaces = places.map { it.scannedBy.trim() }.filter { it.isNotEmpty() }
        return (fromSession + fromPlaces).distinct()
    }

    /** Formats e.g. `"Участники (2): Влад, Макс"` or null when no names were recorded. */
    fun formatLine(names: List<String>): String? {
        val clean = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return null
        return "Участники (${clean.size}): ${clean.joinToString(", ")}"
    }
}
