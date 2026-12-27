package ru.dnsflow.app.data

/**
 * Pure parsers for importing picking lists ("Набор с приема") and unclosed transit lists
 * from pasted text, CSV or OCR output of a screenshot/paper list.
 */
object ListImportParser {
    data class ParsedPick(val code: String, val name: String)
    data class ParsedTransit(val placeNumber: String, val productCode: String = "", val name: String = "")

    /** Order numbers like `6A-015919941` are not product codes. */
    private val ORDER_CODE_RE = Regex("""\b\d[A-Za-zА-Яа-я]-\d+\b""")
    /** DNS product code at the start of a line (6–8 digits), followed by optional product name. */
    private val PICK_LINE_RE = Regex("""^\s*(?:№\s*)?(\d{6,8})(?:\s+(.+))?$""")
    /** Any standalone 6–8 digit code inside a line (not glued to letters/hyphens/dots). */
    private val STANDALONE_CODE_RE = Regex("""(?<![\dA-Za-zА-Яа-я\-.:/])(\d{6,8})(?![\dA-Za-zА-Яа-я\-.:/])""")
    /** Full QR code `mst...` inside text. */
    private val MST_RE = Regex("""mst\d{24}""")
    /** Cargo-place numbers: 9–10 digits (full) or 4–8 trailing digits when importing short lists. */
    private val FULL_PLACE_RE = Regex("""(?<!\d)(\d{9,10})(?!\d)""")
    private val SHORT_PLACE_RE = Regex("""(?<!\d)(\d{4,10})(?!\d)""")
    private val PRODUCT_CODE_RE = Regex("""(?<!\d)(\d{6,8})(?!\d)""")
    /** Ignore obvious noise from status bars / timestamps / prices when parsing screenshots. */
    private val TIME_OR_DATE_RE = Regex("""\b\d{1,2}:\d{2}(:\d{2})?\b|\b\d{2}\.\d{2}\.\d{2,4}\b""")

    private const val MIN_SUFFIX_DIGITS = 3
    private const val MAX_PLACE_SUFFIX = 10

