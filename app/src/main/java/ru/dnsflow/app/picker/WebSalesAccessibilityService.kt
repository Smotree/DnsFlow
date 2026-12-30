package ru.dnsflow.app.picker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import ru.dnsflow.app.App
import ru.dnsflow.app.data.AppModule
import ru.dnsflow.app.export.Export
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single unified AccessibilityService powering both Веб-база integrations:
 * 1) "Наборщик" — auto-scrolls/reads "Список для набора" and enters codes into search.
 * 2) "Ячейки" ("Где?") — watches `com.dnsriteil.mobilewebsales` and automatically shows the
 *    compact floating "Где?" button when a single product card is open on screen.
 */
class WebSalesAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var collecting = false
    private var collectGen = 0
    private var stalledCount = 0
    private var lastDetectMs = 0L
    private var collectBuffer: List<PickEntry> = emptyList()
    private var collectExpectedTotal = 0
    private var deferredSnapshot: List<PickEntry> = emptyList()
    // Auto-delete queue for removing picked (DONE) items straight from Веб-база "Набор с приема"
    private var deleting = false
    private var deleteGen = 0
    private var deleteQueue: MutableList<String> = mutableListOf()
    private var deleteTotal = 0
    private var deleteDone = 0
    private var activeDeleteCode: String? = null
    private var activeDeleteAttempts = 0
    private var deleteScrollStalls = 0
    private var deleteScrollResetDone = false

    private val detectRunnable = Runnable { inspectCurrentWindow() }
    private val checkForegroundRunnable = Runnable { verifyWebSalesForeground() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        PickerState.init(this)
        PickerState.setServiceConnected(true)
        PickerState.setStatus("Готово к работе")
        val active = isWebSalesStillVisible()
        PickerState.setWebSalesActive(active)
        WhereOverlayService.sync(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || collecting || deleting) return
        val pkg = event.packageName?.toString() ?: return
        // Keep the product and button steady while the user reads the "Где?" panel or scans a cell QR.
        val st = PickerState.state.value
        if (st.wherePanelExpanded || st.overlayScanActive) return
        if (pkg == packageName) {
            if (st.mainActivityVisible) {
                handler.removeCallbacks(detectRunnable)
                handler.removeCallbacks(checkForegroundRunnable)
                hideWhereOverlay()
            } else if (st.webSalesActive || st.detectedProduct != null) {
                handler.removeCallbacks(checkForegroundRunnable)
                handler.postDelayed(checkForegroundRunnable, FOREGROUND_CHECK_DELAY_MS)
            }
            return
        }
        if (pkg != PickerState.WEBSALES_PACKAGE) {
            if (!isSystemNoisePackage(pkg) && (st.webSalesActive || st.detectedProduct != null)) {
                handler.removeCallbacks(checkForegroundRunnable)
                handler.postDelayed(checkForegroundRunnable, FOREGROUND_CHECK_DELAY_MS)
            }
            return
        }
        if (st.mainActivityVisible) return
        handler.removeCallbacks(checkForegroundRunnable)
        if (!st.webSalesActive) {
            PickerState.setWebSalesActive(true)
            WhereOverlayService.sync(this)
        }
        val now = System.currentTimeMillis()
        val delay = if (now - lastDetectMs > DETECT_DEBOUNCE_MS) 80L else DETECT_DEBOUNCE_MS
        handler.removeCallbacks(detectRunnable)
        handler.postDelayed(detectRunnable, delay)
    }

    private fun verifyWebSalesForeground() {
        val st = PickerState.state.value
        if (st.wherePanelExpanded || st.overlayScanActive) return
        if (!isWebSalesStillVisible()) {
            handler.removeCallbacks(detectRunnable)
            hideWhereOverlay()
        }
    }

    private fun hideWhereOverlay() {
        val st = PickerState.state.value
        if (st.webSalesActive || st.detectedProduct != null) {
            PickerState.setWebSalesActive(false)
            PickerState.setDetectedProduct(null)
            WhereOverlayService.sync(this)
        }
    }

    /** True when Веб-база is currently the active application window (handles split-screen & system toasts). */
    private fun isWebSalesStillVisible(): Boolean = runCatching {
        val st = PickerState.state.value
        if (st.mainActivityVisible) return@runCatching false
        val activePkg = rootInActiveWindow?.packageName?.toString()
        if (activePkg != null && !isSystemNoisePackage(activePkg)) {
            if (activePkg == PickerState.WEBSALES_PACKAGE) return@runCatching true
            if (activePkg == packageName && st.overlayScanActive) return@runCatching true
            return@runCatching false
        }
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        if (appWindows.isNotEmpty()) {
            appWindows.any { w -> w.root?.packageName?.toString() == PickerState.WEBSALES_PACKAGE }
        } else {
            false
        }
    }.getOrDefault(false)

    private fun isSystemNoisePackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        return low == "com.android.systemui" ||
            low.contains("screenshot") ||
            low.contains("inputmethod") ||
            low.contains("keyboard") ||
            low.contains("honeyboard") ||
            low.contains("gboard") ||
            low.contains("miui.core") ||
            low.contains("miui.global") ||
            low.contains("securitycenter")
    }

    private fun inspectCurrentWindow() {
        lastDetectMs = System.currentTimeMillis()
        // Never overwrite or clear the product while the user is actively reading/tapping the panel.
        if (PickerState.state.value.wherePanelExpanded || PickerState.state.value.mainActivityVisible) return
        val app = App.instance
        val whereEnabled = app.prefs.overlayWhereEnabled && AppModule.CELLS in app.prefs.enabledModules
        if (!whereEnabled) {
            if (PickerState.state.value.detectedProduct != null) {
                PickerState.setDetectedProduct(null)
                WhereOverlayService.sync(this)
            }
            return
        }
        val root = windows
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() == PickerState.WEBSALES_PACKAGE }
            ?.root
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == PickerState.WEBSALES_PACKAGE }
            ?: return
        val labels = collectLabels(root, MAX_SCAN_NODES)
        val detected = ProductCardDetector.detect(labels)
        val current = PickerState.state.value.detectedProduct
        val next = when {
            detected != null -> detected
            // Keep the current product while the user scrolls down its card past the code line.
            current != null && ProductCardDetector.looksLikeProductCard(labels) -> current
            else -> null
        }
        if (next != current) {
            PickerState.setDetectedProduct(next)
            WhereOverlayService.sync(this)
        }
    }

    private fun collectLabels(root: AccessibilityNodeInfo, limit: Int): List<String> {
        val out = ArrayList<String>(64)
        var seen = 0
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || seen >= limit) return
            seen++
            if (node.packageName?.toString() == packageName) return
            val desc = node.contentDescription?.toString()?.trim()
            val text = node.text?.toString()?.trim()
            if (!desc.isNullOrEmpty()) out += desc
            if (!text.isNullOrEmpty() && text != desc) out += text
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return out
    }

    override fun onInterrupt() {
        stopCollecting("Пауза")
        stopDeleting("Пауза")
    }

    override fun onDestroy() {
        stopCollecting()
        stopDeleting()
        handler.removeCallbacks(detectRunnable)
        handler.removeCallbacks(checkForegroundRunnable)
        if (instance === this) instance = null
        PickerState.setServiceConnected(false)
        super.onDestroy()
    }

    // ---- Наборщик: auto-scroll list collector ----

    private fun scheduleCollectStep(gen: Int, delayMs: Long) {
        handler.postDelayed({
            if (!collecting || gen != collectGen) return@postDelayed
            runCollectStep(gen)
        }, delayMs)
    }

    private fun runCollectStep(gen: Int) {
        if (!collecting || gen != collectGen) return
        val root = findWebSalesRoot() ?: rootInActiveWindow
        if (root == null) {
            PickerState.setStatus("Откройте «Набор с приема»")
            scheduleCollectStep(gen, RETRY_NO_ROOT_MS)
            return
        }
        val collTotal = findCollectionRowCount(root)
        if (collTotal > collectExpectedTotal) collectExpectedTotal = collTotal
        val visible = readVisibleItems(root)
        val merged = ListStitcher.stitch(collectBuffer, visible)
        if (merged.size != collectBuffer.size) {
            collectBuffer = merged
            val combined = ListStitcher.mergeWithDeferred(deferredSnapshot, collectBuffer)
            val keptDef = combined.count { it.status == PickStatus.DEFERRED }
            val prog = if (collectExpectedTotal > 0) "${collectBuffer.size}/$collectExpectedTotal" else "${collectBuffer.size}"
            val tail = if (keptDef > 0) " (+⏳$keptDef)" else ""
            PickerState.setItems(combined, cursor = 0, status = "Собрано: $prog$tail")
            stalledCount = 0
        } else {
            stalledCount++
        }
        if (collectExpectedTotal > 0 && collectBuffer.size >= collectExpectedTotal) {
            val keptDef = PickerState.state.value.deferredCount
            val tail = if (keptDef > 0) " · отложено: $keptDef" else ""
            stopCollecting("Готово: ${collectBuffer.size}/$collectExpectedTotal$tail")
            return
        }
        if (stalledCount >= MAX_STALLED_SCROLLS) {
            val keptDef = PickerState.state.value.deferredCount
            val tail = if (keptDef > 0) " · отложено: $keptDef" else ""
            stopCollecting("Готово: собрано ${collectBuffer.size}$tail")
            return
        }
        // Prefer native ScrollView ACTION_SCROLL_FORWARD (confirmed in Flutter dump) — faster & cleaner!
        val scrollable = findBestScrollable(root)
        if (scrollable != null && scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            scheduleCollectStep(gen, FAST_SCROLL_SETTLE_MS)
            return
        }
        if (!scrollListSmoothly(root, gen)) {
            stalledCount++
            scheduleCollectStep(gen, SETTLE_AFTER_GESTURE_MS)
        }
    }

    private fun findCollectionRowCount(root: AccessibilityNodeInfo): Int {
        var max = 0
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || node.packageName?.toString() == packageName) return
            val rc = node.collectionInfo?.rowCount ?: 0
            if (rc > max) max = rc
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return max
    }

    fun startCollecting() {
        stopDeleting()
        PickerState.init(this)
        collectGen++
        val gen = collectGen
        collecting = true
        stalledCount = 0
        collectExpectedTotal = 0
        // Keep deferred items safely across re-scans so items waiting on stock are never lost.
        deferredSnapshot = PickerState.state.value.items.filter { it.status == PickStatus.DEFERRED }
        collectBuffer = emptyList()
        PickerState.setCollecting(true, "Сканирую список…")
        handler.removeCallbacksAndMessages(null)
        scheduleCollectStep(gen, 150L)
    }

    // ---- Наборщик: auto-delete picked (DONE) items from "Набор с приема" ----

    fun startDeletingDone() {
        stopCollecting()
        PickerState.init(this)
        val targets = PickerState.state.value.items
            .filter { it.status == PickStatus.DONE }
            .map { it.code }
        if (targets.isEmpty()) {
            PickerState.setStatus("Нет набранных позиций для удаления")
            return
        }
        deleteGen++
        val gen = deleteGen
        deleting = true
        deleteQueue = targets.toMutableList()
        deleteTotal = targets.size
        deleteDone = 0
        activeDeleteCode = null
        activeDeleteAttempts = 0
        deleteScrollStalls = 0
        deleteScrollResetDone = false
        PickerState.setDeleting(true, "Удаляю 0/$deleteTotal…")
        handler.removeCallbacksAndMessages(null)
        scheduleDeleteStep(gen, 150L)
    }

    fun stopDeleting(status: String? = null) {
        if (!deleting && status == null) return
        deleting = false
        deleteGen++
        activeDeleteCode = null
        activeDeleteAttempts = 0
        handler.removeCallbacksAndMessages(null)
        val msg = status ?: "Остановлено (удалено $deleteDone/$deleteTotal)"
        PickerState.setDeleting(false, msg)
    }

    private fun scheduleDeleteStep(gen: Int, delayMs: Long) {
        handler.postDelayed({
            if (!deleting || gen != deleteGen) return@postDelayed
            runDeleteStep(gen)
        }, delayMs)
    }

    private fun runDeleteStep(gen: Int) {
        if (!deleting || gen != deleteGen) return
        val root = findWebSalesRoot() ?: rootInActiveWindow
        if (root == null) {
            PickerState.setStatus("Откройте «Набор с приема»")
            scheduleDeleteStep(gen, RETRY_NO_ROOT_MS)
            return
        }

        // 1. If confirmation dialog ("Удалить товар <code> из списка?") is open — verify exact code!
        val dialog = findDeleteConfirmDialog(root)
        if (dialog != null) {
            val expected = activeDeleteCode
            if (expected != null && dialog.code == expected && dialog.confirmBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                deleteQueue.remove(expected)
                PickerState.removeOneDoneByCode(expected)
                deleteDone++
                activeDeleteCode = null
                activeDeleteAttempts = 0
                deleteScrollStalls = 0
                PickerState.setStatus("Удалено: $deleteDone/$deleteTotal ($expected)")
                if (deleteQueue.isEmpty()) {
                    stopDeleting("Готово: удалено $deleteDone из Веб-базы")
                } else {
                    scheduleDeleteStep(gen, DELETE_AFTER_CONFIRM_MS)
                }
            } else {
                // Safety: never confirm deletion of an unexpected item.
                dialog.cancelBtn?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                stopDeleting("Отмена: открылось удаление ${dialog.code}, ожидали ${expected ?: "—"}")
            }
            return
        }

        if (deleteQueue.isEmpty()) {
            stopDeleting("Готово: удалено $deleteDone из Веб-базы")
            return
        }

        // 2. If we previously tried swiping activeDeleteCode and the dialog didn't open, retry once or skip.
        if (activeDeleteCode != null && activeDeleteAttempts >= 2) {
            val skipped = activeDeleteCode!!
            deleteQueue.remove(skipped)
            activeDeleteCode = null
            activeDeleteAttempts = 0
            PickerState.setStatus("Пропущен $skipped (не сработало)")
            scheduleDeleteStep(gen, 150L)
            return
        }

        // 3. Look for any queued DONE row currently visible on screen.
        val visibleRows = findVisibleRowNodes(root)
        val match = visibleRows.firstOrNull { it.first in deleteQueue }
        if (match != null) {
            val (code, node, bounds) = match
            activeDeleteCode = code
            activeDeleteAttempts++
            PickerState.setStatus("Удаляю ${deleteDone + 1}/$deleteTotal: $code")
            if (activeDeleteAttempts == 1) {
                swipeRowLeft(bounds) {
                    scheduleDeleteStep(gen, DELETE_DIALOG_WAIT_MS)
                }
            } else {
                // Attempt 2: try Flutter Dismissible accessibility action
                node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                scheduleDeleteStep(gen, DELETE_DIALOG_WAIT_MS)
            }
            return
        }

        // 4. Not visible yet — scroll forward through the list (reset to top once if needed).
        val scrollable = findBestScrollable(root)
        if (scrollable != null) {
            val action = if (deleteScrollStalls >= 3 && !deleteScrollResetDone) {
                deleteScrollResetDone = true
                deleteScrollStalls = 0
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (scrollable.performAction(action)) {
                deleteScrollStalls++
                scheduleDeleteStep(gen, FAST_SCROLL_SETTLE_MS)
                return
            }
        }
        if (deleteScrollStalls >= 5) {
            stopDeleting("Удалено $deleteDone/$deleteTotal (не найдено: ${deleteQueue.size})")
            return
        }
        deleteScrollStalls++
        scheduleDeleteStep(gen, 280L)
    }

    private data class DeleteDialog(
        val code: String,
        val confirmBtn: AccessibilityNodeInfo,
        val cancelBtn: AccessibilityNodeInfo?,
    )

    private fun findDeleteConfirmDialog(root: AccessibilityNodeInfo): DeleteDialog? {
        val re = Regex("""Удалить\s+товар\s+(\d{6,8})\s+из\s+списка""", RegexOption.IGNORE_CASE)
        var foundCode: String? = null
        var confirmBtn: AccessibilityNodeInfo? = null
        var cancelBtn: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || node.packageName?.toString() == packageName) return
            val label = sequenceOf(node.contentDescription?.toString(), node.text?.toString())
                .filterNotNull()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
            if (label != null) {
                if (foundCode == null) {
                    re.find(label)?.groupValues?.getOrNull(1)?.let { foundCode = it }
                }
                if (node.isClickable && label.equals("УДАЛИТЬ", ignoreCase = true)) confirmBtn = node
                if (node.isClickable && label.equals("ОТМЕНА", ignoreCase = true)) cancelBtn = node
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        val c = foundCode ?: return null
        val btn = confirmBtn ?: return null
        return DeleteDialog(c, btn, cancelBtn)
    }

    private fun findVisibleRowNodes(root: AccessibilityNodeInfo): List<Triple<String, AccessibilityNodeInfo, Rect>> {
        val out = mutableListOf<Triple<String, AccessibilityNodeInfo, Rect>>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || node.packageName?.toString() == packageName) return
            val label = sequenceOf(node.contentDescription?.toString(), node.text?.toString())
                .filterNotNull()
                .firstOrNull { it.isNotBlank() }
            if (label != null) {
                val entry = ListStitcher.parseRow(label)
                if (entry != null) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    if (node.isVisibleToUser && r.height() >= 80 && r.width() > 200) {
                        out += Triple(entry.code, node, r)
                    }
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return out.sortedBy { it.third.top }
    }

    private fun swipeRowLeft(bounds: Rect, onDone: () -> Unit) {
        val y = bounds.centerY().toFloat()
        val startX = bounds.left + bounds.width() * 0.86f
        val endX = bounds.left + bounds.width() * 0.10f
        val path = Path().apply { moveTo(startX, y); lineTo(endX, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, DELETE_SWIPE_MS)
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gd: GestureDescription?) = onDone()
                override fun onCancelled(gd: GestureDescription?) = onDone()
            },
            null,
        )
        if (!ok) onDone()
    }

    fun stopCollecting(status: String? = null) {
        collecting = false
        collectGen++
        handler.removeCallbacksAndMessages(null)
        val count = PickerState.state.value.items.size
        PickerState.setCollecting(false, status ?: "Стоп · собрано: $count")
    }

    private fun readVisibleItems(root: AccessibilityNodeInfo): List<PickEntry> {
        val found = mutableListOf<Pair<Int, PickEntry>>()
        val bounds = Rect()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.packageName?.toString() == packageName) return
            val label = sequenceOf(node.contentDescription?.toString(), node.text?.toString())
                .filterNotNull()
                .firstOrNull { it.isNotBlank() }
            if (label != null) {
                val entry = ListStitcher.parseRow(label)
                if (entry != null) {
                    node.getBoundsInScreen(bounds)
                    if (bounds.height() >= MIN_ROW_HEIGHT_PX && bounds.width() > 0) {
                        found += bounds.top to entry
                    }
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return found.sortedBy { it.first }.map { it.second }
    }

    private fun scrollListSmoothly(root: AccessibilityNodeInfo, gen: Int): Boolean {
        val dm = resources.displayMetrics
        val listRect = Rect()
        val scrollable = findBestScrollable(root)
        if (scrollable != null) scrollable.getBoundsInScreen(listRect)
        val useListBounds = scrollable != null && listRect.height() > 260
        val x = if (useListBounds) listRect.left + listRect.width() * 0.45f else dm.widthPixels * 0.45f
        val top = if (useListBounds) listRect.top.toFloat() else dm.heightPixels * 0.36f
        val bottom = if (useListBounds) listRect.bottom.toFloat() else dm.heightPixels * 0.90f
        val visibleHeight = (bottom - top).coerceAtLeast(240f)
        val dragDistance = (visibleHeight * SCROLL_FRACTION).coerceIn(220f, dm.heightPixels * 0.48f)
        val fromY = (bottom - visibleHeight * 0.12f).coerceAtMost(dm.heightPixels * 0.90f)
        val toY = (fromY - dragDistance).coerceAtLeast(top + visibleHeight * 0.06f)

        val dragPath = Path().apply { moveTo(x, fromY); lineTo(x, toY) }
        val holdPath = Path().apply { moveTo(x, toY); lineTo(x, toY) }
        val dragStroke = GestureDescription.StrokeDescription(dragPath, 0, SWIPE_DURATION_MS, true)
        return dispatchGesture(
            GestureDescription.Builder().addStroke(dragStroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    val holdStroke = dragStroke.continueStroke(holdPath, 0, HOLD_DURATION_MS, false)
                    dispatchGesture(
                        GestureDescription.Builder().addStroke(holdStroke).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(gd: GestureDescription?) = scheduleCollectStep(gen, SETTLE_AFTER_GESTURE_MS)
                            override fun onCancelled(gd: GestureDescription?) = scheduleCollectStep(gen, SETTLE_AFTER_GESTURE_MS)
                        },
                        null,
                    )
                }

                override fun onCancelled(gestureDescription: GestureDescription?) = scheduleCollectStep(gen, SETTLE_AFTER_GESTURE_MS)
            },
            null,
        )
    }

    private fun findBestScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestHeight = 0
        val r = Rect()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isScrollable) {
                node.getBoundsInScreen(r)
                if (r.height() > bestHeight) {
                    best = node
                    bestHeight = r.height()
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return best
    }

    // ---- Наборщик: enter code into search field (auto-focus, clear old number, paste, search) ----

    fun enterCurrentAndSearch() {
        PickerState.init(this)
        val snap = PickerState.state.value
        val entry = snap.current ?: run {
            PickerState.setStatus("Список закончился")
            return
        }
        runCatching {
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("код товара", entry.code))
        }
        val root = findWebSalesRoot() ?: rootInActiveWindow
        val field = root?.let(::findSearchField)
        if (field == null) {
            PickerState.setStatus("Скопирован ${entry.code} (поле поиска не найдено)")
            return
        }
        val existingText = field.text?.toString().orEmpty()
        val hintText = field.hintText?.toString().orEmpty()
        val hasRealText = existingText.isNotBlank() && existingText != hintText

        // If the field already holds another code, tap the clear ("×") button FIRST,
        // because Flutter drops focus & rebuilds the EditText when clearing!
        if (hasRealText && existingText != entry.code) {
            val clearBtn = root?.let { findClearButton(it, field) }
            if (clearBtn != null && clearBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                handler.postDelayed({
                    focusFreshFieldAndInsert(entry, snap.autoSearch)
                }, CLEAR_SETTLE_MS)
                return
            }
        }
        focusAndInsert(field, entry, snap.autoSearch, clearInline = hasRealText && existingText != entry.code)
    }

    private fun focusFreshFieldAndInsert(entry: PickEntry, autoSearch: Boolean) {
        val root = findWebSalesRoot() ?: rootInActiveWindow
        val fresh = root?.let(::findSearchField)
        if (fresh == null) {
            PickerState.setStatus("Скопирован ${entry.code} (поле поиска не найдено)")
            return
        }
        val textAfterClear = fresh.text?.toString().orEmpty()
        val hintAfterClear = fresh.hintText?.toString().orEmpty()
        val stillDirty = textAfterClear.isNotBlank() && textAfterClear != hintAfterClear && textAfterClear != entry.code
        focusAndInsert(fresh, entry, autoSearch, clearInline = stillDirty)
    }

    private fun focusAndInsert(field: AccessibilityNodeInfo, entry: PickEntry, autoSearch: Boolean, clearInline: Boolean) {
        field.refresh()
        if (!field.isFocused) {
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            field.refresh()
            if (!field.isFocused) {
                // Flutter EditText often needs a real tap inside the left side (away from the × clear button).
                val r = Rect()
                field.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    tap(r.left + r.width() * 0.30f, r.centerY().toFloat())
                }
            }
            handler.postDelayed({
                val fresh = (findWebSalesRoot() ?: rootInActiveWindow)?.let(::findSearchField) ?: field
                if (clearInline) {
                    fresh.performAction(
                        AccessibilityNodeInfo.ACTION_SET_TEXT,
                        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") },
                    )
                }
                insertCodeAndTrigger(fresh, entry, autoSearch)
            }, FOCUS_SETTLE_MS)
            return
        }
        if (clearInline) {
            field.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") },
            )
        }
        insertCodeAndTrigger(field, entry, autoSearch)
    }

    private fun findWebSalesRoot(): AccessibilityNodeInfo? = runCatching {
        windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                it.root?.packageName?.toString() == PickerState.WEBSALES_PACKAGE
        }?.root
    }.getOrNull()

    private fun insertCodeAndTrigger(field: AccessibilityNodeInfo, entry: PickEntry, autoSearch: Boolean) {
        var inserted = field.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, entry.code) },
        )
        if (inserted) {
            field.refresh()
            val curText = field.text?.toString().orEmpty()
            // Some Flutter/WebView inputs return true from SET_TEXT without updating the value (stays empty or old).
            if (!curText.contains(entry.code)) {
                inserted = false
            }
        }
        if (!inserted) {
            // Fallback: select all + paste from clipboard (already populated with entry.code).
            val len = field.text?.length ?: 0
            if (len > 0) {
                field.performAction(
                    AccessibilityNodeInfo.ACTION_SET_SELECTION,
                    Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                    },
                )
            }
            inserted = field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (!inserted) {
            PickerState.setStatus("Скопирован ${entry.code} (вставьте вручную)")
            return
        }
        PickerState.markCurrentDoneAndAdvance(if (autoSearch) "Вбит ${entry.code} → поиск" else "Вбит ${entry.code}")
        if (autoSearch) handler.postDelayed({ triggerSearch(field) }, SEARCH_DELAY_MS)
    }

    /**
     * Finds the clear ("×") button inside the search bar.
     * In Веб-база (Flutter), the clear button is a nested unnamed `Button` overlapping the right
     * side of the `EditText` (confirmed in dump: EditText 168..930, clear Button 781..893).
     */
    private fun findClearButton(root: AccessibilityNodeInfo, field: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val fieldRect = Rect()
        field.getBoundsInScreen(fieldRect)
        val r = Rect()
        val keywords = listOf("очистить", "стереть", "удалить", "сбросить", "clear", "close", "×", "✕")
        var byGeometry: AccessibilityNodeInfo? = null
        var byLabel: AccessibilityNodeInfo? = null
        val density = resources.displayMetrics.density
        val minW = (20 * density).toInt()
        val maxW = (72 * density).toInt()
        val padRight = (24 * density).toInt()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || node.packageName?.toString() == packageName) return
            if (node != field && node.isClickable && node.isVisibleToUser) {
                node.getBoundsInScreen(r)
                val sameRow = kotlin.math.abs(r.centerY() - fieldRect.centerY()) <= (fieldRect.height() * 0.75f).toInt().coerceAtLeast(minW)
                if (sameRow) {
                    val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).trim().lowercase()
                    val id = node.viewIdResourceName?.lowercase().orEmpty()
                    if (byLabel == null && r.centerX() >= fieldRect.centerX() &&
                        (keywords.any { label.contains(it) } || id.contains("clear") || id.contains("close") || id.contains("reset"))
                    ) {
                        byLabel = node
                    }
                    // Exact match for Flutter's unnamed nested clear button inside right end of EditText
                    if (byGeometry == null &&
                        r.left >= fieldRect.left + (fieldRect.width() * 0.60f).toInt() &&
                        r.right <= fieldRect.right + padRight &&
                        r.width() in minW..maxW
                    ) {
                        byGeometry = node
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return byLabel ?: byGeometry
    }

    private fun triggerSearch(field: AccessibilityNodeInfo) {
        field.refresh()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return
        }
        val imeWindow = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (imeWindow != null) {
            val imeRect = Rect()
            imeWindow.getBoundsInScreen(imeRect)
            val imeRoot = imeWindow.root
            if (imeRoot != null && clickImeActionKey(imeRoot, imeRect)) return
            if (imeRect.height() > 150 && tapImeBottomRightKey(imeRoot, imeRect)) return
        }
        val dm = resources.displayMetrics
        if (!tap(dm.widthPixels * 0.92f, dm.heightPixels * 0.955f)) {
            Log.w(TAG, "Could not press keyboard search/done key")
        }
    }

    private fun clickImeActionKey(imeRoot: AccessibilityNodeInfo, imeRect: Rect): Boolean {
        val keywords = listOf("готово", "поиск", "выполнить", "найти", "далее", "отправить", "ок", "ok", "done", "search", "enter", "go", "send")
        var byId: AccessibilityNodeInfo? = null
        var byLabel: AccessibilityNodeInfo? = null
        var byCorner: AccessibilityNodeInfo? = null
        val r = Rect()
        val cornerMinX = imeRect.left + (imeRect.width() * 0.78f).toInt()
        val cornerMinY = imeRect.top + (imeRect.height() * 0.70f).toInt()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isClickable) {
                val id = node.viewIdResourceName?.lowercase().orEmpty()
                if (id.contains("ime_action") || id.contains("enter_key") || id.contains("key_pos_ime_action")) byId = node
                val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).trim().lowercase()
                if (byLabel == null && label.isNotEmpty() && keywords.any { label == it || label.startsWith("$it ") || label.endsWith(" $it") }) {
                    node.getBoundsInScreen(r)
                    if (r.centerX() >= imeRect.left + imeRect.width() * 0.65f) byLabel = node
                }
                if (byCorner == null) {
                    node.getBoundsInScreen(r)
                    if (r.width() in 40..(imeRect.width() / 3) && r.height() in 40..(imeRect.height() / 2) &&
                        r.centerX() >= cornerMinX && r.centerY() >= cornerMinY
                    ) byCorner = node
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(imeRoot)
        val target = byId ?: byLabel ?: byCorner ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun tapImeBottomRightKey(imeRoot: AccessibilityNodeInfo?, imeRect: Rect): Boolean {
        val bottomRowY = imeRoot?.let { findBottomRowCenterY(it, imeRect) }
            ?: (imeRect.bottom - imeRect.height() * 0.095f)
        return tap(imeRect.left + imeRect.width() * 0.92f, bottomRowY)
    }

    private fun findBottomRowCenterY(imeRoot: AccessibilityNodeInfo, imeRect: Rect): Float? {
        val hints = listOf("?123", "пробел", "русский", "english", "space")
        val r = Rect()
        var bestY: Int? = null
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).trim().lowercase()
            if (hints.any { label.contains(it) }) {
                node.getBoundsInScreen(r)
                if (r.centerY() >= imeRect.top + imeRect.height() * 0.70f && r.height() > 20) bestY = r.centerY()
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(imeRoot)
        return bestY?.toFloat()
    }

    /**
     * Captures the live Accessibility tree of Веб-база (windows, node bounds, flags,
     * collectionInfo, and ALL available actions incl. custom swipe/delete actions).
     * Appends the snapshot to `cache/exports/websales_dump.txt` and copies it to clipboard.
     */
    fun dumpWebSalesTree(): Pair<Int, String> {
        val sb = StringBuilder(8192)
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("=== DUMP $ts (active=${rootInActiveWindow?.packageName}) ===")
        var totalNodes = 0
        val appWindows = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        }.getOrDefault(emptyList())
        val roots = if (appWindows.isNotEmpty()) {
            appWindows.mapNotNull { w ->
                val r = w.root ?: return@mapNotNull null
                if (r.packageName?.toString() == packageName) return@mapNotNull null
                val wr = Rect()
                w.getBoundsInScreen(wr)
                "WIN title='${w.title}' pkg=${r.packageName} active=${w.isActive} focused=${w.isFocused} bounds=$wr" to r
            }
        } else {
            val r = rootInActiveWindow
            if (r != null && r.packageName?.toString() != packageName) {
                listOf("ACTIVE pkg=${r.packageName}" to r)
            } else emptyList()
        }

        val rBounds = Rect()
        val interestingActions = setOf(
            AccessibilityNodeInfo.ACTION_CLICK,
            AccessibilityNodeInfo.ACTION_LONG_CLICK,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            AccessibilityNodeInfo.ACTION_PASTE,
            AccessibilityNodeInfo.ACTION_DISMISS,
            AccessibilityNodeInfo.ACTION_EXPAND,
            AccessibilityNodeInfo.ACTION_COLLAPSE,
        )

        fun shortAction(a: AccessibilityNodeInfo.AccessibilityAction): String = when (a.id) {
            AccessibilityNodeInfo.ACTION_CLICK -> "CLICK"
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> "LONG"
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> "SCR_FWD"
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> "SCR_BWD"
            AccessibilityNodeInfo.ACTION_SET_TEXT -> "SET_TXT"
            AccessibilityNodeInfo.ACTION_PASTE -> "PASTE"
            AccessibilityNodeInfo.ACTION_DISMISS -> "DISMISS"
            AccessibilityNodeInfo.ACTION_EXPAND -> "EXPAND"
            AccessibilityNodeInfo.ACTION_COLLAPSE -> "COLLAPSE"
            else -> {
                val lbl = a.label?.toString()?.trim()
                if (!lbl.isNullOrEmpty()) "CUSTOM(${a.id}:'$lbl')" else "ACT(${a.id})"
            }
        }

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 26 || totalNodes >= MAX_DUMP_NODES) return
            if (node.packageName?.toString() == packageName) return
            totalNodes++
            node.getBoundsInScreen(rBounds)
            val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
            val flags = buildString {
                if (node.isClickable) append('C')
                if (node.isLongClickable) append("LC")
                if (node.isScrollable) append('S')
                if (node.isEditable) append('E')
                if (node.isFocused) append('F')
                if (node.isSelected) append("SEL")
                if (node.isCheckable) append("CHK")
                if (!node.isVisibleToUser) append("HID")
            }
            val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val text = node.text?.toString()?.replace('\n', ' ')?.take(90).orEmpty()
            val desc = node.contentDescription?.toString()?.replace('\n', ' ')?.take(110).orEmpty()
            val hint = node.hintText?.toString()?.replace('\n', ' ')?.take(60).orEmpty()
            val acts = node.actionList.orEmpty()
                .filter { it.id in interestingActions || it.id > 0x01000000 || !it.label.isNullOrBlank() }
                .map(::shortAction)
            val coll = node.collectionInfo?.let { "coll=${it.rowCount}x${it.columnCount}" }.orEmpty()
            val item = node.collectionItemInfo?.let { "item=${it.rowIndex},${it.columnIndex}" }.orEmpty()

            sb.append("  ".repeat(depth.coerceAtMost(14)))
            sb.append(cls)
            if (flags.isNotEmpty()) sb.append(" [$flags]")
            sb.append(" (${rBounds.left},${rBounds.top}-${rBounds.right},${rBounds.bottom})")
            if (id.isNotEmpty()) sb.append(" #$id")
            if (coll.isNotEmpty()) sb.append(" $coll")
            if (item.isNotEmpty()) sb.append(" $item")
            if (text.isNotEmpty()) sb.append(" t='$text'")
            if (desc.isNotEmpty() && desc != text) sb.append(" d='$desc'")
            if (hint.isNotEmpty()) sb.append(" h='$hint'")
            if (acts.isNotEmpty()) sb.append(" acts=${acts.joinToString(",", "[", "]")}")
            sb.appendLine()

            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }

        if (roots.isEmpty()) {
            sb.appendLine("(no non-DnsFlow windows found — open Веб-база first)")
        } else {
            for ((header, root) in roots) {
                sb.appendLine(header)
                walk(root, 0)
            }
        }
        sb.appendLine()

        val text = sb.toString()
        runCatching {
            val file = Export.exportFile(this, DUMP_FILE)
            file.appendText(text)
        }.onFailure { Log.w(TAG, "Failed writing dump file", it) }
        runCatching {
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("websales_dump", text))
        }
        return totalNodes to text
    }

    private fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60L)).build(),
            null,
            null,
        )
    }

    private fun findSearchField(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var focused: AccessibilityNodeInfo? = null
        var numericValue: AccessibilityNodeInfo? = null
        var headerEdit: AccessibilityNodeInfo? = null
        var hinted: AccessibilityNodeInfo? = null
        var firstEditable: AccessibilityNodeInfo? = null
        val digitsRe = Regex("""^\d{6,9}$""")
        val headerMaxTop = (resources.displayMetrics.heightPixels * 0.25f).toInt()
        val r = Rect()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.packageName?.toString() == packageName) return
            if (node.isEditable) {
                if (firstEditable == null) firstEditable = node
                if (node.isFocused) focused = node
                node.getBoundsInScreen(r)
                if (headerEdit == null && r.top in 0..headerMaxTop) headerEdit = node
                val text = node.text?.toString()?.trim().orEmpty()
                if (numericValue == null && digitsRe.matches(text)) numericValue = node
                val hint = ((node.hintText?.toString() ?: "") + " " + text + " " + (node.contentDescription?.toString() ?: "")).lowercase()
                if (hint.contains("код") || hint.contains("документ") || hint.contains("поиск") || hint.contains("search") || hint.contains("артикул") || hint.contains("товар")) {
                    hinted = node
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return focused ?: numericValue ?: headerEdit ?: hinted ?: firstEditable
    }

    companion object {
        const val DUMP_FILE = "websales_dump.txt"
        private const val MAX_DUMP_NODES = 600
        private const val TAG = "WebSalesA11y"
        private const val DETECT_DEBOUNCE_MS = 280L
        private const val FOREGROUND_CHECK_DELAY_MS = 220L
        private const val MAX_SCAN_NODES = 180
        private const val SCROLL_FRACTION = 0.45f
        private const val SWIPE_DURATION_MS = 580L
        private const val HOLD_DURATION_MS = 180L
        private const val SETTLE_AFTER_GESTURE_MS = 450L
        private const val FAST_SCROLL_SETTLE_MS = 280L
        private const val DELETE_SWIPE_MS = 240L
        private const val DELETE_DIALOG_WAIT_MS = 320L
        private const val DELETE_AFTER_CONFIRM_MS = 360L
        private const val RETRY_NO_ROOT_MS = 600L
        private const val FOCUS_SETTLE_MS = 140L
        private const val CLEAR_SETTLE_MS = 110L
        private const val SEARCH_DELAY_MS = 160L
        private const val MAX_STALLED_SCROLLS = 3
        private const val MIN_ROW_HEIGHT_PX = 24

        @Volatile
        var instance: WebSalesAccessibilityService? = null
            private set
    }
}
