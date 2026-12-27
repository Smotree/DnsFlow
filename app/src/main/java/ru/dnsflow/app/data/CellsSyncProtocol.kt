package ru.dnsflow.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin protocol & Last-Write-Wins merge logic for syncing "Ячейки" with the free
 * Google Sheets + Apps Script bridge (and optional GitHub raw snapshot mirror).
 */
object CellsSyncProtocol {
    const val FORMAT = "dnsflow-cells-v1"
    const val NOT_IN_CELL_KEY = "NOT_IN_CELL"

    data class Snapshot(
        val exportedAt: Long,
        val cells: List<StorageCell>,
        val placements: List<RemotePlacement>,
    )

    data class RemotePlacement(
        val remoteKey: String,
        val productKey: String,
        val productCode: String,
        val ean: String?,
        val productName: String,
        val cellCode: String?,
        val zone: String,
        val kind: String,
        val qty: Int,
        val notInCell: Boolean,
        val note: String,
        val updatedBy: String,
        val updatedAt: Long,
        val deleted: Boolean,
    )

    /**
     * Canonical cross-device identifier for one placement row.
     * Avoids Room auto-increment `id` collisions across different phones.
     */
    fun remoteKeyOf(p: CellPlacement): String {
        val loc = if (p.notInCell) NOT_IN_CELL_KEY else (p.cellCode.orEmpty().trim().uppercase())
        val prod = p.productKey.ifBlank { p.productCode.ifBlank { p.ean.orEmpty() } }.trim()
        return "$prod|$loc|${p.kind}"
    }

    fun toRemote(p: CellPlacement): RemotePlacement = RemotePlacement(
        remoteKey = remoteKeyOf(p),
        productKey = p.productKey,
        productCode = p.productCode,
        ean = p.ean,
        productName = p.productName,
        cellCode = p.cellCode,
        zone = p.zone,
        kind = p.kind,
        qty = p.qty.coerceAtLeast(1),
        notInCell = p.notInCell,
        note = p.note,
        updatedBy = p.updatedBy,
        updatedAt = p.updatedAt,
        deleted = p.deleted,
    )

    fun buildUpsertBatchJson(
        deviceId: String,
        storeKey: String,
        cells: List<StorageCell>,
        placements: List<CellPlacement>,
    ): String {
        val root = JSONObject()
            .put("action", "upsert_batch")
            .put("deviceId", deviceId)
        if (storeKey.isNotBlank()) root.put("storeKey", storeKey)

        val cArr = JSONArray()
        cells.forEach { c ->
            cArr.put(
                JSONObject()
                    .put("code", c.code)
                    .put("zone", c.zone)
                    .put("label", c.label)
                    .put("createdAt", c.createdAt)
            )
        }
        root.put("cells", cArr)

        val pArr = JSONArray()
        placements.forEach { p ->
            val r = toRemote(p)
            pArr.put(
                JSONObject()
                    .put("remoteKey", r.remoteKey)
                    .put("productKey", r.productKey)
                    .put("productCode", r.productCode)
                    .put("ean", r.ean ?: JSONObject.NULL)
                    .put("productName", r.productName)
                    .put("cellCode", r.cellCode ?: JSONObject.NULL)
                    .put("zone", r.zone)
                    .put("kind", r.kind)
                    .put("qty", r.qty)
                    .put("notInCell", r.notInCell)
                    .put("note", r.note)
                    .put("updatedBy", r.updatedBy)
                    .put("updatedAt", r.updatedAt)
                    .put("deleted", r.deleted)
            )
        }
        root.put("placements", pArr)
        return root.toString()
    }

    fun parseSnapshot(json: String): Snapshot? = runCatching {
        val root = JSONObject(json)
        if (root.optString("format") != FORMAT) return null
        val cells = mutableListOf<StorageCell>()
        val cArr = root.optJSONArray("cells")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val o = cArr.getJSONObject(i)
                val code = o.optString("code").trim()
                if (code.isEmpty()) continue
                cells += StorageCell(
                    code = code,
                    zone = o.optString("zone", StorageZone.WAREHOUSE.name),
                    label = o.optString("label"),
                    createdAt = o.optLong("createdAt"),
                )
            }
        }
        val placements = mutableListOf<RemotePlacement>()
        val pArr = root.optJSONArray("placements")
        if (pArr != null) {
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                val rk = o.optString("remoteKey").trim()
                if (rk.isEmpty()) continue
                val eanRaw = if (o.isNull("ean")) null else o.optString("ean").takeIf { it.isNotBlank() }
                val cellRaw = if (o.isNull("cellCode")) null else o.optString("cellCode").takeIf { it.isNotBlank() }
                placements += RemotePlacement(
                    remoteKey = rk,
                    productKey = o.optString("productKey"),
                    productCode = o.optString("productCode"),
                    ean = eanRaw,
                    productName = o.optString("productName"),
                    cellCode = cellRaw,
                    zone = o.optString("zone"),
                    kind = o.optString("kind", CellKind.PRODUCT.name),
                    qty = o.optInt("qty", 1).coerceAtLeast(1),
                    notInCell = o.optBoolean("notInCell", false),
                    note = o.optString("note"),
                    updatedBy = o.optString("updatedBy"),
                    updatedAt = o.optLong("updatedAt"),
                    deleted = o.optBoolean("deleted", false),
                )
            }
        }
        Snapshot(
            exportedAt = root.optLong("exportedAt"),
            cells = cells,
            placements = placements,
        )
    }.getOrNull()

    /**
     * Merges [remote] rows onto [local] rows using Last-Write-Wins by `updatedAt`.
     * Returns only the rows that should be inserted (`id == 0`) or updated (`id == local.id`).
     */
    fun planMerge(local: List<CellPlacement>, remote: List<RemotePlacement>): List<CellPlacement> {
        val byKey = local.associateBy { remoteKeyOf(it) }
        val toApply = mutableListOf<CellPlacement>()
        for (r in remote) {
            val cur = byKey[r.remoteKey]
            if (cur == null) {
                if (!r.deleted) {
                    toApply += CellPlacement(
                        id = 0,
                        productKey = r.productKey,
                        productCode = r.productCode,
                        ean = r.ean,
                        productName = r.productName,
                        cellCode = r.cellCode,
                        zone = r.zone,
                        kind = r.kind,
                        qty = r.qty.coerceAtLeast(1),
                        notInCell = r.notInCell,
                        note = r.note,
                        updatedBy = r.updatedBy,
                        updatedAt = r.updatedAt,
                        deleted = false,
                    )
                }
            } else if (r.updatedAt > cur.updatedAt) {
                toApply += cur.copy(
                    productKey = r.productKey,
                    productCode = r.productCode,
                    ean = r.ean,
                    productName = r.productName,
                    cellCode = r.cellCode,
                    zone = r.zone,
                    kind = r.kind,
                    qty = r.qty.coerceAtLeast(1),
                    notInCell = r.notInCell,
                    note = r.note,
                    updatedBy = r.updatedBy,
                    updatedAt = r.updatedAt,
                    deleted = r.deleted,
                )
            }
        }
        return toApply
    }
}
