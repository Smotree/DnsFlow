package ru.dnsflow.app.data

import androidx.room.withTransaction
import ru.dnsflow.app.App
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Write operations for the "Незакрытые транзиты" tool. */
object ToolsRepo {
    private val app get() = App.instance
    private val dao get() = app.dao
    private fun now() = System.currentTimeMillis()
    private fun stamp() = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru")).format(Date(now()))

    // ---- Unclosed transits ("Незакрытые транзиты") ----

    suspend fun createTransitList(title: String, items: List<ListImportParser.ParsedTransit>): Long {
        val t = now()
        val finalTitle = title.trim().ifBlank { "Транзиты ${stamp()}" }
        return app.db.withTransaction {
            val id = dao.insertTransitList(TransitList(title = finalTitle, createdAt = t, updatedAt = t))
            if (items.isNotEmpty()) {
                dao.insertTransitItems(items.mapIndexed { i, it ->
                    TransitItem(
                        listId = id,
                        position = i + 1,
                        placeNumber = it.placeNumber,
                        productCode = it.productCode,
                        name = it.name,
                        updatedAt = t,
                    )
                })
            }
            id
        }
    }

    suspend fun addTransitItems(listId: Long, items: List<ListImportParser.ParsedTransit>) {
        if (items.isEmpty()) return
        val t = now()
        app.db.withTransaction {
            var pos = dao.maxTransitPosition(listId)
            dao.insertTransitItems(items.map {
                pos++
                TransitItem(
                    listId = listId,
                    position = pos,
                    placeNumber = it.placeNumber,
                    productCode = it.productCode,
                    name = it.name,
                    updatedAt = t,
                )
            })
            dao.touchTransitList(listId, t)
        }
    }

    suspend fun updateTransitItem(item: TransitItem) {
        val t = now()
        dao.updateTransitItem(item.copy(updatedAt = t))
        dao.touchTransitList(item.listId, t)
        item.ean?.let { app.lookup.request(it) }
    }

    suspend fun deleteTransitItem(item: TransitItem) {
        dao.deleteTransitItem(item.id)
        dao.touchTransitList(item.listId, now())
    }

    suspend fun deleteTransitList(id: Long) {
        app.db.withTransaction {
            dao.deleteTransitItemsOf(id)
            dao.deleteTransitListRow(id)
        }
    }
}
