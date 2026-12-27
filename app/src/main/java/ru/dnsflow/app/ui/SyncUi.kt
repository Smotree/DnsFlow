package ru.dnsflow.app.ui

import androidx.compose.material3.OutlinedTextField
import ru.dnsflow.app.App
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.dnsflow.app.data.AcceptanceCloudSync
import ru.dnsflow.app.scan.Feedback
import ru.dnsflow.app.scan.ScannerView
import ru.dnsflow.app.sync.Sync

/** Asks for the Bluetooth / nearby-devices permissions, then runs the action. */
@Composable
fun rememberSyncPermissions(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var denied by remember { mutableStateOf(false) }
    // Before the first joint work: a name the colleague can read instead of the phone model.
    var askName by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) pending?.invoke() else denied = true
        pending = null
    }
    if (denied) {
        AlertDialog(
            onDismissRequest = { denied = false },
            title = { Text("Нужны разрешения") },
            text = { Text("Для связи телефонов напрямую нужны «Устройства поблизости» и «Местоположение». Разрешите их и включите Bluetooth.") },
            confirmButton = { TextButton(onClick = { denied = false }) { Text("OK") } },
        )
    }
    fun withGrants(action: () -> Unit) {
        val missing = Sync.permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) action() else {
            pending = action
            launcher.launch(missing.toTypedArray())
        }
    }
    askName?.let { next ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
            title = { Text("Как вас зовут?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Имя увидит коллега: в списке телефонов и у мест, которые вы отсканировали. Поменять можно в настройках.", fontSize = 14.sp)
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, placeholder = { Text("Например, Иван") })
                }
            },
            confirmButton = {
                TextButton(onClick = { App.instance.prefs.deviceName = name; askName = null; withGrants(next) }, enabled = name.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { askName = null; withGrants(next) }) { Text("Пропустить") } },
        )
    }
    return { action -> if (App.instance.prefs.hasOwnName) withGrants(action) else askName = action }
}

