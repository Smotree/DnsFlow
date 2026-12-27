package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.picker.ProductCardDetector

class ProductCardDetectorTest {
    @Test
    fun detectsExplicitProductCodeCard() {
        val card = ProductCardDetector.detect(
            listOf(
                "Наушники беспроводные Sony WH-1000XM5",
                "Код товара: 5041234",
                "В наличии: 2 шт.",
            )
        )
        assertNotNull(card)
        assertEquals("5041234", card!!.code)
        assertEquals("Наушники беспроводные Sony WH-1000XM5", card.name)
    }

    @Test
    fun detectsBareCodeWhenCardMarkersPresent() {
        val card = ProductCardDetector.detect(
            listOf(
                "Характеристики",
                "5973131",
                "Смазка для ЭИ Bosch 45 мл",
                "На складе 4 шт",
            )
        )
        assertNotNull(card)
        assertEquals("5973131", card!!.code)
    }

    @Test
    fun ignoresPickingListScreen() {
        val card = ProductCardDetector.detect(
            listOf(
                "Список для набора",
                "5973131 Смазка для ЭИ Bosch",
                "5041234 Наушники Sony",
                "1234567 Мышь Logitech",
            )
        )
        assertNull(card)
    }

    @Test
    fun detectsRealWebSalesProductCard() {
        val labels = listOf(
            "Мультиварка Polaris ...",
            "Техника для кухни > Мультиварки и техника для варки > Мультив",
            "Все товары Polaris",
            "5 499 ₽",
            "Остаток 0",
            "Резерв 1",
            "В-бренд >",
            "Отличная надежность",
            "5665985",
            "Мультиварка Polaris PMC 0397",
            "Гарантия 12 мес.",
            "Страна-производитель Китай",
            "Мин. дата поступления товара 30.12.2026",
            "Товаров на витрине",
            "Отзывы",
            "Сопутствующие товары/услуги",
            "Доп. гарантия 1 год",
            "ДОБАВИТЬ В ЗАКАЗ",
        )
        val card = ProductCardDetector.detect(labels)
        assertNotNull(card)
        assertEquals("5665985", card!!.code)
        assertEquals("Мультиварка Polaris PMC 0397", card.name)
        assertEquals(0, card.stock)
        assertEquals(1, card.reserve)
        assertEquals(1, card.cardTotal)
    }

    @Test
    fun keepsCardStateWhenScrolledPastCode() {
        val scrolledLabels = listOf(
            "Товаров на витрине",
            "Отзывы",
            "Сопутствующие товары/услуги",
            "ДОБАВИТЬ В ЗАКАЗ",
        )
        assertNull(ProductCardDetector.detect(scrolledLabels))
        org.junit.Assert.assertTrue(ProductCardDetector.looksLikeProductCard(scrolledLabels))
    }

    @Test
    fun ignoresUnrelatedScreenWithOrderNumber() {
        val card = ProductCardDetector.detect(
            listOf(
                "Заказ 1К-234567",
                "Ожидает выдачи",
            )
        )
        assertNull(card)
    }
}
