package ru.dnsflow.app.data

/**
 * A "Честный знак" marking code: a GS1 DataMatrix on each unit of a marked product, e.g.
 * `01 04680553280744 21 5LNRb<)Symhe6YR<jpIc GS 91 EE11 GS 92 K6sEQ…Rg=`:
 * - (01) GTIN-14 of the product — its EAN-13 with a leading zero;
 * - (21) serial number of this very unit, unique (two units never share a code);
 * - (91) verification key id and (92) crypto signature.
 * Variable-length fields end with the GS character, which must be kept byte for byte: 1C
 * checks the code as a whole, so it is stored exactly as read and re-encoded as GS1 DataMatrix.
 */
data class Marking(val gtin: String, val serial: String) {
    /** The product's EAN as printed on the box: GTIN-14 without its padding zeros. */
    val ean: String
        get() = when {
            gtin.startsWith(EAN8_PADDING) -> gtin.removePrefix(EAN8_PADDING)
            gtin.startsWith('0') -> gtin.drop(1)
            else -> gtin
        }

    /** Barcode kind of [ean], for drawing it. */
    val eanFormat: String get() = if (ean.length == EAN8_LENGTH) "EAN_8" else "EAN_13"

    companion object {
        /** Group separator between variable-length GS1 fields (FNC1 inside the symbol). */
        const val GS = '\u001D'
        const val FORMAT = "DATA_MATRIX"

        private const val AI_GTIN = "01"
        private const val AI_SERIAL = "21"
        private const val GTIN_LENGTH = 14
        private const val SERIAL_START = AI_GTIN.length + GTIN_LENGTH + AI_SERIAL.length
        /** GTIN-14 of an EAN-8 product. */
        private const val EAN8_PADDING = "000000"
        private const val EAN8_LENGTH = 8
        /** Symbology id some readers put in front of a GS1 DataMatrix. */
        private const val SYMBOLOGY_ID = "]d2"

        /**
         * The code as stored and drawn: GS1 data with single GS separators between fields,
         * without reader symbology id ("]d2"), leading/trailing GS, or stray control characters
         * (CR/LF, NUL, RS, EOT, replacement char) that make 1C show empty squares.
         */
        fun normalize(raw: String): String {
            var s = raw
            while (true) {
                val next = s.removePrefix(SYMBOLOGY_ID).trimStart { it == GS || it <= ' ' || it == '\u007F' || it == '\uFFFD' }
                if (next == s) break
                s = next
            }
            val cleaned = buildString(s.length) {
                var lastWasGs = false
                for (c in s) {
                    when {
                        c == GS -> if (!lastWasGs) {
                            append(GS)
                            lastWasGs = true
                        }
                        // Drop stray non-printable control chars and replacement chars; keep printable ASCII.
                        c < ' ' || c == '\u007F' || c == '\uFFFD' -> Unit
                        else -> {
                            append(c)
                            lastWasGs = false
                        }
                    }
                }
            }
            return cleaned.trimEnd(GS, ' ')
        }

        /** True when [raw] contains stray control characters (other than valid GS separators) or replacement chars. */
        fun hasStrayChars(raw: String): Boolean =
            raw.any { (it < ' ' && it != GS) || it == '\u007F' || it == '\uFFFD' } ||
                raw.contains("$GS$GS") || raw.endsWith(GS)

        /** The marking in [raw], or null when it is some other code. */
        fun parse(raw: String): Marking? {
            val s = normalize(raw)
            if (!s.startsWith(AI_GTIN) || s.length <= SERIAL_START) return null
            val gtin = s.substring(AI_GTIN.length, AI_GTIN.length + GTIN_LENGTH)
            if (!gtin.all(Char::isDigit) || !s.startsWith(AI_SERIAL, AI_GTIN.length + GTIN_LENGTH)) return null
            val serial = s.substring(SERIAL_START).substringBefore(GS)
            return if (serial.isEmpty()) null else Marking(gtin, serial)
        }

        /** A marking code as the scanner reports it: a DataMatrix with GS1 marking data. */
        fun isMarking(raw: String, format: String): Boolean = format == FORMAT && parse(raw) != null
    }
}
