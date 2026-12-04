package ru.dnsflow.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.scan.QrProbe

/** Real photos of stained cargo labels (28.11.2026) whose QR no longer decodes. */
class QrProbeTest {
    @Test fun seesTheQrOnStainedLabels() {
        assertTrue(probe("/stained_label_1.gray"))
        assertTrue(probe("/damaged_label.gray"))
        // Label 824323794: the stain wiped out the QR's corner squares too. The scan screen still
        // spots it by the big printed number (hasPlaceNumber below).
        assertFalse(probe("/stained_label_2.gray"))
    }

    @Test fun bigPlaceNumberOnTheLabel() {
        assertTrue(QrProbe.hasPlaceNumber("AB - Сахалин СДХ 4\n824323794\n(КЗ)(ДОП)ОХА ТЦ"))
        assertTrue(QrProbe.hasPlaceNumber("678 317 838")) // printed with gaps
        // Not a place: EAN digits, serial and article numbers, dates.
        assertFalse(QrProbe.hasPlaceNumber("3 838783 150226"))
        assertFalse(QrProbe.hasPlaceNumber("20018830/01\n61230137\n16.11.26 13:20"))
        assertFalse(QrProbe.hasPlaceNumber("4680553324448"))
    }

    @Test fun noQrOnPlainBox() {
        assertFalse(probe("/box_no_qr.gray"))
    }

    private fun probe(name: String): Boolean {
        val raw = javaClass.getResourceAsStream(name)!!.readBytes()
        val buf = java.nio.ByteBuffer.wrap(raw)
        val w = buf.int
        val h = buf.int
        return QrProbe.seesQr(raw.copyOfRange(8, 8 + w * h), w, h)
    }
}
