package ru.dnsflow.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.SearchQuery
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

/**
 * The places being shown to 1C as a searchable list: picking one jumps straight to it.
 * [places] are in showing order and [current] is the index of the place on screen.
 */
@Composable
fun PlaceJumpDialog(
    places: List<Place>,
    current: Int,
    products: Map<String, Product>,
    onPick: (index: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // Indexes into [places], so a pick from a filtered list still lands on the right place.
    val shown = remember(places, products, query) {
        val q = SearchQuery.of(query)
        places.indices.filter { Search.matches(places[it], places[it].ean?.let(products::get), q) }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceIn(0, (places.size - 1).coerceAtLeast(0)))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Перейти к месту") },
        text = {
            Column(Modifier.fillMaxHeight(Dimens.JUMP_LIST_HEIGHT_FRACTION), verticalArrangement = Arrangement.spacedBy(Dimens.SmallGap)) {
                PlaceSearchField(query, { query = it }, Modifier.fillMaxWidth())
                SearchCaption(
                    query, shown.size, places.size,
                    idleText = "Показано в 1С: ${places.count { it.verified }} из ${places.size}",
                )
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    itemsIndexed(shown, key = { _, i -> places[i].id }) { n, i ->
                        if (n > 0) HorizontalDivider()
                        JumpRow(places[i], places[i].ean?.let(products::get), isCurrent = i == current) { onPick(i) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun JumpRow(place: Place, product: Product?, isCurrent: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Dimens.JumpRowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${place.position}.", color = Color.Gray, modifier = Modifier.width(Dimens.JumpPositionWidth))
        Column(Modifier.weight(1f)) {
            Text(
                Codes.parsePlace(place.raw).number,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = if (isCurrent) Orange else Color.Unspecified,
                fontSize = TextSizes.Body,
            )
            product?.code?.let { Text("Код товара $it", fontSize = TextSizes.Caption, color = Color.DarkGray) }
        }
        Spacer(Modifier.width(Dimens.SmallGap))
        if (place.problem && !place.problemResolved) Badge("проблема", ProblemRed)
        if (place.verified) { Spacer(Modifier.width(Dimens.SmallGap)); Badge("✓ 1С", OkGreen) }
    }
}
