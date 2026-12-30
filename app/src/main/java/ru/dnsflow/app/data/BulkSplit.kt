package ru.dnsflow.app.data

/**
 * Splits a truck acceptance into balanced parts for 1C review.
 * When [balanceKbt] is enabled, bulky appliances (КБТ: fridges, chest freezers, washers,
 * stoves/ovens, large TVs, etc.) are spread evenly across parts both per category and overall,
 * while keeping total place counts within ±1 of each other.
 */
object BulkSplit {
    enum class KbtCategory(val label: String) {
        FRIDGE("холодильники/лари"),
        WASHER("стиральные/сушильные/ПММ"),
        STOVE("плиты/печи/духовки"),
        TV("большие ТВ"),
        OTHER("прочий КБТ"),
    }

    private val FRIDGE_RE = Regex("""холодильник|морозильн|(?<![а-яё])ларь(?![а-яё])|(?<![а-яё])лари(?![а-яё])|винный шкаф|холодос""", RegexOption.IGNORE_CASE)
    private val WASHER_RE = Regex("""стиральн|сушильн|посудомоеч|стиралка|(?<![а-яё])пмм(?![а-яё])""", RegexOption.IGNORE_CASE)
    private val STOVE_RE = Regex("""(?<![а-яё])плита(?![а-яё])|(?<![а-яё])плиты(?![а-яё])|газовая плита|электрическая плита|комбинированная плита|духов|мини-?печ|(?<![а-яё])печь(?![а-яё])|(?<![а-яё])печи(?![а-яё])|варочн|микроволнов""", RegexOption.IGNORE_CASE)
    private val TV_RE = Regex("""телевизор.*?\b([5-9]\d|1\d\d)\s*["”″]|телевизор.*?\b(12[6-9]|1[3-9]\d|2\d\d)\s*см""", RegexOption.IGNORE_CASE)
    private val OTHER_KBT_RE = Regex("""водонагревател|бойлер|кондиционер|сплит-?систем|вытяжк|снегоубор|генератор|мотоблок|культиватор|газонокосилк|массажное кресло|беговая дорожка|эллиптическ|велотренаж|электрокамин|напольный кулер""", RegexOption.IGNORE_CASE)

    /** Best-effort KBT category from product name and worker comment, or null for regular goods. */
    fun classify(place: Place, product: Product?): KbtCategory? {
        val text = listOfNotNull(product?.name, place.comment.takeIf { it.isNotBlank() }).joinToString(" ")
        if (text.isBlank()) return null
        return when {
            FRIDGE_RE.containsMatchIn(text) -> KbtCategory.FRIDGE
            WASHER_RE.containsMatchIn(text) -> KbtCategory.WASHER
            STOVE_RE.containsMatchIn(text) -> KbtCategory.STOVE
            TV_RE.containsMatchIn(text) -> KbtCategory.TV
            OTHER_KBT_RE.containsMatchIn(text) -> KbtCategory.OTHER
            else -> null
        }
    }

    /** Number of KBT places in [places] given the known [products] map (EAN → Product). */
    fun kbtCount(places: List<Place>, products: Map<String, Product>): Int =
        places.count { classify(it, it.ean?.let(products::get)) != null }

    /** Breakdown of KBT items per part (1-based part → count). */
    fun kbtPerPart(places: List<Place>, products: Map<String, Product>, assignment: Map<Long, Int>): Map<Int, Int> {
        val out = mutableMapOf<Int, Int>()
        for (p in places) {
            val part = assignment[p.id] ?: continue
            if (part <= 0) continue
            if (classify(p, p.ean?.let(products::get)) != null) {
                out[part] = (out[part] ?: 0) + 1
            }
        }
        return out
    }

    /**
     * Returns a map from `place.id` to 1-based part number (`0` when [parts] <= 1).
     *
     * Without [balanceKbt], keeps the classic consecutive split `i * parts / n + 1`
     * (with [PlaceOrder.sort] applied first if [codesFirst] is true).
     *
     * With [balanceKbt], spreads each KBT category evenly across parts first, then fills
     * the remaining capacity of every part in order (coded items first when [codesFirst] is on)
     * so every worker gets the same number of places (±1), the same amount of KBT (±1),
     * and the same mix of coded/uncoded places.
     */
    fun assignParts(
        places: List<Place>,
        products: Map<String, Product>,
        parts: Int,
        codesFirst: Boolean,
        balanceKbt: Boolean,
    ): Map<Long, Int> {
        if (places.isEmpty()) return emptyMap()
        if (parts <= 1) return places.associate { it.id to 0 }
        val ordered = PlaceOrder.sort(places, codesFirst, products)
        if (!balanceKbt) {
            return ordered.withIndex().associate { (i, p) -> p.id to (i * parts / ordered.size + 1) }
        }
        val categorized = ordered.map { it to classify(it, it.ean?.let(products::get)) }
        val kbtItems = categorized.filter { it.second != null }
        if (kbtItems.isEmpty()) {
            return ordered.withIndex().associate { (i, p) -> p.id to (i * parts / ordered.size + 1) }
        }

        val total = ordered.size
        val base = total / parts
        val rem = total % parts
        val cap = IntArray(parts + 1) { k -> if (k == 0) 0 else base + if (k <= rem) 1 else 0 }
        val count = IntArray(parts + 1)
        val kbtCount = IntArray(parts + 1)
        val catCount = Array(parts + 1) { IntArray(KbtCategory.entries.size) }
        val codeCount = IntArray(parts + 1)
        val assignment = mutableMapOf<Long, Int>()

        // 1. Spread KBT items evenly per category, largest categories first.
        val groups = kbtItems.groupBy { it.second!! }.entries.sortedByDescending { it.value.size }
        for ((cat, items) in groups) {
            for ((place, _) in items) {
                val best = (1..parts)
                    .filter { count[it] < cap[it] }
                    .minWith(compareBy({ catCount[it][cat.ordinal] }, { kbtCount[it] }, { count[it] }, { it }))
                assignment[place.id] = best
                count[best]++
                kbtCount[best]++
                catCount[best][cat.ordinal]++
                if (PlaceOrder.hasCode(place)) codeCount[best]++
            }
        }

        // 2. Fill remaining slots with non-KBT items: fast single-code scans first (spread evenly),
        // then multi-code / uncoded / broken-manual GMs ordered by rank at the end.
        val regular = categorized.filter { it.second == null }.map { it.first }
        val (regCoded, regOther) = if (codesFirst) {
            regular.partition { PlaceOrder.rank(it, it.ean?.let(products::get)) == 0 }
        } else {
            regular to emptyList()
        }
        val regTail = if (codesFirst) regOther.sortedBy { PlaceOrder.rank(it, it.ean?.let(products::get)) } else emptyList()
        for (place in regCoded) {
            val best = (1..parts)
                .filter { count[it] < cap[it] }
                .minWith(compareBy({ codeCount[it] }, { count[it] }, { it }))
            assignment[place.id] = best
            count[best]++
            codeCount[best]++
        }
        var nextPart = 1
        for (place in regTail) {
            while (nextPart <= parts && count[nextPart] >= cap[nextPart]) nextPart++
            val chosen = nextPart.coerceAtMost(parts)
            assignment[place.id] = chosen
            count[chosen]++
        }
        return assignment
    }
}
