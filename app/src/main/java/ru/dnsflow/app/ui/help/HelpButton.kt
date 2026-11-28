package ru.dnsflow.app.ui.help

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import ru.dnsflow.app.ui.Dimens
import ru.dnsflow.app.ui.TextSizes
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

/** The ⓘ button of a top bar: opens what the screen is for and how to use it. */
@Composable
fun HelpButton(help: ScreenHelp, tint: Color = Color.White) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { Icon(Icons.Default.Info, "Подсказка", tint = tint) }
    if (open) HelpDialog(help) { open = false }
}

@Composable
fun HelpDialog(help: ScreenHelp, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(help.title) },
        text = {
            Column(
                Modifier.heightIn(max = Dimens.HelpMaxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.Gap),
            ) {
                help.tips.forEach { tip ->
                    Column {
                        Text(tip.title, fontWeight = FontWeight.Bold, fontSize = TextSizes.Body)
                        Text(tip.text, fontSize = TextSizes.Small, color = Color.DarkGray)
                    }
                }
                Text(
                    "Подсказки на экранах можно вернуть в «Настройках».",
                    fontSize = TextSizes.Caption, color = Color.Gray,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Понятно") } },
    )
}
