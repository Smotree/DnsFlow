package ru.dnsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.AcceptanceCloudSync
import ru.dnsflow.app.data.AcceptanceSyncProtocol
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.data.SessionHit
import ru.dnsflow.app.data.SessionParticipants
import ru.dnsflow.app.ui.help.Hint
import ru.dnsflow.app.ui.help.HintCard
import ru.dnsflow.app.ui.help.ScreenHelp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

/** Places of a found acceptance listed on its card; the rest are counted. */
private const val SHOWN_PLACE_HITS = 3

/**
 * All acceptances, newest first, searchable by their own title and date and by the places in
 * them: typing a cargo-place number shows where that place was received.
 */
@Composable
fun HistoryScreen(onBack: () -> Unit, openSession: (sessionId: Long, query: String) -> Unit) {
    val dao = App.instance.dao
    val scope = rememberCoroutineScope()
    val summaries by remember { dao.sessionSummaries() }.collectAsState(initial = null)
    val places by remember { dao.allPlacesFlow() }.collectAsState(initial = emptyList())
    val products by remember { dao.products() }.collectAsState(initial = emptyList())
    val cloudConfigured = remember { AcceptanceCloudSync.isConfigured }
    val cloudStatus by AcceptanceCloudSync.status.collectAsState()
    val remoteList by AcceptanceCloudSync.remoteList.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var selectedRemote by remember { mutableStateOf<AcceptanceSyncProtocol.RemoteAcceptance?>(null) }
    var cloudMessage by remember { mutableStateOf<String?>(null) }
    var downloadingUid by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(cloudConfigured) {
        if (cloudConfigured) {
            AcceptanceCloudSync.fetchList()
        }
    }

    val placesBySession = remember(places) { places.groupBy { it.sessionId } }
    val localUids = remember(summaries) { summaries.orEmpty().map { it.session.uid }.filter { it.isNotBlank() }.toSet() }
    val remoteOnly = remember(remoteList, localUids, query) {
        val q = query.trim().lowercase()
        remoteList.filter { it.uid !in localUids }.filter { r ->
            q.isEmpty() ||
                r.title.lowercase().contains(q) ||
                r.participants.any { it.lowercase().contains(q) } ||
                formatTime(r.createdAt).lowercase().contains(q)
        }
    }

    val hits by rememberComputed(summaries, places, products, query) {
        summaries?.let { list -> Search.sessions(list, places, products.associateBy { it.ean }, SearchQuery.of(query)) }
    }

    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar("История приёмок", subtitle = summaries?.let { "Всего: ${it.size}" }, onBack = onBack, help = ScreenHelp.HISTORY)
        val all = summaries
        val found = hits
        when {
            all == null || found == null -> Centered { Text("Загрузка…") }
            all.isEmpty() && remoteOnly.isEmpty() && !cloudConfigured ->
                EmptyState("Приёмок пока нет", "Начните «Новую приёмку» на главном экране — она появится здесь.")
            else -> {
                Column(Modifier.padding(horizontal = Dimens.ListPadding, vertical = Dimens.SmallGap)) {
                    HintCard(Hint.HISTORY_SEARCH, Modifier.padding(bottom = Dimens.Gap))
                    SearchField(query, { query = it }, "№ ГМ, товар, EAN, название или дата", Modifier.fillMaxWidth())
                    if (cloudConfigured) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = Dimens.SmallGap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SmallGap),
                        ) {
                            Text(
                                cloudMessage ?: when {
                                    cloudStatus.syncing -> "Облако: обновление…"
                                    cloudStatus.lastError != null -> "Облако: ${cloudStatus.lastError}"
                                    remoteList.isNotEmpty() -> "В общей базе приёмок: ${remoteList.size}"
                                    else -> "Общая база подключена"
                                },
                                fontSize = TextSizes.Caption,
                                color = if (cloudStatus.lastError != null) ProblemRed else Color.Gray,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                enabled = !cloudStatus.syncing,
                                onClick = {
                                    cloudMessage = null
                                    scope.launch {
                                        AcceptanceCloudSync.pushPending()
                                        AcceptanceCloudSync.fetchList()
                                            .onSuccess { list -> cloudMessage = "Облако: ${list.size} приёмок" }
                                            .onFailure { cloudMessage = it.message ?: "Ошибка" }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("Обновить", fontSize = TextSizes.Caption) }
                        }
                    }
                    SearchCaption(
                        query, found.size, all.size,
                        idleText = "Нажмите на приёмку, чтобы открыть её места",
                        modifier = Modifier.padding(start = Dimens.CaptionIndent, top = Dimens.SmallGap),
                    )
                }
                LazyColumn(
                    Modifier.weight(1f).navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = Dimens.ListPadding, vertical = Dimens.SmallGap),
                ) {
                    items(found, key = { it.summary.session.id }) { hit ->
                        val participants = SessionParticipants.of(
                            hit.summary.session,
                            placesBySession[hit.summary.session.id].orEmpty(),
                        )
                        SessionCard(hit, participants) {
                            openSession(hit.summary.session.id, if (hit.places.isEmpty()) "" else query)
                        }
                    }
                    if (remoteOnly.isNotEmpty()) {
                        item(key = "cloud_header") {
                            Text(
                                "Из общей базы (другие телефоны)",
                                fontSize = TextSizes.Small,
                                fontWeight = FontWeight.Bold,
                                color = Color.DarkGray,
                                modifier = Modifier.padding(start = Dimens.CaptionIndent, top = 12.dp, bottom = 4.dp),
                            )
                        }
                        items(remoteOnly, key = { "remote_${it.uid}" }) { r ->
                            RemoteSessionCard(r) { selectedRemote = r }
                        }
                    }
                }
            }
        }
    }

    selectedRemote?.let { r ->
        val busy = downloadingUid == r.uid
        AlertDialog(
            onDismissRequest = { if (!busy) selectedRemote = null },
            title = { Text(r.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(formatTime(r.createdAt), fontSize = TextSizes.Caption, color = Color.Gray)
                    Text(
                        "Статус: " + if (r.finishedAt == null) "идёт сканирование" else "завершена",
                        fontSize = TextSizes.Small,
                    )
                    Text("Мест: ${r.placeCount}  ·  с EAN: ${r.eanCount}  ·  в 1С: ${r.verifiedCount}/${r.placeCount}", fontSize = TextSizes.Small)
                    if (r.problemCount > 0) Text("Проблемных: ${r.problemCount}", fontSize = TextSizes.Small, color = ProblemRed)
                    SessionParticipants.formatLine(r.participants)?.let {
                        Text(it, fontSize = TextSizes.Small, color = Color.DarkGray)
                    }
                    if (r.updatedBy.isNotBlank()) Text("Последнее обновление: ${r.updatedBy}", fontSize = TextSizes.Caption, color = Color.Gray)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        downloadingUid = r.uid
                        scope.launch {
                            AcceptanceCloudSync.downloadToLocal(r.uid)
                                .onSuccess { id ->
                                    downloadingUid = null
                                    selectedRemote = null
                                    openSession(id, "")
                                }
                                .onFailure { err ->
                                    downloadingUid = null
                                    cloudMessage = err.message ?: "Не удалось загрузить"
                                    selectedRemote = null
                                }
                        }
                    },
                ) { Text(if (busy) "Загрузка…" else "Загрузить и открыть") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selectedRemote = null }) { Text("Закрыть") } },
        )
    }
}

