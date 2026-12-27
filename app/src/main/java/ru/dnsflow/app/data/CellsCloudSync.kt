package ru.dnsflow.app.data

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.dnsflow.app.App
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Offline-first sync client for the free Google Sheets + Apps Script "Ячейки" database.
 *
 * - Writes are recorded immediately in Room and queued by canonical `remoteKey` in `Prefs`.
 * - A debounced background batch push sends all dirty rows in a single `upsert_batch` POST.
 * - Reads pull directly from `cellsBridgeUrl?action=snapshot` (~1–2 s fresh), falling back to
 *   an optional GitHub raw `cells_snapshot.json` mirror if Apps Script is unreachable.
 */
object CellsCloudSync {
    private const val TAG = "CellsCloudSync"
    private const val PUSH_DEBOUNCE_MS = 2500L
    private const val MIN_BG_PULL_INTERVAL_MS = 45_000L

    data class Status(
        val syncing: Boolean = false,
        val lastOkAt: Long = 0L,
        val pendingCount: Int = 0,
        val lastError: String? = null,
    )

    private val app get() = App.instance
    private val prefs get() = app.prefs
    private val dao get() = app.dao

    private val mutex = Mutex()
    private var pushJob: Job? = null

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    val isConfigured: Boolean
        get() = prefs.cellsBridgeUrl.isNotBlank() || prefs.cellsSnapshotUrl.isNotBlank()

    fun refreshPendingCount() {
        _status.value = _status.value.copy(
            lastOkAt = prefs.cellsLastSyncAt,
            pendingCount = prefs.cellsDirtyKeys.size,
        )
    }

