package ru.dnsflow.app.data

/** One physical piece under a cargo-place label, numbered the way it is counted in 1C. */
data class Piece(
    /** 1-based; the box is always 1. */
    val number: Int,
    /** How many pieces the place has in all, box included. */
    val total: Int,
    /** Its product EAN, or null when it was not scanned. */
    val ean: String?,
) {
    val isBox: Boolean get() = number == 1
}

/** The box and the items the warehouse sent apart from it under the same label. */
object Pieces {
    /** EANs scanned on the separate pieces, in scan order (repeats = several of the same product). */
    fun extraEans(p: Place): List<String> = p.extraEans.lines().filter { it.isNotBlank() }

    /**
     * Every piece on its own: the box first, then each separate piece — two kettles of one
     * product are two pieces, never one "×2", so the count on screen is the count to show in 1C.
     * Pieces whose EAN was not scanned come last.
     */
    fun of(p: Place): List<Piece> {
        val total = p.pieces.coerceAtLeast(1)
        val extra = extraEans(p).take(total - 1)
        val eans = listOf(p.ean) + extra + List(total - 1 - extra.size) { null }
        return eans.mapIndexed { i, ean -> Piece(number = i + 1, total = total, ean = ean) }
    }
}
