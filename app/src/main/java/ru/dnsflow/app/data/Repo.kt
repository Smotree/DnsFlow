package ru.dnsflow.app.data

import ru.dnsflow.app.data.Merge.stamp
import androidx.room.withTransaction
import ru.dnsflow.app.App
import ru.dnsflow.app.sync.Sync
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Write operations shared by the screens. Every change is also pushed to connected phones. */
object Repo {
    private val app get() = App.instance
    private val dao get() = app.dao
    private fun now() = System.currentTimeMillis()

    suspend fun newSession(): Long {
        val now = now()
        val title = "Приёмка " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru")).format(Date(now))
        return dao.insertSession(Session(title = title, createdAt = now, uid = UUID.randomUUID().toString()))
    }

    sealed interface AddResult {
        data class Added(val place: Place) : AddResult
        data class Duplicate(val place: Place) : AddResult
    }

    suspend fun addPlace(sessionId: Long, raw: String, format: String): AddResult {
        val existing = dao.findPlace(sessionId, raw)
        if (existing != null && !existing.deleted) return AddResult.Duplicate(existing)
        val fresh = Place(
            id = existing?.id ?: 0,
            sessionId = sessionId,
            position = dao.maxPosition(sessionId) + 1,
            raw = raw,
            format = format,
            scannedAt = now(),
            updatedAt = now(),
        ).let { p -> Merge.Group.entries.fold(p) { q, g -> q.stamp(g, p.updatedAt) } }
        val place = if (existing != null) fresh.also { dao.updatePlace(it) } else fresh.copy(id = dao.insertPlace(fresh))
        Sync.publish(sessionId, listOf(place))
        return AddResult.Added(place)
    }

    /**
     * Read-modify-write of one place in a transaction: two edits at once (a comment and a problem
     * saved together, or a place arriving from another phone meanwhile) must not overwrite each
     * other with a stale copy. Returns the stored place, or null when it is gone or unchanged.
     */
    private suspend fun edit(placeId: Long, block: (Place) -> Place?): Place? = app.db.withTransaction {
        val p = dao.place(placeId) ?: return@withTransaction null
        block(p)?.takeIf { it != p }?.also { dao.updatePlace(it) }
    }

    /** A local edit of one group of fields ([Merge.Group]); only that group's time moves. Pushed to the other phones. */
    private suspend fun change(placeId: Long, group: Merge.Group, block: (Place) -> Place): Place? {
        val updated = edit(placeId) { block(it).stamp(group, now()) } ?: return null
        Sync.publish(updated.sessionId, listOf(updated))
        return updated
    }

    suspend fun attachEan(placeId: Long, ean: String?, format: String?): Place? {
        val updated = change(placeId, Merge.Group.EAN) { it.copy(ean = ean, eanFormat = format) }
        if (ean != null) app.lookup.request(ean)
        return updated
    }

    /** Outcome of binding a scanned marking code to a place. */
    sealed interface MarkResult {
        /** Bound; [eanFromMark] when the place had no EAN and got the one inside the code. */
        data class Attached(val place: Place, val eanFromMark: String?) : MarkResult
        /** This very unit is already bound to another place of the acceptance. */
        data class TakenBy(val place: Place) : MarkResult
        /** The code is of another product than the place's EAN. */
        data class OtherProduct(val markEan: String, val placeEan: String) : MarkResult
        data object NotMarking : MarkResult
    }

    /**
     * Binds the marking code [raw] (as scanned) to the place. The code holds the product's GTIN,
     * so a place without an EAN gets it from there; a place with another EAN is refused.
     */
    suspend fun attachMark(placeId: Long, raw: String): MarkResult {
        val marking = Marking.parse(raw) ?: return MarkResult.NotMarking
        val code = Marking.normalize(raw)
        val p = dao.place(placeId) ?: return MarkResult.NotMarking
        dao.placeWithMark(p.sessionId, code)?.takeIf { it.id != p.id }?.let { return MarkResult.TakenBy(it) }
        if (p.ean != null && p.ean != marking.ean) return MarkResult.OtherProduct(marking.ean, p.ean)
        val updated = change(placeId, Merge.Group.MARK) { it.copy(markCode = code) } ?: return MarkResult.NotMarking
        val eanFromMark = marking.ean.takeIf { p.ean == null }
        val result = eanFromMark?.let { attachEan(placeId, it, marking.eanFormat) } ?: updated
        return MarkResult.Attached(result, eanFromMark)
    }

    suspend fun removeMark(placeId: Long) {
        change(placeId, Merge.Group.MARK) { it.copy(markCode = null) }
    }

    suspend fun setProblem(placeId: Long, problem: Boolean, note: String? = null) {
        change(placeId, Merge.Group.PROBLEM) {
            // Editing the note of a solved problem keeps it solved; a new mark starts unsolved.
            it.copy(problem = problem, problemNote = note ?: it.problemNote, problemResolved = problem && it.problem && it.problemResolved)
        }
    }

    /** The place's free comment; blank clears it. */
    suspend fun setComment(placeId: Long, comment: String) {
        val text = comment.trim()
        val updated = edit(placeId) { p -> p.takeIf { it.comment != text }?.copy(comment = text)?.stamp(Merge.Group.COMMENT, now()) }
        updated?.let { Sync.publish(it.sessionId, listOf(it)) }
    }

    suspend fun setResolved(placeId: Long, resolved: Boolean) {
        change(placeId, Merge.Group.PROBLEM) { it.copy(problemResolved = resolved) }
    }

    /** "Shown in 1C" only ever goes from false to true, so it merges by OR and keeps updatedAt. */
    suspend fun setVerified(placeId: Long) {
        val updated = edit(placeId) { it.copy(verified = true) } ?: return
        Sync.publish(updated.sessionId, listOf(updated))
    }

