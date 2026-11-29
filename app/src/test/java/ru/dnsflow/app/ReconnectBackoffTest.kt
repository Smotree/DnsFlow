package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.dnsflow.app.sync.ReconnectBackoff

class ReconnectBackoffTest {
    @Test fun quickFirstThenCapped() {
        assertEquals(listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 8_000L, 8_000L), (0..6).map(ReconnectBackoff::delayMs))
        assertEquals(8_000L, ReconnectBackoff.delayMs(1_000))
        assertEquals(500L, ReconnectBackoff.delayMs(-1))
    }
}
