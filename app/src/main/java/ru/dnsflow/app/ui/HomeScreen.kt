package ru.dnsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.AppModule
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.ui.help.HelpButton
import ru.dnsflow.app.ui.help.Hint
import ru.dnsflow.app.ui.help.HintCard
import ru.dnsflow.app.ui.help.ScreenHelp
import ru.dnsflow.app.update.Updater

@Composable
fun HomeScreen(
    openReceive: (Long) -> Unit,
    openReview: (Long) -> Unit,
    openJoin: () -> Unit,
    openCells: () -> Unit,
    openPicker: () -> Unit,
    openTransits: () -> Unit,
    openHistory: () -> Unit,
    openProblems: () -> Unit,
    openSettings: () -> Unit,
) {
    val app = App.instance
    val dao = app.dao
    val open by remember { dao.openSession() }.collectAsState(initial = null)
    val pendingCheck by remember { dao.pendingCheck() }.collectAsState(initial = null)
    val problemCount by remember { dao.openProblemCount() }.collectAsState(initial = 0)
    val summaries by remember { dao.sessionSummaries() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var confirmNew by remember { mutableStateOf(false) }
    var confirmFinishOpen by remember { mutableStateOf(false) }
    var confirmDismissCheck by remember { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var enabledModules by remember { mutableStateOf(app.prefs.enabledModules) }
    var moduleOrder by remember { mutableStateOf(app.prefs.moduleOrder) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabledModules = app.prefs.enabledModules
                moduleOrder = app.prefs.moduleOrder
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // Acceptances opened by mistake and never scanned into do not pile up in the history.
    LaunchedEffect(summaries, open) {
        val now = System.currentTimeMillis()
        summaries.filter {
            it.placeCount == 0 && it.session.id != open?.id && it.session.syncRole == 0 && now - it.session.createdAt > EMPTY_KEEP_MS
        }.forEach { Repo.deleteSession(it.session.id) }
    }

    Column(Modifier.fillMaxSize().background(Surfaces.Screen).safeDrawingPadding().padding(16.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 2.dp)) {
                Text("Приёмка", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                HelpButton(ScreenHelp.HOME, tint = Orange)
            }
            HintCard(Hint.HOME_FLOW)
            UpdateCard()

            // Work in progress stays at the very top: one tap to resume, or close directly if done/abandoned.
            open?.let { s ->
                val count = summaries.firstOrNull { it.session.id == s.id }?.placeCount ?: 0
                WorkCard(
                    title = "Идёт сканирование",
                    subtitle = "${s.title}  ·  ${placesCount(count)}",
                    action = "Продолжить",
                    onClick = { openReceive(s.id) },
                    secondaryAction = if (count == 0) "Удалить" else "Завершить",
                    onSecondaryClick = { confirmFinishOpen = true },
                )
            }
            pendingCheck?.let { c ->
                val total = summaries.firstOrNull { it.session.id == c.session.id }?.placeCount ?: 0
                val isSplit = c.session.splitParts > 1 && c.session.myPart > 0
                val sub = if (isSplit) {
                    "${c.session.title}  ·  моя часть ${c.session.myPart}, осталось ${c.remaining}"
                } else {
                    "${c.session.title}  ·  осталось ${c.remaining} из $total"
                }
                WorkCard(
                    title = "Не все коды показаны в 1С",
                    subtitle = sub,
                    action = "Продолжить показ",
                    onClick = { openReview(c.session.id) },
                    secondaryAction = "Готово",
                    onSecondaryClick = { confirmDismissCheck = true },
                )
            }

            // Clean Material 3 module cards (user controls visibility & order in Settings).
            moduleOrder.filter { it in enabledModules }.forEach { module ->
                when (module) {
                    AppModule.RECEIVE -> ModuleCard(
                        icon = Icons.Default.Add,
                        accent = Orange,
                        title = "Приёмка",
                        subtitle = "Новая машина и показ для 1С",
                        onClick = {
                            if (open != null) confirmNew = true else scope.launch { openReceive(Repo.newSession()) }
                        },
                        trailing = {
                            OutlinedButton(
                                onClick = openJoin,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Вместе", fontSize = 13.sp, maxLines = 1)
                            }
                        },
                    )
                    AppModule.CELLS -> ModuleCard(
                        icon = Icons.Default.Place,
                        accent = Color(0xFF1565C0),
                        title = "Ячейки",
                        subtitle = "Склад · Стекло · Тэнт · локальники",
                        onClick = openCells,
                    )
                    AppModule.PICKER -> ModuleCard(
                        icon = Icons.Default.Build,
                        accent = Color(0xFF455A64),
                        title = "Наборщик",
                        subtitle = "Плавающая панель для Веб-базы",
                        onClick = openPicker,
                    )
                    AppModule.TRANSITS -> ModuleCard(
                        icon = Icons.Default.Search,
                        accent = Color(0xFF2E7D32),
                        title = "Транзиты",
                        subtitle = "Незакрытые ГМ и сращивание EAN",
                        onClick = openTransits,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("История", Icons.AutoMirrored.Filled.List, Modifier.weight(1f), onClick = openHistory)
            Tile(
                if (problemCount > 0) "Проблемы ($problemCount)" else "Проблемы",
                Icons.Default.Warning,
                Modifier.weight(1f),
                alert = problemCount > 0,
                onClick = openProblems,
            )
            Tile("Настройки", Icons.Default.Settings, Modifier.weight(1f), onClick = openSettings)
        }
    }

    if (confirmNew) open?.let { s ->
        val count = summaries.firstOrNull { it.session.id == s.id }?.placeCount ?: 0
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text("Начать новую приёмку?") },
            text = { Text("Сейчас идёт «${s.title}» (${placesCount(count)}). Она останется в истории, продолжить её можно оттуда.") },
            confirmButton = { TextButton(onClick = { confirmNew = false; scope.launch { openReceive(Repo.newSession()) } }) { Text("Начать новую") } },
            dismissButton = { TextButton(onClick = { confirmNew = false; openReceive(s.id) }) { Text("Продолжить текущую") } },
        )
    }

    if (confirmFinishOpen) open?.let { s ->
        val count = summaries.firstOrNull { it.session.id == s.id }?.placeCount ?: 0
        AlertDialog(
            onDismissRequest = { confirmFinishOpen = false },
            title = { Text(if (count == 0) "Удалить пустую приёмку?" else "Завершить сканирование?") },
            text = {
                Text(
                    if (count == 0) "В «${s.title}» нет ни одного места. Убрать её с главного экрана?"
                    else "«${s.title}» (${placesCount(count)}) будет завершена и останется в истории."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmFinishOpen = false
                    scope.launch {
                        if (count == 0) Repo.deleteSession(s.id) else Repo.finishSession(s.id)
                    }
                }) { Text(if (count == 0) "Удалить" else "Завершить") }
            },
            dismissButton = { TextButton(onClick = { confirmFinishOpen = false }) { Text("Отмена") } },
        )
    }

    if (confirmDismissCheck) pendingCheck?.let { c ->
        val isSplit = c.session.splitParts > 1 && c.session.myPart > 0
        AlertDialog(
            onDismissRequest = { confirmDismissCheck = false },
            title = { Text("Убрать карточку с главного?") },
            text = {
                Text(
                    if (isSplit) "Отметить оставшиеся места вашей части (${c.remaining}) в «${c.session.title}» как показанные в 1С?"
                    else "Отметить все оставшиеся места (${c.remaining}) в «${c.session.title}» как показанные в 1С?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDismissCheck = false
                    scope.launch {
                        Repo.markAllVerified(c.session.id, if (isSplit) c.session.myPart else 0)
                    }
                }) { Text("Отметить готовым") }
            },
            dismissButton = { TextButton(onClick = { confirmDismissCheck = false }) { Text("Отмена") } },
        )
    }
}

private const val EMPTY_KEEP_MS = 60 * 60 * 1000L

@Composable
private fun ModuleCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Color.Black)
                Text(subtitle, fontSize = 12.sp, color = Color.Gray, maxLines = 1)
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            } else {
                Text("›", fontSize = 24.sp, color = Color.LightGray, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
private fun WorkCard(
    title: String,
    subtitle: String,
    action: String,
    onClick: () -> Unit,
    secondaryAction: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, fontSize = 13.sp, color = Color.DarkGray, maxLines = 2)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onClick, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Default.PlayArrow, null)
                    Spacer(Modifier.width(4.dp))
                    Text(action, fontSize = 15.sp, maxLines = 1)
                }
                if (secondaryAction != null && onSecondaryClick != null) {
                    OutlinedButton(
                        onClick = onSecondaryClick,
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(secondaryAction, fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(text: String, icon: ImageVector, modifier: Modifier, alert: Boolean = false, onClick: () -> Unit) {
    Card(
        modifier.height(72.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (alert) ProblemRed else Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            Modifier.fillMaxSize().padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, tint = if (alert) Color.White else Color(0xFF424242))
            Spacer(Modifier.height(3.dp))
            Text(text, fontSize = 12.sp, maxLines = 1, fontWeight = FontWeight.Medium, color = if (alert) Color.White else Color(0xFF424242))
        }
    }
}

/** A newer version on GitHub: shown on the home screen only, so scanning is never interrupted. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val state by Updater.state.collectAsState()
    LaunchedEffect(Unit) { Updater.check(context) }
    val release = when (val st = state) {
        is Updater.State.Available -> st.release
        is Updater.State.Downloading -> st.release
        is Updater.State.NeedsPermission -> st.release
        is Updater.State.Failed -> st.release
        else -> null
    } ?: return
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Доступна версия ${release.version}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (release.notes.isNotBlank()) Text(
                release.notes.lines().joinToString("\n") { it.trim().replaceFirst(Regex("^[-*] "), "• ") },
                fontSize = 13.sp, color = Color.DarkGray, maxLines = 6,
            )
            when (val st = state) {
                is Updater.State.Downloading -> Text("Скачивание… ${st.percent}%", fontSize = 14.sp)
                is Updater.State.NeedsPermission ->
                    Text("Разрешите установку из этого приложения и нажмите «Установить»", fontSize = 13.sp, color = ProblemRed)
                is Updater.State.Failed -> Text(st.message, fontSize = 13.sp, color = ProblemRed)
                else -> {}
            }
            Button(
                onClick = { App.instance.scope.launch { Updater.install(context.applicationContext, release) } },
                enabled = state !is Updater.State.Downloading,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
            ) {
                Text(if (state is Updater.State.NeedsPermission) "Установить" else "Обновить", fontSize = 15.sp)
            }
        }
    }
}
