package ru.dnsflow.app.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import ru.dnsflow.app.App

/**
 * Repository for the "Ячейки" module.
 *
 * Offline-first: every change writes instantly to Room and queues a debounced batch push to the
 * free Google Sheets + Apps Script bridge via [CellsCloudSync].
 */
object CellsRepo {
    private val app get() = App.instance
    private val dao get() = app.dao
    private fun now() = System.currentTimeMillis()
    private fun author() = app.prefs.deviceName

    fun placements(): Flow<List<CellPlacement>> = dao.activeCellPlacements()
    fun cells(): Flow<List<StorageCell>> = dao.storageCells()

    suspend fun findForProduct(codeOrEan: String): List<CellPlacement> {
        val clean = codeOrEan.trim()
        if (clean.isEmpty()) return emptyList()
        return dao.placementsForProduct(clean)
    }

    /** Looks up strictly by the 7-digit DNS product code ("локальник") — used by the "Где?" overlay. */
    suspend fun findByLocalCode(productCode: String): List<CellPlacement> {
        val clean = productCode.filter(Char::isDigit)
        if (clean.isEmpty()) return emptyList()
        return dao.placementsByCode(clean)
    }

    /** Once `DnsLookup` resolves an EAN to its 7-digit DNS product code, backfill matching cells. */
    suspend fun promoteEanToProductCode(ean: String, code: String, name: String?) {
        val firstCode = code.substringBefore(" / ").filter(Char::isDigit)
        if (firstCode.length !in 6..8) return
        val rows = dao.placementsByEan(ean)
        if (rows.isEmpty()) return
        val t = now()
        val dirty = mutableListOf<CellPlacement>()
        app.db.withTransaction {
            rows.forEach { row ->
                if (row.productCode.isBlank() || (row.productName.isBlank() && !name.isNullOrBlank())) {
                    val newCode = row.productCode.ifBlank { firstCode }
                    val newKey = if (row.productCode.isBlank()) firstCode else row.productKey
                    if (newKey != row.productKey) {
                        // Tombstone the old EAN-keyed row so other phones remove it cleanly.
                        val oldTombstone = row.copy(deleted = true, updatedAt = t, updatedBy = author())
                        dao.updateCellPlacement(oldTombstone)
                        dirty += oldTombstone
                        val replacement = row.copy(
                            id = 0,
                            productKey = newKey,
                            productCode = newCode,
                            productName = row.productName.ifBlank { name.orEmpty() },
                            updatedAt = t,
                            updatedBy = author(),
                            deleted = false,
                        )
                        val newId = dao.insertCellPlacement(replacement)
                        dirty += replacement.copy(id = newId)
                    } else {
                        val updated = row.copy(
                            productCode = newCode,
                            productName = row.productName.ifBlank { name.orEmpty() },
                            updatedAt = t,
                            updatedBy = author(),
                        )
                        dao.updateCellPlacement(updated)
                        dirty += updated
                    }
                }
            }
        }
        dirty.forEach { CellsCloudSync.markDirty(it) }
    }

    /** Backfills any cell rows still missing a 7-digit code from already-cached products. */
    suspend fun syncMissingCodesFromProducts() {
        val products = dao.productsOnce().associateBy { it.ean }
        val missing = dao.activeCellPlacementsOnce().filter { it.productCode.isBlank() && !it.ean.isNullOrBlank() }
        for (row in missing) {
            val prod = products[row.ean] ?: continue
            val code = prod.code
            if (!code.isNullOrBlank()) {
                promoteEanToProductCode(row.ean!!, code, prod.name)
            }
        }
    }

    suspend fun ensureCells(codes: List<String>, label: String = "") {
        val t = now()
        val entities = codes.mapNotNull { raw ->
            val code = CellCodes.normalize(raw)
            val zone = StorageZone.fromCellCode(code) ?: return@mapNotNull null
            StorageCell(code = code, zone = zone.name, label = label.trim(), createdAt = t)
        }
        if (entities.isNotEmpty()) {
            dao.upsertStorageCells(entities)
            CellsCloudSync.schedulePush()
        }
    }

    suspend fun deleteCell(code: String) {
        dao.deleteStorageCell(CellCodes.normalize(code))
    }

