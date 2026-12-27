package ru.dnsflow.app.ui

import androidx.compose.runtime.saveable.rememberSaveable
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.ui.help.Hint
import ru.dnsflow.app.ui.help.HintCard
import ru.dnsflow.app.ui.help.ScreenHelp
import androidx.compose.foundation.background
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.data.SessionParticipants
import ru.dnsflow.app.export.Export
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

@Composable
fun SessionScreen(
    sessionId: Long,
    onBack: () -> Unit,
    initialQuery: String = "",
    openReview: (placeId: Long, part: Int) -> Unit,
    openReceive: () -> Unit,
    openJoin: (Long) -> Unit,
) {
    val app = App.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by remember { app.dao.sessionFlow(sessionId) }.collectAsState(initial = null)
    val places by remember { app.dao.places(sessionId) }.collectAsState(initial = emptyList())
    val products by remember { app.dao.products() }.collectAsState(initial = emptyList())
    val productMap = remember(products) { products.associateBy { it.ean } }
    val markedEans by remember { app.dao.markedEans() }.collectAsState(initial = emptyList())
    val markedSet = remember(markedEans) { markedEans.toSet() }
    var selected by remember { mutableStateOf<Place?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<String?>(null) }
    var showShare by remember { mutableStateOf(false) }
    var showSplit by remember { mutableStateOf(false) }
    val withPermissions = rememberSyncPermissions()
    val undo = rememberUndoBar()
    ResumeSync(sessionId)

    var menu by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar(session?.title ?: "", subtitle = session?.let { s ->
            placesCount(places.size) + "  ·  " + (if (s.finishedAt == null) "идёт сканирование" else "сканирование завершено")
        }, onBack = onBack, help = ScreenHelp.SESSION) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Ещё", tint = Color.White) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Переименовать") }, onClick = { menu = false; rename = session?.title ?: "" })
                    DropdownMenuItem(text = { Text("Удалить приёмку", color = ProblemRed) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        SyncBanner(sessionId) { showShare = true }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // The numbers that matter at a glance.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val extra = places.sumOf { it.pieces - 1 }
                Stat(if (extra > 0) "мест (+$extra отд.)" else "мест", "${places.size}", Modifier.weight(1f))
                Stat("в 1С", "${places.count { it.verified }}/${places.size}", Modifier.weight(1f), good = places.isNotEmpty() && places.all { it.verified })
                Stat("проблем", "${places.count { it.problem && !it.problemResolved }}", Modifier.weight(1f), bad = places.any { it.problem && !it.problemResolved })
            }
            session?.let { s ->
                SessionParticipants.formatLine(SessionParticipants.of(s, places))?.let { line ->
                    Text(line, fontSize = TextSizes.Small, color = Color(0xFF1565C0), fontWeight = FontWeight.Medium)
                }
            }
            // Main action.
            val s = session
            val split = s != null && s.splitParts > 1 && s.myPart > 0
            val mine = if (split) places.filter { it.part == s!!.myPart } else places
            val left = mine.count { !it.verified }
            Button(
                onClick = { openReview(-1, -1) },
                enabled = mine.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                val what = if (split) "Мои коды для 1С (часть ${s!!.myPart} из ${s.splitParts})" else "Коды для 1С"
                Text(
                    when {
                        left == mine.size -> "$what"
                        left > 0 -> "$what — осталось $left"
                        else -> "$what — все показаны"
                    },
                    fontSize = 16.sp,
                )
            }
            if (s != null && s.splitParts > 1) {
                val noPart = places.count { it.part == 0 }
                Text(
                    (1..s.splitParts).joinToString("  ·  ") { k ->
                        val inPart = places.filter { it.part == k }
                        "Часть $k: ${inPart.count { it.verified }}/${inPart.size}"
                    } + (if (noPart > 0) "  ·  без части: $noPart" else ""),
                    fontSize = 13.sp, fontWeight = FontWeight.Medium,
                )
                TextButton(onClick = { openReview(-1, 0) }) { Text("Показать все коды, не только мои") }
            }

            // Everything else in one row.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionTile("Сканировать", Modifier.weight(1f)) { scope.launch { Repo.reopenSession(sessionId); openReceive() } }
                ActionTile("Вместе", Modifier.weight(1f)) { withPermissions { showShare = true } }
                ActionTile("Разделить", Modifier.weight(1f), enabled = places.isNotEmpty()) { showSplit = true }
                ActionTile("Excel", Modifier.weight(1f)) { scope.launch { Export.shareSession(context, sessionId) } }
            }
        }
        var query by rememberSaveable { mutableStateOf(initialQuery) }
        val shown = remember(places, productMap, query) {
            val q = SearchQuery.of(query)
            places.filter { Search.matches(it, productMap[it.ean], q) }
        }
        Column(Modifier.padding(horizontal = Dimens.ListPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SmallGap)) {
            HintCard(Hint.SESSION_PLACES)
            if (places.isNotEmpty()) {
                PlaceSearchField(query, { query = it }, Modifier.fillMaxWidth())
                SearchCaption(
                    query, shown.size, places.size,
                    idleText = "Нажмите на место — его коды для 1С и действия",
                    modifier = Modifier.padding(start = Dimens.CaptionIndent),
                )
            }
        }
        if (places.isEmpty()) {
            EmptyState("В приёмке пока нет мест", "Нажмите «Сканировать», чтобы добавить места.")
        }
        LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            items(shown, key = { it.id }, contentType = { "place" }) { p ->
                PlaceCard(
                    p, productMap[p.ean],
                    needsMark = p.markCode == null && p.ean in markedSet,
                    onLongClick = { selected = p },
                ) { selected = p }
            }
        }
    }
    UndoBarHost(undo, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }

    selected?.let { p ->
        PlaceActionsDialog(
            place = p,
            onDismiss = { selected = null },
            onScanEan = null,
            onShowCode = { selected = null; openReview(p.id, 0) },
            onRemoveEan = { selected = null; removeEanWithUndo(p, undo) },
            onRemoveMark = { selected = null; removeMarkWithUndo(p, undo) },
            onProblem = { flag, note -> scope.launch { Repo.setProblem(p.id, flag, note) }; selected = null },
            onComment = { text -> scope.launch { Repo.setComment(p.id, text) } },
            onDelete = { selected = null; deleteWithUndo(p, undo) },
        )
    }

    if (showShare) {
        ShareDialog(sessionId, onDismiss = { showShare = false }, onJoinOther = { openJoin(sessionId) }, onSplit = { showSplit = true })
    }
    if (showSplit) session?.let { SplitDialog(it, places.size, places, productMap) { showSplit = false } }

    if (confirmDelete) {
        val problems = places.count { it.problem && !it.problemResolved }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить приёмку?") },
            text = {
                Text(
                    "Будет удалено: ${placesCount(places.size)}." +
                        if (problems > 0) "\nВнимание: среди них $problems нерешённых проблемных — они тоже пропадут." else ""
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { Repo.deleteSession(sessionId); onBack() }
                }) { Text("Удалить", color = ProblemRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }

    rename?.let { current ->
        var text by remember { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("Название приёмки") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text("Например, номер машины") }) },
            confirmButton = {
                TextButton(onClick = {
                    rename = null
                    if (text.isNotBlank()) scope.launch { Repo.renameSession(sessionId, text.trim()) }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier, good: Boolean = false, bad: Boolean = false) {
    Card(
        modifier,
        colors = CardDefaults.cardColors(
            containerColor = when { bad -> Color(0xFFFFEBEE); good -> Color(0xFFE8F5E9); else -> Color.White }
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = when { bad -> ProblemRed; good -> OkGreen; else -> Color.Black })
            Text(label, fontSize = 12.sp, color = Color.Gray)
        }
    }
}

@Composable
private fun ActionTile(text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) { Text(text, fontSize = 13.sp, maxLines = 1) }
}
