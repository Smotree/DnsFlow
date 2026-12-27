package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.CellKind
import ru.dnsflow.app.data.CellPlacement
import ru.dnsflow.app.data.CellsSyncProtocol
import ru.dnsflow.app.data.StorageCell
import ru.dnsflow.app.data.StorageZone

class CellsSyncProtocolTest {
    private fun row(
        id: Long = 1,
        productKey: String = "5665985",
        cellCode: String? = "S-A1-01",
        kind: String = CellKind.PRODUCT.name,
        qty: Int = 1,
        notInCell: Boolean = false,
        updatedAt: Long = 100L,
        deleted: Boolean = false,
    ) = CellPlacement(
        id = id,
        productKey = productKey,
        productCode = productKey,
        ean = "4600000000001",
        productName = "Мультиварка",
        cellCode = cellCode,
        zone = if (notInCell) "" else StorageZone.WAREHOUSE.name,
        kind = kind,
        qty = qty,
        notInCell = notInCell,
        updatedBy = "Test",
        updatedAt = updatedAt,
        deleted = deleted,
    )

    @Test
    fun buildsStableRemoteKeyAcrossDevices() {
        assertEquals("5665985|S-A1-01|PRODUCT", CellsSyncProtocol.remoteKeyOf(row(id = 1)))
        assertEquals("5665985|S-A1-01|PRODUCT", CellsSyncProtocol.remoteKeyOf(row(id = 999)))
        assertEquals("5665985|NOT_IN_CELL|PRODUCT", CellsSyncProtocol.remoteKeyOf(row(cellCode = null, notInCell = true)))
    }

    @Test
    fun mergesLastWriteWinsAndRespectsTombstones() {
        val localOlder = row(id = 10, qty = 1, updatedAt = 100L)
        val localNewer = row(id = 11, productKey = "9328164", qty = 3, updatedAt = 500L)
        val localToDelete = row(id = 12, productKey = "5434972", qty = 1, updatedAt = 100L)

        val remote = listOf(
            CellsSyncProtocol.toRemote(row(id = 0, qty = 2, updatedAt = 200L)),
            CellsSyncProtocol.toRemote(row(id = 0, productKey = "9328164", qty = 1, updatedAt = 300L)),
            CellsSyncProtocol.toRemote(row(id = 0, productKey = "5434972", qty = 1, updatedAt = 250L, deleted = true)),
            CellsSyncProtocol.toRemote(row(id = 0, productKey = "9259492", qty = 1, updatedAt = 400L)),
            CellsSyncProtocol.toRemote(row(id = 0, productKey = "1111111", qty = 1, updatedAt = 400L, deleted = true)),
        )

        val applied = CellsSyncProtocol.planMerge(listOf(localOlder, localNewer, localToDelete), remote)
        assertEquals(3, applied.size)

        val updated = applied.first { it.productKey == "5665985" }
        assertEquals(10L, updated.id)
        assertEquals(2, updated.qty)

        val deleted = applied.first { it.productKey == "5434972" }
        assertEquals(12L, deleted.id)
        assertTrue(deleted.deleted)

        val inserted = applied.first { it.productKey == "9259492" }
        assertEquals(0L, inserted.id)
    }

    @Test
    fun roundTripsSnapshotJson() {
        val batch = CellsSyncProtocol.buildUpsertBatchJson(
            deviceId = "dev-1",
            storeKey = "secret",
            cells = listOf(StorageCell("S-A1-01", StorageZone.WAREHOUSE.name, "Полка", 123L)),
            placements = listOf(row(qty = 4, updatedAt = 999L)),
        )
        assertTrue(batch.contains("\"action\":\"upsert_batch\""))
        assertTrue(batch.contains("\"storeKey\":\"secret\""))

        val snapJson = """
            {
              "ok": true,
              "format": "dnsflow-cells-v1",
              "exportedAt": 1000,
              "cells": [{"code": "S-A1-01", "zone": "WAREHOUSE", "label": "Полка", "createdAt": 123}],
              "placements": [{
                "remoteKey": "5665985|S-A1-01|PRODUCT",
                "productKey": "5665985",
                "productCode": "5665985",
                "ean": null,
                "productName": "Мультиварка",
                "cellCode": "S-A1-01",
                "zone": "WAREHOUSE",
                "kind": "PRODUCT",
                "qty": 4,
                "notInCell": false,
                "note": "верх",
                "updatedBy": "Phone",
                "updatedAt": 999,
                "deleted": false
              }]
            }
        """.trimIndent()
        val snap = CellsSyncProtocol.parseSnapshot(snapJson)
        assertNotNull(snap)
        assertEquals(1, snap!!.cells.size)
        assertEquals(1, snap.placements.size)
        assertEquals(4, snap.placements[0].qty)
        assertEquals("верх", snap.placements[0].note)
    }
}
