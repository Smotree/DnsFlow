package ru.dnsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.data.SessionHit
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
    val summaries by remember { dao.sessionSummaries() }.collectAsState(initial = null)
    val places by remember { dao.allPlacesFlow() }.collectAsState(initial = emptyList())
    val products by remember { dao.products() }.collectAsState(initial = emptyList())
    var query by rememberSaveable { mutableStateOf("") }

    val hits by rememberComputed(summaries, places, products, query) {
        summaries?.let { list -> Search.sessions(list, places, products.associateBy { it.ean }, SearchQuery.of(query)) }
    }

    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar("История приёмок", subtitle = summaries?.let { "Всего: ${it.size}" }, onBack = onBack, help = ScreenHelp.HISTORY)
        val all = summaries
        val found = hits
        when {
            all == null || found == null -> Centered { Text("Загрузка…") }
            all.isEmpty() -> EmptyState("Приёмок пока нет", "Начните «Новую приёмку» на главном экране — она появится здесь.")
            else -> {
                Column(Modifier.padding(horizontal = Dimens.ListPadding, vertical = Dimens.SmallGap)) {
                    HintCard(Hint.HISTORY_SEARCH, Modifier.padding(bottom = Dimens.Gap))
                    SearchField(query, { query = it }, "№ ГМ, товар, EAN, название или дата", Modifier.fillMaxWidth())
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
                        SessionCard(hit) { openSession(hit.summary.session.id, if (hit.places.isEmpty()) "" else query) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(hit: SessionHit, onClick: () -> Unit) {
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
            Text("Мест: ${s.placeCount}  ·  с EAN: ${s.eanCount}", fontSize = TextSizes.Small, color = Color.DarkGray)
            if (s.problemCount > 0) Text("Проблемных: ${s.problemCount}", fontSize = TextSizes.Small, color = ProblemRed)
            if (hit.places.isNotEmpty()) PlaceHits(hit.places)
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