    /**
     * Places a product (or empty box / доп. склад) into [cellCode].
     * When [incrementQty] is true and the exact same `(productKey, cellCode, kind)` exists,
     * increments `qty` instead of overwriting it.
     */
    suspend fun placeInCell(
        productCode: String,
        ean: String?,
        productName: String,
        cellCode: String,
        kind: CellKind,
        note: String = "",
        incrementQty: Boolean = false,
        qtyOverride: Int? = null,
    ): CellPlacement {
        val normCell = CellCodes.normalize(cellCode)
        val zone = StorageZone.fromCellCode(normCell) ?: StorageZone.WAREHOUSE
        val key = productCode.trim().ifBlank { ean.orEmpty().trim() }
        val t = now()
        val dirty = mutableListOf<CellPlacement>()
        val result = app.db.withTransaction {
            dao.upsertStorageCells(listOf(StorageCell(code = normCell, zone = zone.name, createdAt = t)))
            val existing = dao.placementsForProduct(key)
            if (kind == CellKind.PRODUCT) {
                existing.filter { it.notInCell }.forEach {
                    val tomb = it.copy(deleted = true, updatedAt = t, updatedBy = author())
                    dao.updateCellPlacement(tomb)
                    dirty += tomb
                }
            }
            val same = existing.firstOrNull { !it.notInCell && it.cellCode == normCell && it.kind == kind.name }
            if (same != null) {
                val nextQty = when {
                    qtyOverride != null -> qtyOverride.coerceAtLeast(1)
                    incrementQty -> same.qty + 1
                    else -> same.qty
                }
                val updated = same.copy(
                    productCode = productCode.trim().ifBlank { same.productCode },
                    ean = ean ?: same.ean,
                    productName = productName.trim().ifBlank { same.productName },
                    zone = zone.name,
                    qty = nextQty,
                    note = note.trim(),
                    updatedBy = author(),
                    updatedAt = t,
                    deleted = false,
                )
                dao.updateCellPlacement(updated)
                dirty += updated
                updated
            } else {
                val row = CellPlacement(
                    productKey = key,
                    productCode = productCode.trim(),
                    ean = ean,
                    productName = productName.trim(),
                    cellCode = normCell,
                    zone = zone.name,
                    kind = kind.name,
                    qty = (qtyOverride ?: 1).coerceAtLeast(1),
                    notInCell = false,
                    note = note.trim(),
                    updatedBy = author(),
                    updatedAt = t,
                )
                val id = dao.insertCellPlacement(row)
                val saved = row.copy(id = id)
                dirty += saved
                saved
            }
        }
        dirty.forEach { CellsCloudSync.markDirty(it) }
        ean?.takeIf { it.isNotBlank() }?.let { app.lookup.request(it) }
        return result
    }

    /** Moves an existing placement to [newCellCode] (tombstones the old shelf key so sync stays clean). */
    suspend fun movePlacement(placementId: Long, newCellCode: String) {
        val normCell = CellCodes.normalize(newCellCode)
        val zone = StorageZone.fromCellCode(normCell) ?: StorageZone.WAREHOUSE
        val t = now()
        val dirty = mutableListOf<CellPlacement>()
        app.db.withTransaction {
            val row = dao.cellPlacement(placementId) ?: return@withTransaction
            if (!row.notInCell && row.cellCode == normCell) return@withTransaction
            dao.upsertStorageCells(listOf(StorageCell(code = normCell, zone = zone.name, createdAt = t)))
            val tomb = row.copy(deleted = true, updatedBy = author(), updatedAt = t)
            dao.updateCellPlacement(tomb)
            dirty += tomb
            val moved = row.copy(
                id = 0,
                cellCode = normCell,
                zone = zone.name,
                notInCell = false,
                updatedBy = author(),
                updatedAt = t,
                deleted = false,
            )
            val newId = dao.insertCellPlacement(moved)
            dirty += moved.copy(id = newId)
        }
        dirty.forEach { CellsCloudSync.markDirty(it) }
    }

    /** Marks a product as physically not storable in a cell (e.g. bulky appliance, display). */
    suspend fun markNotInCell(
        productCode: String,
        ean: String?,
        productName: String,
        note: String = "",
    ) {
        val key = productCode.trim().ifBlank { ean.orEmpty().trim() }
        if (key.isEmpty()) return
        val t = now()
        var saved: CellPlacement? = null
        app.db.withTransaction {
            val existing = dao.placementsForProduct(key)
            val already = existing.firstOrNull { it.notInCell }
            saved = if (already != null) {
                already.copy(
                    productCode = productCode.trim().ifBlank { already.productCode },
                    ean = ean ?: already.ean,
                    productName = productName.trim().ifBlank { already.productName },
                    note = note.trim(),
                    updatedBy = author(),
                    updatedAt = t,
                ).also { dao.updateCellPlacement(it) }
            } else {
                val row = CellPlacement(
                    productKey = key,
                    productCode = productCode.trim(),
                    ean = ean,
                    productName = productName.trim(),
                    cellCode = null,
                    zone = "",
                    kind = CellKind.PRODUCT.name,
                    qty = 1,
                    notInCell = true,
                    note = note.trim(),
                    updatedBy = author(),
                    updatedAt = t,
                )
                row.copy(id = dao.insertCellPlacement(row))
            }
        }
        saved?.let { CellsCloudSync.markDirty(it) }
    }

