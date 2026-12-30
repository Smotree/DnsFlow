package ru.dnsflow.app.ui

import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.key
import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.filled.Search
import ru.dnsflow.app.data.ProblemFilter
import ru.dnsflow.app.ui.help.HelpButton
import ru.dnsflow.app.ui.help.Hint
import ru.dnsflow.app.ui.help.HintCard
import ru.dnsflow.app.ui.help.ScreenHelp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Pieces
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.PlaceOrder
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Repo
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

/** Which places the review shows. */
sealed interface ReviewScope {
    /** Every place of an acceptance (or this phone's part of it). */
    data class Acceptance(val sessionId: Long) : ReviewScope

    /** Unresolved problem places of one acceptance, or of all of them when [sessionId] is null. */
    data class Problems(val sessionId: Long?) : ReviewScope
}

/**
 * Shows the scanned codes one by one, regenerated from the stored text, so they can be
 * scanned from the phone screen into 1C.
 *
 * @param openProblems opens the problem list of an acceptance.
 */
@Composable
fun ReviewScreen(
    scope: ReviewScope,
    startPlaceId: Long,
    part: Int,
    onBack: () -> Unit,
    openProblems: (sessionId: Long) -> Unit,
    openReceive: (sessionId: Long) -> Unit = {},
) {
    val app = App.instance
    val prefs = app.prefs
    val coroutines = rememberCoroutineScope()
    val problemsMode = scope is ReviewScope.Problems
    val sessionId = when (scope) {
        is ReviewScope.Acceptance -> scope.sessionId
        is ReviewScope.Problems -> scope.sessionId
    }
    val livePlaces by remember(scope) {
        when (scope) {
            is ReviewScope.Acceptance -> app.dao.places(scope.sessionId)
            is ReviewScope.Problems -> scope.sessionId?.let { app.dao.openProblemPlaces(it) } ?: app.dao.openProblemPlaces()
        }
    }.collectAsState(initial = null)
    val productsState by remember { app.dao.products() }.collectAsState(initial = null)
    val products = productsState.orEmpty()
    val productMap = remember(products) { products.associateBy { it.ean } }
    val markedEans by remember { app.dao.markedEans() }.collectAsState(initial = emptyList())

    // -1 = this phone's part of a split check, 0 = everything, k = part k.
    var activePart by remember { mutableStateOf<Int?>(if (part >= 0 || problemsMode) maxOf(part, 0) else null) }
    var partsTotal by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        val s = (scope as? ReviewScope.Acceptance)?.let { app.dao.session(it.sessionId) }
        partsTotal = s?.splitParts ?: 0
        if (activePart == null) activePart = if (s != null && s.splitParts > 1) s.myPart else 0
    }

    // The order is frozen on first load (after products load, so multi-code EANs sort to the end).
    var frozen by remember { mutableStateOf<List<Place>?>(null) }
    LaunchedEffect(livePlaces, productsState, activePart) {
        val pk = activePart ?: return@LaunchedEffect
        val loadedProducts = productsState ?: return@LaunchedEffect
        if (frozen == null && livePlaces != null) {
            val filtered = livePlaces!!.filter { pk == 0 || it.part == pk }
            frozen = PlaceOrder.sort(filtered, prefs.codesFirst, loadedProducts.associateBy { it.ean })
        }
    }
    val placesById = remember(frozen, livePlaces) {
        (frozen.orEmpty() + livePlaces.orEmpty()).associateBy { it.id }
    }
    val order = frozen.orEmpty()
    var index by rememberSaveable { mutableStateOf(-1) }
    // "Далее" tapped twice by a shaky hand must not mark the next place as shown unseen.
    var steppedAt by remember { mutableStateOf(0L) }
    LaunchedEffect(frozen) {
        val list = frozen ?: return@LaunchedEffect
        if (index < 0) {
            // A chosen place opens directly; otherwise continue from the first place not yet
            // shown to 1C, so a crash or app restart resumes where it stopped.
            index = when {
                startPlaceId >= 0 -> list.indexOfFirst { it.id == startPlaceId }
                else -> list.indexOfFirst { !it.verified }
            }.coerceAtLeast(0)
        }
    }

    KeepBright(prefs.reviewBrightness)
    var problemFor by remember { mutableStateOf<Place?>(null) }
    var commentFor by remember { mutableStateOf<Place?>(null) }
    commentFor?.let { p ->
        CommentDialog(
            p,
            onSave = { text -> coroutines.launch { Repo.setComment(p.id, text) }; commentFor = null },
            onDismiss = { commentFor = null },
        )
    }
    problemFor?.let { p ->
        ProblemDialog(
            p,
            onSave = { note -> coroutines.launch { Repo.setProblem(p.id, true, note) }; problemFor = null },
            onClear = { coroutines.launch { Repo.setProblem(p.id, false, "") }; problemFor = null },
            onDismiss = { problemFor = null },
        )
    }
    if (scope is ReviewScope.Acceptance) ResumeSync(scope.sessionId)
    var jumping by rememberSaveable { mutableStateOf(false) }
    if (jumping && order.isNotEmpty()) {
        val current = remember(order, placesById) { order.map { placesById[it.id] ?: it } }
        PlaceJumpDialog(
            places = current,
            current = index,
            products = productMap,
            onPick = { index = it; jumping = false },
            onDismiss = { jumping = false },
        )
    }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().background(Orange).statusBarsPadding().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White) }
            Text(
                when {
                    problemsMode -> "Проблемные — коды для 1С"
                    (activePart ?: 0) > 0 -> "Коды для 1С · часть $activePart из $partsTotal"
                    else -> "Коды для 1С"
                },
                color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (order.isNotEmpty() && index in order.indices) {
                // The counter is also the way into the place list, like the search icon next to it.
                Text(
                    "${index + 1} / ${order.size}",
                    color = Color.White, fontSize = 18.sp,
                    modifier = Modifier.clickable { jumping = true }.padding(horizontal = Dimens.Gap),
                )
            }
            if (order.isNotEmpty()) {
                IconButton(onClick = { jumping = true }) { Icon(Icons.Default.Search, "Перейти к месту", tint = Color.White) }
            }
            if (scope is ReviewScope.Acceptance) {
                IconButton(onClick = { openReceive(scope.sessionId) }) { Icon(Icons.Default.Add, "Досканировать место", tint = Color.White) }
            }
            HelpButton(ScreenHelp.REVIEW)
        }
        if (order.isNotEmpty()) {
            ScrubBar(
                count = order.size,
                current = index.coerceIn(0, order.lastIndex),
                done = order.count { placesById[it.id]?.verified == true } / order.size.toFloat(),
                preview = { i -> scrubPreview(i, order.size, placesById[order[i].id] ?: order[i], productMap) },
                onSeek = { index = it },
            )
        }

        when {
            frozen == null -> Centered { Text("Загрузка…") }
            order.isEmpty() -> EmptyState(
                if (problemsMode) "Нерешённых проблемных мест нет" else "Нет мест для показа",
                if (problemsMode) null else "Сначала отсканируйте места в этой приёмке.",
            )
            index >= order.size -> Summary(
                order.mapNotNull { placesById[it.id] }, problemsMode, onBack,
                openProblems = { openProblems(sessionId ?: ProblemFilter.ALL_ACCEPTANCES) },
                openReceive = if (scope is ReviewScope.Acceptance) ({ openReceive(scope.sessionId) }) else null,
            ) { index = 0 }
            index >= 0 -> {
                val place = placesById[order[index].id]
                // Pieces of this place shown one by one; every other place starts at its box.
                var piece by rememberSaveable(index) { mutableStateOf(0) }
                val pieceCount = if (place != null && prefs.reviewShowEan) Pieces.of(place).size else 1
                val morePieces = piece < pieceCount - 1
                HintCard(Hint.REVIEW_FLOW, Modifier.padding(horizontal = Dimens.ScreenPadding, vertical = Dimens.SmallGap))
                if (place == null) {
                    Centered { Text("Место удалено") }
                } else {
                    // A fresh scroll for every place: its QR starts at the top again.
                    key(place.id) { PlaceCodes(
                        place = place,
                        showEan = prefs.reviewShowEan,
                        missingMark = place.markCode == null && place.ean in markedEans,
                        products = productMap,
                        modifier = Modifier.weight(1f),
                        onProblem = { problemFor = place },
                        onComment = { commentFor = place },
                        piece = piece,
                        onPiece = { piece = it },
                    ) }
                }
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = { if (piece > 0) piece-- else if (index > 0) index-- },
                        enabled = index > 0 || piece > 0,
                        // Narrow padding: the word must fit in one line on a small phone.
                        contentPadding = PaddingValues(horizontal = Dimens.SmallGap),
                        modifier = Modifier.weight(Dimens.PREV_BUTTON_WEIGHT).height(Dimens.StepButtonHeight),
                    ) { Text("Предыдущее", fontSize = TextSizes.Body, maxLines = 1, softWrap = false) }
                    Button(
                        onClick = {
                            val now = System.currentTimeMillis()
                            if (now - steppedAt < STEP_GUARD_MS || index !in order.indices) return@Button
                            steppedAt = now
                            // The next piece of this place first; the place counts as shown after its last one.
                            if (morePieces) {
                                piece++
                                return@Button
                            }
                            val id = order[index].id
                            // Use app scope so leaving right after tapping "Готово" never cancels saving verified=true.
                            app.scope.launch { Repo.setVerified(id) }
                            index++
                        },
                        modifier = Modifier.weight(Dimens.NEXT_BUTTON_WEIGHT).height(Dimens.StepButtonHeight),
                    ) {
                        Text(
                            when {
                                morePieces -> "Далее: часть ${piece + 2} из $pieceCount"
                                index == order.size - 1 -> "Готово"
                                else -> "Далее"
                            },
                            fontSize = if (morePieces) TextSizes.Title else 20.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** "Далее" ignores a second tap this soon after the first, so one place is never skipped. */
private const val STEP_GUARD_MS = 500L

@Composable
private fun Summary(
    places: List<Place>,
    problemsMode: Boolean,
    onBack: () -> Unit,
    openProblems: () -> Unit,
    openReceive: (() -> Unit)?,
    restart: () -> Unit,
) {
    val problems = places.count { it.problem && !it.problemResolved }
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Готово", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = OkGreen)
        Text("Показано мест: ${places.size}", fontSize = 18.sp)
        Text("Проблемных: $problems", fontSize = 18.sp, color = if (problems > 0) ProblemRed else Color.Unspecified)
        if (problems > 0 && !problemsMode) {
            Button(
                onClick = openProblems,
                colors = ButtonDefaults.buttonColors(containerColor = ProblemRed),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Открыть проблемные") }
        }
        OutlinedButton(onClick = restart, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Показать сначала") }
        openReceive?.let { OutlinedButton(onClick = it, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Досканировать забытое место") } }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Выход") }
    }
}

/** Keeps the screen on and at full brightness so the 1C scanner reads the code from it. */
@Composable
private fun KeepBright(maxBrightness: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(maxBrightness) {
        val window = activity.window
        val before = window.attributes.screenBrightness
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (maxBrightness) window.attributes = window.attributes.apply { screenBrightness = 1f }
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { screenBrightness = before }
        }
    }
}

/** What the jump bar shows under the finger: position, place number, ✓ if shown to 1C, product. */
private fun scrubPreview(index: Int, count: Int, place: Place, products: Map<String, Product>): String {
    val head = "${index + 1} / $count  ·  ${Codes.parsePlace(place.raw).number}" + if (place.verified) "  ✓" else ""
    val product = place.ean?.let(products::get)?.name ?: place.comment.takeIf { it.isNotBlank() }
    return listOfNotNull(head, product).joinToString("\n")
}
