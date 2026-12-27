package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.DnsLocalCode

class DnsLocalCodeTest {
    @Test
    fun parsesRealStickerQrPayloads() {
        assertEquals("5434972", DnsLocalCode.parseQr("https://dns-shop.ru/catalog/i5434972/&0&0&17"))
        assertEquals("9259492", DnsLocalCode.parseQr("https://dns-shop.ru/catalog/i9259492/&5699&0&01"))
        assertEquals("5665985", DnsLocalCode.parseQr("http://www.dns-shop.ru/catalog/i5665985/"))
        assertTrue(DnsLocalCode.isLocalQr("https://dns-shop.ru/catalog/i5434972/&0&0&17"))
        assertFalse(DnsLocalCode.isLocalQr("mst121020261810460000581000"))
        assertNull(DnsLocalCode.parseQr("https://example.com/1234567"))
    }

    @Test
    fun encodesStickerQrAndComputesEan8CheckDigit() {
        assertEquals("https://dns-shop.ru/catalog/i5434972/&0&0&00", DnsLocalCode.encodeQr("5434972"))
        // EAN-8 check digit for 5434972: (5*3+4*1+3*3+4*1+9*3+7*1+2*3) = 15+4+9+4+27+7+6 = 72 -> 8
        assertEquals("54349728", DnsLocalCode.toEan8("5434972"))
        assertEquals("5434972", DnsLocalCode.extract("54349728", "EAN_8"))
    }

    @Test
    fun codesPickPrioritizesLocalStickerQrOverEan() {
        val picked = Codes.pick(
            listOf(
                "4601234567890" to "EAN_13",
                "https://dns-shop.ru/catalog/i5434972/&0&0&17" to "QR_CODE",
            ),
            waitingForEan = true,
        )
        assertEquals("https://dns-shop.ru/catalog/i5434972/&0&0&17", picked?.first)
    }
}
