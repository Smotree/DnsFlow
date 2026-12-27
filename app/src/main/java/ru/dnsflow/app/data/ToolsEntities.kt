package ru.dnsflow.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One list of unclosed transits to locate in the warehouse and reconcile (EAN / local code). */
@Entity(tableName = "transit_lists")
data class TransitList(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

/** One cargo place in a [TransitList]. */
@Entity(tableName = "transit_items", indices = [Index("listId")])
data class TransitItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val listId: Long,
    val position: Int,
    /** Full place number (9–10 digits) or trailing digits copied from 1C (e.g. 581000). */
    val placeNumber: String,
    val productCode: String = "",
    val name: String = "",
    /** Actual scanned cargo-place code (`mst...` or barcode) once found in the warehouse. */
    val matchedRaw: String? = null,
    val matchedFormat: String? = null,
    val ean: String? = null,
    val eanFormat: String? = null,
    val markCode: String? = null,
    val found: Boolean = false,
    val missing: Boolean = false,
    val comment: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)
