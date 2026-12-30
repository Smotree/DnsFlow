package ru.dnsflow.app.data

/**
 * Ordering of cargo places for 1C review and splitting.
 *
 * Fast, uninterrupted scans come first (QR label + single matching EAN/marking code),
 * while items that stop the flow go to the end:
 *  - tier 0: has marking/EAN, valid QR label, single product code (or not yet looked up)
 *  - tier 1: EAN matches multiple product codes in DNS ("9385367 / 5661214" — 1C asks to choose)
 *  - tier 2: no marking code and no EAN
 *  - tier 3: broken / unrecovered / manual cargo label ("QR не восстановлен" — must enter manually)
 */
object PlaceOrder {
    /** True when the place carries a marking code, a product EAN, or a separate piece EAN. */
    fun hasCode(place: Place): Boolean =
        place.markCode != null || place.ean != null || place.extraEans.isNotBlank()

    /** True when the cargo-place QR could not be scanned/recovered and needs manual entry in 1C. */
    fun needsManualPlace(place: Place): Boolean =
        place.manual ||
            place.problemNote.contains("QR не восстановлен", ignoreCase = true) ||
            (place.format != "QR_CODE" && place.problemNote.contains("в 1С вручную", ignoreCase = true))

    /** True when one EAN maps to several DNS product codes (e.g. `"9385367 / 5661214"`), causing a choice dialog in 1C. */
    fun hasMultipleCodes(place: Place, product: Product?): Boolean =
        place.markCode == null && product?.code?.contains(" / ") == true

    /** Sort tier: lower values come earlier when [codesFirst] is enabled. */
    fun rank(place: Place, product: Product? = null): Int = when {
        needsManualPlace(place) -> 3
        !hasCode(place) -> 2
        hasMultipleCodes(place, product) -> 1
        else -> 0
    }

    /**
     * When [codesFirst] is true, groups places by [rank] (clean single-code QR scans first,
     * multi-code choices, uncoded, and broken/manual GMs at the end), preserving the relative
     * order inside each group.
     */
    fun sort(places: List<Place>, codesFirst: Boolean, products: Map<String, Product> = emptyMap()): List<Place> {
        if (!codesFirst || places.size <= 1) return places
        return places.sortedBy { rank(it, it.ean?.let(products::get)) }
    }
}