    /** One more separate piece under the same cargo-place label (an item sent apart from the box). */
    suspend fun addPiece(placeId: Long) {
        change(placeId, Merge.Group.PIECES) { it.copy(pieces = it.pieces + 1) }
    }

    /** One piece less; drops the last separate EAN if there are more EANs than separate pieces. */
    suspend fun removePiece(placeId: Long) {
        change(placeId, Merge.Group.PIECES) {
            val pieces = (it.pieces - 1).coerceAtLeast(1)
            val eans = Pieces.extraEans(it)
            it.copy(pieces = pieces, extraEans = eans.take(pieces - 1).joinToString("\n"))
        }
    }

    /** EAN of a separate piece. */
    suspend fun addExtraEan(placeId: Long, ean: String) {
        change(placeId, Merge.Group.PIECES) { p ->
            p.copy(extraEans = (Pieces.extraEans(p) + ean).joinToString("\n"))
        }
        app.lookup.request(ean)
    }

    /** Photos stay on this phone: not sent to other phones, so no sync timestamp change. */
    suspend fun addPhoto(placeId: Long, name: String) {
        val p = edit(placeId) { p -> p.copy(photos = (p.photos.lines().filter { it.isNotBlank() } + name).joinToString("\n")) } ?: return
        Sync.photoAdded(p.sessionId)
    }

    /** A photo received from another phone for the place [raw]; false when that place is not here. */
    suspend fun attachReceivedPhoto(sessionId: Long, raw: String, name: String): Boolean {
        val place = dao.findPlace(sessionId, raw) ?: return false
        edit(place.id) { p ->
            val names = p.photos.lines().filter { it.isNotBlank() }
            if (name in names) null else p.copy(photos = (names + name).joinToString("\n"))
        }
        return true
    }

    suspend fun removePhoto(placeId: Long, name: String) {
        edit(placeId) { p -> p.copy(photos = p.photos.lines().filter { it.isNotBlank() && it != name }.joinToString("\n")) }
        java.io.File(java.io.File(app.filesDir, "photos"), name).delete()
        // Local only: the colleague keeps a copy already sent; one still on its way is called off.
        app.prefs.deletedPhotos = app.prefs.deletedPhotos + name
        Sync.photoDeleted(name)
    }

    suspend fun deletePlace(placeId: Long) {
        val p = change(placeId, Merge.Group.DELETED) { it.copy(deleted = true) } ?: return
        renumber(p.sessionId)
    }

    /** Undo of [deletePlace]: the place comes back with everything it had. */
    suspend fun restorePlace(placeId: Long) {
        val p = change(placeId, Merge.Group.DELETED) { it.copy(deleted = false) } ?: return
        renumber(p.sessionId)
    }

    private val store get() = PlaceStore(app.db) { app.prefs.deviceName }

    /** Applies places received from another phone (rules in [Merge]). */
    suspend fun applyRemote(sessionId: Long, remote: List<Place>, renumber: Boolean = true): PlaceStore.Applied {
        val res = store.applyRemote(sessionId, remote, renumber = renumber)
        res.newEans.forEach { app.lookup.request(it) }
        return res
    }

    suspend fun renumber(sessionId: Long) = store.renumber(sessionId)

    /** Splits the 1C check into [parts] equal consecutive ranges and pushes it to the other phones. */
    suspend fun split(sessionId: Long, parts: Int) {
        val places = dao.placesOnce(sessionId)
        val updated = places.mapIndexed { i, p ->
            val part = if (parts <= 1) 0 else i * parts / places.size + 1
            p.copy(part = part).stamp(Merge.Group.PART, now())
        }
        app.db.withTransaction { updated.forEach { dao.updatePlace(it) } }
        dao.session(sessionId)?.let { dao.updateSession(it.copy(splitParts = if (parts <= 1) 0 else parts)) }
        Sync.publish(sessionId, updated)
    }

    suspend fun setMyPart(sessionId: Long, parts: Int, part: Int) {
        dao.session(sessionId)?.let { dao.updateSession(it.copy(splitParts = parts, myPart = part)) }
    }

    suspend fun finishSession(id: Long) {
        dao.session(id)?.let { if (it.finishedAt == null) dao.updateSession(it.copy(finishedAt = now())) }
    }

    suspend fun reopenSession(id: Long) {
        dao.session(id)?.let { dao.updateSession(it.copy(finishedAt = null)) }
    }

    suspend fun renameSession(id: Long, title: String) {
        dao.session(id)?.let { dao.updateSession(it.copy(title = title)) }
    }

    /**
     * Moves the places of acceptance [fromId] into [intoId] (joining a colleague's acceptance)
     * and removes [fromId]. Photos stay: their files are kept and their names follow the places.
     */
    suspend fun absorbSession(fromId: Long, intoId: Long) {
        val from = dao.placesWithDeleted(fromId)
        applyRemote(intoId, from)
        val into = dao.placesWithDeleted(intoId).associateBy { it.raw }
        for (p in from) {
            val names = p.photos.lines().filter { it.isNotBlank() }
            val target = into[p.raw] ?: continue
            if (names.isEmpty()) continue
            edit(target.id) { t -> t.copy(photos = (t.photos.lines().filter { it.isNotBlank() } + names).distinct().joinToString("\n")) }
        }
        dao.deletePlacesOf(fromId)
        dao.deleteSessionRow(fromId)
    }

    suspend fun deleteSession(id: Long) {
        val photos = java.io.File(app.filesDir, "photos")
        dao.placesWithDeleted(id).flatMap { it.photos.lines() }.filter { it.isNotBlank() }.forEach { java.io.File(photos, it).delete() }
        dao.deletePlacesOf(id)
        dao.deleteSessionRow(id)
    }
}
