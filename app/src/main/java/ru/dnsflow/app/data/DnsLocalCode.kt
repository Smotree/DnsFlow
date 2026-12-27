package ru.dnsflow.app.data

/**
 * Helpers for DNS's own product sticker ("локальник").
 *
 * Real QR payloads decoded from store stickers:
 * - `https://dns-shop.ru/catalog/i5434972/&0&0&17`
 * - `https://dns-shop.ru/catalog/i9259492/&5699&0&01`
 *
 * The 7-digit code (`5434972`, `9259492`) is the canonical DNS product code (= "локальник")
 * used by Веб-база and our "Где?" lookup.
 */
object DnsLocalCode {
    private val QR_RE = Regex(
        """https?://(?:www\.)?dns-shop\.ru/catalog/i(\d{6,8})(?:/|\?|&|$)""",
        RegexOption.IGNORE_CASE,
    )

    /** Extracts the 7-digit (or 6–8 digit) DNS product code from a sticker QR URL. */
    fun parseQr(raw: String): String? = QR_RE.find(raw.trim())?.groupValues?.get(1)

    /** True when [raw] is a DNS local sticker QR. */
    fun isLocalQr(raw: String): Boolean = parseQr(raw) != null

    /** Extracts the DNS product code from a sticker QR, an EAN-8 local barcode, or a bare 7-digit string. */
    fun extract(raw: String, format: String = ""): String? {
        parseQr(raw)?.let { return it }
        val d = raw.filter(Char::isDigit)
        return when {
            format == "EAN_8" && d.length == 8 -> d.take(7)
            d.length == 8 && (format.isEmpty() || format == "EAN_8") -> d.take(7)
            d.length == 7 && (format.isEmpty() || format == "CODE_128") -> d
            else -> null
        }
    }

    /** Encodes a DNS product code into the exact store sticker QR format (`.../i<code>/&0&0&00`). */
    fun encodeQr(code: String): String =
        "https://dns-shop.ru/catalog/i${code.filter(Char::isDigit)}/&0&0&00"

    /** Computes standard EAN-8 (7 digits + GS1 check digit) for a 7-digit DNS local code. */
    fun toEan8(code7: String): String? {
        val d = code7.filter(Char::isDigit)
        if (d.length != 7) return null
        val sum = d.mapIndexed { idx, ch -> (ch - '0') * if (idx % 2 == 0) 3 else 1 }.sum()
        val check = (10 - (sum % 10)) % 10
        return d + check
    }
}
