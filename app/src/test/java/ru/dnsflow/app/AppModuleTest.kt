package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.dnsflow.app.data.AppModule

class AppModuleTest {
    @Test
    fun preservesOrderAndAppendsMissingModules() {
        assertEquals(
            listOf(AppModule.CELLS, AppModule.RECEIVE, AppModule.PICKER, AppModule.TRANSITS),
            AppModule.parseOrder("CELLS,RECEIVE"),
        )
    }

    @Test
    fun neverReturnsEmptyEnabledSet() {
        assertEquals(setOf(AppModule.RECEIVE), AppModule.parseEnabled(emptySet()))
        assertEquals(AppModule.entries.toSet(), AppModule.parseEnabled(null))
    }
}
