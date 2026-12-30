package ru.dnsflow.app.picker

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** Detected product currently open inside Веб-база (`com.dnsriteil.mobilewebsales`). */
data class DetectedProduct(
    val code: String,
    val name: String = "",
    /** `Остаток` shown on the product card (main stock), null if not visible. */
    val stock: Int? = null,
    /** `Резерв` shown on the product card, null if not visible. */
    val reserve: Int? = null,
    /** `Товаров на витрине` shown on the product card, null if not visible. */
    val display: Int? = null,
) {
    /** Total expected from the card alone (`остаток + резерв`). */
    val cardTotal: Int? get() = if (stock != null || reserve != null) (stock ?: 0) + (reserve ?: 0) else null
}

/** Shared in-process state for both the unified "Наборщик" panel and the "Где?" cells button. */
object PickerState {
    data class Snapshot(
        val items: List<PickEntry> = emptyList(),
        val cursor: Int = 0,
        val collecting: Boolean = false,
        val deleting: Boolean = false,
        val autoSearch: Boolean = true,
        val pickerOverlayVisible: Boolean = false,
        val wherePinned: Boolean = false,
        val whereDismissedForRun: Boolean = false,
        val wherePanelExpanded: Boolean = false,
        val mainActivityVisible: Boolean = false,
        val overlayScanActive: Boolean = false,
        val webSalesActive: Boolean = false,
        val detectedProduct: DetectedProduct? = null,
        val serviceConnected: Boolean = false,
        val status: String = "Готово",
    ) {
        val current: PickEntry? get() = items.getOrNull(cursor)
        val hasMore: Boolean get() = cursor < items.size
        val pendingCount: Int get() = items.count { it.status == PickStatus.PENDING }
        val doneCount: Int get() = items.count { it.status == PickStatus.DONE }
        val deferredCount: Int get() = items.count { it.status == PickStatus.DEFERRED }
    }

    const val WEBSALES_PACKAGE = "com.dnsriteil.mobilewebsales"

