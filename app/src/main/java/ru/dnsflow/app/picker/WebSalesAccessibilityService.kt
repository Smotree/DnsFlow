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
        if (event == null || collecting) return
        val pkg = event.packageName?.toString() ?: return
        // Keep the product and button steady while the user reads or taps the "Где?" panel.
        if (PickerState.state.value.wherePanelExpanded) return
        if (pkg == packageName) {
            // If user opened our MainActivity (left Веб-база), hide the floating button cleanly.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.className?.toString()?.endsWith(".MainActivity") == true
            ) {
                handler.removeCallbacks(detectRunnable)
                handler.removeCallbacks(checkForegroundRunnable)
                hideWhereOverlay()
            }
            return
        }
        if (pkg != PickerState.WEBSALES_PACKAGE) {
            if (!isSystemNoisePackage(pkg) &&
                (PickerState.state.value.webSalesActive || PickerState.state.value.detectedProduct != null)
            ) {
                handler.removeCallbacks(checkForegroundRunnable)
                handler.postDelayed(checkForegroundRunnable, FOREGROUND_CHECK_DELAY_MS)
            }
            return
        }
        handler.removeCallbacks(checkForegroundRunnable)
        if (!PickerState.state.value.webSalesActive) {
            PickerState.setWebSalesActive(true)
            WhereOverlayService.sync(this)
        }
        val now = System.currentTimeMillis()
        val delay = if (now - lastDetectMs > DETECT_DEBOUNCE_MS) 80L else DETECT_DEBOUNCE_MS
        handler.removeCallbacks(detectRunnable)
        handler.postDelayed(detectRunnable, delay)
    }

    private fun verifyWebSalesForeground() {
        if (PickerState.state.value.wherePanelExpanded) return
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

    /** True when Веб-база is currently shown as an application window (handles split-screen & toasts). */
    private fun isWebSalesStillVisible(): Boolean = runCatching {
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        if (appWindows.isNotEmpty()) {
            appWindows.any { w -> w.root?.packageName?.toString() == PickerState.WEBSALES_PACKAGE }
        } else {
            rootInActiveWindow?.packageName?.toString() == PickerState.WEBSALES_PACKAGE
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
        if (PickerState.state.value.wherePanelExpanded) return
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
    }

    override fun onDestroy() {
        stopCollecting()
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
        val root = rootInActiveWindow
        if (root == null) {
            PickerState.setStatus("Откройте «Набор с приема»")
            scheduleCollectStep(gen, RETRY_NO_ROOT_MS)
            return
        }
        val visible = readVisibleItems(root)
        val prev = PickerState.state.value.items
        val merged = ListStitcher.stitch(prev, visible)
        if (merged.size != prev.size) {
            PickerState.setItems(merged, cursor = 0, status = "Собрано: ${merged.size}")
            stalledCount = 0
        } else {
            stalledCount++
        }
        if (stalledCount >= MAX_STALLED_SCROLLS) {
            stopCollecting("Готово: собрано ${PickerState.state.value.items.size}")
            return
        }
        if (!scrollListSmoothly(root, gen)) {
            stalledCount++
            scheduleCollectStep(gen, SETTLE_AFTER_GESTURE_MS)
        }
    }

    fun startCollecting() {
        PickerState.init(this)
        collectGen++
        val gen = collectGen
        collecting = true
        stalledCount = 0
        PickerState.setCollecting(true, "Сканирую список…")
        handler.removeCallbacksAndMessages(null)
        scheduleCollectStep(gen, 150L)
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

    // ---- Наборщик: enter code into focused search field ----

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
        val root = rootInActiveWindow
        val field = root?.let(::findSearchField)
        if (field == null) {
            PickerState.setStatus("Скопирован ${entry.code} (поле поиска не найдено)")
            return
        }
        if (!field.isFocused) {
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, entry.code)
        }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            PickerState.setStatus("Скопирован ${entry.code} (вставьте вручную)")
            return
        }
        PickerState.setCursor(snap.cursor + 1)
        PickerState.setStatus(if (snap.autoSearch) "Вбит ${entry.code} → поиск" else "Вбит ${entry.code}")
        if (snap.autoSearch) handler.postDelayed({ triggerSearch(field) }, SEARCH_DELAY_MS)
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
        var hinted: AccessibilityNodeInfo? = null
        var firstEditable: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.packageName?.toString() == packageName) return
            if (node.isEditable) {
                if (firstEditable == null) firstEditable = node
                if (node.isFocused) focused = node
                val hint = ((node.hintText?.toString() ?: "") + " " + (node.text?.toString() ?: "") + " " + (node.contentDescription?.toString() ?: "")).lowercase()
                if (hint.contains("код") || hint.contains("документ") || hint.contains("поиск") || hint.contains("search")) hinted = node
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return focused ?: hinted ?: firstEditable
    }

    companion object {
        private const val TAG = "WebSalesA11y"
        private const val DETECT_DEBOUNCE_MS = 280L
        private const val FOREGROUND_CHECK_DELAY_MS = 220L
        private const val MAX_SCAN_NODES = 180
        private const val SCROLL_FRACTION = 0.45f
        private const val SWIPE_DURATION_MS = 580L
        private const val HOLD_DURATION_MS = 180L
        private const val SETTLE_AFTER_GESTURE_MS = 450L
        private const val RETRY_NO_ROOT_MS = 600L
        private const val SEARCH_DELAY_MS = 220L
        private const val MAX_STALLED_SCROLLS = 3
        private const val MIN_ROW_HEIGHT_PX = 24

        @Volatile
        var instance: WebSalesAccessibilityService? = null
            private set
    }
}
