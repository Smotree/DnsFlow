package ru.dnsflow.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.dnsflow.app.data.CellCodes
import ru.dnsflow.app.data.StorageZone
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Supported thermal printer label sizes (in millimeters). */
enum class LabelSize(val widthMm: Int, val heightMm: Int, val title: String) {
    SMALL_43x25(43, 25, "43×25 мм"),
    LARGE_100x70(100, 70, "100×70 мм");

    val widthPt: Int get() = (widthMm * PT_PER_MM).toInt()
    val heightPt: Int get() = (heightMm * PT_PER_MM).toInt()

    private companion object {
        const val PT_PER_MM = 72f / 25.4f
    }
}

/**
 * Generates crisp black-and-white thermal labels (`43×25` and `100×70` mm) with a `CELL:...` QR.
 *
 * Uses one exact-size page per label, so both Android PrintManager and any PC/AirPrint driver
 * output cleanly to thermal label rolls without scaling distortion.
 */
object CellLabelPdf {
    data class LabelSpec(val cellCode: String, val zone: StorageZone, val caption: String = "")

    /**
     * Renders a DNS-style `43×25 mm` local product sticker ("локальник") at 203 dpi (`344×200` dots)
     * with the exact QR payload format `https://dns-shop.ru/catalog/i<code>/&0&0&00`, bold 7-digit
     * product code, up to 2 lines of product name, and today's date.
     */
    fun renderLocalStickerForThermal(code: String, productName: String): Bitmap {
        val wDots = LabelSize.SMALL_43x25.widthMm * TsplEncoder.DOTS_PER_MM
        val hDots = LabelSize.SMALL_43x25.heightMm * TsplEncoder.DOTS_PER_MM
        val wPt = LabelSize.SMALL_43x25.widthPt.toFloat()
        val hPt = LabelSize.SMALL_43x25.heightPt.toFloat()
        val bmp = Bitmap.createBitmap(wDots, hDots, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(wDots / wPt, hDots / hPt)
        canvas.drawColor(Color.WHITE)

        val cleanCode = code.filter(Char::isDigit)
        val pad = 4f
        val title = productName.trim().ifBlank { "Товар DNS" }
        val titlePaint = textPaint(Color.BLACK, bold = false).apply {
            textSize = 6.8f
        }
        // Simple 2-line wrap across top of the sticker.
        val maxLineW = wPt - pad * 2f
        val line1 = takeFittingPrefix(title, titlePaint, maxLineW)
        val rest = title.removePrefix(line1).trim()
        val line2 = if (rest.isNotEmpty()) takeFittingPrefix(rest, titlePaint, maxLineW) else ""
        canvas.drawText(line1, pad, pad + 7f, titlePaint)
        if (line2.isNotEmpty()) canvas.drawText(line2, pad, pad + 15f, titlePaint)

        val bodyTop = if (line2.isNotEmpty()) pad + 18f else pad + 12f
        val qrSize = minOf(hPt - bodyTop - pad, 44f).toInt()
        val qrLeft = (wPt - pad - qrSize).toInt()
        val qrTop = (bodyTop + (hPt - bodyTop - pad - qrSize) / 2f).toInt()
        val qrBmp = makeQr(ru.dnsflow.app.data.DnsLocalCode.encodeQr(cleanCode), qrSize * 4)
        if (qrBmp != null) {
            canvas.drawBitmap(qrBmp, null, Rect(qrLeft, qrTop, qrLeft + qrSize, qrTop + qrSize), bitmapPaint())
            qrBmp.recycle()
        }

        val codeAvailW = (qrLeft - pad - 4f).coerceAtLeast(24f)
        val codePaint = textPaint(Color.BLACK, bold = true).apply {
            textSize = fitTextSize(cleanCode, codeAvailW, maxSize = 18f, minSize = 10f, this)
        }
        val codeRect = RectF(pad, bodyTop, qrLeft - 4f, hPt - 13f)
        canvas.drawText(cleanCode, pad, verticalCenterBaseline(codeRect, codePaint), codePaint)

        val date = SimpleDateFormat("dd.MM.yy", Locale.US).format(Date())
        val footPaint = textPaint(Color.BLACK, bold = false).apply { textSize = 6f }
        canvas.drawText(cleanCode, pad, hPt - pad - 1f, footPaint)
        canvas.drawText(date, qrLeft - 30f, hPt - pad - 1f, footPaint)
        return bmp
    }

    private fun takeFittingPrefix(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end)) > maxWidth) end--
        val space = text.lastIndexOf(' ', end)
        return if (space > 6) text.substring(0, space) else text.substring(0, end)
    }

    /** Renders a high-contrast preview bitmap of one label using the exact PDF layout. */
    fun renderPreview(spec: LabelSpec, size: LabelSize, scale: Int = 6): Bitmap {
        val w = size.widthPt * scale
        val h = size.heightPt * scale
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale.toFloat(), scale.toFloat())
        drawLabel(canvas, spec, size)
        return bmp
    }

    /**
     * Renders one label at exact 203 dpi (`8 dots/mm`) for direct Bluetooth TSPL printing.
     * When [rotate90] is true (e.g. `100×70` on a 72 mm head like Xprinter XP-P323B), rotates 90°
     * clockwise so it becomes `70×100` mm (`560×800` dots).
     */
    fun renderForThermal(spec: LabelSpec, size: LabelSize, rotate90: Boolean): Bitmap {
        val wDots = size.widthMm * TsplEncoder.DOTS_PER_MM
        val hDots = size.heightMm * TsplEncoder.DOTS_PER_MM
        val raw = Bitmap.createBitmap(wDots, hDots, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        canvas.scale(wDots / size.widthPt.toFloat(), hDots / size.heightPt.toFloat())
        drawLabel(canvas, spec, size)
        if (!rotate90) return raw
        val matrix = android.graphics.Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, wDots, hDots, matrix, false)
        raw.recycle()
        return rotated
    }

    /** Creates a multi-page PDF file in `cache/exports/` (1 label per page). */
    suspend fun createPdf(
        context: Context,
        specs: List<LabelSpec>,
        size: LabelSize,
    ): File = withContext(Dispatchers.IO) {
        val doc = PdfDocument()
        try {
            specs.forEachIndexed { idx, spec ->
                val info = PdfDocument.PageInfo.Builder(size.widthPt, size.heightPt, idx + 1).create()
                val page = doc.startPage(info)
                drawLabel(page.canvas, spec, size)
                doc.finishPage(page)
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = Export.exportFile(context, "cells_${size.widthMm}x${size.heightMm}_$stamp.pdf")
            FileOutputStream(file).use { doc.writeTo(it) }
            file
        } finally {
            doc.close()
        }
    }

    /** Opens Android's system print dialog with the exact thermal label media size selected. */
    fun print(context: Context, pdfFile: File, size: LabelSize, jobName: String) {
        val mgr = context.getSystemService(PrintManager::class.java) ?: return
        val media = PrintAttributes.MediaSize(
            "THERMAL_${size.widthMm}x${size.heightMm}",
            size.title,
            (size.widthMm * 1000 / 25.4).toInt(),
            (size.heightMm * 1000 / 25.4).toInt(),
        )
        val attrs = PrintAttributes.Builder()
            .setMediaSize(media)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
            .build()
        mgr.print(jobName, FilePdfPrintAdapter(pdfFile, jobName), attrs)
    }

    private fun drawLabel(canvas: Canvas, spec: LabelSpec, size: LabelSize) {
        canvas.drawColor(Color.WHITE)
        when (size) {
            LabelSize.SMALL_43x25 -> drawSmall(canvas, spec, size.widthPt.toFloat(), size.heightPt.toFloat())
            LabelSize.LARGE_100x70 -> drawLarge(canvas, spec, size.widthPt.toFloat(), size.heightPt.toFloat())
        }
    }

    private fun drawSmall(canvas: Canvas, spec: LabelSpec, w: Float, h: Float) {
        val pad = 3.5f
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        canvas.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), 2.5f, 2.5f, border)

        // Left square QR code (occupies most of the height so phone cameras read it fast).
        val qrSize = (h - pad * 2f).toInt()
        val qrBmp = makeQr(CellCodes.encodeQr(spec.cellCode), qrSize * 4)
        if (qrBmp != null) {
            val dst = Rect(pad.toInt(), pad.toInt(), (pad + qrSize).toInt(), (pad + qrSize).toInt())
            canvas.drawBitmap(qrBmp, null, dst, bitmapPaint())
            qrBmp.recycle()
        }

        // Right column: black zone pill + large bold cell code.
        val textLeft = pad + qrSize + 4f
        val textRight = w - pad - 1f
        val availW = (textRight - textLeft).coerceAtLeast(10f)

        val pillH = 14f
        val pill = RectF(textLeft, pad + 1f, textRight, pad + 1f + pillH)
        canvas.drawRoundRect(pill, 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
        val zonePaint = textPaint(Color.WHITE, bold = true).apply {
            textAlign = Paint.Align.CENTER
            textSize = fitTextSize(spec.zone.shortTitle, availW - 4f, maxSize = 9.5f, minSize = 6f, this)
        }
        canvas.drawText(spec.zone.shortTitle, pill.centerX(), verticalCenterBaseline(pill, zonePaint), zonePaint)

        val codeText = CellCodes.normalize(spec.cellCode)
        val codePaint = textPaint(Color.BLACK, bold = true).apply {
            textAlign = Paint.Align.CENTER
            textSize = fitTextSize(codeText, availW, maxSize = 22f, minSize = 9f, this)
        }
        val codeRect = RectF(textLeft, pill.bottom + 2f, textRight, if (spec.caption.isBlank()) h - pad else h - 14f)
        canvas.drawText(codeText, codeRect.centerX(), verticalCenterBaseline(codeRect, codePaint), codePaint)

        if (spec.caption.isNotBlank()) {
            val capPaint = textPaint(Color.BLACK, bold = false).apply {
                textAlign = Paint.Align.CENTER
                textSize = fitTextSize(spec.caption.take(18), availW, maxSize = 7f, minSize = 5f, this)
            }
            canvas.drawText(spec.caption.take(18), codeRect.centerX(), h - pad - 1f, capPaint)
        }
    }

    private fun drawLarge(canvas: Canvas, spec: LabelSpec, w: Float, h: Float) {
        val pad = 9f
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(RectF(2.5f, 2.5f, w - 2.5f, h - 2.5f), 6f, 6f, border)

        // Top solid black band with huge zone name.
        val bandH = 34f
        val band = RectF(2.5f, 2.5f, w - 2.5f, 2.5f + bandH)
        canvas.drawRect(band, Paint().apply { color = Color.BLACK })
        val zonePaint = textPaint(Color.WHITE, bold = true).apply {
            textAlign = Paint.Align.CENTER
            textSize = fitTextSize(spec.zone.shortTitle, w - 24f, maxSize = 21f, minSize = 13f, this)
        }
        canvas.drawText(spec.zone.shortTitle, band.centerX(), verticalCenterBaseline(band, zonePaint), zonePaint)

        // Bottom body: large QR on left, huge shelf code + optional caption on right.
        val bodyTop = band.bottom + pad
        val bodyBottom = h - pad
        val bodyH = bodyBottom - bodyTop
        val qrSize = minOf(bodyH - 12f, 128f).toInt()
        val qrTop = bodyTop + (bodyH - qrSize) / 2f
        val qrBmp = makeQr(CellCodes.encodeQr(spec.cellCode), qrSize * 4)
        if (qrBmp != null) {
            val dst = Rect(pad.toInt(), qrTop.toInt(), (pad + qrSize).toInt(), (qrTop + qrSize).toInt())
            canvas.drawBitmap(qrBmp, null, dst, bitmapPaint())
            qrBmp.recycle()
        }

        val textLeft = pad + qrSize + 10f
        val textRight = w - pad
        val availW = (textRight - textLeft).coerceAtLeast(20f)
        val codeText = CellCodes.normalize(spec.cellCode)
        val codePaint = textPaint(Color.BLACK, bold = true).apply {
            textAlign = Paint.Align.CENTER
            textSize = fitTextSize(codeText, availW, maxSize = 44f, minSize = 16f, this)
        }
        val codeRect = RectF(
            textLeft,
            bodyTop,
            textRight,
            if (spec.caption.isBlank()) bodyBottom - 10f else bodyBottom - 36f,
        )
        canvas.drawText(codeText, codeRect.centerX(), verticalCenterBaseline(codeRect, codePaint), codePaint)

        if (spec.caption.isNotBlank()) {
            val capPaint = textPaint(Color.BLACK, bold = false).apply {
                textAlign = Paint.Align.CENTER
                textSize = fitTextSize(spec.caption.take(28), availW, maxSize = 15f, minSize = 9f, this)
            }
            val capRect = RectF(textLeft, codeRect.bottom, textRight, bodyBottom - 12f)
            canvas.drawText(spec.caption.take(28), capRect.centerX(), verticalCenterBaseline(capRect, capPaint), capPaint)
        }

        val hintPaint = textPaint(Color.DKGRAY, bold = false).apply {
            textAlign = Paint.Align.CENTER
            textSize = 7.5f
        }
        canvas.drawText(CellCodes.encodeQr(spec.cellCode), pad + qrSize / 2f, bodyBottom - 1f, hintPaint)
    }

    private fun makeQr(payload: String, px: Int): Bitmap? = runCatching {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, px, px, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }.getOrNull()

    private fun bitmapPaint() = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }

    private fun textPaint(color: Int, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        typeface = if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
    }

    private fun fitTextSize(text: String, maxWidth: Float, maxSize: Float, minSize: Float, paint: Paint): Float {
        var size = maxSize
        while (size > minSize) {
            paint.textSize = size
            if (paint.measureText(text) <= maxWidth) return size
            size -= 0.5f
        }
        return minSize
    }

    private fun verticalCenterBaseline(rect: RectF, paint: Paint): Float {
        val fm = paint.fontMetrics
        return rect.centerY() - (fm.ascent + fm.descent) / 2f
    }

    private class FilePdfPrintAdapter(private val file: File, private val jobName: String) : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: android.os.Bundle?,
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder(jobName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback,
        ) {
            runCatching {
                FileInputStream(file).use { input ->
                    FileOutputStream(destination.fileDescriptor).use { output ->
                        input.copyTo(output)
                    }
                }
            }.onSuccess {
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            }.onFailure { err ->
                callback.onWriteFailed(err.message)
            }
        }
    }
}
