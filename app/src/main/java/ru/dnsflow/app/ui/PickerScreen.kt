package ru.dnsflow.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ru.dnsflow.app.BuildConfig
import ru.dnsflow.app.export.Export
import ru.dnsflow.app.picker.ListStitcher
import ru.dnsflow.app.picker.PickStatus
import ru.dnsflow.app.picker.PickerOverlayService
import ru.dnsflow.app.picker.PickerState
import ru.dnsflow.app.picker.WebSalesAccessibilityService
import ru.dnsflow.app.ui.help.ScreenHelp

/** Merged "Наборщик" module inside DnsFlow (shares the unified Веб-база AccessibilityService). */
@Composable
fun PickerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val st by PickerState.state.collectAsState()
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var pasting by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val dumpFile = remember { Export.exportFile(context, WebSalesAccessibilityService.DUMP_FILE) }
    var dumpBytes by remember { mutableStateOf(if (dumpFile.exists()) dumpFile.length() else 0L) }

    LaunchedEffect(Unit) { PickerState.init(context) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayOk = Settings.canDrawOverlays(context)
                dumpBytes = if (dumpFile.exists()) dumpFile.length() else 0L
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val ready = overlayOk && st.serviceConnected

    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar("Наборщик", subtitle = "Автосбор и ввод кодов для Веб-базы", onBack = onBack, help = ScreenHelp.PICKER)

        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PermRow(
                title = "1. Поверх других окон",
                granted = overlayOk,
                onEnable = {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                },
            )
            PermRow(
                title = "2. Спец. возможности (единая служба)",
                granted = st.serviceConnected,
                onEnable = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            )
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Нажимать поиск сразу", fontWeight = FontWeight.Medium)
                        Text("После вставки кода отправлять поиск автоматически", fontSize = 12.sp, color = Color.Gray)
                    }
                    Switch(checked = st.autoSearch, onCheckedChange = { PickerState.setAutoSearch(it) })
                }
            }
            Button(
                onClick = {
                    if (!overlayOk) {
                        Toast.makeText(context, "Сначала разрешите показ поверх окон", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val intent = Intent(context, PickerOverlayService::class.java)
                    if (st.pickerOverlayVisible) {
                        context.stopService(intent)
                    } else {
                        ContextCompat.startForegroundService(context, intent)
                        context.packageManager.getLaunchIntentForPackage(PickerState.WEBSALES_PACKAGE)?.let { launch ->
                            context.startActivity(launch)
                        }
                    }
                },
                enabled = ready || st.pickerOverlayVisible,
                colors = ButtonDefaults.buttonColors(containerColor = if (st.pickerOverlayVisible) ProblemRed else Orange),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Text(
                    if (st.pickerOverlayVisible) "Скрыть панель" else "Показать панель и открыть Веб-базу",
                    fontSize = 16.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pasting = true }, modifier = Modifier.weight(1f)) { Text("Вставить", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        val text = st.items.joinToString("\n") { if (it.name.isBlank()) it.code else "${it.code} ${it.name}" }
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("список кодов", text))
                        Toast.makeText(context, "Скопировано: ${st.items.size}", Toast.LENGTH_SHORT).show()
                    },
                    enabled = st.items.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("Копировать", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        if (st.deferredCount > 0) confirmClearAll = true else PickerState.clear()
                    },
                    enabled = st.items.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("Очистить", color = ProblemRed, maxLines = 1) }
            }
            if (st.doneCount > 0) {
                OutlinedButton(
                    onClick = { PickerState.clearFinished() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (st.deferredCount > 0) "Убрать набранные (${st.doneCount}), оставить отложенные (${st.deferredCount})"
                        else "Убрать набранные (${st.doneCount})",
                    )
                }
            }
            if (BuildConfig.DEBUG && dumpBytes > 0L) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { Export.share(context, dumpFile, "text/plain") },
                        modifier = Modifier.weight(1f),
                    ) { Text("Отправить дамп (${(dumpBytes / 1024).coerceAtLeast(1)} КБ)", maxLines = 1) }
                    OutlinedButton(
                        onClick = {
                            dumpFile.delete()
                            dumpBytes = 0L
                        },
                    ) { Text("Сброс") }
                }
            }
            Text(
                if (st.items.isEmpty()) "Собранных кодов нет — нажмите «Старт» на панели в «Наборе с приема»."
                else "Всего: ${st.items.size} · осталось: ${st.pendingCount} · позже: ${st.deferredCount} · набрано: ${st.doneCount}",
                fontSize = 13.sp,
                color = Color.DarkGray,
            )
        }

        LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            itemsIndexed(st.items) { idx, item ->
                val bg = when {
                    idx == st.cursor -> Color(0xFFFFF3E0)
                    item.status == PickStatus.DEFERRED -> Color(0xFFFFFBEB)
                    item.status == PickStatus.DONE -> Color(0xFFF1F8E9)
                    else -> Color.White
                }
                val codeColor = when (item.status) {
                    PickStatus.DEFERRED -> Color(0xFFD97706)
                    PickStatus.DONE -> OkGreen
                    PickStatus.PENDING -> Orange
                }
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    colors = CardDefaults.cardColors(containerColor = bg),
                ) {
                    Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${idx + 1}.", color = Color.Gray, modifier = Modifier.width(30.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(item.code, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = codeColor)
                                when (item.status) {
                                    PickStatus.DEFERRED -> Text("ПОЗЖЕ", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB45309))
                                    PickStatus.DONE -> Text("✓", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OkGreen)
                                    PickStatus.PENDING -> Unit
                                }
                            }
                            if (item.name.isNotBlank()) Text(item.name, fontSize = 13.sp, maxLines = 1)
                        }
                        TextButton(
                            onClick = {
                                val next = when (item.status) {
                                    PickStatus.PENDING -> PickStatus.DEFERRED
                                    PickStatus.DEFERRED -> PickStatus.PENDING
                                    PickStatus.DONE -> PickStatus.PENDING
                                }
                                PickerState.setItemStatus(idx, next)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                when (item.status) {
                                    PickStatus.PENDING -> "Позже"
                                    PickStatus.DEFERRED -> "Вернуть"
                                    PickStatus.DONE -> "Повторить"
                                },
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                        IconButton(onClick = { PickerState.removeAt(idx) }) {
                            Icon(Icons.Default.Delete, "Удалить", tint = Color.Gray)
                        }
                    }
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Есть отложенные (${st.deferredCount})") },
            text = { Text("Можно убрать только набранные и оставить отложенные, чтобы не потерять их.") },
            confirmButton = {
                TextButton(onClick = {
                    PickerState.clearFinished()
                    confirmClearAll = false
                }) { Text("Оставить отложенные") }
            },
            dismissButton = {
                TextButton(onClick = {
                    PickerState.clear()
                    confirmClearAll = false
                }) { Text("Удалить всё", color = ProblemRed) }
            },
        )
    }

    if (pasting) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pasting = false },
            title = { Text("Вставить список кодов") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("5973131 Смазка\n9377390 Компрессор") },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = ListStitcher.parseManual(text)
                    PickerState.setItems(parsed, cursor = 0, status = "Загружено: ${parsed.size}")
                    pasting = false
                }) { Text("Загрузить") }
            },
            dismissButton = { TextButton(onClick = { pasting = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun PermRow(title: String, granted: Boolean, onEnable: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            if (granted) {
                Text("Включено", color = OkGreen, fontWeight = FontWeight.Bold)
            } else {
                Button(onClick = onEnable, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Включить", fontSize = 13.sp)
                }
            }
        }
    }
}
