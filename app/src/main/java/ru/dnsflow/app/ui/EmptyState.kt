package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/** An empty list that says why it is empty and what to do next. */
@Composable
fun EmptyState(title: String, hint: String? = null) {
    Centered {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
            Text(title, fontSize = TextSizes.Title, fontWeight = FontWeight.Medium, color = Color.DarkGray, textAlign = TextAlign.Center)
            hint?.let { Text(it, fontSize = TextSizes.Small, color = Color.Gray, textAlign = TextAlign.Center) }
        }
    }
}