    suspend fun removePlacement(id: Long) {
        val row = dao.cellPlacement(id) ?: return
        val tomb = row.copy(deleted = true, updatedAt = now(), updatedBy = author())
        dao.updateCellPlacement(tomb)
        CellsCloudSync.markDirty(tomb)
    }

    /**
     * Decrements [placementId] by 1 (or soft-deletes it when qty reaches 0).
     * Returns the previous snapshot so the UI can offer an instant 1-tap Undo.
     */
    suspend fun decrementOrRemove(placementId: Long): CellPlacement? {
        val t = now()
        var previous: CellPlacement? = null
        var changed: CellPlacement? = null
        app.db.withTransaction {
            val row = dao.cellPlacement(placementId) ?: return@withTransaction
            if (row.deleted) return@withTransaction
            previous = row
            changed = if (row.qty > 1) {
                row.copy(qty = row.qty - 1, updatedAt = t, updatedBy = author())
            } else {
                row.copy(deleted = true, updatedAt = t, updatedBy = author())
            }.also { dao.updateCellPlacement(it) }
        }
        changed?.let { CellsCloudSync.markDirty(it) }
        return previous
    }

    /** Restores a placement back to its previous [snapshot] (for instant Undo after -1 / Взял). */
    suspend fun restorePlacement(snapshot: CellPlacement) {
        val restored = snapshot.copy(deleted = false, updatedAt = now(), updatedBy = author())
        dao.updateCellPlacement(restored)
        CellsCloudSync.markDirty(restored)
    }

    /**
     * Subtracts 1 unit of a scanned product from [shelf] (used by "Забивка → − Забираем").
     * Prefers matching [preferredKind], otherwise falls back to any active row of that product on [shelf].
     * Returns `(previousRow, remainingQty)` or `null` if the product wasn't on that shelf.
     */
    suspend fun decrementFromShelf(
        shelf: String,
        code: String,
        ean: String?,
        preferredKind: CellKind,
    ): Pair<CellPlacement, Int>? {
        val normCell = CellCodes.normalize(shelf)
        val cleanCode = code.trim()
        val cleanEan = ean?.trim().orEmpty()
        val t = now()
        var result: Pair<CellPlacement, Int>? = null
        var changed: CellPlacement? = null
        app.db.withTransaction {
            val onShelf = dao.activeCellPlacementsOnce().filter { !it.notInCell && it.cellCode == normCell }
            val matches = onShelf.filter { row ->
                (cleanCode.isNotEmpty() && (row.productCode == cleanCode || row.productKey == cleanCode)) ||
                    (cleanEan.isNotEmpty() && (row.ean == cleanEan || row.productKey == cleanEan))
            }
            val target = matches.firstOrNull { it.kind == preferredKind.name }
                ?: matches.firstOrNull { it.kind == CellKind.PRODUCT.name }
                ?: matches.firstOrNull()
                ?: return@withTransaction
            val remaining = (target.qty - 1).coerceAtLeast(0)
            changed = if (remaining > 0) {
                target.copy(qty = remaining, updatedAt = t, updatedBy = author())
            } else {
                target.copy(deleted = true, updatedAt = t, updatedBy = author())
            }.also { dao.updateCellPlacement(it) }
            result = target to remaining
        }
        changed?.let { CellsCloudSync.markDirty(it) }
        return result
    }

