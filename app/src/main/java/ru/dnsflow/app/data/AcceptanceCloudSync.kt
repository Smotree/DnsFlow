package ru.dnsflow.app.data

import android.util.Log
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
import java.net.URLEncoder
import java.util.UUID

/**
 * Background sync of truck acceptances ("Приёмка") to the same free Google Sheets + Apps Script
 * bridge used by "Ячейки" (`cellsBridgeUrl` / `cellsStoreKey`).
 *
 * Nearby Bluetooth stays the fast real-time channel while scanning; this sync mirrors acceptance
 * summaries and places to the shared Google Sheet so colleagues can track active & finished
 * acceptances (progress in 1C, problems, participants) from any phone or PC.
 */
object AcceptanceCloudSync {
    private const val TAG = "AcceptanceCloudSync"
    private const val SCAN_DEBOUNCE_MS = 10_000L
    private const val IMMEDIATE_DEBOUNCE_MS = 2_000L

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

    private val _remoteList = MutableStateFlow<List<AcceptanceSyncProtocol.RemoteAcceptance>>(emptyList())
    val remoteList: StateFlow<List<AcceptanceSyncProtocol.RemoteAcceptance>> = _remoteList

    /** In-memory cache of the latest place timestamp already uploaded per session UID. */
    private val lastUploadedPlaceAt = mutableMapOf<String, Long>()

    val isConfigured: Boolean
        get() = prefs.cellsBridgeUrl.isNotBlank()

    fun refreshPendingCount() {
        _status.value = _status.value.copy(
            lastOkAt = prefs.acceptancesLastSyncAt,
            pendingCount = prefs.dirtyAcceptanceUids.size,
        )
    }

    /** Queues [sessionId] for background upload to the shared Google Sheet. */
    fun markDirty(sessionId: Long, immediate: Boolean = false) {
        if (!isConfigured) return
        app.scope.launch {
            val s = ensureUid(sessionId) ?: return@launch
            prefs.dirtyAcceptanceUids = prefs.dirtyAcceptanceUids + s.uid
            refreshPendingCount()
            schedulePush(if (immediate) IMMEDIATE_DEBOUNCE_MS else SCAN_DEBOUNCE_MS)
        }
    }

    /** Marks a deleted acceptance in the shared sheet so colleagues no longer see it as active. */
    fun pushDelete(session: Session, activePlacesCount: Int) {
        if (!isConfigured || session.uid.isBlank() || activePlacesCount == 0) return
        app.scope.launch {
            runCatching {
                val body = AcceptanceSyncProtocol.buildUpsertAcceptanceJson(
                    deviceId = prefs.deviceId,
                    storeKey = prefs.cellsStoreKey.trim(),
                    session = session,
                    allActivePlaces = emptyList(),
                    placesToSend = emptyList(),
                    updatedBy = prefs.deviceName,
                    deleted = true,
                )
                withContext(Dispatchers.IO) { CellsCloudSync.httpPostJson(prefs.cellsBridgeUrl.trim(), body) }
            }.onFailure { Log.w(TAG, "delete sync failed", it) }
        }
    }

    private fun schedulePush(delayMs: Long) {
        if (!isConfigured) return
        pushJob?.cancel()
        pushJob = app.scope.launch {
            delay(delayMs)
            pushPending()
        }
    }

