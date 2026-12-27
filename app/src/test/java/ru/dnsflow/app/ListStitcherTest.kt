package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.picker.ListStitcher
import ru.dnsflow.app.picker.PickEntry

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
}
