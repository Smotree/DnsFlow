package ru.dnsflow.app.data

/**
 * Ordering of cargo places for 1C review and splitting.
 * Places with a marking code or EAN come first (faster to scan into 1C in a batch),
 * places without either go to the end.
 */
object PlaceOrder {
    /** True when the place carries a marking code, a product EAN, or a separate piece EAN. */
    fun hasCode(place: Place): Boolean =
        place.markCode != null || place.ean != null || place.extraEans.isNotBlank()

    /**
     * When [codesFirst] is true, keeps places with marking/EAN ahead of places without,
     * preserving the relative order inside each group.
     */
    fun sort(places: List<Place>, codesFirst: Boolean): List<Place> {
        if (!codesFirst || places.size <= 1) return places
        val (withCode, withoutCode) = places.partition(::hasCode)
        return withCode + withoutCode
    }
}
