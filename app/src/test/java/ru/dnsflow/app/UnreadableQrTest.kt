package ru.dnsflow.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.scan.UnreadableQrWatch

/** When the scan screen says "this QR does not read". */
class UnreadableQrTest {
    @Test fun saysSoAfterAFewSightingsWithoutADecode() {
        val w = UnreadableQrWatch()
        w.decoded(0) // the previous label read fine
        assertFalse(w.shouldProbe(1000)) // too soon after a good read
        assertTrue(w.shouldProbe(1300))
        assertFalse(w.probed(1300, sawQr = true))
        assertFalse(w.probed(1700, sawQr = false))
        assertFalse(w.probed(2100, sawQr = true))
        assertTrue(w.probed(2500, sawQr = true))
        // Then quiet for a while, so the worker is not nagged while reaching for the button.
        assertFalse(w.shouldProbe(5000))
        assertTrue(w.shouldProbe(13_000))
    }

    @Test fun aDecodeInBetweenStartsOver() {
        val w = UnreadableQrWatch()
        w.probed(2000, true)
        w.probed(2400, true)
        w.decoded(2500)
        assertFalse(w.probed(3800, true))
    }

    @Test fun oldSightingsDoNotCount() {
        val w = UnreadableQrWatch()
        w.probed(2000, true)
        w.probed(2400, true)
        assertFalse(w.probed(6000, true))
    }
}
