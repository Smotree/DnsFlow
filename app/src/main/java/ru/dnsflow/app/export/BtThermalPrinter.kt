package ru.dnsflow.app.export

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Direct Bluetooth SPP (RFCOMM) printing for Xprinter XP-P323B and other TSPL label printers. */
object BtThermalPrinter {
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val PRINTER_HINTS = listOf("xp-", "xprinter", "p323", "printer", "pos", "thermal", "tsc", "bixolon", "gprint", "zebra")

    data class PairedPrinter(val name: String, val address: String, val looksLikePrinter: Boolean)

    sealed class PrintResult {
        data object Ok : PrintResult()
        data class Error(val message: String) : PrintResult()
    }

    fun hasConnectPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun adapter(context: Context): BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter

    /** Lists already-paired Bluetooth devices, sorting likely thermal printers first. */
    @SuppressLint("MissingPermission")
    fun listPaired(context: Context): List<PairedPrinter> {
        if (!hasConnectPermission(context)) return emptyList()
        val bt = adapter(context) ?: return emptyList()
        if (!bt.isEnabled) return emptyList()
        return runCatching {
            bt.bondedDevices.orEmpty().map { dev ->
                val name = dev.name?.takeIf { it.isNotBlank() } ?: dev.address
                val low = name.lowercase()
                val looks = PRINTER_HINTS.any { low.contains(it) }
                PairedPrinter(name = name, address = dev.address, looksLikePrinter = looks)
            }.sortedWith(compareByDescending<PairedPrinter> { it.looksLikePrinter }.thenBy { it.name })
        }.getOrDefault(emptyList())
    }

