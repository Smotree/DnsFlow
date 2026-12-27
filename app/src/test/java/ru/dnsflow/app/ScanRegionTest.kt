package ru.dnsflow.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.scan.ScanRegion

class ScanRegionTest {
    @Test
    fun acceptsCenterAndRejectsEdgesInBannerPreview() {
        // Portrait rotated frame (720x1280) displayed in a wide short preview banner (1080x630) via FILL_CENTER.
        assertTrue(ScanRegion.isInsideAimFrame(360f, 640f, 720, 1280, 1080, 630))
        // Far top/bottom of sensor is cropped off the banner -> outside.
        assertFalse(ScanRegion.isInsideAimFrame(360f, 200f, 720, 1280, 1080, 630))
        assertFalse(ScanRegion.isInsideAimFrame(360f, 1080f, 720, 1280, 1080, 630))
        // Far left/right margin outside the 75% frame -> outside.
        assertFalse(ScanRegion.isInsideAimFrame(40f, 640f, 720, 1280, 1080, 630))
        assertFalse(ScanRegion.isInsideAimFrame(680f, 640f, 720, 1280, 1080, 630))
    }

    @Test
    fun handlesSquareOverlayPreview() {
        assertTrue(ScanRegion.isInsideAimFrame(360f, 640f, 720, 1280, 900, 600))
        assertFalse(ScanRegion.isInsideAimFrame(360f, 100f, 720, 1280, 900, 600))
    }
}
