package ru.dnsflow.app.scan

import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.detector.Detector

/**
 * Tells a damaged cargo-place QR from no QR at all: the three corner squares of a QR are still
 * found on a scuffed or stained label long after the code itself stops decoding.
 */
object QrProbe {
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

    /** True when [y] (a camera frame's luminance) shows the three finder squares of a QR. */
    fun seesQr(y: ByteArray, width: Int, height: Int): Boolean = runCatching {
        val source = PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false)
        // Finds the finder squares and fits the grid; never tries to decode the content.
        Detector(HybridBinarizer(source).blackMatrix).detect(hints)
        true
    }.getOrDefault(false)

    private val PLACE_NUMBER = Regex("""(?<!\d)\d{9}(?!\d)""")

    /**
     * True when recognized [text] holds a cargo-place number: 9 digits standing alone, the big
     * print on every label. EAN digits under barcodes come in 13 and are not taken for it.
     */
    fun hasPlaceNumber(text: String): Boolean = text.lines().any { PLACE_NUMBER.containsMatchIn(it.replace(" ", "")) }
}

/**
 * Decides when to say "this QR does not read": the squares were seen in [HITS] probes over
 * [WINDOW_MS] while nothing decoded, then quiet for [COOLDOWN_MS] so the worker is not nagged.
 * Pure timing logic so it can be tested without a camera.
 */
class UnreadableQrWatch {
    private val hits = ArrayDeque<Long>()
    private var lastDecoded = 0L
    private var lastAlert = -COOLDOWN_MS

    /** Any code decoded: the label is fine (or a different one is in view). */
    fun decoded(now: Long) {
        lastDecoded = now
        hits.clear()
    }

    /** Whether a probe is worth its cost now: nothing decoded for a moment. */
    fun shouldProbe(now: Long): Boolean = now - lastDecoded > QUIET_MS && now - lastAlert > COOLDOWN_MS

    /** Result of one probe; true when the worker should be told now. */
    fun probed(now: Long, sawQr: Boolean): Boolean {
        if (!sawQr) return false
        hits.addLast(now)
        while (hits.first() < now - WINDOW_MS) hits.removeFirst()
        if (hits.size < HITS) return false
        hits.clear()
        lastAlert = now
        return true
    }

    companion object {
        const val PROBE_EVERY_MS = 350L
        private const val QUIET_MS = 1200L
        private const val WINDOW_MS = 3000L
        private const val HITS = 3
        private const val COOLDOWN_MS = 10_000L
    }
}
