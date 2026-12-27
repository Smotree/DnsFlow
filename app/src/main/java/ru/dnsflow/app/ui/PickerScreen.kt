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
import ru.dnsflow.app.picker.ListStitcher
import ru.dnsflow.app.picker.PickerOverlayService
import ru.dnsflow.app.picker.PickerState
import ru.dnsflow.app.ui.help.ScreenHelp

/** Merged "Наборщик" module inside DnsFlow (shares the unified Веб-база AccessibilityService). */
@Composable
fun PickerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val st by PickerState.state.collectAsState()
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var pasting by remember { mutableStateOf(false) }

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
            if (event == Lifecycle.Event.ON_RESUME) overlayOk = Settings.canDrawOverlays(context)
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
                OutlinedButton(onClick = { pasting = true }, modifier = Modifier.weight(1f)) { Text("Вставить") }
                OutlinedButton(
                    onClick = {
                        val text = st.items.joinToString("\n") { if (it.name.isBlank()) it.code else "${it.code} ${it.name}" }
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("список кодов", text))
                        Toast.makeText(context, "Скопировано: ${st.items.size}", Toast.LENGTH_SHORT).show()
                    },
                    enabled = st.items.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("Копировать") }
                OutlinedButton(
                    onClick = { PickerState.clear() },
                    enabled = st.items.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("Очистить", color = ProblemRed) }
            }
            Text(
                if (st.items.isEmpty()) "Собранных кодов нет — нажмите «Старт» на панели в «Наборе с приема»."
                else "Кодов: ${st.items.size} · следующий: ${st.cursor + 1} (${st.status})",
                fontSize = 13.sp,
                color = Color.DarkGray,
            )
        }

        LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            itemsIndexed(st.items) { idx, item ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    colors = CardDefaults.cardColors(containerColor = if (idx == st.cursor) Color(0xFFFFF3E0) else Color.White),
                ) {
                    Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${idx + 1}.", color = Color.Gray, modifier = Modifier.width(32.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.code, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Orange)
                            if (item.name.isNotBlank()) Text(item.name, fontSize = 13.sp, maxLines = 1)
                        }
                        IconButton(onClick = { PickerState.removeAt(idx) }) {
                            Icon(Icons.Default.Delete, "Удалить", tint = Color.Gray)
                        }
                    }
                }
            }
        }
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
