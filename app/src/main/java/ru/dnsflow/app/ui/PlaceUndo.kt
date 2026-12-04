package ru.dnsflow.app.ui

import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Repo

/*
 * Removals from a place act at once; the snackbar's "Вернуть" puts back exactly what was there.
 * They run in the app scope so leaving the screen does not cancel them.
 */

/** Deletes a place; "Вернуть" brings it back with everything it had. */
fun deleteWithUndo(p: Place, undo: UndoBar) {
    App.instance.scope.launch { Repo.deletePlace(p.id) }
    undo.offer("Место ${Codes.parsePlace(p.raw).number} удалено") { Repo.restorePlace(p.id) }
}

/** Unbinds the EAN; "Вернуть" puts the same EAN back. */
fun removeEanWithUndo(p: Place, undo: UndoBar) {
    val ean = p.ean ?: return
    App.instance.scope.launch { Repo.attachEan(p.id, null, null) }
    undo.offer("EAN $ean отвязан от места ${Codes.parsePlace(p.raw).number}") { Repo.attachEan(p.id, ean, p.eanFormat) }
}

/** Removes the marking code; "Вернуть" binds the same code (same unit) again. */
fun removeMarkWithUndo(p: Place, undo: UndoBar) {
    val code = p.markCode ?: return
    App.instance.scope.launch { Repo.removeMark(p.id) }
    val serial = Marking.parse(code)?.serial?.let { " ($it)" } ?: ""
    undo.offer("Код маркировки$serial удалён с места ${Codes.parsePlace(p.raw).number}") { Repo.attachMark(p.id, code) }
}