    /** Pushes all queued acceptances to Google Sheets. */
    suspend fun pushPending(): Result<Int> = mutex.withLock {
        val bridge = prefs.cellsBridgeUrl.trim()
        if (bridge.isBlank()) return@withLock Result.failure(IllegalStateException("База не настроена"))
        val dirtyUids = prefs.dirtyAcceptanceUids
        if (dirtyUids.isEmpty()) return@withLock Result.success(0)

        _status.value = _status.value.copy(syncing = true, lastError = null)
        return@withLock try {
            var uploaded = 0
            for (uid in dirtyUids) {
                val session = dao.sessionByUid(uid)
                if (session == null) {
                    prefs.dirtyAcceptanceUids = prefs.dirtyAcceptanceUids - uid
                    continue
                }
                val allPlaces = dao.placesWithDeleted(session.id)
                val activePlaces = allPlaces.filter { !it.deleted }
                val productsMap = dao.productsOnce().associateBy { it.ean }
                // Skip empty unopened/mistake sessions.
                if (activePlaces.isEmpty() && session.finishedAt == null && session.participants.isBlank()) {
                    prefs.dirtyAcceptanceUids = prefs.dirtyAcceptanceUids - uid
                    continue
                }
                val prevTs = lastUploadedPlaceAt[uid] ?: 0L
                val changed = if (prevTs == 0L) allPlaces else allPlaces.filter {
                    maxOf(it.updatedAt, it.scannedAt) >= prevTs || it.verified
                }
                val chunks = if (changed.isEmpty()) listOf(emptyList()) else changed.chunked(AcceptanceSyncProtocol.MAX_PLACES_PER_BATCH)
                for (chunk in chunks) {
                    val body = AcceptanceSyncProtocol.buildUpsertAcceptanceJson(
                        deviceId = prefs.deviceId,
                        storeKey = prefs.cellsStoreKey.trim(),
                        session = session,
                        allActivePlaces = activePlaces,
                        placesToSend = chunk,
                        updatedBy = prefs.deviceName,
                        products = productsMap,
                    )
                    val respText = withContext(Dispatchers.IO) { CellsCloudSync.httpPostJson(bridge, body) }
                    val resp = JSONObject(respText)
                    if (!resp.optBoolean("ok", false)) {
                        error(resp.optString("error", "server_error"))
                    }
                }
                val maxTs = allPlaces.maxOfOrNull { maxOf(it.updatedAt, it.scannedAt) } ?: System.currentTimeMillis()
                lastUploadedPlaceAt[uid] = maxTs
                prefs.dirtyAcceptanceUids = prefs.dirtyAcceptanceUids - uid
                uploaded++
            }
            val now = System.currentTimeMillis()
            prefs.acceptancesLastSyncAt = now
            _status.value = Status(syncing = false, lastOkAt = now, pendingCount = prefs.dirtyAcceptanceUids.size, lastError = null)
            Result.success(uploaded)
        } catch (e: Exception) {
            val msg = e.message ?: "Ошибка сети"
            Log.w(TAG, "acceptance push failed: $msg", e)
            _status.value = Status(
                syncing = false,
                lastOkAt = prefs.acceptancesLastSyncAt,
                pendingCount = prefs.dirtyAcceptanceUids.size,
                lastError = msg,
            )
            Result.failure(e)
        }
    }

    /** Uploads every non-empty local acceptance not yet pushed (handy on first setup). */
    suspend fun pushAllLocal(): Result<Int> {
        if (!isConfigured) return Result.failure(IllegalStateException("База не настроена"))
        val sessions = dao.allSessionsOnce()
        val uids = mutableSetOf<String>()
        for (s in sessions) {
            val ensured = if (s.uid.isBlank()) s.copy(uid = UUID.randomUUID().toString()).also { dao.updateSession(it) } else s
            if (dao.placesOnce(ensured.id).isNotEmpty()) {
                lastUploadedPlaceAt.remove(ensured.uid)
                uids += ensured.uid
            }
        }
        prefs.dirtyAcceptanceUids = prefs.dirtyAcceptanceUids + uids
        refreshPendingCount()
        return pushPending()
    }

