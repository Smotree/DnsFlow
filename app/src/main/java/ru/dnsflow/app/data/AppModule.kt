package ru.dnsflow.app.data

/** Top-level modules shown on the home screen (user can toggle & reorder them). */
enum class AppModule(val title: String, val subtitle: String) {
    RECEIVE("Приёмка", "Сканирование машин, 1С, совместная работа"),
    CELLS("Ячейки", "Где товар, зоны Склад/Стекло/Тэнт, печать этикеток"),
    PICKER("Наборщик", "Плавающая панель для Веб-базы"),
    TRANSITS("Незакрытые транзиты", "Поиск ГМ и сращивание EAN");

    companion object {
        val DEFAULT_ORDER: List<AppModule> = listOf(RECEIVE, CELLS, PICKER, TRANSITS)

        fun parseOrder(raw: String?): List<AppModule> {
            val saved = raw.orEmpty()
                .split(',')
                .mapNotNull { name -> entries.firstOrNull { it.name == name.trim() } }
                .distinct()
            return saved + entries.filterNot { it in saved }
        }

        fun parseEnabled(raw: Set<String>?): Set<AppModule> {
            if (raw == null) return entries.toSet()
            val parsed = raw.mapNotNull { name -> entries.firstOrNull { it.name == name } }.toSet()
            return parsed.ifEmpty { setOf(RECEIVE) }
        }
    }
}