    /** Renders and sends [specs] as raw TSPL bitmap labels over Bluetooth SPP. */
    @SuppressLint("MissingPermission")
    suspend fun printLabels(
        context: Context,
        address: String,
        specs: List<CellLabelPdf.LabelSpec>,
        size: LabelSize,
    ): PrintResult = withContext(Dispatchers.IO) {
        if (!hasConnectPermission(context)) {
            return@withContext PrintResult.Error("Нет разрешения на Bluetooth")
        }
        val bt = adapter(context) ?: return@withContext PrintResult.Error("Bluetooth недоступен на этом телефоне")
        if (!bt.isEnabled) {
            return@withContext PrintResult.Error("Включите Bluetooth")
        }
        val device = runCatching { bt.getRemoteDevice(address) }.getOrNull()
            ?: return@withContext PrintResult.Error("Принтер не найден в сопряжённых устройствах")

        var socket: BluetoothSocket? = null
        try {
            runCatching { bt.cancelDiscovery() }
            socket = connectWithRetry(device)
            val out = socket.outputStream
            val rotate = TsplEncoder.needsRotation(size)
            val targetWidthMm = if (rotate) size.heightMm else size.widthMm
            val targetHeightMm = if (rotate) size.widthMm else size.heightMm

            // Wake up the Xprinter RFCOMM link and clear any stale bitmap left from the previous job
            // (otherwise label #1 can render shifted or overlaid on top of the previous label).
            Thread.sleep(300L)
            out.write("\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            Thread.sleep(150L)
            out.write(TsplEncoder.setupCommand(targetWidthMm, targetHeightMm, gapMm = 2))
            out.flush()
            Thread.sleep(250L)

            specs.forEachIndexed { idx, spec ->
                val bmp = CellLabelPdf.renderForThermal(spec, size, rotate90 = rotate)
                try {
                    val w = bmp.width
                    val h = bmp.height
                    val pixels = IntArray(w * h)
                    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                    val bitmapData = TsplEncoder.packBitmap(w, h) { x, y -> isDark(pixels[y * w + x]) }

                    out.write(TsplEncoder.clsCommand())
                    out.flush()
                    Thread.sleep(80L)
                    out.write(TsplEncoder.bitmapHeader(w, h))
                    out.flush()
                    writeChunked(out, bitmapData)
                    out.write(TsplEncoder.printFooter())
                    out.flush()
                } finally {
                    bmp.recycle()
                }
                if (idx < specs.lastIndex) Thread.sleep(450L)
            }
            out.flush()
            // Grace pause so the printer drains the entire last job before the socket closes.
            Thread.sleep(900L)
            PrintResult.Ok
        } catch (e: IOException) {
            PrintResult.Error("Принтер занят другим телефоном или выключен — повторите через пару секунд")
        } catch (e: SecurityException) {
            PrintResult.Error("Нет разрешения на Bluetooth")
        } finally {
            runCatching { socket?.close() }
        }
    }

    /** Prints a single DNS-style `43×25 mm` local sticker ("локальник") straight to the BT printer. */
    suspend fun printLocalSticker(
        context: Context,
        address: String,
        code: String,
        productName: String,
    ): PrintResult = printLocalStickersBatch(context, address, listOf(code to productName))

    /**
     * Prints a whole batch of DNS-style `43×25 mm` local stickers ("локальники") in one BT session
     * (one wake-up/setup, then `CLS` + paced 512-byte chunks per sticker, clean drain at the end).
     */
    @SuppressLint("MissingPermission")
    suspend fun printLocalStickersBatch(
        context: Context,
        address: String,
        stickers: List<Pair<String, String>>,
    ): PrintResult = withContext(Dispatchers.IO) {
        if (stickers.isEmpty()) return@withContext PrintResult.Error("Нет товаров с 7-значным кодом")
        if (!hasConnectPermission(context)) return@withContext PrintResult.Error("Нет разрешения на Bluetooth")
        val bt = adapter(context) ?: return@withContext PrintResult.Error("Bluetooth недоступен")
        if (!bt.isEnabled) return@withContext PrintResult.Error("Включите Bluetooth")
        val device = runCatching { bt.getRemoteDevice(address) }.getOrNull()
            ?: return@withContext PrintResult.Error("Принтер не найден")
        var socket: BluetoothSocket? = null
        try {
            runCatching { bt.cancelDiscovery() }
            socket = connectWithRetry(device)
            val out = socket.outputStream
            Thread.sleep(300L)
            out.write("\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            Thread.sleep(150L)
            out.write(TsplEncoder.setupCommand(LabelSize.SMALL_43x25.widthMm, LabelSize.SMALL_43x25.heightMm, gapMm = 2))
            out.flush()
            Thread.sleep(250L)
            stickers.forEachIndexed { idx, (code, productName) ->
                val bmp = CellLabelPdf.renderLocalStickerForThermal(code, productName)
                try {
                    val w = bmp.width
                    val h = bmp.height
                    val pixels = IntArray(w * h)
                    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                    val bitmapData = TsplEncoder.packBitmap(w, h) { x, y -> isDark(pixels[y * w + x]) }
                    out.write(TsplEncoder.clsCommand())
                    out.flush()
                    Thread.sleep(80L)
                    out.write(TsplEncoder.bitmapHeader(w, h))
                    out.flush()
                    writeChunked(out, bitmapData)
                    out.write(TsplEncoder.printFooter())
                    out.flush()
                } finally {
                    bmp.recycle()
                }
                if (idx < stickers.lastIndex) Thread.sleep(450L)
            }
            Thread.sleep(900L)
            PrintResult.Ok
        } catch (e: IOException) {
            PrintResult.Error("Принтер занят другим телефоном или выключен — повторите через пару секунд")
        } finally {
            runCatching { socket?.close() }
        }
    }

    /** Retries briefly when another phone just finished printing on the single-channel BT printer. */
    @SuppressLint("MissingPermission")
    private fun connectWithRetry(device: BluetoothDevice): BluetoothSocket {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                return connect(device)
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) Thread.sleep(1500L)
            }
        }
        throw (lastError as? IOException) ?: IOException(lastError?.message ?: "BT busy", lastError)
    }

    @SuppressLint("MissingPermission")
    private fun connect(device: BluetoothDevice): BluetoothSocket {
        val primary = runCatching {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        }
        if (primary.isSuccess) return primary.getOrThrow()
        // Fallback for some Xprinter/Chinese SPP firmwares that advertise channel 1 directly.
        val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
        val fallback = method.invoke(device, 1) as BluetoothSocket
        fallback.connect()
        return fallback
    }

    private fun writeChunked(out: java.io.OutputStream, bytes: ByteArray) {
        // Small paced chunks avoid overflowing the Xprinter XP-P323B Bluetooth SPP receive buffer
        // (dropped bytes inside a BITMAP command shift rows horizontally / split the label).
        var offset = 0
        val chunk = 512
        while (offset < bytes.size) {
            val len = minOf(chunk, bytes.size - offset)
            out.write(bytes, offset, len)
            out.flush()
            offset += len
            if (offset < bytes.size) Thread.sleep(18L)
        }
    }

    private fun isDark(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        // Weighted luminance; threshold slightly above mid-gray so thin borders stay crisp.
        val lum = (r * 30 + g * 59 + b * 11) / 100
        return lum < 165
    }
}