/** One-line status of the shared acceptance, shown under the top bar. */
@Composable
fun SyncBanner(sessionId: Long, onClick: () -> Unit) {
    val s by Sync.state.collectAsState()
    val context = LocalContext.current
    val withPermissions = rememberSyncPermissions()
    if (s.role == Sync.Role.NONE || s.sessionId != sessionId) return
    val photosLeft by Sync.photosPending.collectAsState()
    // With an error, a tap fixes what is missing (permissions, location or Bluetooth switch) and retries.
    val fix: () -> Unit = {
        withPermissions {
            val settings = when {
                !Sync.bluetoothReady() -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
                !Sync.locationOn() -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
                else -> null
            }
            settings?.let {
                context.startActivity(android.content.Intent(it).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Sync.retry()
        }
    }
    val text = when {
        s.error != null -> "Связь: ${s.error}"
        s.outdated.isNotEmpty() ->
            "Обновите приложение на телефоне «${s.outdated.joinToString("», «")}»: в старой версии могут теряться части ГМ и включаться Wi-Fi"
        s.role == Sync.Role.HOST && s.peers.isEmpty() -> "Совместная приёмка: ждём подключения — нажмите, чтобы показать QR"
        s.peers.isEmpty() -> "Ищем телефон «${s.hostName}»… держите телефоны рядом"
        else -> "В приёмке ${teamCount(s.team.size)}: ${s.team.joinToString { it.name }} · список общий" +
            (if (photosLeft > 0) " · отправляется фото: $photosLeft" else "")
    }
    val color = when {
        s.error != null -> ProblemRed
        s.outdated.isNotEmpty() -> Color(0xFFE65100)
        s.peers.isEmpty() -> Color(0xFF8D6E00)
        else -> OkGreen
    }
    TextButton(
        onClick = if (s.error != null) fix else onClick,
        modifier = Modifier.fillMaxWidth().background(color),
        shape = androidx.compose.ui.graphics.RectangleShape,
    ) {
        if (s.peers.isEmpty() && s.error == null) {
            CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/**
 * Host side: invite QR for the other phones, who is in the team, split and stop.
 * [onSplit] opens the split of the 1C check between the team (null where it is offered elsewhere).
 */
@Composable
fun ShareDialog(sessionId: Long, onDismiss: () -> Unit, onJoinOther: (() -> Unit)? = null, onSplit: (() -> Unit)? = null) {
    val s by Sync.state.collectAsState()
    val hosting = s.role == Sync.Role.HOST && s.sessionId == sessionId
    val guest = s.role == Sync.Role.GUEST && s.sessionId == sessionId
    LaunchedEffect(Unit) { if (!guest) Sync.host(sessionId) }
    var confirmStop by remember { mutableStateOf(false) }
    var forIphone by remember { mutableStateOf(false) }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Отключить совместную работу?") },
            text = { Text("Телефоны перестанут обмениваться местами. Чтобы снова работать вместе, коллеге придётся заново отсканировать QR.") },
            confirmButton = { TextButton(onClick = { confirmStop = false; Sync.stop(); onDismiss() }) { Text("Отключить", color = ProblemRed) } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Отмена") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (guest) "Совместная приёмка" else "Сканировать вместе") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (hosting) {
                    val canIphone = s.uid.isNotBlank() && AcceptanceCloudSync.isConfigured
                    if (canIphone) {
                        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(
                                selected = !forIphone,
                                onClick = { forIphone = false },
                                label = { Text("Android (BT)") },
                            )
                            androidx.compose.material3.FilterChip(
                                selected = forIphone,
                                onClick = { forIphone = true },
                                label = { Text("iPhone (облако)") },
                            )
                        }
                    }
                    if (!forIphone || !canIphone) {
                        Text("На втором Android: главный экран → «Вместе» → наведите на этот QR.", fontSize = 13.sp)
                        CodeImage(Sync.inviteText(s), "QR_CODE", Modifier.fillMaxWidth(0.8f).aspectRatio(1f))
                    } else {
                        val context = LocalContext.current
                        val joinUrl = AcceptanceCloudSync.iPhoneJoinUrl(s.uid)
                        Text("На iPhone: просто наведите обычную камеру на этот QR — откроется общая приёмка в Safari.", fontSize = 13.sp)
                        CodeImage(joinUrl, "QR_CODE", Modifier.fillMaxWidth(0.78f).aspectRatio(1f))
                        TextButton(onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "Присоединяйся к приёмке: $joinUrl")
                            }
                            context.startActivity(android.content.Intent.createChooser(send, "Ссылка для iPhone"))
                        }) { Text("Отправить ссылку для iPhone") }
                    }
                }
                if (guest) Text("Вы подключаетесь к телефону «${s.hostName}». Сканы сразу видны у всех.", fontSize = 13.sp)
                Text(
                    if (s.peers.isEmpty()) "Подключённых телефонов нет"
                    else "В приёмке ${teamCount(s.team.size)}: ${s.team.joinToString { it.name }}",
                    fontWeight = FontWeight.Bold,
                )
                s.error?.let { Text(it, color = ProblemRed, fontSize = 12.sp) }
                if (s.peers.isNotEmpty()) {
                    Text(
                        "Когда закончите сканировать, нажмите «Готово» — приложение предложит разделить коды для 1С на всех.",
                        fontSize = 12.sp, color = Color.Gray,
                    )
                    onSplit?.let { split ->
                        Button(onClick = { onDismiss(); split() }, modifier = Modifier.fillMaxWidth()) {
                            Text("Разделить коды для 1С на ${teamCount(s.team.size)}…")
                        }
                    }
                }
                if (onJoinOther != null && !guest) {
                    TextButton(onClick = { Sync.stop(); onDismiss(); onJoinOther() }) {
                        Text("Старший — другой телефон? Присоединить эту приёмку к нему", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                TextButton(onClick = { confirmStop = true }) { Text("Отключить совместную работу", color = ProblemRed) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

/** Guest side: scan the host's invite QR (Android Bluetooth Nearby OR iPhone cloud QR). */
@Composable
fun JoinScreen(fromSessionId: Long?, onBack: () -> Unit, joined: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val withPermissions = rememberSyncPermissions()
    var joining by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Наведите камеру на QR приглашения от коллеги (Android или iPhone)") }
    Column(Modifier.fillMaxSize().background(Color(0xFF333333))) {
        TopBar(
            "Присоединиться к приёмке",
            subtitle = if (fromSessionId != null) "Уже отсканированные места этой приёмки объединятся с общей" else null,
            onBack = onBack,
        )
        ScannerView(Modifier.fillMaxWidth().height(380.dp), paused = joining) { raw, _ ->
            if (joining) return@ScannerView
            val cloudUid = AcceptanceCloudSync.parseJoinUid(raw)
            if (cloudUid != null) {
                if (!AcceptanceCloudSync.isConfigured) {
                    message = "Общая база не настроена в Настройках"
                    Feedback.error(context)
                    return@ScannerView
                }
                Feedback.ok(context)
                joining = true
                message = "Подключение к общей приёмке (iPhone / облако)…"
                scope.launch {
                    val res = AcceptanceCloudSync.downloadToLocal(cloudUid)
                    res.onSuccess { targetId ->
                        if (fromSessionId != null && fromSessionId != targetId) {
                            ru.dnsflow.app.data.Repo.absorbSession(fromSessionId, targetId)
                        }
                        ru.dnsflow.app.data.Repo.recordParticipants(targetId, listOf(ru.dnsflow.app.App.instance.prefs.deviceName))
                        joined(targetId)
                    }.onFailure { err ->
                        joining = false
                        message = err.message ?: "Не удалось загрузить приёмку"
                        Feedback.error(context)
                    }
                }
                return@ScannerView
            }
            if (!Sync.isInvite(raw)) {
                message = "Это не QR приглашения. Откройте приёмку на другом телефоне и нажмите «Вместе»"
                Feedback.error(context)
                return@ScannerView
            }
            Feedback.ok(context)
            withPermissions {
                joining = true
                scope.launch {
                    Sync.join(raw, fromSessionId)?.let(joined) ?: run {
                        joining = false
                        message = "Не удалось прочитать приглашение"
                    }
                }
            }
        }
        Text(message, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(16.dp))
        Text(
            "Android ↔ Android соединяются по Bluetooth. Android ↔ iPhone — через вашу общую Google Таблицу.",
            color = Color.LightGray, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

/** Turns the shared mode back on after an app restart AND polls the cloud sheet for iPhone scans. */
@Composable
fun ResumeSync(sessionId: Long) {
    LaunchedEffect(sessionId) {
        ru.dnsflow.app.App.instance.dao.session(sessionId)?.let(Sync::resume)
        if (!AcceptanceCloudSync.isConfigured) return@LaunchedEffect
        // First push immediately so an iPhone joining sees this acceptance right away.
        AcceptanceCloudSync.markDirty(sessionId, immediate = true)
        while (true) {
            delay(10_000L)
            AcceptanceCloudSync.pullAndMergeSession(sessionId)
        }
    }
}