    /**
     * Parses a picking list ("Список для набора") into (code, name) items.
     * Preserves repeated codes (e.g. 3 boxes of SvetoCopy paper → 3 items).
     */
    fun parsePickItems(text: String): List<ParsedPick> {
        val out = mutableListOf<ParsedPick>()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            val cleaned = ORDER_CODE_RE.replace(line, " ").replace(TIME_OR_DATE_RE, " ")
            // First try clean line-start format: "5400137 Снегоуборщик..."
            val direct = PICK_LINE_RE.matchEntire(cleaned)
            if (direct != null) {
                val code = direct.groupValues[1]
                val name = direct.groupValues[2].trim().trim(';', ',', '-', '—')
                out += ParsedPick(code, name)
                continue
            }
            // Otherwise pick standalone 6–8 digit codes on the line (CSV, OCR with stray icons, etc.).
            val codes = STANDALONE_CODE_RE.findAll(cleaned).map { it.groupValues[1] }.toList()
            for (code in codes) {
                val after = cleaned.substringAfter(code, "").trim().trim(';', ',', '-', '—', '\t')
                    .takeIf { codes.size == 1 && it.length >= 2 }
                    .orEmpty()
                out += ParsedPick(code, after)
            }
        }
        return out
    }

    /**
     * Parses unclosed transit cargo places from pasted text, CSV or OCR output.
     * Accepts full `mst...` codes, 9–10 digit place numbers, or short 4–8 digit trailing numbers.
     */
    fun parseTransitItems(text: String): List<ParsedTransit> {
        val out = mutableListOf<ParsedTransit>()
        val seen = mutableSetOf<String>()
        fun addIfNew(number: String, productCode: String = "", name: String = "") {
            val key = number.trimStart('0').ifEmpty { "0" }
            if (seen.add(key)) out += ParsedTransit(number, productCode, name)
        }
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val withoutNoise = ORDER_CODE_RE.replace(line, " ").replace(TIME_OR_DATE_RE, " ")
            val mst = MST_RE.find(withoutNoise)
            if (mst != null) {
                val number = Codes.parsePlace(mst.value).number
                val rest = withoutNoise.replace(mst.value, " ").trim().trim(';', ',', '\t')
                addIfNew(number, "", rest)
                continue
            }
            // Prefer 9–10 digit full cargo-place numbers if present on the line.
            val full = FULL_PLACE_RE.findAll(withoutNoise).map { it.groupValues[1] }.toList()
            if (full.isNotEmpty()) {
                for (num in full) {
                    val rest = withoutNoise.replaceFirst(num, " ").trim().trim(';', ',', '\t')
                    val prodCode = if (full.size == 1) PRODUCT_CODE_RE.find(rest)?.groupValues?.get(1).orEmpty() else ""
                    val name = if (prodCode.isNotEmpty()) rest.replaceFirst(prodCode, " ").trim().trim(';', ',', '-', '—', '\t') else rest
                    addIfNew(num, prodCode, name)
                }
                continue
            }
            // Fallback for short lists (last 4–8 digits copied from 1C), one or more per line.
            val shortNums = SHORT_PLACE_RE.findAll(withoutNoise).map { it.groupValues[1] }.toList()
            for (num in shortNums) {
                val rest = if (shortNums.size == 1) withoutNoise.replaceFirst(num, " ").trim().trim(';', ',', '-', '—', '\t') else ""
                addIfNew(num, "", rest)
            }
        }
        return out
    }

    /**
     * Checks whether a scanned cargo-place code [scannedRaw] matches a transit list entry
     * [targetNumber] by comparing trailing digits:
     * - if [targetNumber] has 10+ digits (or is a full `mst…` code), compares the last 10 digits;
     * - if [targetNumber] has fewer digits (e.g. 6 digits written down from 1C), compares exactly
     *   that many trailing digits.
     */
    fun matchPlaceNumber(scannedRaw: String, targetNumber: String): Boolean {
        val targetDigits = targetNumber.filter(Char::isDigit)
        if (targetDigits.length < MIN_SUFFIX_DIGITS) return false
        val effectiveTarget = if (targetDigits.length > MAX_PLACE_SUFFIX) {
            targetDigits.takeLast(MAX_PLACE_SUFFIX)
        } else {
            targetDigits
        }
        val scannedParsed = Codes.parsePlace(scannedRaw).number.filter(Char::isDigit)
        val scannedFull = scannedRaw.filter(Char::isDigit)
        if (scannedParsed.isEmpty() && scannedFull.isEmpty()) return false
        val len = effectiveTarget.length
        // Compare trailing N digits against both the parsed place number (padded to 10 if 9-digit)
        // and the raw QR digits so 9-digit vs 10-digit leading zeros never break a 10-digit match.
        val paddedParsed = scannedParsed.padStart(MAX_PLACE_SUFFIX, '0')
        val paddedTarget = effectiveTarget.padStart(MAX_PLACE_SUFFIX, '0')
        return if (len >= MAX_PLACE_SUFFIX) {
            paddedParsed.takeLast(MAX_PLACE_SUFFIX) == paddedTarget ||
                scannedFull.takeLast(MAX_PLACE_SUFFIX) == paddedTarget
        } else {
            paddedParsed.endsWith(effectiveTarget) || scannedFull.endsWith(effectiveTarget)
        }
    }

    /** Extracts the 7-digit DNS local product code from an EAN-8 "локальник" sticker or raw code. */
    fun localCodeOf(ean: String?): String? {
        val d = ean?.filter(Char::isDigit) ?: return null
        return when {
            d.length == 8 -> d.take(7)
            d.length == 7 -> d
            else -> null
        }
    }

    /** Extracts a 1C reserve/order code like `6A-015919941` if present in OCR/pasted text. */
    fun extractOrderNumber(text: String): String? = ORDER_CODE_RE.find(text)?.value
}
