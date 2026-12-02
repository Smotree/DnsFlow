package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Place

/** Max lines the comment field grows to before it scrolls. */
private const val COMMENT_MAX_LINES = 4

/** Text field for a place's free comment (not a problem). */
@Composable
fun CommentField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text("Комментарий") },
        placeholder = { Text("Что за товар, локальный код, что проверить…") },
        maxLines = COMMENT_MAX_LINES,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Edits a place's comment. Typed text is never lost: closing the dialog any way but "Отмена"
 * (tap outside, Back) saves it.
 */
@Composable
fun CommentDialog(place: Place, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(place.comment) }
    val changed = text.trim() != place.comment
    AlertDialog(
        onDismissRequest = { if (changed) onSave(text) else onDismiss() },
        title = { Text("Комментарий: место ${Codes.parsePlace(place.raw).number}") },
        text = { CommentField(text, { text = it }) },
        confirmButton = {
            Button(onClick = { onSave(text) }, colors = ButtonDefaults.buttonColors(containerColor = Surfaces.CommentButton)) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