@Composable
private fun SessionCard(hit: SessionHit, participants: List<String>, onClick: () -> Unit) {
    val s = hit.summary
    Card(
        Modifier.fillMaxWidth().padding(vertical = Dimens.CardGap).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Surfaces.Card),
    ) {
        Column(Modifier.padding(Dimens.CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.session.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (s.session.finishedAt == null) Badge("в работе", Orange)
            }
            Text(formatTime(s.session.createdAt), fontSize = TextSizes.Caption, color = Color.Gray)
            Text(
                "Мест: ${s.placeCount}  ·  с EAN: ${s.eanCount}  ·  в 1С: ${s.verifiedCount}/${s.placeCount}",
                fontSize = TextSizes.Small,
                color = Color.DarkGray,
            )
            SessionParticipants.formatLine(participants)?.let {
                Text(it, fontSize = TextSizes.Small, color = Color(0xFF1565C0))
            }
            if (s.problemCount > 0) Text("Проблемных: ${s.problemCount}", fontSize = TextSizes.Small, color = ProblemRed)
            if (hit.places.isNotEmpty()) PlaceHits(hit.places)
        }
    }
}

@Composable
private fun RemoteSessionCard(r: AcceptanceSyncProtocol.RemoteAcceptance, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = Dimens.CardGap).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF3F8FF)),
    ) {
        Column(Modifier.padding(Dimens.CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(r.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (r.finishedAt == null) Badge("в работе", Orange)
                Badge("облако", Color(0xFF1565C0))
            }
            Text(formatTime(r.createdAt), fontSize = TextSizes.Caption, color = Color.Gray)
            Text(
                "Мест: ${r.placeCount}  ·  с EAN: ${r.eanCount}  ·  в 1С: ${r.verifiedCount}/${r.placeCount}",
                fontSize = TextSizes.Small,
                color = Color.DarkGray,
            )
            SessionParticipants.formatLine(r.participants)?.let {
                Text(it, fontSize = TextSizes.Small, color = Color(0xFF1565C0))
            }
            if (r.problemCount > 0) Text("Проблемных: ${r.problemCount}", fontSize = TextSizes.Small, color = ProblemRed)
        }
    }
}

/** Which places of the acceptance matched the search: "№5 045771277". */
@Composable
private fun PlaceHits(places: List<Place>) {
    val shown = places.take(SHOWN_PLACE_HITS).joinToString("\n") { "№${it.position}  ${Codes.parsePlace(it.raw).number}" }
    val more = places.size - SHOWN_PLACE_HITS
    Text(
        "Найдено мест: ${places.size}\n$shown" + if (more > 0) "\n…и ещё $more" else "",
        fontSize = TextSizes.Small, color = OkGreen, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = Dimens.SmallGap),
    )
}
