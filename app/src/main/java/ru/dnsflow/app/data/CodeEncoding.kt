package ru.dnsflow.app.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Builds a stored code back into a barcode, so 1C reads it from the screen as from the label. */
object CodeEncoding {
    private const val MARGIN_2D = 2
    private const val MARGIN_1D = 10
    private val FORMATS_2D = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417)

    /** Pixels a code is drawn at before the screen scales it: enough for crisp modules. */
    const val SIZE_2D = 900
    const val WIDTH_1D = 1200
    const val HEIGHT_1D = 400

    fun is2d(formatName: String): Boolean = format(formatName) in FORMATS_2D

    /** The zxing format for a stored format name; unknown names fall back to Code 128. */
    fun format(name: String): BarcodeFormat = runCatching { BarcodeFormat.valueOf(name) }.getOrDefault(BarcodeFormat.CODE_128)

    fun hints(text: String, format: BarcodeFormat): Map<EncodeHintType, Any> = buildMap {
        put(EncodeHintType.MARGIN, if (format in FORMATS_2D) MARGIN_2D else MARGIN_1D)
        if (format == BarcodeFormat.QR_CODE) put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
        // A marking code must come out as GS1 DataMatrix (FNC1 first, GS between fields) or 1C
        // rejects it; zxing writes GS1 only with its compact encoder.
        if (format == BarcodeFormat.DATA_MATRIX && Marking.parse(text) != null) {
            put(EncodeHintType.GS1_FORMAT, true)
            put(EncodeHintType.DATA_MATRIX_COMPACT, true)
            put(EncodeHintType.DATA_MATRIX_SHAPE, SymbolShapeHint.FORCE_SQUARE)
        }
    }

    /** [text] as [formatName], or as Code 128 if that format cannot hold it; null if neither can. */
    fun encode(text: String, formatName: String, width: Int, height: Int): BitMatrix? {
        val fmt = format(formatName)
        // Always normalize marking codes so even older/synced values with stray leading/trailing
        // or duplicate GS characters never emit extra FNC1/squares into 1C.
        val payload = if (fmt == BarcodeFormat.DATA_MATRIX && Marking.parse(text) != null) Marking.normalize(text) else text
        return runCatching { MultiFormatWriter().encode(payload, fmt, width, height, hints(payload, fmt)) }
            .recoverCatching { MultiFormatWriter().encode(payload, BarcodeFormat.CODE_128, width, height, hints(payload, BarcodeFormat.CODE_128)) }
            .getOrNull()
    }
}
