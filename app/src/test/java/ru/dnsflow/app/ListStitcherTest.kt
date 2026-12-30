package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.picker.ListStitcher
import ru.dnsflow.app.picker.PickEntry
import ru.dnsflow.app.picker.PickStatus

class ListStitcherTest {
    @Test fun parsesRealWebSalesRowsAndSkipsHeaders() {
        val a = ListStitcher.parseRow("5973131 Специальная смазка для ЭИ Bosch в тубе объёмом 45 мл")!!
        assertEquals("5973131", a.code)
        assertEquals("Специальная смазка для ЭИ Bosch в тубе объёмом 45 мл", a.name)
        assertNull(ListStitcher.parseRow("Список для набора"))
        assertNull(ListStitcher.parseRow("Набор с приема"))
        assertNull(ListStitcher.parseRow("6A-015919941 Клиентский заказ"))
    }

    @Test fun stitchesOverlappingScrollWindowsKeepingConsecutiveDuplicates() {
        val paper = PickEntry("5066855", "Бумага SvetoCopy Classic")
        val snow = PickEntry("5400137", "Снегоуборщик FinePower")
        val jack = PickEntry("5320715", "Домкрат гидравлический")
        val tv = PickEntry("9370695", "Телевизор Samsung")

        val frame1 = listOf(snow, paper, paper, paper)
        val frame2 = listOf(paper, paper, jack, tv)

        val merged = ListStitcher.stitch(frame1, frame2)
        assertEquals(listOf(snow, paper, paper, paper, jack, tv), merged)
    }

    @Test fun ignoresBounceAtEndOfList() {
        val a = PickEntry("5973131", "Смазка")
        val b = PickEntry("9377390", "Компрессор")
        val c = PickEntry("5929743", "Пластик")
        assertEquals(listOf(a, b, c), ListStitcher.stitch(listOf(a, b, c), listOf(b, c)))
    }

    @Test fun mergesRescanWithDeferredWithoutDuplicatesOrLoss() {
        val b = PickEntry("2222222", "Товар B", PickStatus.DEFERRED)
        val d = PickEntry("4444444", "Товар D", PickStatus.DEFERRED)
        val paperDef = PickEntry("5066855", "Бумага", PickStatus.DEFERRED)

        val rescan = listOf(
            PickEntry("5555555", "Новый E"),
            PickEntry("2222222", "Товар B"), // still on server screen -> deduplicated into DEFERRED tail
            PickEntry("5066855", "Бумага"),  // matches deferred copy
            PickEntry("5066855", "Бумага"),  // second copy stays PENDING!
            PickEntry("6666666", "Новый F"),
        )
        val merged = ListStitcher.mergeWithDeferred(listOf(b, d, paperDef), rescan)
        assertEquals(
            listOf(
                PickEntry("5555555", "Новый E", PickStatus.PENDING),
                PickEntry("5066855", "Бумага", PickStatus.PENDING),
                PickEntry("6666666", "Новый F", PickStatus.PENDING),
                b,
                d,
                paperDef,
            ),
            merged,
        )
    }
}
