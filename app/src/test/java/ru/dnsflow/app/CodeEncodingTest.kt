package ru.dnsflow.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import ru.dnsflow.app.data.CodeEncoding
import ru.dnsflow.app.data.Marking

/** The marking code shown on the screen must read in 1C exactly like the one on the box. */
class CodeEncodingTest {
    private val stored = Marking.normalize(MarkingSamples.FIRST)

    @Test fun markingComesOutAsGs1DataMatrix() {
        val matrix = CodeEncoding.encode(stored, Marking.FORMAT, SIZE, SIZE)!!
        val result = DataMatrixReader().decode(
            BinaryBitmap(HybridBinarizer(MatrixSource(matrix))),
            mapOf(DecodeHintType.PURE_BARCODE to true),
        )
        // ]d2 = GS1 DataMatrix: FNC1 first, which a scanner sends as a leading GS.
        assertEquals(GS1_DATA_MATRIX, result.resultMetadata[ResultMetadataType.SYMBOLOGY_IDENTIFIER])
        assertEquals(Marking.GS + stored, result.text)
        assertEquals(stored, Marking.normalize(result.text))
        assertEquals(matrix.width, matrix.height)
    }

    @Test fun plainDataMatrixStaysPlain() {
        val hints = CodeEncoding.hints("just text", BarcodeFormat.DATA_MATRIX)
        assertFalse(hints.containsKey(EncodeHintType.GS1_FORMAT))
    }

    @Test fun dirtyMarkingIsNormalizedBeforeEncoding() {
        val dirty = "${Marking.GS}]d2${Marking.GS}${stored.replace("${Marking.GS}", "${Marking.GS}${Marking.GS}")}\r\n${Marking.GS}"
        val matrix = CodeEncoding.encode(dirty, Marking.FORMAT, SIZE, SIZE)!!
        val result = DataMatrixReader().decode(
            BinaryBitmap(HybridBinarizer(MatrixSource(matrix))),
            mapOf(DecodeHintType.PURE_BARCODE to true),
        )
        assertEquals(GS1_DATA_MATRIX, result.resultMetadata[ResultMetadataType.SYMBOLOGY_IDENTIFIER])
        assertEquals(Marking.GS + stored, result.text)
    }

    @Test fun unknownFormatFallsBackToCode128() {
        assertEquals(BarcodeFormat.CODE_128, CodeEncoding.format("NOT_A_FORMAT"))
        assertNotNull(CodeEncoding.encode("229096409", "NOT_A_FORMAT", SIZE, SIZE / 2))
    }

    /** A rendered code as a scanner would see it: black modules on white. */
    private class MatrixSource(private val m: BitMatrix) : LuminanceSource(m.width, m.height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = row?.takeIf { it.size >= width } ?: ByteArray(width)
            for (x in 0 until width) out[x] = if (m[x, y]) BLACK else WHITE
            return out
        }

        override fun getMatrix(): ByteArray = ByteArray(width * height) { i -> if (m[i % width, i / width]) BLACK else WHITE }
    }

    private companion object {
        const val SIZE = 400
        const val GS1_DATA_MATRIX = "]d2"
        const val BLACK: Byte = 0
        const val WHITE: Byte = -1
    }
}
