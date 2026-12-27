package ru.dnsflow.app.export

import java.io.ByteArrayOutputStream

/**
 * Pure TSPL/TSPL2 encoder for mobile thermal label printers (e.g. Xprinter XP-P323B, TSC, Gprinter).
 *
 * Uses the standard 203 dpi (`8 dots/mm`) TSPL `BITMAP` polarity:
 * - bit `0` = black dot (printed / burned)
 * - bit `1` = white dot (unprinted background)
 * - MSB-first within each byte (leftmost pixel = bit 7).
 */
object TsplEncoder {
    const val DOTS_PER_MM = 8 // 203 dpi
    const val XP_P323B_MAX_WIDTH_MM = 72

    /** True when the label must be rotated 90° to fit inside a 72 mm (576-dot) mobile print head. */
    fun needsRotation(size: LabelSize): Boolean = size.widthMm > XP_P323B_MAX_WIDTH_MM

    /** Packed TSPL monochrome bytes (`widthBytes * heightDots`) with 0 = black, 1 = white. */
    fun packBitmap(widthDots: Int, heightDots: Int, isBlack: (x: Int, y: Int) -> Boolean): ByteArray {
        val widthBytes = (widthDots + 7) / 8
        val data = ByteArray(widthBytes * heightDots) { 0xFF.toByte() } // start all white (1)
        for (y in 0 until heightDots) {
            val rowOffset = y * widthBytes
            for (x in 0 until widthDots) {
                if (isBlack(x, y)) {
                    val byteIdx = rowOffset + (x ushr 3)
                    val bitMask = 1 shl (7 - (x and 7))
                    data[byteIdx] = (data[byteIdx].toInt() and bitMask.inv()).toByte()
                }
            }
        }
        return data
    }

    /** One-time printer setup command sent once per batch (after a brief wake-up pause). */
    fun setupCommand(widthMm: Int, heightMm: Int, gapMm: Int = 2): ByteArray = buildString {
        append("SIZE $widthMm mm, $heightMm mm\r\n")
        append("GAP $gapMm mm, 0 mm\r\n")
        append("DIRECTION 1,0\r\n")
        append("REFERENCE 0,0\r\n")
        append("SET TEAR ON\r\n")
        append("CLS\r\n")
    }.toByteArray(Charsets.US_ASCII)

    /** Clear-buffer command sent before each individual label. */
    fun clsCommand(): ByteArray = "CLS\r\n".toByteArray(Charsets.US_ASCII)

    /** `BITMAP` command prefix immediately followed by raw monochrome bytes. */
    fun bitmapHeader(widthDots: Int, heightDots: Int): ByteArray {
        val widthBytes = (widthDots + 7) / 8
        return "BITMAP 0,0,$widthBytes,$heightDots,0,".toByteArray(Charsets.US_ASCII)
    }

    /** Terminator + print command after raw `BITMAP` bytes. */
    fun printFooter(): ByteArray = "\r\nPRINT 1,1\r\n".toByteArray(Charsets.US_ASCII)

    /** Builds a complete single-label TSPL job ready to stream over Bluetooth SPP. */
    fun encodeLabel(
        widthMm: Int,
        heightMm: Int,
        widthDots: Int,
        heightDots: Int,
        gapMm: Int = 2,
        isBlack: (x: Int, y: Int) -> Boolean,
    ): ByteArray {
        val pixels = packBitmap(widthDots, heightDots, isBlack)
        val out = ByteArrayOutputStream(pixels.size + 160)
        out.write(setupCommand(widthMm, heightMm, gapMm))
        out.write(bitmapHeader(widthDots, heightDots))
        out.write(pixels)
        out.write(printFooter())
        return out.toByteArray()
    }
}
