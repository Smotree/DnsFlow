package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Repo

/**
 * Everything that can be done with one place: comment, problem, photos, separate pieces, EAN,
 * marking code, delete.
 *
 * Typed text is never lost: a changed comment or problem is saved whatever closes the dialog —
 * "Закрыть", a tap outside, Back or any action button. Before 2.7 only the problem button saved,
 * and notes written while scanning silently disappeared.
 */
@Composable
fun PlaceActionsDialog(
    place: Place,
    onDismiss: () -> Unit,
    onScanEan: (() -> Unit)?,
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
    var confirmDelete by remember { mutableStateOf(false) }
    val info = Codes.parsePlace(place.raw)

    fun saveComment() {
        if (comment.trim() != place.comment) onComment(comment)
    }

    /** Saves what was typed, then runs [action] (which closes the dialog). */
    fun keepingDrafts(action: () -> Unit) {
        saveComment()
        if (problemDraftChanged(place, note)) onProblem(true, note)
        action()
    }

    AlertDialog(
        onDismissRequest = { keepingDrafts(onDismiss) },
        title = { Text("Место ${info.number}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                info.printedAt?.let { Text("Этикетка от $it", fontSize = 13.sp, color = Color.Gray) }
                Text("Код: ${place.raw}", fontSize = 12.sp, color = Color.Gray)
                CommentField(comment, { comment = it })
                Text("Проблема", fontWeight = FontWeight.Bold)
                ProblemEditor(note) { note = it }
                Button(
                    onClick = { saveComment(); onProblem(true, note) },
                    colors = ButtonDefaults.buttonColors(containerColor = ProblemRed),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (place.problem) "Сохранить проблему" else "Пометить проблемным") }
                if (place.problem) {
                    OutlinedButton(onClick = { saveComment(); onProblem(false, "") }, modifier = Modifier.fillMaxWidth()) { Text("Снять пометку") }
                }
                // Live copy so photos and pieces changed from this dialog show up right away.
                val live by remember(place.id) { App.instance.dao.placeFlow(place.id) }.collectAsState(initial = place)
                val current = live ?: place
                PhotoStrip(current)
                PiecesStepper(current)
                if (onScanPieceEan != null && current.pieces > 1) {
                    OutlinedButton(onClick = { keepingDrafts(onScanPieceEan) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Сканировать EAN отдельной части")
                    }
                }
                if (onScanEan != null) {
                    OutlinedButton(onClick = { keepingDrafts(onScanEan) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (place.ean == null) "Сканировать EAN" else "Пересканировать EAN")
                    }
                }
                if (place.ean != null) {
                    OutlinedButton(onClick = { keepingDrafts(onRemoveEan) }, modifier = Modifier.fillMaxWidth()) { Text("Отвязать EAN") }
                }
                val mark = current.markCode
                mark?.let(Marking::parse)?.let { Text("Код маркировки: серийный ${it.serial}", fontSize = 13.sp, color = MarkBlue) }
                if (onScanMark != null) {
                    OutlinedButton(onClick = { keepingDrafts(onScanMark) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (mark == null) "Сканировать код маркировки" else "Пересканировать код маркировки")
                    }
                }
                if (mark != null) {
                    OutlinedButton(onClick = { keepingDrafts(onRemoveMark) }, modifier = Modifier.fillMaxWidth()) { Text("Удалить код маркировки") }
                }
                if (onDelete != null) {
                    TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }) {
                        Text(if (confirmDelete) "Точно удалить?" else "Удалить место", color = ProblemRed)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { keepingDrafts(onDismiss) }) { Text("Закрыть") } },
    )
}

/** Box plus items sent apart from it under the same label: − / + and what was scanned on them. */
@Composable
private fun PiecesStepper(place: Place) {
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Частей (коробка + отдельно): ${place.pieces}", modifier = Modifier.weight(1f), fontSize = 14.sp)
        OutlinedButton(onClick = { scope.launch { Repo.removePiece(place.id) } }, enabled = place.pieces > 1) { Text("−") }
        OutlinedButton(onClick = { scope.launch { Repo.addPiece(place.id) } }) { Text("+") }
    }
    separatePieces(place)?.let { Text(it, fontSize = 13.sp, color = PieceViolet) }
}
