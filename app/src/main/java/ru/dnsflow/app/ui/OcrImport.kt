package ru.dnsflow.app.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Runs ML Kit OCR on an image chosen from the gallery or a screenshot and returns the text. */
suspend fun recognizeTextFromUri(context: Context, uri: Uri): String? = suspendCancellableCoroutine { cont ->
    val image = runCatching { InputImage.fromFilePath(context, uri) }.getOrNull()
    if (image == null) {
        if (cont.isActive) cont.resume(null)
        return@suspendCancellableCoroutine
    }
    val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    client.process(image)
        .addOnSuccessListener { result ->
            client.close()
            if (cont.isActive) cont.resume(result.text)
        }
        .addOnFailureListener {
            client.close()
            if (cont.isActive) cont.resume(null)
        }
}

/**
 * Reusable dialog to import lines from pasted text or a screenshot/photo (via OCR).
 * Extracted OCR text is placed into the text box so the user can review/edit before importing.
 */
@Composable
fun TextOrPhotoImportDialog(
    title: String,
    hint: String,
    showTitleField: Boolean = true,
    defaultTitle: String = "",
    titleLabel: String = "Название",
    placeholder: String,
    confirmLabel: String = "Добавить",
    extraFieldLabel: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (listTitle: String, extra: String, text: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var listTitle by remember { mutableStateOf(defaultTitle) }
    var extra by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val recognized = recognizeTextFromUri(context, uri)
            busy = false
            if (recognized.isNullOrBlank()) {
                Toast.makeText(context, "Текст на фото не распознан", Toast.LENGTH_SHORT).show()
            } else {
                text = if (text.isBlank()) recognized else "$text\n$recognized"
                Toast.makeText(context, "Распознано — проверьте перед добавлением", Toast.LENGTH_SHORT).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
                Text(hint, fontSize = TextSizes.Small, color = Color.DarkGray)
                if (showTitleField) {
                    OutlinedTextField(
                        value = listTitle,
                        onValueChange = { listTitle = it },
                        label = { Text(titleLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (extraFieldLabel != null) {
                    OutlinedTextField(
                        value = extra,
                        onValueChange = { extra = it },
                        label = { Text(extraFieldLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
                    OutlinedButton(
                        onClick = { pickImage.launch("image/*") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "Распознаю…" else "Взять из скриншота / фото") }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(placeholder, fontSize = TextSizes.Small) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(listTitle, extra, text) },
                enabled = !busy && (text.isNotBlank() || showTitleField),
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