    /** Marks [placement] as modified locally and schedules a debounced batch upload. */
    fun markDirty(placement: CellPlacement) {
        val key = CellsSyncProtocol.remoteKeyOf(placement)
        prefs.cellsDirtyKeys = prefs.cellsDirtyKeys + key
        refreshPendingCount()
        if (prefs.cellsBridgeUrl.isBlank()) return
        pushJob?.cancel()
        pushJob = app.scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            syncNow(forcePull = false)
        }
    }

    /** Marks a catalog cell (from printing labels) as needing upload on next sync. */
    fun schedulePush() {
        if (prefs.cellsBridgeUrl.isBlank()) return
        pushJob?.cancel()
        pushJob = app.scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            syncNow(forcePull = false)
        }
    }

    /** Lightweight background pull (used by "Где?" overlay & opening "Ячейки"). */
    fun pullInBackgroundIfStale() {
        if (!isConfigured) return
        val age = System.currentTimeMillis() - prefs.cellsLastSyncAt
        if (age < MIN_BG_PULL_INTERVAL_MS && prefs.cellsDirtyKeys.isEmpty()) return
        app.scope.launch { syncNow(forcePull = true) }
    }

    /** Pushes all queued local edits, then pulls and merges the shared snapshot. */
    suspend fun syncNow(forcePull: Boolean = true): Result<String> = mutex.withLock {
        val bridge = prefs.cellsBridgeUrl.trim()
        val mirror = prefs.cellsSnapshotUrl.trim()
        if (bridge.isBlank() && mirror.isBlank()) {
            return@withLock Result.failure(IllegalStateException("База не настроена"))
        }
        _status.value = _status.value.copy(syncing = true, lastError = null)
        return@withLock try {
            var pushed = 0
            var pulled = 0

            // 1) Push pending local changes first (so newer edits aren't missed).
            val dirtyKeys = prefs.cellsDirtyKeys
            if (bridge.isNotBlank() && dirtyKeys.isNotEmpty()) {
                val allLocal = dao.allCellPlacementsWithDeleted()
                val toPush = allLocal.filter { CellsSyncProtocol.remoteKeyOf(it) in dirtyKeys }
                val allCells = dao.storageCellsOnce()
                if (toPush.isNotEmpty()) {
                    val body = CellsSyncProtocol.buildUpsertBatchJson(
                        deviceId = prefs.deviceId,
                        storeKey = prefs.cellsStoreKey.trim(),
                        cells = allCells,
                        placements = toPush,
                    )
                    val respText = withContext(Dispatchers.IO) { httpPostJson(bridge, body) }
                    val resp = JSONObject(respText)
                    if (!resp.optBoolean("ok", false)) {
                        error(plainError(resp.optString("error", "server_error")))
                    }
                    // Only clear the keys we actually pushed (new scans during upload remain dirty).
                    val pushedKeys = toPush.map { CellsSyncProtocol.remoteKeyOf(it) }.toSet()
                    prefs.cellsDirtyKeys = prefs.cellsDirtyKeys - pushedKeys
                    pushed = toPush.size
                } else {
                    prefs.cellsDirtyKeys = emptySet()
                }
            }

            // 2) Pull shared snapshot (direct Apps Script first for ~1–2 s freshness; GitHub mirror fallback).
            if (forcePull) {
                val snapJson = withContext(Dispatchers.IO) {
                    var result: String? = null
                    if (bridge.isNotBlank()) {
                        result = runCatching {
                            val sep = if (bridge.contains('?')) "&" else "?"
                            val keyParam = prefs.cellsStoreKey.trim().takeIf { it.isNotEmpty() }
                                ?.let { "&key=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
                            httpGet("$bridge${sep}action=snapshot$keyParam")
                        }.onFailure { Log.w(TAG, "bridge pull failed, trying mirror", it) }.getOrNull()
                    }
                    if (result == null && mirror.isNotBlank()) {
                        result = httpGet(mirror)
                    }
                    result ?: error("Не удалось подключиться к базе")
                }

                // Check for bridge-level auth error
                val maybeErr = runCatching { JSONObject(snapJson) }.getOrNull()
                if (maybeErr != null && maybeErr.has("ok") && !maybeErr.optBoolean("ok", true)) {
                    error(plainError(maybeErr.optString("error", "server_error")))
                }

                val snap = CellsSyncProtocol.parseSnapshot(snapJson) ?: error("Неверный формат ответа от базы")
                val localRows = dao.allCellPlacementsWithDeleted()
                val toApply = CellsSyncProtocol.planMerge(localRows, snap.placements)
                app.db.withTransaction {
                    if (snap.cells.isNotEmpty()) dao.upsertStorageCells(snap.cells)
                    for (row in toApply) {
                        if (row.id == 0L) dao.insertCellPlacement(row)
                        else dao.updateCellPlacement(row)
                    }
                }
                pulled = toApply.size

                // First connect to a fresh/empty Google Sheet: push existing local shelves automatically.
                val localActive = localRows.filter { !it.deleted }
                if (bridge.isNotBlank() && snap.placements.isEmpty() && localActive.isNotEmpty() && pushed == 0) {
                    val allCells = dao.storageCellsOnce()
                    val body = CellsSyncProtocol.buildUpsertBatchJson(
                        deviceId = prefs.deviceId,
                        storeKey = prefs.cellsStoreKey.trim(),
                        cells = allCells,
                        placements = localActive,
                    )
                    val respText = withContext(Dispatchers.IO) { httpPostJson(bridge, body) }
                    val resp = JSONObject(respText)
                    if (resp.optBoolean("ok", false)) {
                        pushed = localActive.size
                    }
                }
            }

            val now = System.currentTimeMillis()
            prefs.cellsLastSyncAt = now
            _status.value = Status(syncing = false, lastOkAt = now, pendingCount = prefs.cellsDirtyKeys.size, lastError = null)
            Result.success("Отправлено: $pushed · обновлено: $pulled")
        } catch (e: Exception) {
            val msg = e.message ?: "Ошибка сети"
            Log.w(TAG, "sync failed: $msg", e)
            _status.value = Status(
                syncing = false,
                lastOkAt = prefs.cellsLastSyncAt,
                pendingCount = prefs.cellsDirtyKeys.size,
                lastError = msg,
            )
            Result.failure(e)
        }
    }

    private fun plainError(code: String): String = when (code) {
        "invalid_key" -> "Неверный ключ магазина (STORE_KEY)"
        "rate_limited" -> "Слишком частые запросы — повторите через секунду"
        "missing_device_id" -> "Не передан ID устройства"
        else -> "Ошибка базы: $code"
    }

    internal fun httpGet(url: String): String {
        var current = url
        repeat(4) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect без Location")
                    current = URL(URL(current), loc).toString()
                } else {
                    if (code !in 200..299) error("HTTP $code")
                    return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Слишком много перенаправлений")
    }

    /** Sends JSON POST and properly follows Google Apps Script's 302 redirect via GET. */
    internal fun httpPostJson(url: String, jsonBody: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 25_000
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: error("Redirect без Location")
                val target = URL(URL(url), loc).toString()
                return httpGet(target)
            }
            if (code !in 200..299) error("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
