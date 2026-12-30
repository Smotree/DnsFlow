package ru.dnsflow.app.picker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.dnsflow.app.BuildConfig
import ru.dnsflow.app.MainActivity

/**
 * Draggable floating overlay panel for "Наборщик" over `com.dnsriteil.mobilewebsales`.
 * Uses `FLAG_NOT_FOCUSABLE` so it never steals keyboard focus from the DNS search input.
 */
class PickerOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var rootView: View? = null
    private var collapsed = false
    private var clearArmed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PickerState.init(this)
        wm = getSystemService(WindowManager::class.java)
        startForeground(NOTIF_ID, buildNotification())
        showOverlay()
        PickerState.setPickerOverlayVisible(true)
    }

    override fun onDestroy() {
        scope.cancel()
        rootView?.let { runCatching { wm.removeView(it) } }
        rootView = null
        PickerState.setPickerOverlayVisible(false)
        super.onDestroy()
    }

    private fun showOverlay() {
        val params = WindowManager.LayoutParams(
            dp(250),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10)
            y = dp(140)
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 32, 36, 40))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), ORANGE)
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Наборщик"
            setTextColor(ORANGE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggleBtn = smallIconBtn("–") {}
        val closeBtn = smallIconBtn("×") { stopSelf() }
        header.addView(title)
        header.addView(toggleBtn)
        header.addView(closeBtn)
        card.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val statusTv = TextView(this).apply {
            setTextColor(Color.parseColor("#CFD8DC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val currentCodeTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            paint.isFakeBoldText = true
        }
        val currentNameTv = TextView(this).apply {
            setTextColor(Color.parseColor("#B0BEC5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        body.addView(statusTv)
        body.addView(currentCodeTv)
        body.addView(currentNameTv)

        val collectBtn = pillButton("Старт (собрать список)", ORANGE, Color.WHITE) {
            val svc = WebSalesAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Включите службу DnsFlow в Спец. возможностях", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            if (PickerState.state.value.collecting) svc.stopCollecting() else svc.startCollecting()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40))
                .apply { topMargin = dp(6) }
        }
        body.addView(collectBtn)

        val queueRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
                .apply { topMargin = dp(6) }
        }
        val prevBtn = pillButton("‹", DARK_BTN, Color.WHITE) {
            PickerState.setCursor(PickerState.state.value.cursor - 1)
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)) }
        val enterBtn = pillButton("Вбить", GREEN, Color.WHITE) {
            val st = PickerState.state.value
            if (st.current == null && st.deferredCount > 0) {
                PickerState.focusFirstDeferred()
                return@pillButton
            }
            val svc = WebSalesAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Включите службу DnsFlow в Спец. возможностях", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            svc.enterCurrentAndSearch()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            }
        }
        val nextBtn = pillButton("›", DARK_BTN, Color.WHITE) {
            PickerState.setCursor(PickerState.state.value.cursor + 1)
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)) }
        queueRow.addView(prevBtn)
        queueRow.addView(enterBtn)
        queueRow.addView(nextBtn)
        body.addView(queueRow)

        val deferBtn = pillButton("Позже (нет на остатке)", AMBER, Color.WHITE) {
            PickerState.deferCurrentAndAdvance()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
                .apply { topMargin = dp(5) }
        }
        body.addView(deferBtn)

        val deleteDoneBtn = pillButton("Удалить набранные из Веб-базы", RED, Color.WHITE) {
            val svc = WebSalesAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(this, "Включите службу DnsFlow в Спец. возможностях", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            if (PickerState.state.value.deleting) svc.stopDeleting() else svc.startDeletingDone()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
                .apply { topMargin = dp(5) }
        }
        body.addView(deleteDoneBtn)

        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
        }
        val resetBtn = tinyBtn("В начало") { PickerState.setCursor(0) }
        val clearBtn = tinyBtn("Очистить") {}
        clearBtn.setOnClickListener {
            val st = PickerState.state.value
            if (clearArmed) {
                // Keep deferred items safe on quick overlay clear so waiting stock is never wiped by accident.
                if (st.deferredCount > 0 && (st.doneCount > 0 || st.pendingCount > 0)) {
                    PickerState.clearFinished()
                } else {
                    PickerState.clear()
                }
                clearArmed = false
                clearBtn.text = "Очистить"
            } else {
                clearArmed = true
                clearBtn.text = if (st.deferredCount > 0 && (st.doneCount > 0 || st.pendingCount > 0)) {
                    "Убрать готовые?"
                } else {
                    "Точно?"
                }
                card.postDelayed({
                    clearArmed = false
                    clearBtn.text = "Очистить"
                }, 2800)
            }
        }
        utilRow.addView(resetBtn)
        utilRow.addView(clearBtn)
        if (BuildConfig.DEBUG) {
            val dumpBtn = tinyBtn("Дамп") {
                val svc = WebSalesAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(this, "Включите спец. возможности", Toast.LENGTH_SHORT).show()
                    return@tinyBtn
                }
                val (count, _) = svc.dumpWebSalesTree()
                Toast.makeText(this, "Дамп: $count узлов (в файле и буфере)", Toast.LENGTH_SHORT).show()
            }.apply { setTextColor(ORANGE) }
            utilRow.addView(dumpBtn)
        }
        body.addView(utilRow)

        card.addView(body)

        toggleBtn.setOnClickListener {
            collapsed = !collapsed
            body.visibility = if (collapsed) View.GONE else View.VISIBLE
            toggleBtn.text = if (collapsed) "+" else "–"
            params.width = if (collapsed) dp(148) else dp(250)
            wm.updateViewLayout(card, params)
        }

        header.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0; private var startY = 0
            private var touchX = 0f; private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x; startY = params.y
                        touchX = event.rawX; touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = startX - (event.rawX - touchX).toInt()
                        params.y = startY + (event.rawY - touchY).toInt()
                        wm.updateViewLayout(card, params)
                        return true
                    }
                }
                return false
            }
        })

        wm.addView(card, params)
        rootView = card

        scope.launch {
            PickerState.state.collect { st ->
                val counts = if (st.items.isNotEmpty()) {
                    "✓${st.doneCount} · ⏳${st.deferredCount} · ост.${st.pendingCount}"
                } else st.status
                statusTv.text = if (st.collecting || st.deleting) st.status else counts
                val cur = st.current
                if (st.items.isEmpty()) {
                    currentCodeTv.text = "—"
                    currentNameTv.text = "Список пуст"
                } else if (cur != null) {
                    val tag = when (cur.status) {
                        PickStatus.DONE -> " ✓"
                        PickStatus.DEFERRED -> " ⏳"
                        PickStatus.PENDING -> ""
                    }
                    currentCodeTv.text = "${cur.code}$tag  (${st.cursor + 1}/${st.items.size})"
                    currentNameTv.text = cur.name.ifBlank { "Код товара" }
                } else if (st.deferredCount > 0) {
                    currentCodeTv.text = "Отложено: ${st.deferredCount}"
                    currentNameTv.text = "Остальные позиции набраны"
                } else {
                    currentCodeTv.text = "Готово (${st.items.size})"
                    currentNameTv.text = "Все коды пройдены"
                }
                collectBtn.text = if (st.collecting) "Стоп (${st.items.size})" else "Старт (сбор списка)"
                (collectBtn.background as? GradientDrawable)?.setColor(if (st.collecting) RED else ORANGE)
                when {
                    cur != null -> {
                        enterBtn.isEnabled = true
                        enterBtn.text = if (st.cursor == 0 && cur.status == PickStatus.PENDING) "Начать 1/${st.items.size}" else "Дальше ${st.cursor + 1}/${st.items.size}"
                    }
                    st.deferredCount > 0 -> {
                        enterBtn.isEnabled = true
                        enterBtn.text = "К отложенным (${st.deferredCount})"
                    }
                    else -> {
                        enterBtn.isEnabled = false
                        enterBtn.text = "Нет кодов"
                    }
                }
                deferBtn.visibility = if (cur != null) View.VISIBLE else View.GONE
                deferBtn.text = if (cur?.status == PickStatus.DEFERRED) "Вернуть в очередь" else "Позже (нет на остатке)"
                (deferBtn.background as? GradientDrawable)?.setColor(if (cur?.status == PickStatus.DEFERRED) DARK_BTN else AMBER)
                deferBtn.setOnClickListener {
                    val nowCur = PickerState.state.value.current ?: return@setOnClickListener
                    if (nowCur.status == PickStatus.DEFERRED) {
                        PickerState.setItemStatus(PickerState.state.value.cursor, PickStatus.PENDING)
                    } else {
                        PickerState.deferCurrentAndAdvance()
                    }
                }
                prevBtn.isEnabled = st.cursor > 0
                nextBtn.isEnabled = st.cursor < st.items.size
                deleteDoneBtn.visibility = if (st.deleting || st.doneCount > 0) View.VISIBLE else View.GONE
                deleteDoneBtn.text = if (st.deleting) "Стоп удаления" else "Удалить набранные (${st.doneCount})"
                (deleteDoneBtn.background as? GradientDrawable)?.setColor(if (st.deleting) DARK_BTN else RED)
            }
        }
    }

    private fun pillButton(label: String, bg: Int, fg: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(6), 0, dp(6), 0)
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun smallIconBtn(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(28))
            setOnClickListener { onClick() }
        }

    private fun tinyBtn(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B0BEC5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        val channelId = "picker_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(channelId, "Панель Наборщика", NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channelId)
            .setContentTitle("Наборщик активен")
            .setContentText("Плавающая панель запущена")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 101
        private val ORANGE = Color.parseColor("#FC8507")
        private val GREEN = Color.parseColor("#2E7D32")
        private val AMBER = Color.parseColor("#D97706")
        private val RED = Color.parseColor("#D32F2F")
        private val DARK_BTN = Color.parseColor("#455A64")
    }
}
