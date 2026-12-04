package ru.dnsflow.app.ui

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.ProblemFilter
import ru.dnsflow.app.data.ProblemRow
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.data.SearchQuery
import ru.dnsflow.app.data.SessionSummary
import ru.dnsflow.app.ui.help.Hint
import ru.dnsflow.app.ui.help.HintCard
import ru.dnsflow.app.ui.help.ScreenHelp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

/** Nav value of [ProblemsScreen]'s initialSessionId meaning "the latest acceptance". */
const val PROBLEMS_LATEST = -1L

/**
 * Problem places, by default of the latest acceptance: the truck that was just received.
 * Another acceptance or all of them are one tap away, and the list can be searched.
 *
 * @param initialSessionId acceptance to show first, [PROBLEMS_LATEST] or [ProblemFilter.ALL_ACCEPTANCES].
 * @param reviewProblems shows the unresolved codes of an acceptance one by one ([ProblemFilter.ALL_ACCEPTANCES] = all).
 */
@Composable
fun ProblemsScreen(
    initialSessionId: Long,
    onBack: () -> Unit,
    openReview: (sessionId: Long, placeId: Long) -> Unit,
    reviewProblems: (sessionId: Long) -> Unit,
) {
    val dao = App.instance.dao
    val scope = rememberCoroutineScope()
    val rows by remember { dao.problems() }.collectAsState(initial = null)
    val summaries by remember { dao.sessionSummaries() }.collectAsState(initial = null)
    val products by remember { dao.products() }.collectAsState(initial = emptyList())
    val productMap = remember(products) { products.associateBy { it.ean } }

    var chosen by rememberSaveable { mutableStateOf(initialSessionId.takeIf { it != PROBLEMS_LATEST }) }
    var query by rememberSaveable { mutableStateOf("") }
    val selected = chosen ?: summaries?.let(ProblemFilter::defaultSelection)

    val all = rows
    val sessions = summaries
    val inScope = remember(all, selected) {
        all?.let { list -> selected?.let { ProblemFilter.ofAcceptance(list, it) } }
    }
    val shown = remember(inScope, productMap, query) {
        inScope?.let { ProblemFilter.search(it, productMap, SearchQuery.of(query)) }
    }
    val open = inScope?.let(ProblemFilter::openCount) ?: 0

    val undo = rememberUndoBar()
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar(
            "Проблемные места",
            subtitle = inScope?.let { "Не решено: $open  ·  всего: ${it.size}" },
            onBack = onBack,
            help = ScreenHelp.PROBLEMS,
        )
        if (all == null || sessions == null || selected == null || inScope == null || shown == null) {
            Centered { Text("Загрузка…") }
        } else {
            ProblemsBody(
                all, sessions, selected, inScope, shown, open, productMap, query,
                onQuery = { query = it },
                onSelect = { chosen = it },
                onResolved = { id, resolved ->
                    scope.launch { Repo.setResolved(id, resolved) }
                    // The checkbox is easy to hit while aiming at the row: say what happened, allow undo.
                    undo.offer(if (resolved) "Проблема отмечена решённой" else "Проблема снова не решена") { Repo.setResolved(id, !resolved) }
                },
                openReview = openReview,
                reviewProblems = reviewProblems,
            )
        }
    }
    UndoBarHost(undo, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

/** The loaded screen: acceptance choice, the "one by one" button, search and the list. */
@Composable
private fun ColumnScope.ProblemsBody(
    all: List<ProblemRow>,
    sessions: List<SessionSummary>,
    selected: Long,
    inScope: List<ProblemRow>,
    shown: List<ProblemRow>,
    open: Int,
    productMap: Map<String, Product>,
    query: String,
    onQuery: (String) -> Unit,
    onSelect: (Long) -> Unit,
    onResolved: (placeId: Long, resolved: Boolean) -> Unit,
    openReview: (sessionId: Long, placeId: Long) -> Unit,
    reviewProblems: (sessionId: Long) -> Unit,
) {
    AcceptanceChips(sessions, all, selected, onSelect)
    Column(Modifier.padding(horizontal = Dimens.ListPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SmallGap)) {
        HintCard(Hint.PROBLEMS_LIST)
        if (open > 0) {
            Button(
                onClick = { reviewProblems(selected) },
                colors = ButtonDefaults.buttonColors(containerColor = ProblemRed),
                modifier = Modifier.fillMaxWidth().height(Dimens.MainButtonHeight),
            ) { Text("Показать нерешённые коды по порядку ($open)") }
        }
        if (inScope.isNotEmpty()) {
            SearchField(query, onQuery, "№ ГМ, товар, EAN или текст проблемы", Modifier.fillMaxWidth())
            SearchCaption(
                query, shown.size, inScope.size,
                idleText = "Галочка — решено, нажатие — показать код",
                modifier = Modifier.padding(start = Dimens.CaptionIndent),
            )
        }
    }

    if (inScope.isEmpty()) {
        NoProblems(sessions.firstOrNull { it.session.id == selected }, hasOthers = all.isNotEmpty()) {
            onSelect(ProblemFilter.ALL_ACCEPTANCES)
        }
        return
    }

    val grouped = selected == ProblemFilter.ALL_ACCEPTANCES
    LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(Dimens.ListPadding)) {
        shown.groupBy { it.place.sessionId }.forEach { (sessionId, group) ->
            if (grouped) item(key = "header-$sessionId") { GroupHeader(group.first()) }
            items(group, key = { it.place.id }) { row ->
                ProblemCard(
                    row, productMap,
                    onResolved = { onResolved(row.place.id, it) },
                    onClick = { openReview(row.place.sessionId, row.place.id) },
                )
            }
        }
    }
}

