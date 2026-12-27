package ru.dnsflow.app.data

/** Three physical storage zones of the store. */
enum class StorageZone(val code: String, val title: String, val shortTitle: String) {
    WAREHOUSE("S", "Склад", "СКЛАД"),
    GLASS("G", "Стекло", "СТЕКЛО"),
    TENT("T", "Тэнт", "ТЭНТ");

    companion object {
        fun fromName(raw: String?): StorageZone =
            entries.firstOrNull { it.name == raw || it.code.equals(raw, ignoreCase = true) } ?: WAREHOUSE

        fun fromCellCode(cellCode: String): StorageZone? {
            val prefix = cellCode.trim().uppercase().substringBefore('-')
            return entries.firstOrNull { it.code == prefix }
        }
    }
}

/** What is physically sitting in the cell for a given product code. */
enum class CellKind(val title: String) {
    PRODUCT("Товар"),
    DOP_STOCK("Доп. склад"),
    EMPTY_BOX("Пустая коробка");

    companion object {
        fun fromName(raw: String?): CellKind =
            entries.firstOrNull { it.name == raw } ?: PRODUCT
    }
}

/** Pure helpers for encoding, parsing, and generating shelf/cell QR codes. */
object CellCodes {
    const val PREFIX = "CELL:"
    private val CELL_CODE_RE = Regex("^([SGT])-([A-ZА-Я0-9]{1,8}(?:-[A-ZА-Я0-9]{1,8})*)$")

    /** Normalizes a human-typed cell code like `"s a1 2"` or `"CELL:s-a1-02"` into `"S-A1-02"`. */
    fun normalize(raw: String): String {
        val stripped = raw.trim().let {
            if (it.startsWith(PREFIX, ignoreCase = true)) it.substring(PREFIX.length) else it
        }
        return stripped
            .uppercase()
            .replace(Regex("[\\s_]+"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
    }

    /** Encodes a cell code into the QR payload scanned by the app. */
    fun encodeQr(cellCode: String): String = "$PREFIX${normalize(cellCode)}"

    /** Returns the normalized cell code if [raw] is a valid `CELL:...` QR payload, or null otherwise. */
    fun parseQr(raw: String): String? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
        val code = normalize(trimmed.substring(PREFIX.length))
        return code.takeIf { CELL_CODE_RE.matches(it) }
    }

    /** True when the scanned barcode is one of our own shelf/cell labels. */
    fun isCellCode(raw: String): Boolean = parseQr(raw) != null

    /** Formats a single cell code from zone, optional section/row, and index. */
    fun format(zone: StorageZone, section: String, number: Int): String {
        val sec = section.trim().uppercase().replace(Regex("[^A-ZА-Я0-9]+"), "")
        val num = if (number in 0..99) number.toString().padStart(2, '0') else number.toString()
        return if (sec.isEmpty()) "${zone.code}-$num" else "${zone.code}-$sec-$num"
    }

    /** Generates a contiguous list of cell codes for batch label printing (capped at 100 per job). */
    fun buildRange(zone: StorageZone, section: String, from: Int, to: Int): List<String> {
        val start = from.coerceAtLeast(1)
        val end = to.coerceAtLeast(start).coerceAtMost(start + 99)
        return (start..end).map { format(zone, section, it) }
    }

    /** Validates a manually typed cell code (without `CELL:` prefix). */
    fun isValidManual(raw: String): Boolean {
        val norm = normalize(raw)
        return CELL_CODE_RE.matches(norm)
    }

    /** Extracts a 6–8 digit DNS product code from user text, or returns null. */
    fun extractProductCode(raw: String): String? =
        Regex("\\b(\\d{6,8})\\b").find(raw)?.groupValues?.get(1)
}
