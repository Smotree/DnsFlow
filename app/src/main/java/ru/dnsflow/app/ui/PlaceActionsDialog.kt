package ru.dnsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Repo

/**
 * Everything about one place, as a full-width panel from the bottom; the same panel opens on a
 * tap in every list. Top to bottom: the 1C codes, photos and comment, the problem (folded into one
 * button until needed), the goods (pieces, EAN, marking), and the rare destructive actions last.
 * Removing (place, EAN, marking code) acts at once — the caller offers "Вернуть".
 *
 * Typed text is never lost: a changed comment or problem is saved whatever closes the panel —
 * the cross, a swipe down, a tap outside, Back or any action button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceActionsDialog(
    place: Place,
    onDismiss: () -> Unit,
    onScanEan: (() -> Unit)?,
    onShowCode: (() -> Unit)? = null,
    onScanPieceEan: (() -> Unit)? = null,
    onRemoveEan: () -> Unit,
    /** Wait for this place's marking code (null where the camera is not open). */
    onScanMark: (() -> Unit)? = null,
    onRemoveMark: () -> Unit,
    onProblem: (Boolean, String) -> Unit,
    onComment: (String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var comment by remember { mutableStateOf(place.comment) }
    var note by remember { mutableStateOf(place.problemNote) }
    var problemOpen by remember { mutableStateOf(place.problem) }
    val info = Codes.parsePlace(place.raw)

    fun saveComment() {
        if (comment.trim() != place.comment) onComment(comment)
    }

    /** Saves what was typed, then runs [action] (which closes the panel). */
    fun keepingDrafts(action: () -> Unit) {
        saveComment()
        if (problemDraftChanged(place, note)) onProblem(true, note)
        action()
    }

    // Live copy so photos and pieces changed from this panel show up right away.
    val live by remember(place.id) { App.instance.dao.placeFlow(place.id) }.collectAsState(initial = place)
    val current = live ?: place
    val mark = current.markCode

    ModalBottomSheet(
        onDismissRequest = { keepingDrafts(onDismiss) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = SheetPadding)
                .padding(bottom = SheetPadding),
            verticalArrangement = Arrangement.spacedBy(Dimens.Gap),
        ) {
            // Header: the number big, where the label came from small.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = SheetPadding)) {
                Column(Modifier.weight(1f)) {
                    Text("Место ${info.number}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    val label = listOfNotNull(info.printedAt?.let { "этикетка от $it" }, place.raw.takeIf { info.printedAt == null })
                    if (label.isNotEmpty()) Text(label.joinToString(), fontSize = TextSizes.Caption, color = Color.Gray)
                }
                IconButton(onClick = { keepingDrafts(onDismiss) }) { Icon(Icons.Filled.Close, contentDescription = "Закрыть") }
            }

            onShowCode?.let {
                Button(onClick = { keepingDrafts(it) }, modifier = Modifier.fillMaxWidth().height(Dimens.MainButtonHeight)) {
                    Text("Показать QR и EAN для 1С", fontSize = TextSizes.Title)
                }
            }

            PhotoStrip(current)
            CommentField(comment, { comment = it })

            // Problem: one button until it is needed, then the reasons right here.
            if (!problemOpen) {
                OutlinedButton(
                    onClick = { problemOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ProblemRed),
                ) {
                    Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(Dimens.IconSize))
                    Spacer(Modifier.width(Dimens.Gap))
                    Text("Отметить проблему")
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Surfaces.Problem, RoundedCornerShape(Dimens.CommentCorner))
                        .padding(Dimens.CardPadding),
                    verticalArrangement = Arrangement.spacedBy(Dimens.Gap),
                ) {
                    Text(if (place.problem) "Проблема" else "Что не так?", fontWeight = FontWeight.Bold, color = ProblemRed)
                    ProblemEditor(note) { note = it }
                    if (place.problem) {
                        TextButton(onClick = { saveComment(); onProblem(false, "") }, modifier = Modifier.fillMaxWidth()) {
                            Text("Снять пометку «проблема»")
                        }
                    } else {
                        Button(
                            onClick = { saveComment(); onProblem(true, note) },
                            colors = ButtonDefaults.buttonColors(containerColor = ProblemRed),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Пометить проблемным") }
                    }
                }
            }

            SheetSection("Товар")
            PiecesStepper(current)
            if (onScanPieceEan != null && current.pieces > 1) {
                SheetAction("Сканировать EAN отдельной части") { keepingDrafts(onScanPieceEan) }
            }
            if (onScanEan != null) {
                SheetAction(if (place.ean == null) "Сканировать EAN" else "Пересканировать EAN") { keepingDrafts(onScanEan) }
            }
            mark?.let(Marking::parse)?.let { Text("Код маркировки: серийный ${it.serial}", fontSize = TextSizes.Small, color = MarkBlue) }
            if (onScanMark != null) {
                SheetAction(if (mark == null) "Сканировать код маркировки" else "Пересканировать код маркировки") { keepingDrafts(onScanMark) }
            }

            // Rare and destructive: last, set apart, plain text.
            if (place.ean != null || mark != null || onDelete != null) {
                HorizontalDivider(Modifier.padding(top = Dimens.Gap))
                if (place.ean != null) DangerAction("Отвязать EAN ${place.ean}", Color.DarkGray) { keepingDrafts(onRemoveEan) }
                if (mark != null) DangerAction("Удалить код маркировки", Color.DarkGray) { keepingDrafts(onRemoveMark) }
                // The place goes anyway: only the comment is worth keeping for "Вернуть".
                onDelete?.let { DangerAction("Удалить место", ProblemRed) { saveComment(); it() } }
            }
        }
    }
}

private val SheetPadding = 16.dp

@Composable
private fun SheetSection(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = TextSizes.Small, color = Surfaces.GroupHeader, modifier = Modifier.padding(top = Dimens.Gap))
}

@Composable
private fun SheetAction(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(text) }
}

@Composable
private fun DangerAction(text: String, color: Color, onClick: () -> Unit) {
    // No side padding: the text lines up with everything above it.
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = Dimens.Gap)) {
        Text(text, color = color, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
    }
}

/** Box plus items sent apart from it under the same label: − N + and what was scanned on them. */
@Composable
private fun PiecesStepper(place: Place) {
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
        Column(Modifier.weight(1f)) {
            Text("Частей", fontSize = TextSizes.Body)
            Text("коробка + отдельно", fontSize = TextSizes.Caption, color = Color.Gray)
        }
        OutlinedButton(onClick = { scope.launch { Repo.removePiece(place.id) } }, enabled = place.pieces > 1) { Text("−") }
        Text("${place.pieces}", fontSize = TextSizes.Title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.width(Dimens.StepperValueWidth))
        OutlinedButton(onClick = { scope.launch { Repo.addPiece(place.id) } }) { Text("+") }
    }
    separatePieces(place)?.let { Text(it, fontSize = TextSizes.Small, color = PieceViolet) }
}
