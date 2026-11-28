package ru.dnsflow.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [compute] run off the main thread whenever one of [keys] changes, e.g. filtering a long list
 * on every typed letter. Null until the first result; afterwards the previous result stays
 * until the new one is ready, so the list does not blink while typing.
 */
@Composable
fun <T> rememberComputed(vararg keys: Any?, compute: () -> T): State<T?> =
    produceState<T?>(initialValue = null, *keys) {
        value = withContext(Dispatchers.Default) { compute() }
    }