    /**
     * Saves edits made to an existing placement [placementId] in the edit dialog.
     *
     * Fixes the bug where assigning a 7-digit code to a "БЕЗ КОДА" row created a duplicate entry
     * and left the old EAN-keyed row marked "не найден":
     * - When the canonical key `(productKey, cellCode, kind)` changes (manual code entered, or moved
     *   to another cell), tombstones the old row so sync deletes it everywhere.
     * - If an active row with the target key already exists, merges into it (summing qty).
     * - When a valid 6–8 digit code is entered for an EAN-backed row, updates the local `Product`
     *   cache to `FOUND` with that code and promotes any sibling "БЕЗ КОДА" rows with the same EAN.
     * - Leaves `productCode` empty when [newProductCode] is blank (never copies EAN into `productCode`).
     */
    suspend fun saveEditedPlacement(
        placementId: Long,
        newProductCode: String,
        newProductName: String,
        newCellCode: String,
        newQty: Int,
        newNote: String,
    ) {
        val cleanCode = newProductCode.filter(Char::isDigit)
        val cleanName = newProductName.trim()
        val cleanNote = newNote.trim()
        val safeQty = newQty.coerceAtLeast(1)
        val t = now()
        val dirty = mutableListOf<CellPlacement>()
        var promoteEan: String? = null
        app.db.withTransaction {
            val row = dao.cellPlacement(placementId) ?: return@withTransaction
            val normCell = if (row.notInCell) null else CellCodes.normalize(newCellCode)
            val newZone = if (row.notInCell) "" else (StorageZone.fromCellCode(normCell.orEmpty())?.name ?: StorageZone.WAREHOUSE.name)
            val newKey = cleanCode.ifBlank { row.ean.orEmpty().ifBlank { row.productKey } }
            val sameKey = newKey == row.productKey && normCell == row.cellCode

            if (!row.notInCell && normCell != null) {
                dao.upsertStorageCells(listOf(StorageCell(code = normCell, zone = newZone, createdAt = t)))
            }

            if (sameKey) {
                val updated = row.copy(
                    productCode = cleanCode,
                    productName = cleanName.ifBlank { row.productName },
                    zone = newZone,
                    qty = safeQty,
                    note = cleanNote,
                    updatedBy = author(),
                    updatedAt = t,
                    deleted = false,
                )
                dao.updateCellPlacement(updated)
                dirty += updated
            } else {
                val tomb = row.copy(deleted = true, updatedBy = author(), updatedAt = t)
                dao.updateCellPlacement(tomb)
                dirty += tomb

                val existing = dao.placementsForProduct(newKey).firstOrNull {
                    it.id != row.id && it.notInCell == row.notInCell && it.cellCode == normCell && it.kind == row.kind
                }
                if (existing != null) {
                    val merged = existing.copy(
                        productCode = cleanCode.ifBlank { existing.productCode },
                        ean = existing.ean ?: row.ean,
                        productName = existing.productName.ifBlank { cleanName.ifBlank { row.productName } },
                        zone = newZone,
                        qty = existing.qty + safeQty,
                        note = cleanNote.ifBlank { existing.note },
                        updatedBy = author(),
                        updatedAt = t,
                        deleted = false,
                    )
                    dao.updateCellPlacement(merged)
                    dirty += merged
                } else {
                    val replacement = row.copy(
                        id = 0,
                        productKey = newKey,
                        productCode = cleanCode,
                        productName = cleanName.ifBlank { row.productName },
                        cellCode = normCell,
                        zone = newZone,
                        qty = safeQty,
                        note = cleanNote,
                        updatedBy = author(),
                        updatedAt = t,
                        deleted = false,
                    )
                    val newId = dao.insertCellPlacement(replacement)
                    dirty += replacement.copy(id = newId)
                }
            }

            if (cleanCode.length in 6..8 && !row.ean.isNullOrBlank()) {
                val cached = dao.product(row.ean)
                if (cached == null || cached.status != LookupStatus.FOUND || cached.code.isNullOrBlank()) {
                    dao.upsertProduct(
                        (cached ?: Product(ean = row.ean, status = LookupStatus.FOUND)).copy(
                            status = LookupStatus.FOUND,
                            code = cleanCode,
                            name = cached?.name ?: cleanName.ifBlank { row.productName.ifBlank { null } },
                            updatedAt = t,
                        ),
                    )
                }
                promoteEan = row.ean
            }
        }
        dirty.forEach { CellsCloudSync.markDirty(it) }
        promoteEan?.let { ean ->
            promoteEanToProductCode(ean, cleanCode, cleanName.ifBlank { null })
        }
    }

    /** Refreshes `updatedAt` to confirm the placement count is still accurate without changing qty. */
    suspend fun confirmActual(placementId: Long) {
        val row = dao.cellPlacement(placementId) ?: return
        val updated = row.copy(updatedAt = now(), updatedBy = author())
        dao.updateCellPlacement(updated)
        CellsCloudSync.markDirty(updated)
    }
}