    private const val PREFS = "dns_picker"
    private const val KEY_ITEMS = "items"
    private const val KEY_CURSOR = "cursor"
    private const val KEY_AUTO_SEARCH = "auto_search"

    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = sp
        val items = loadItems(sp.getString(KEY_ITEMS, null))
        val cursor = sp.getInt(KEY_CURSOR, 0).coerceIn(0, items.size)
        val autoSearch = sp.getBoolean(KEY_AUTO_SEARCH, true)
        _state.update { it.copy(items = items, cursor = cursor, autoSearch = autoSearch) }
    }

    fun setServiceConnected(connected: Boolean) = _state.update {
        it.copy(
            serviceConnected = connected,
            webSalesActive = if (connected) it.webSalesActive else false,
            detectedProduct = if (connected) it.detectedProduct else null,
        )
    }

    fun setPickerOverlayVisible(visible: Boolean) = _state.update { it.copy(pickerOverlayVisible = visible) }
    fun setWherePinned(pinned: Boolean) = _state.update { it.copy(wherePinned = pinned) }
    fun setWhereDismissedForRun(dismissed: Boolean) = _state.update { it.copy(whereDismissedForRun = dismissed) }
    fun setWherePanelExpanded(expanded: Boolean) = _state.update { it.copy(wherePanelExpanded = expanded) }
    fun setMainActivityVisible(visible: Boolean) = _state.update { it.copy(mainActivityVisible = visible) }
    fun setOverlayScanActive(active: Boolean) = _state.update { it.copy(overlayScanActive = active) }
    fun setWebSalesActive(active: Boolean) = _state.update { it.copy(webSalesActive = active) }
    fun setDetectedProduct(product: DetectedProduct?) = _state.update { it.copy(detectedProduct = product) }

    fun setCollecting(collecting: Boolean, status: String? = null) = _state.update {
        it.copy(collecting = collecting, status = status ?: it.status)
    }

    fun setDeleting(deleting: Boolean, status: String? = null) = _state.update {
        it.copy(deleting = deleting, status = status ?: it.status)
    }

    /** Removes one `DONE` entry matching [code] (after confirmed deletion in Веб-база). */
    fun removeOneDoneByCode(code: String) {
        val list = _state.value.items.toMutableList()
        val idx = list.indexOfFirst { it.code == code && it.status == PickStatus.DONE }
        if (idx >= 0) {
            list.removeAt(idx)
            val nextCursor = _state.value.cursor.let { if (idx < it) it - 1 else it }.coerceIn(0, list.size)
            setItems(list, nextCursor)
        }
    }

    fun setStatus(status: String) = _state.update { it.copy(status = status) }

    fun setAutoSearch(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_AUTO_SEARCH, enabled)?.apply()
        _state.update { it.copy(autoSearch = enabled) }
    }

    fun setItems(items: List<PickEntry>, cursor: Int = _state.value.cursor.coerceIn(0, items.size), status: String? = null) {
        saveItems(items, cursor)
        _state.update { it.copy(items = items, cursor = cursor.coerceIn(0, items.size), status = status ?: it.status) }
    }

    fun setCursor(cursor: Int) {
        val clamped = cursor.coerceIn(0, _state.value.items.size)
        prefs?.edit()?.putInt(KEY_CURSOR, clamped)?.apply()
        _state.update { it.copy(cursor = clamped) }
    }

    /** Marks the current item `DONE` and jumps to the next `PENDING` item (or end when done). */
    fun markCurrentDoneAndAdvance(statusText: String? = null) {
        val st = _state.value
        if (st.cursor !in st.items.indices) return
        val next = st.items.toMutableList()
        next[st.cursor] = next[st.cursor].copy(status = PickStatus.DONE)
        val nextIdx = nextPendingIndex(next, st.cursor)
        setItems(next, cursor = nextIdx, status = statusText ?: st.status)
    }

    /** Marks the current item `DEFERRED` ("позже") and jumps to the next `PENDING` item. */
    fun deferCurrentAndAdvance() {
        val st = _state.value
        if (st.cursor !in st.items.indices) return
        val cur = st.items[st.cursor]
        val next = st.items.toMutableList()
        next[st.cursor] = cur.copy(status = PickStatus.DEFERRED)
        val nextIdx = nextPendingIndex(next, st.cursor)
        val defCount = next.count { it.status == PickStatus.DEFERRED }
        setItems(next, cursor = nextIdx, status = "Позже: ${cur.code} (отложено: $defCount)")
    }

    /** Jumps the cursor to the first `DEFERRED` item so the worker can retry them later. */
    fun focusFirstDeferred() {
        val idx = _state.value.items.indexOfFirst { it.status == PickStatus.DEFERRED }
        if (idx >= 0) {
            setCursor(idx)
            setStatus("Отложенные товары (${_state.value.deferredCount})")
        }
    }

    /** Updates one row's status (used on the PickerScreen list). */
    fun setItemStatus(index: Int, status: PickStatus) {
        val list = _state.value.items.toMutableList()
        if (index !in list.indices) return
        list[index] = list[index].copy(status = status)
        setItems(list, _state.value.cursor.coerceIn(0, list.size))
    }

    /** Removes all `DONE` items while keeping `PENDING` and `DEFERRED` items untouched. */
    fun clearFinished() {
        val kept = _state.value.items.filter { it.status != PickStatus.DONE }
        val defCount = kept.count { it.status == PickStatus.DEFERRED }
        val msg = if (defCount > 0) "Готовые убраны · отложено: $defCount" else "Готовые убраны"
        val firstPending = kept.indexOfFirst { it.status == PickStatus.PENDING }.let { if (it >= 0) it else 0 }
        setItems(kept, cursor = firstPending, status = msg)
    }

    private fun nextPendingIndex(list: List<PickEntry>, after: Int): Int {
        for (i in (after + 1) until list.size) {
            if (list[i].status == PickStatus.PENDING) return i
        }
        for (i in 0 until after.coerceAtMost(list.size)) {
            if (list[i].status == PickStatus.PENDING) return i
        }
        return list.size
    }

    fun clear() {
        saveItems(emptyList(), 0)
        _state.update { it.copy(items = emptyList(), cursor = 0, collecting = false, status = "Список очищен") }
    }

    fun removeAt(index: Int) {
        val list = _state.value.items.toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        val nextCursor = _state.value.cursor.let { if (index < it) it - 1 else it }.coerceIn(0, list.size)
        setItems(list, nextCursor)
    }

    private fun saveItems(items: List<PickEntry>, cursor: Int) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("c", it.code).put("n", it.name).put("s", it.status.name))
        }
        prefs?.edit()?.putString(KEY_ITEMS, arr.toString())?.putInt(KEY_CURSOR, cursor)?.apply()
    }

    private fun loadItems(json: String?): List<PickEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val status = runCatching { PickStatus.valueOf(o.optString("s", "PENDING")) }
                    .getOrDefault(PickStatus.PENDING)
                PickEntry(o.getString("c"), o.optString("n"), status)
            }
        }.getOrDefault(emptyList())
    }
}
