package ru.dnsflow.app.picker

/**
 * Detector for a single product card inside `com.dnsriteil.mobilewebsales`, tuned to the real
 * card layout (`5 499 ₽` / `Остаток` / `Резерв` / bare 6–8 digit code / `ДОБАВИТЬ В ЗАКАЗ`).
 *
 * Pure Kotlin (no Android types) so every screen variant can be unit-tested directly.
 */
object ProductCardDetector {
    private val LABELED_CODE_RE = Regex(
        """(?:код(?:\s+товара)?|артикул|code)\s*[:#№]?\s*(\d{6,8})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val BARE_CODE_RE = Regex("""^\s*(\d{6,8})\s*$""")
    private val ORDER_RE = Regex("""\b\d[A-Za-zА-Яа-я]-\d+\b""")
    private val PRICE_RE = Regex("""\d[\d\s]*₽""")
    private val STOCK_RE = Regex("""остаток\s*[:№]?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val RESERVE_RE = Regex("""резерв\s*[:№]?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val DISPLAY_RE = Regex("""товаров\s+на\s+витрине\s*[:№]?\s*(\d+)""", RegexOption.IGNORE_CASE)

    private val CARD_MARKERS = listOf(
        "добавить в заказ",
        "товаров на витрине",
        "страна-производитель",
        "сопутствующие товары",
        "мин. дата поступления",
        "доп. гарантия",
        "код товара",
        "артикул",
        "характеристик",
        "остаток",
        "остатки",
        "резерв",
        "в наличии",
        "под заказ",
        "на складе",
        "гарантия",
        "отзывы",
        "все товары",
    )

    private val LIST_MARKERS = listOf(
        "список для набора",
        "набор с приема",
        "набор с приёма",
    )

    private val NAME_SKIP_MARKERS = listOf(
        "добавить в заказ",
        "товаров на витрине",
        "страна-производитель",
        "сопутствующие товары",
        "мин. дата поступления",
        "доп. гарантия",
        "код товара",
        "артикул",
        "характеристик",
        "гарантия",
        "отличная надежность",
        "хорошая надежность",
        "все товары",
        "остаток",
        "резерв",
        "в наличии",
        "под заказ",
        "на складе",
        "отзыв",
        "поиск",
        "назад",
        "корзин",
        "в-бренд",
        "стм",
    )

    /** True when the visible nodes belong to a product card (even if scrolled past the code). */
    fun looksLikeProductCard(labels: List<String>): Boolean {
        if (labels.isEmpty()) return false
        val joinedLower = normalize(labels).joinToString(" | ").lowercase()
        if (LIST_MARKERS.any { joinedLower.contains(it) }) return false
        val markerHits = CARD_MARKERS.count { joinedLower.contains(it) }
        return markerHits >= 2 ||
            joinedLower.contains("добавить в заказ") ||
            joinedLower.contains("товаров на витрине") ||
            joinedLower.contains("страна-производитель") ||
            joinedLower.contains("код товара")
    }

    /** Returns the product code/name if [labels] describe a single product card, or null otherwise. */
    fun detect(labels: List<String>): DetectedProduct? {
        if (labels.isEmpty()) return null
        val normalized = normalize(labels)
        if (normalized.isEmpty()) return null

        val joinedLower = normalized.joinToString(" | ").lowercase()
        if (LIST_MARKERS.any { joinedLower.contains(it) }) return null

        // Picking / catalog lists show 3+ `"<code> <name>"` rows at once — not a single card.
        val listRows = normalized.mapNotNull { ListStitcher.parseRow(it) }.distinctBy { it.code }
        if (listRows.size >= 3) return null

        // 1) Explicit "Код товара: 1234567" / "Артикул 1234567".
        for (line in normalized) {
            val m = LABELED_CODE_RE.find(line)
            if (m != null) {
                val code = m.groupValues[1]
                return buildProduct(normalized, code, guessName(normalized, code))
            }
        }

        // 2) Real Веб-база card: card markers + standalone 6–8 digit product code (next to copy icon).
        if (!looksLikeProductCard(normalized)) return null

        val bareCodes = normalized
            .filterNot { ORDER_RE.containsMatchIn(it) || PRICE_RE.containsMatchIn(it) }
            .mapNotNull { BARE_CODE_RE.matchEntire(it)?.groupValues?.get(1) }
            .distinct()
        if (bareCodes.size == 1) {
            val code = bareCodes[0]
            return buildProduct(normalized, code, guessName(normalized, code))
        }
        // Fallback: single `"5665985 Мультиварка Polaris PMC 0397"` merged node.
        if (listRows.size == 1) {
            return buildProduct(normalized, listRows[0].code, listRows[0].name)
        }
        return null
    }

    private fun buildProduct(lines: List<String>, code: String, name: String): DetectedProduct {
        val joined = lines.joinToString("  ")
        return DetectedProduct(
            code = code,
            name = name,
            stock = STOCK_RE.find(joined)?.groupValues?.get(1)?.toIntOrNull(),
            reserve = RESERVE_RE.find(joined)?.groupValues?.get(1)?.toIntOrNull(),
            display = DISPLAY_RE.find(joined)?.groupValues?.get(1)?.toIntOrNull(),
        )
    }

    private fun normalize(labels: List<String>): List<String> =
        labels
            .map { it.replace('\n', ' ').replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }

    private fun guessName(lines: List<String>, code: String): String {
        // Prefer the line right after the product code (matches real Веб-база layout).
        val codeIdx = lines.indexOfFirst { it.contains(code) }
        if (codeIdx >= 0) {
            for (i in (codeIdx + 1) until minOf(codeIdx + 4, lines.size)) {
                val candidate = lines[i]
                if (isGoodTitle(candidate, code)) return candidate
            }
        }
        return lines.firstOrNull { isGoodTitle(it, code) }.orEmpty()
    }

    private fun isGoodTitle(line: String, code: String): Boolean {
        val low = line.lowercase()
        return line.length in 6..140 &&
            !line.contains(code) &&
            !line.contains(">") &&
            !line.endsWith("...") &&
            !line.endsWith("…") &&
            !ORDER_RE.containsMatchIn(line) &&
            !PRICE_RE.containsMatchIn(line) &&
            !Regex("""^[\d\s.,₽]+$""").matches(line) &&
            low.any { it.isLetter() } &&
            NAME_SKIP_MARKERS.none { low.contains(it) }
    }
}
