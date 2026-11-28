package ru.dnsflow.app.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import ru.dnsflow.app.App

/**
 * "Место удалено · Вернуть": destructive actions on a place happen at once (no extra
 * confirmation to tap through in a truck) and can be taken back for a few seconds.
 */
class UndoBar(val host: SnackbarHostState) {
    fun offer(text: String, undo: suspend () -> Unit) {
        App.instance.scope.launch {
            host.currentSnackbarData?.dismiss()
            if (host.showSnackbar(text, actionLabel = "Вернуть", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                undo()
            }
        }
    }
}

@Composable
fun rememberUndoBar(): UndoBar = remember { UndoBar(SnackbarHostState()) }

@Composable
fun UndoBarHost(bar: UndoBar, modifier: Modifier = Modifier) = SnackbarHost(bar.host, modifier)
