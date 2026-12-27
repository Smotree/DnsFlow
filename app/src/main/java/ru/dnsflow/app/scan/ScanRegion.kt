package ru.dnsflow.app.scan

import kotlin.math.max

/**
 * Exact coordinate mapping between an ML Kit rotated `InputImage` and the visible aiming frame
 * drawn inside `PreviewView` (with `ScaleType.FILL_CENTER`).
 *
 * Pure Kotlin so the crop math can be unit-tested for portrait, landscape, and short banner views.
 */
object ScanRegion {
    const val FRAME_WIDTH_FRACTION = 0.75f
    const val FRAME_HEIGHT_FRACTION = 0.60f

    /**
     * Returns true when the center `(centerX, centerY)` of a barcode in rotated `InputImage`
     * coordinates (`imgW × imgH`) falls inside the visible aiming rectangle of a `viewW × viewH`
     * `FILL_CENTER` preview.
     */
    fun isInsideAimFrame(
        centerX: Float,
        centerY: Float,
        imgW: Int,
        imgH: Int,
        viewW: Int,
        viewH: Int,
        widthFraction: Float = FRAME_WIDTH_FRACTION,
        heightFraction: Float = FRAME_HEIGHT_FRACTION,
    ): Boolean {
        if (imgW <= 0 || imgH <= 0 || viewW <= 0 || viewH <= 0) return true
        val scale = max(viewW.toFloat() / imgW.toFloat(), viewH.toFloat() / imgH.toFloat())
        val offsetX = (imgW * scale - viewW) / 2f
        val offsetY = (imgH * scale - viewH) / 2f
        val vx = centerX * scale - offsetX
        val vy = centerY * scale - offsetY

        val padX = viewW * (1f - widthFraction) / 2f
        val padY = viewH * (1f - heightFraction) / 2f
        return vx >= padX && vx <= viewW - padX && vy >= padY && vy <= viewH - padY
    }
}
