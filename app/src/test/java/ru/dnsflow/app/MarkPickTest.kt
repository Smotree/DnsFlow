package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking

/** A marked product box: the marking DataMatrix next to the plain EAN, sometimes with the cargo label in view. */
class MarkPickTest {
    private val mark = MarkingSamples.FIRST to Marking.FORMAT
    private val ean = MarkingSamples.EAN to "EAN_13"
    private val label = "mst161020261701220045718238" to "QR_CODE"

    @Test fun markStepTakesTheMarkingNotTheEan() {
        assertEquals(mark, Codes.pick(listOf(ean, mark), waitingForEan = false, waitingForMark = true))
    }

    @Test fun eanStepPrefersTheMarkingWhichHoldsTheEan() {
        assertEquals(mark, Codes.pick(listOf(ean, mark), waitingForEan = true))
        assertEquals(ean, Codes.pick(listOf(ean), waitingForEan = true))
    }

    @Test fun cargoLabelStillWinsOutsideTheProductSteps() {
        assertEquals(label, Codes.pick(listOf(ean, mark, label), waitingForEan = false))
        assertEquals(mark, Codes.pick(listOf(ean, mark), waitingForEan = false))
    }
}
