package ru.dnsflow.app.ui.help

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ru.dnsflow.app.data.Prefs

/** Which one-time tips are still shown; kept in [Prefs] and observed by the screens. */
class HintStore(private val prefs: Prefs) {
    private val _enabled = MutableStateFlow(prefs.showHints)
    private val _dismissed = MutableStateFlow(prefs.dismissedHints)

    /** Tips are turned on in the settings. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    val dismissed: StateFlow<Set<String>> = _dismissed.asStateFlow()

    fun dismiss(hint: Hint) {
        _dismissed.update { it + hint.name }
        prefs.dismissedHints = _dismissed.value
    }

    fun setEnabled(value: Boolean) {
        _enabled.value = value
        prefs.showHints = value
    }

    /** Shows every tip again, e.g. for a new colleague on this phone. */
    fun resetAll() {
        _dismissed.value = emptySet()
        prefs.dismissedHints = emptySet()
        setEnabled(true)
    }
}
