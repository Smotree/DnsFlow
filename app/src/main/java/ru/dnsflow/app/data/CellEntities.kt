package ru.dnsflow.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One printed storage cell in the store (e.g. `S-A1-02`, `G-04`, `T-02-01`). */
@Entity(tableName = "storage_cells")
data class StorageCell(
    @PrimaryKey val code: String,
    /** [StorageZone.name] */
    val zone: String,
    /** Optional short description printed on 100×70 labels, e.g. "Наушники". */
    val label: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Where a product (or its empty box) currently sits.
 *
 * One product can have several active rows at once — e.g. a full box in `Склад` and an empty box
 * in `Тэнт`. When [notInCell] is true, [cellCode] is null and the row marks that the product
 * physically cannot be stored in a cell (bulky item, display unit, etc.).
 */
@Entity(
    tableName = "cell_placements",
    indices = [Index("productKey"), Index("cellCode")],
)
data class CellPlacement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Primary lookup key: DNS 7-digit product code ("локальник"), falling back to EAN until resolved. */
    val productKey: String,
    val productCode: String = "",
    val ean: String? = null,
    val productName: String = "",
    /** Normalized cell code (e.g. `S-A1-02`), or null when [notInCell] is true. */
    val cellCode: String? = null,
    /** [StorageZone.name], empty when [notInCell] is true. */
    val zone: String = "",
    /** [CellKind.name]: PRODUCT, DOP_STOCK, or EMPTY_BOX. */
    val kind: String = CellKind.PRODUCT.name,
    /** Quantity of identical items in this cell (incremented when scanned again in the same cell). */
    val qty: Int = 1,
    /** True when the item is marked as "не хранится в ячейке". */
    val notInCell: Boolean = false,
    val note: String = "",
    val updatedBy: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)
