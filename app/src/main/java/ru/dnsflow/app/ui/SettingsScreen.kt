package ru.dnsflow.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.MainActivity
import ru.dnsflow.app.data.AcceptanceCloudSync
import ru.dnsflow.app.data.AppModule
import ru.dnsflow.app.data.CellsCloudSync
import ru.dnsflow.app.export.Export
import ru.dnsflow.app.picker.PickerState
import ru.dnsflow.app.picker.WhereOverlayService
import ru.dnsflow.app.update.Updater
import kotlin.system.exitProcess

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = App.instance
    val prefs = app.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var restoreError by remember { mutableStateOf(false) }
    // The picked backup waits here until the worker confirms that today's data is replaced.
    var restoreFrom by remember { mutableStateOf<android.net.Uri?>(null) }
    val acceptances by remember { app.dao.sessionSummaries() }.collectAsState(initial = emptyList())

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreFrom = uri }
    fun restore(uri: android.net.Uri) {
        scope.launch {
            if (Export.restoreBackup(context, uri)) {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                exitProcess(0)
            } else {
                restoreError = true
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        TopBar("Настройки и данные", onBack = onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
            SectionTitle("Модули и меню")
            var enabledModules by remember { mutableStateOf(prefs.enabledModules) }
            var moduleOrder by remember { mutableStateOf(prefs.moduleOrder) }
            Text(
                "Скройте лишние разделы или поднимите нужные выше.",
                fontSize = 12.sp,
                color = Color.Gray,
            )
            moduleOrder.forEachIndexed { idx, mod ->
                val isOn = mod in enabledModules
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(mod.title, fontSize = 15.sp)
                        Text(mod.subtitle, fontSize = 12.sp, color = Color.Gray)
                    }
                    TextButton(
                        enabled = idx > 0,
                        onClick = {
                            val next = moduleOrder.toMutableList()
                            next[idx] = next[idx - 1].also { next[idx - 1] = next[idx] }
                            moduleOrder = next
                            prefs.moduleOrder = next
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                    ) { Text("↑", fontSize = 18.sp) }
                    TextButton(
                        enabled = idx < moduleOrder.lastIndex,
                        onClick = {
                            val next = moduleOrder.toMutableList()
                            next[idx] = next[idx + 1].also { next[idx + 1] = next[idx] }
                            moduleOrder = next
                            prefs.moduleOrder = next
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                    ) { Text("↓", fontSize = 18.sp) }
                    Switch(
                        checked = isOn,
                        onCheckedChange = { checked ->
                            val next = enabledModules.toMutableSet()
                            if (checked) next += mod else if (next.size > 1) next -= mod
                            enabledModules = next
                            prefs.enabledModules = next
                            if (!checked && mod == AppModule.CELLS) {
                                PickerState.setWherePinned(false)
                                PickerState.setWebSalesActive(false)
                                PickerState.setDetectedProduct(null)
                                WhereOverlayService.sync(context)
                            } else if (checked && mod == AppModule.CELLS) {
                                PickerState.setWhereDismissedForRun(false)
                                WhereOverlayService.sync(context)
                            }
                        },
                    )
                }
            }
            Toggle(
                "Кнопка «Где?» поверх Веб-базы",
                "Показывается автоматически, только когда открыта Веб-база (нужны права поверх окон и спец. возможности)",
                prefs.overlayWhereEnabled,
            ) {
                prefs.overlayWhereEnabled = it
                if (!it) {
                    PickerState.setWherePinned(false)
                    PickerState.setWebSalesActive(false)
                    PickerState.setDetectedProduct(null)
                } else {
                    PickerState.setWhereDismissedForRun(false)
                }
                WhereOverlayService.sync(context)
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Общая база «Ячейки» и «Приёмки» (0 ₽)")
            Text(
                "Google Таблица + Apps Script (инструкция: docs/CELLS_FREE_DB_SETUP.md). " +
                    "Все изменения в ячейках и приёмках сохраняются локально и уходят в таблицу фоном; без URL работает только на этом телефоне.",
                fontSize = 12.sp,
                color = Color.Gray,
            )
            var bridgeUrl by remember { mutableStateOf(prefs.cellsBridgeUrl) }
            var storeKey by remember { mutableStateOf(prefs.cellsStoreKey) }
            var mirrorUrl by remember { mutableStateOf(prefs.cellsSnapshotUrl) }
            val syncStatus by CellsCloudSync.status.collectAsState()
            var syncMsg by remember { mutableStateOf<String?>(null) }
            var syncErr by remember { mutableStateOf(false) }
            OutlinedTextField(
                value = bridgeUrl,
                onValueChange = { bridgeUrl = it; prefs.cellsBridgeUrl = it },
                label = { Text("Адрес Google Apps Script") },
                placeholder = { Text("https://script.google.com/macros/s/…/exec") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = storeKey,
                onValueChange = { storeKey = it; prefs.cellsStoreKey = it },
                label = { Text("Ключ магазина STORE_KEY (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = mirrorUrl,
                onValueChange = { mirrorUrl = it; prefs.cellsSnapshotUrl = it },
                label = { Text("Резервное зеркало GitHub raw (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val statusLine = syncMsg ?: buildString {
                if (syncStatus.syncing) append("Синхронизация…")
                else if (syncStatus.lastError != null) append("Ошибка: ${syncStatus.lastError}")
                else if (syncStatus.lastOkAt > 0) append("Последний обмен: ${formatTime(syncStatus.lastOkAt)}")
                if (syncStatus.pendingCount > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("в очереди: ${syncStatus.pendingCount}")
                }
            }.takeIf { it.isNotBlank() }
            statusLine?.let {
                Text(
                    it,
                    fontSize = 12.sp,
                    color = if (syncErr || syncStatus.lastError != null) ProblemRed else OkGreen,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            OutlinedButton(
                enabled = !syncStatus.syncing && (bridgeUrl.isNotBlank() || mirrorUrl.isNotBlank()),
                onClick = {
                    syncMsg = null
                    scope.launch {
                        val res = CellsCloudSync.syncNow(forcePull = true)
                        res.onSuccess { msg ->
                            syncErr = false
                            syncMsg = "✓ $msg"
                        }.onFailure { err ->
                            syncErr = true
                            syncMsg = err.message ?: "Ошибка подключения"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                Text(if (syncStatus.syncing) "Синхронизация…" else "Синхронизировать ячейки сейчас")
            }
            val accStatus by AcceptanceCloudSync.status.collectAsState()
            OutlinedButton(
                enabled = !accStatus.syncing && bridgeUrl.isNotBlank(),
                onClick = {
                    syncMsg = null
                    scope.launch {
                        AcceptanceCloudSync.pushAllLocal()
                            .onSuccess { n ->
                                syncErr = false
                                syncMsg = "✓ Приёмок выгружено: $n"
                            }
                            .onFailure { err ->
                                syncErr = true
                                syncMsg = err.message ?: "Ошибка выгрузки приёмок"
                            }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Text(if (accStatus.syncing) "Выгрузка приёмок…" else "Выгрузить все локальные приёмки")
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Сканирование")
            Toggle("Предлагать EAN после грузового места", "Можно пропустить кнопкой", prefs.askEan) { prefs.askEan = it }
            Toggle("Звук при скане", null, prefs.sound) { prefs.sound = it }
            Toggle("Вибрация при скане", null, prefs.vibrate) { prefs.vibrate = it }

            var device by remember { mutableStateOf(prefs.deviceName) }
            OutlinedTextField(
                value = device,
                onValueChange = { device = it; prefs.deviceName = it },
                label = { Text("Имя телефона / сотрудника") },
                supportingText = { Text("Видно у мест после объединения приёмок") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Совместная приёмка")
            Toggle(
                "Быстрая связь через Wi‑Fi",
                "Выключено — телефоны связываются только по Bluetooth, Wi‑Fi не трогается. " +
                    "Включено — быстрее для очень длинных списков, но сервисы Google сами включают Wi‑Fi, и телефон подключается к сохранённой сети. " +
                    "Действует со следующего подключения.",
                prefs.syncUseWifi,
            ) { prefs.syncUseWifi = it }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Показ кодов для 1С")
            Toggle("Максимальная яркость", "Сканер 1С лучше читает яркий экран", prefs.reviewBrightness) { prefs.reviewBrightness = it }
            Toggle("Показывать штрихкод EAN под QR места", "Чтобы отсканировать и его в 1С", prefs.reviewShowEan) { prefs.reviewShowEan = it }
            Toggle(
                "Сначала места с маркировкой и EAN",
                "ГМ с кодом маркировки или EAN идут в начале списка и при делении, без них — в конце",
                prefs.codesFirst,
            ) { prefs.codesFirst = it }
            Toggle(
                "Делить КБТ поровну",
                "Холодильники, лари, стиралки, плиты/печи и большие ТВ распределяются поровну между частями",
                prefs.balanceKbt,
            ) { prefs.balanceKbt = it }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Подсказки")
            val hints = app.hints
            val hintsOn by hints.enabled.collectAsState()
            Toggle("Показывать подсказки на экранах", "Короткие советы, что для чего; каждую можно закрыть «Понятно»", hintsOn) {
                hints.setEnabled(it)
            }
            OutlinedButton(onClick = { hints.resetAll() }, modifier = Modifier.fillMaxWidth()) {
                Text("Показать все подсказки заново")
            }
            Text(
                "Значок ⓘ вверху экрана всегда объясняет его кнопки, даже когда подсказки выключены.",
                fontSize = 12.sp, color = Color.Gray,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Поиск товара на сайте DNS")
            Toggle("Искать товар по EAN автоматически", "Название, код и фото подгружаются в фоне", prefs.autoLookup) {
                prefs.autoLookup = it
                if (it) app.lookup.retryFailed()
            }
            OutlinedButton(
                onClick = { app.lookup.retryFailed(); toast(context, "Поиск ненайденных запущен — идёт в фоне") },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Повторить поиск ненайденных")
            }
            OutlinedButton(
                onClick = { app.lookup.recheckAll(); toast(context, "Перепроверка всех товаров запущена — идёт в фоне") },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Перепроверить все товары")
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Обновления")
            val update by Updater.state.collectAsState()
            Text(
                "Версия ${Updater.currentVersion(context)}" + when (update) {
                    Updater.State.Checking -> " · проверка…"
                    Updater.State.UpToDate -> " · последняя"
                    is Updater.State.Failed -> " · " + (update as Updater.State.Failed).message
                    else -> ""
                },
                fontSize = 14.sp,
            )
            OutlinedButton(
                onClick = { scope.launch { Updater.check(context, force = true) } },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Проверить обновления") }
            var showNews by remember { mutableStateOf(false) }
            TextButton(onClick = { showNews = true }, modifier = Modifier.fillMaxWidth()) { Text("Что нового в последних версиях") }
            if (showNews) WhatsNewSheet(WhatsNew.ENTRIES.take(2)) { showNews = false }
            UpdateCard()

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("Данные")
            Text(
                "Все приёмки и проблемные места хранятся в памяти телефона, пока вы их не удалите. " +
                    "Сделайте резервную копию перед сменой или сбросом телефона.",
                fontSize = 13.sp, color = Color.Gray,
            )
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { Export.shareAll(context) } }, modifier = Modifier.fillMaxWidth()) {
                    Text("Экспорт всех приёмок в CSV (Excel)")
                }
                OutlinedButton(onClick = { scope.launch { Export.shareBackup(context) } }, modifier = Modifier.fillMaxWidth()) {
                    Text("Резервная копия базы")
                }
                OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Восстановить из копии", color = ProblemRed)
                }
            }
        }
    }

    restoreFrom?.let { uri ->
        AlertDialog(
            onDismissRequest = { restoreFrom = null },
            title = { Text("Заменить данные копией?") },
            text = {
                Text(
                    "Сейчас на телефоне ${acceptancesCount(acceptances.size)}. Они будут заменены данными из выбранного файла. " +
                        "Текущая база на всякий случай сохранится в памяти телефона."
                )
            },
            confirmButton = { TextButton(onClick = { restoreFrom = null; restore(uri) }) { Text("Заменить", color = ProblemRed) } },
            dismissButton = { TextButton(onClick = { restoreFrom = null }) { Text("Отмена") } },
        )
    }

    if (restoreError) {
        AlertDialog(
            onDismissRequest = { restoreError = false },
            title = { Text("Не удалось восстановить") },
            text = { Text("Выбранный файл не похож на резервную копию приложения.") },
            confirmButton = { TextButton(onClick = { restoreError = false }) { Text("OK") } },
        )
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, initial: Boolean, onChange: (Boolean) -> Unit) {
    // Keyed on [initial] so a change made elsewhere (e.g. «Показать все подсказки заново») shows up.
    var checked by remember(initial) { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            subtitle?.let { Text(it, fontSize = 12.sp, color = Color.Gray) }
        }
        Switch(checked = checked, onCheckedChange = { checked = it; onChange(it) })
    }
}

private fun toast(context: android.content.Context, text: String) =
    android.widget.Toast.makeText(context.applicationContext, text, android.widget.Toast.LENGTH_SHORT).show()