/** The latest acceptance, "all", then the older acceptances that have problems; counts are unresolved ones. */
@Composable
private fun AcceptanceChips(summaries: List<SessionSummary>, rows: List<ProblemRow>, selected: Long, onSelect: (Long) -> Unit) {
    val openBySession = remember(rows) { rows.filter { !it.place.problemResolved }.groupingBy { it.place.sessionId }.eachCount() }
    val choices = remember(summaries) { ProblemFilter.choices(summaries) }
    val latestId = summaries.firstOrNull()?.session?.id
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dimens.ListPadding, vertical = Dimens.SmallGap),
        horizontalArrangement = Arrangement.spacedBy(Dimens.ChipGap),
    ) {
        items(choices.take(1), key = { it.session.id }) { s ->
            AcceptanceChip("Последняя: ${s.session.title}", openBySession[s.session.id] ?: 0, s.session.id == selected) { onSelect(s.session.id) }
        }
        item(key = "all") {
            AcceptanceChip("Все приёмки", openBySession.values.sum(), selected == ProblemFilter.ALL_ACCEPTANCES) {
                onSelect(ProblemFilter.ALL_ACCEPTANCES)
            }
        }
        items(choices.filter { it.session.id != latestId }, key = { it.session.id }) { s ->
            AcceptanceChip(s.session.title, openBySession[s.session.id] ?: 0, s.session.id == selected) { onSelect(s.session.id) }
        }
    }
}

@Composable
private fun AcceptanceChip(label: String, open: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(if (open > 0) "$label ($open)" else label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Orange, selectedLabelColor = Color.White),
    )
}

@Composable
private fun GroupHeader(row: ProblemRow) {
    Text(
        "${row.sessionTitle}  ·  ${formatTime(row.sessionCreatedAt)}",
        fontWeight = FontWeight.Bold, fontSize = TextSizes.Small, color = Surfaces.GroupHeader,
        modifier = Modifier.padding(top = Dimens.Gap, bottom = Dimens.SmallGap, start = Dimens.SmallGap),
    )
}

@Composable
private fun ProblemCard(row: ProblemRow, productMap: Map<String, Product>, onResolved: (Boolean) -> Unit, onClick: () -> Unit) {
    val p = row.place
    Card(
        Modifier.fillMaxWidth().padding(vertical = Dimens.CardGap).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = if (p.problemResolved) Surfaces.Card else Surfaces.Problem),
    ) {
        Row(Modifier.padding(Dimens.ListPadding), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = p.problemResolved, onCheckedChange = onResolved)
            Column(Modifier.weight(1f)) {
                Text(Codes.parsePlace(p.raw).number, fontWeight = FontWeight.Bold, fontSize = TextSizes.Title)
                Text("${row.sessionTitle}, место №${p.position}", fontSize = TextSizes.Caption, color = Color.Gray)
                if (p.problemNote.isNotBlank()) Text(p.problemNote, color = ProblemRed, fontSize = TextSizes.Small)
                if (p.comment.isNotBlank()) Text("Комментарий: ${p.comment}", color = CommentInk, fontSize = TextSizes.Small)
                Spacer(Modifier.height(Dimens.SmallGap))
                ProductLine(p.ean, p.ean?.let(productMap::get))
            }
        }
    }
}

/** Nothing to show for [session]: say so, how places get marked, and offer the other acceptances. */
@Composable
private fun NoProblems(session: SessionSummary?, hasOthers: Boolean, showAll: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        EmptyState(
            if (session != null) "В приёмке «${session.session.title}» проблем нет" else "Проблемных мест нет",
            "Пометить место проблемным можно при сканировании или при показе кодов — кнопка «Проблема».",
        )
        if (hasOthers && session != null) OutlinedButton(onClick = showAll) { Text("Показать все приёмки") }
    }
}
