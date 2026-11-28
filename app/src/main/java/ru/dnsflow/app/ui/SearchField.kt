package ru.dnsflow.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager

/** What a place search understands; the same words everywhere a list of places can be searched. */
const val PLACE_SEARCH_PLACEHOLDER = "№ ГМ, код товара, EAN или название"

/** Search box above a list, with a clear button; [dark] for use over a dark background. */
@Composable
fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    dark: Boolean = false,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier,
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = TextSizes.Small, color = Color.Gray) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.Gray) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                Icon(Icons.Default.Close, "Очистить", tint = Color.Gray)
            }
        },
        // "Search" on the keyboard just hides it: the list is already filtered while typing.
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        textStyle = TextStyle(fontSize = TextSizes.Body, color = if (dark) Color.White else Color.Unspecified),
    )
}

/** Search box above a list of places: cargo-place number, product code, EAN or name. */
@Composable
fun PlaceSearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier, dark: Boolean = false) =
    SearchField(query, onQuery, PLACE_SEARCH_PLACEHOLDER, modifier, dark)

/** Caption under a search field: a hint while empty, otherwise how many records matched. */
@Composable
fun SearchCaption(query: String, found: Int, total: Int, idleText: String, modifier: Modifier = Modifier) {
    Text(
        when {
            query.isBlank() -> idleText
            found == 0 -> "Ничего не найдено — проверьте номер или попробуйте последние цифры"
            else -> "Найдено: $found из $total"
        },
        fontSize = TextSizes.Caption,
        color = Color.Gray,
        modifier = modifier,
    )
}
