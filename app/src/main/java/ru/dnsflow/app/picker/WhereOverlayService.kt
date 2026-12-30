package ru.dnsflow.app.picker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.MainActivity
import ru.dnsflow.app.data.AppModule
import ru.dnsflow.app.data.CellKind
import ru.dnsflow.app.data.CellPlacement
import ru.dnsflow.app.data.CellsRepo
import ru.dnsflow.app.data.StorageZone
import kotlin.math.abs

/**
 * Compact edge button **"Где?"** shown over Веб-база when on a product card (or pinned for test).
 *
 * Behavior:
 * - Shows ONLY the small draggable "Где?" button — the card NEVER pops open on its own.
 * - Tapping "Где?" opens a compact panel with current cell placements (`Склад` / `Стекло` / `Тэнт`),
 *   empty boxes, or `Не хранится в ячейке`, plus quick actions.
 * - Tapping anywhere outside the panel or pressing "Свернуть" immediately collapses it back to
 *   the button.
 */
class WhereOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var buttonView: View? = null
    private var backdropView: View? = null
    private var panelView: View? = null
    private var expanded = false
    private var frozenProduct: DetectedProduct? = null
    private var undoRow: CellPlacement? = null
    private var undoLabel: String = ""
    private var undoTimer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PickerState.init(this)
        wm = getSystemService(WindowManager::class.java)
        startForeground(NOTIF_ID, buildNotification())
        showButton()
        scope.launch {
            PickerState.state.collect { st ->
                val active = shouldRun(this@WhereOverlayService, st) || expanded
                if (!active) {
                    collapsePanel()
                    stopSelf()
                } else if (expanded && frozenProduct == null && st.detectedProduct != null) {
                    frozenProduct = st.detectedProduct
                    refreshPanel(frozenProduct)
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // App was swiped away/closed from Recents: hide the floating button with it.
        collapsePanel()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        collapsePanel()
        buttonView?.let { runCatching { wm.removeView(it) } }
        buttonView = null
        super.onDestroy()
    }

    private fun showButton() {
        val prefs = App.instance.prefs
        val dm = resources.displayMetrics
        val savedX = prefs.whereBtnX
        val savedY = prefs.whereBtnY
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = if (savedX >= 0) savedX.coerceIn(0, dm.widthPixels - dp(60)) else dp(12)
            // Default to lower-right above the "ДОБАВИТЬ В ЗАКАЗ" bar so it never hides the top ⋮ menu.
            y = if (savedY >= 0) savedY.coerceIn(dp(60), dm.heightPixels - dp(120)) else (dm.heightPixels * 0.62f).toInt()
        }

        val btn = TextView(this).apply {
            text = "Где?"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            paint.isFakeBoldText = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            elevation = dp(6).toFloat()
            background = GradientDrawable().apply {
                setColor(ORANGE)
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.WHITE)
            }
        }

        btn.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0; private var startY = 0
            private var touchX = 0f; private var touchY = 0f
            private var moved = false
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x; startY = params.y
                        touchX = event.rawX; touchY = event.rawY
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchX
                        val dy = event.rawY - touchY
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                        if (moved) {
                            params.x = (startX - dx.toInt()).coerceAtLeast(0)
                            params.y = (startY + dy.toInt()).coerceAtLeast(dp(40))
                            wm.updateViewLayout(btn, params)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moved) {
                            prefs.whereBtnX = params.x
                            prefs.whereBtnY = params.y
                        } else {
                            togglePanel()
                        }
                        return true
                    }
                }
                return false
            }
        })

        wm.addView(btn, params)
        buttonView = btn
    }

    private fun togglePanel() {
        if (expanded) collapsePanel() else expandPanel()
    }

    private fun expandPanel() {
        if (expanded) return
        expanded = true
        frozenProduct = PickerState.state.value.detectedProduct
        PickerState.setWherePanelExpanded(true)
        buttonView?.visibility = View.GONE

        // Full-screen dim/transparent backdrop: any tap outside the card collapses the overlay.
        val backdrop = View(this).apply {
            setBackgroundColor(Color.argb(48, 0, 0, 0))
            setOnClickListener { collapsePanel() }
        }
        val bgParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        wm.addView(backdrop, bgParams)
        backdropView = backdrop

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#E0E0E0"))
            }
        }
        val panelParams = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
        }
        wm.addView(panel, panelParams)
        panelView = panel
        refreshPanel(frozenProduct)
    }

    private fun collapsePanel() {
        expanded = false
        frozenProduct = null
        undoTimer?.cancel()
        undoRow = null
        undoLabel = ""
        PickerState.setWherePanelExpanded(false)
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
        backdropView?.let { runCatching { wm.removeView(it) } }
        backdropView = null
        buttonView?.visibility = View.VISIBLE
    }

    private fun showUndo(prev: CellPlacement, label: String) {
        undoRow = prev
        undoLabel = label
        undoTimer?.cancel()
        undoTimer = scope.launch {
            delay(4500L)
            if (undoRow === prev) {
                undoRow = null
                undoLabel = ""
                if (expanded) refreshPanel(frozenProduct)
            }
        }
    }

    private fun ageHint(updatedAt: Long): String? {
        if (updatedAt <= 0L) return null
        val days = (System.currentTimeMillis() - updatedAt) / (24L * 60 * 60 * 1000)
        return if (days >= 3) "обновлено $days дн. назад" else null
    }

    private fun refreshPanel(product: DetectedProduct?) {
        val panel = panelView as? LinearLayout ?: return
        panel.removeAllViews()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = if (product != null) "Где товар · ${product.code}" else "Где товар?"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val foldBtn = TextView(this).apply {
            text = "Свернуть"
            setTextColor(ORANGE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            paint.isFakeBoldText = true
            setPadding(dp(8), dp(4), dp(2), dp(4))
            setOnClickListener { collapsePanel() }
        }
        header.addView(title)
        header.addView(foldBtn)
        panel.addView(header)

        if (!product?.name.isNullOrBlank()) {
            panel.addView(
                TextView(this).apply {
                    text = product!!.name
                    setTextColor(Color.DKGRAY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, dp(2))
                }
            )
        }

        product?.cardTotal?.let { total ->
            val parts = buildList {
                add("ост. ${product.stock ?: 0}")
                add("рез. ${product.reserve ?: 0}")
                product.display?.let { add("витрина $it") }
            }.joinToString(" · ")
            panel.addView(
                TextView(this).apply {
                    text = "По карточке: $total шт. ($parts)"
                    setTextColor(Color.parseColor("#1565C0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    paint.isFakeBoldText = true
                    setPadding(0, dp(2), 0, dp(4))
                }
            )
        }

        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(8))
        }
        panel.addView(listBox)

        if (product == null) {
            listBox.addView(infoText("Карточка товара не распознана.\nОткройте товар в Веб-базе или нажмите «В ячейку», чтобы найти вручную."))
        } else {
            listBox.addView(infoText("Ищем в ячейках…"))
            ru.dnsflow.app.data.CellsCloudSync.pullInBackgroundIfStale()
            scope.launch {
                // Strictly by 7-digit DNS product code (= локальник), never by EAN.
                val rows = CellsRepo.findByLocalCode(product.code)
                if (!expanded || panelView !== panel) return@launch
                listBox.removeAllViews()
                // Undo strip right at the top when the worker just tapped "-1" / "Взял".
                val pendingUndo = undoRow
                if (pendingUndo != null) {
                    listBox.addView(undoBanner(pendingUndo, undoLabel, product))
                }
                if (rows.isEmpty()) {
                    listBox.addView(infoText("Пока не размещён ни в одной ячейке."))
                } else {
                    val regularQty = rows.filter { !it.notInCell && it.kind == CellKind.PRODUCT.name }.sumOf { it.qty }
                    val dopQty = rows.filter { !it.notInCell && it.kind == CellKind.DOP_STOCK.name }.sumOf { it.qty }
                    val summaryParts = buildList {
                        if (regularQty > 0) add("В ячейках: $regularQty шт.")
                        if (dopQty > 0) add("доп. склад: $dopQty шт.")
                    }
                    if (summaryParts.isNotEmpty()) {
                        listBox.addView(
                            TextView(this@WhereOverlayService).apply {
                                text = summaryParts.joinToString(" · ")
                                setTextColor(Color.parseColor("#2E7D32"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                paint.isFakeBoldText = true
                                setPadding(0, 0, 0, dp(4))
                            }
                        )
                    }
                    // Highlight discrepancy ONLY on regular stock (DOP_STOCK is excluded from card stock).
                    val cardTotal = product.cardTotal
                    if (cardTotal != null && regularQty > cardTotal) {
                        val displayNote = product.display?.takeIf { it > 0 }?.let { " (витрина: $it)" }.orEmpty()
                        listBox.addView(mismatchBanner("В ячейках $regularQty шт., по карточке $cardTotal шт.$displayNote — нажмите «−1» где забрали"))
                    }
                    rows.forEach { listBox.addView(placementRow(it, product)) }
                }
            }
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val placeBtn = solidBtn("В ячейку", ORANGE) {
            collapsePanel()
            openOverlayScanner(product?.code.orEmpty(), product?.name.orEmpty())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) }
        }
        actions.addView(placeBtn)

        if (product != null) {
            val notInCellBtn = solidBtn("Не в ячейке", SLATE) {
                scope.launch {
                    CellsRepo.markNotInCell(product.code, null, product.name, "")
                    Toast.makeText(this@WhereOverlayService, "Отмечено: не хранится в ячейке", Toast.LENGTH_SHORT).show()
                    refreshPanel(product)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            }
            actions.addView(notInCellBtn)
        }
        panel.addView(actions)

        // Subtle secondary link in case the worker wants the full "Ячейки" screen (labels, history, filters).
        panel.addView(
            TextView(this).apply {
                text = "Открыть все ячейки"
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#546E7A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(8), 0, 0)
                setOnClickListener {
                    collapsePanel()
                    openCellsScreen(product?.code.orEmpty(), product?.name.orEmpty())
                }
            }
        )

        if (PickerState.state.value.wherePinned || canAutoRun(this)) {
            panel.addView(
                TextView(this).apply {
                    text = "Скрыть кнопку"
                    gravity = Gravity.CENTER
                    setTextColor(Color.GRAY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(4), 0, 0)
                    setOnClickListener {
                        PickerState.setWherePinned(false)
                        PickerState.setWhereDismissedForRun(true)
                        collapsePanel()
                        stopSelf()
                    }
                }
            )
        }
    }

    private fun mismatchBanner(text: String): View = TextView(this).apply {
        this.text = "⚠ $text"
        setTextColor(Color.parseColor("#92400E"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        paint.isFakeBoldText = true
        setPadding(dp(10), dp(7), dp(10), dp(7))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) }
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#FEF3C7"))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor("#F59E0B"))
        }
    }

    private fun undoBanner(prev: CellPlacement, label: String, product: DetectedProduct): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) }
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#263238"))
            cornerRadius = dp(10).toFloat()
        }
        addView(
            TextView(this@WhereOverlayService).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        addView(
            TextView(this@WhereOverlayService).apply {
                text = "Отменить"
                setTextColor(ORANGE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener {
                    undoTimer?.cancel()
                    undoRow = null
                    scope.launch {
                        CellsRepo.restorePlacement(prev)
                        if (expanded) refreshPanel(product)
                    }
                }
            }
        )
    }

    private fun placementRow(row: CellPlacement, product: DetectedProduct): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(6) }
            background = GradientDrawable().apply {
                setColor(
                    when {
                        row.notInCell -> Color.parseColor("#FFF3E0")
                        row.kind == CellKind.EMPTY_BOX.name -> Color.parseColor("#ECEFF1")
                        row.kind == CellKind.DOP_STOCK.name -> Color.parseColor("#E3F2FD")
                        else -> Color.parseColor("#E8F5E9")
                    }
                )
                cornerRadius = dp(10).toFloat()
            }
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        }
        val main = TextView(this).apply {
            text = if (row.notInCell) {
                "Не хранится в ячейке"
            } else {
                val zone = StorageZone.fromName(row.zone).title
                val kind = when (CellKind.fromName(row.kind)) {
                    CellKind.EMPTY_BOX -> " · пустая"
                    CellKind.DOP_STOCK -> " · доп. склад"
                    CellKind.PRODUCT -> ""
                }
                val qtyPart = if (row.qty > 1) " · ${row.qty} шт." else ""
                "$zone · ${row.cellCode}$kind$qtyPart"
            }
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            paint.isFakeBoldText = true
        }
        info.addView(main)
        val subText = listOfNotNull(row.note.takeIf { it.isNotBlank() }, ageHint(row.updatedAt)).joinToString(" · ")
        if (subText.isNotBlank()) {
            info.addView(
                TextView(this).apply {
                    text = subText
                    setTextColor(Color.DKGRAY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                }
            )
        }
        outer.addView(info)

        // Big thumb-friendly 1-tap decrement button ("-1" or "Взял" on last unit).
        if (!row.notInCell) {
            val isLast = row.qty <= 1
            val takeBtn = TextView(this).apply {
                text = if (isLast) "Взял" else "−1"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                paint.isFakeBoldText = true
                gravity = Gravity.CENTER
                minWidth = dp(52)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (isLast) Color.parseColor("#C62828") else ORANGE)
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    scope.launch {
                        val prev = CellsRepo.decrementOrRemove(row.id) ?: return@launch
                        val msg = if (isLast) "Убрано из ${row.cellCode}" else "−1 из ${row.cellCode} (осталось ${prev.qty - 1})"
                        showUndo(prev, msg)
                        if (expanded) refreshPanel(product)
                    }
                }
            }
            outer.addView(takeBtn)
        }
        return outer
    }

    private fun infoText(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.DKGRAY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun solidBtn(label: String, bg: Int, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(10).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun openOverlayScanner(code: String, name: String) {
        val intent = Intent(this, OverlayScanActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(OverlayScanActivity.EXTRA_CODE, code)
            putExtra(OverlayScanActivity.EXTRA_NAME, name)
        }
        startActivity(intent)
    }

    private fun openCellsScreen(code: String, name: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_CELLS_CODE, code)
            putExtra(EXTRA_OPEN_CELLS_NAME, name)
        }
        startActivity(intent)
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        val channelId = "where_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(channelId, "Кнопка «Где?»", NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channelId)
            .setContentTitle("Кнопка «Где?» готова")
            .setContentText("Нажмите на кнопку поверх Веб-базы")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 102
        const val EXTRA_OPEN_CELLS_CODE = "open_cells_code"
        const val EXTRA_OPEN_CELLS_NAME = "open_cells_name"
        private val ORANGE = Color.parseColor("#FC8507")
        private val SLATE = Color.parseColor("#455A64")

        /** True when the user allows "Где?" to auto-start while the app is open and overlay permission is granted. */
        fun canAutoRun(context: Context): Boolean {
            val prefs = App.instance.prefs
            return Settings.canDrawOverlays(context) &&
                prefs.overlayWhereEnabled &&
                AppModule.CELLS in prefs.enabledModules
        }

        /** True when the "Где?" floating button should currently be alive (only over Веб-база unless pinned). */
        fun shouldRun(context: Context, st: PickerState.Snapshot): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            if (st.wherePinned) return true
            if (st.mainActivityVisible) return false
            if (!canAutoRun(context) || st.whereDismissedForRun) return false
            return st.webSalesActive || st.detectedProduct != null
        }

        /** Starts or stops the "Где?" overlay based on permissions, settings, and active app state. */
        fun sync(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val want = shouldRun(context, PickerState.state.value)
            val intent = Intent(context, WhereOverlayService::class.java)
            if (want) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