    /** Fetches the list of all acceptances stored in the shared Google Sheet. */
    suspend fun fetchList(): Result<List<AcceptanceSyncProtocol.RemoteAcceptance>> {
        val bridge = prefs.cellsBridgeUrl.trim()
        if (bridge.isBlank()) return Result.failure(IllegalStateException("База не настроена"))
        _status.value = _status.value.copy(syncing = true, lastError = null)
        return try {
            val sep = if (bridge.contains('?')) "&" else "?"
            val keyParam = prefs.cellsStoreKey.trim().takeIf { it.isNotEmpty() }
                ?.let { "&key=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val text = withContext(Dispatchers.IO) { CellsCloudSync.httpGet("$bridge${sep}action=acceptances$keyParam") }
            val list = AcceptanceSyncProtocol.parseAcceptances(text)
                ?.filter { !it.deleted }
                ?.sortedByDescending { it.createdAt }
                ?: error("Обновите CellsCode.gs в Google Таблице (нет действия acceptances)")
            _remoteList.value = list
            val now = System.currentTimeMillis()
            prefs.acceptancesLastSyncAt = now
            _status.value = Status(syncing = false, lastOkAt = now, pendingCount = prefs.dirtyAcceptanceUids.size, lastError = null)
            Result.success(list)
        } catch (e: Exception) {
            val msg = e.message ?: "Ошибка сети"
            Log.w(TAG, "fetchList failed: $msg", e)
            _status.value = _status.value.copy(syncing = false, lastError = msg)
            Result.failure(e)
        }
    }

    /** Downloads one remote acceptance with all its places and merges it into the local DB. */
    suspend fun downloadToLocal(uid: String): Result<Long> {
        val bridge = prefs.cellsBridgeUrl.trim()
        if (bridge.isBlank()) return Result.failure(IllegalStateException("База не настроена"))
        return try {
            val sep = if (bridge.contains('?')) "&" else "?"
            val keyParam = prefs.cellsStoreKey.trim().takeIf { it.isNotEmpty() }
                ?.let { "&key=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val uidParam = "&uid=${URLEncoder.encode(uid, "UTF-8")}"
            val text = withContext(Dispatchers.IO) { CellsCloudSync.httpGet("$bridge${sep}action=acceptance_detail$uidParam$keyParam") }
            val detail = AcceptanceSyncProtocol.parseAcceptanceDetail(text) ?: error("Не удалось загрузить приёмку")
            val sum = detail.summary
            val existing = dao.sessionByUid(sum.uid)
            val sessionId = if (existing == null) {
                dao.insertSession(
                    Session(
                        title = sum.title,
                        createdAt = sum.createdAt,
                        finishedAt = sum.finishedAt,
                        uid = sum.uid,
                        splitParts = sum.splitParts,
                        participants = SessionParticipants.serialize(sum.participants),
                    )
                )
            } else {
                val mergedParts = SessionParticipants.merge(existing.participants, sum.participants)
                dao.updateSession(
                    existing.copy(
                        title = sum.title,
                        finishedAt = existing.finishedAt ?: sum.finishedAt,
                        participants = mergedParts,
                    )
                )
                existing.id
            }
            if (detail.places.isNotEmpty()) {
                Repo.applyRemote(sessionId, detail.places, renumber = true)
            }
            Result.success(sessionId)
        } catch (e: Exception) {
            Log.w(TAG, "downloadToLocal failed", e)
            Result.failure(e)
        }
    }

    private suspend fun ensureUid(sessionId: Long): Session? {
        val s = dao.session(sessionId) ?: return null
        if (s.uid.isNotBlank()) return s
        return s.copy(uid = UUID.randomUUID().toString()).also { dao.updateSession(it) }
    }

    /** Public URL an iPhone colleague can open/scan to join this exact acceptance via the shared Sheet. */
    fun iPhoneJoinUrl(uid: String): String =
        "https://smotree.github.io/DnsFlow/?join=${URLEncoder.encode(uid, "UTF-8")}"

    /** Extracts an acceptance UID from an iPhone/cloud join link (`...?join=<uid>`). */
    fun parseJoinUid(raw: String): String? {
        val trimmed = raw.trim()
        val match = Regex("""[?&]join=([^&#\s]+)""").find(trimmed) ?: return null
        return runCatching { java.net.URLDecoder.decode(match.groupValues[1], "UTF-8") }
            .getOrNull()
            ?.takeIf { it.length >= 8 }
    }

    /** Pulls remote edits (e.g. from iPhone users) for one open acceptance and merges them into Room. */
    suspend fun pullAndMergeSession(sessionId: Long): Result<Int> {
        val bridge = prefs.cellsBridgeUrl.trim()
        if (bridge.isBlank()) return Result.success(0)
        val local = dao.session(sessionId) ?: return Result.success(0)
        if (local.uid.isBlank()) return Result.success(0)
        return try {
            val sep = if (bridge.contains('?')) "&" else "?"
            val keyParam = prefs.cellsStoreKey.trim().takeIf { it.isNotEmpty() }
                ?.let { "&key=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val uidParam = "&uid=${URLEncoder.encode(local.uid, "UTF-8")}"
            val text = withContext(Dispatchers.IO) { CellsCloudSync.httpGet("$bridge${sep}action=acceptance_detail$uidParam$keyParam") }
            val detail = AcceptanceSyncProtocol.parseAcceptanceDetail(text) ?: return Result.success(0)
            val mergedParticipants = SessionParticipants.merge(local.participants, detail.summary.participants)
            if (mergedParticipants != local.participants) {
                dao.updateSession(local.copy(participants = mergedParticipants))
            }
            if (detail.places.isNotEmpty()) {
                val applied = Repo.applyRemote(sessionId, detail.places, renumber = true)
                return Result.success(applied.changed.size)
            }
            Result.success(0)
        } catch (e: Exception) {
            Log.w(TAG, "pullAndMergeSession failed", e)
            Result.failure(e)
        }
    }
}
