package ru.dnsflow.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

/**
 * [text] that copies [value] to the clipboard when tapped — a product code or EAN to paste into
 * 1C or a chat. [what] names it in the confirmation ("код товара", "EAN").
 */
@Composable
fun CopyableText(text: String, value: String, what: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) {
    val context = LocalContext.current
    Text(
        text,
        style = style,
        modifier = modifier.clickable(onClickLabel = "Скопировать $what") { copyToClipboard(context, what, value) },
    )
}

fun copyToClipboard(context: Context, what: String, value: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(what, value))
    // Android 13+ confirms a copy itself; earlier versions show nothing.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "Скопировано: $what $value", Toast.LENGTH_SHORT).show()
    }
}
