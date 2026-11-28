package ru.dnsflow.app.ui.help

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import ru.dnsflow.app.App
import ru.dnsflow.app.ui.Dimens
import ru.dnsflow.app.ui.Surfaces
import ru.dnsflow.app.ui.TextSizes
import androidx.compose.runtime.getValue

/** The tip [hint] at the top of a screen, until it is closed or tips are turned off in the settings. */
@Composable
fun HintCard(hint: Hint, modifier: Modifier = Modifier) {
    val store = App.instance.hints
    val enabled by store.enabled.collectAsState()
    val dismissed by store.dismissed.collectAsState()
    if (!enabled || hint.name in dismissed) return

    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Surfaces.Hint)) {
        Column(Modifier.padding(start = Dimens.CardPadding, end = Dimens.SmallGap, top = Dimens.CardPadding)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
                Icon(Icons.Default.Info, null, tint = Surfaces.HintAccent, modifier = Modifier.size(Dimens.IconSize))
                Text(hint.text, fontSize = TextSizes.Small, color = Color.DarkGray, modifier = Modifier.weight(1f).padding(end = Dimens.Gap))
            }
            TextButton(onClick = { store.dismiss(hint) }, modifier = Modifier.align(Alignment.End)) {
                Text("Понятно", fontWeight = FontWeight.Bold)
            }
        }
    }
}
