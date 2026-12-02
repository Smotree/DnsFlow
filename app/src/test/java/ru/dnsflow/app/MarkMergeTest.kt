package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.MARK_UNKNOWN
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Merge
import ru.dnsflow.app.data.Merge.stamp
import ru.dnsflow.app.data.Place

class MarkMergeTest {
    private val first = Marking.normalize(MarkingSamples.FIRST)
    private val second = Marking.normalize(MarkingSamples.SECOND)
    private val base = Place(
        id = 1, sessionId = 1, position = 1, raw = "mst1", format = "QR_CODE",
        ean = MarkingSamples.EAN, eanFormat = "EAN_13", scannedAt = T0, updatedAt = T0,
    )

    @Test fun markingFromAnotherPhoneArrives() {
        val remote = base.copy(id = 0, markCode = first).stamp(Merge.Group.MARK, T0 + STEP)
        val out = Merge.merge(base, remote, now = T0 + 2 * STEP, localName = "me")!!
        assertEquals(first, out.place.markCode)
        assertFalse(out.conflict)
    }

    @Test fun phoneBeforeMarkingsNeverWipesOne() {
        val local = base.copy(markCode = first).stamp(Merge.Group.MARK, T0 + STEP)
        // An old phone edits the problem later; its copy has no marking and no markAt at all.
        val old = base.copy(id = 0, problem = true, problemNote = "мятая", updatedAt = T0 + 2 * STEP, markAt = MARK_UNKNOWN)
        val out = Merge.merge(local, old, now = T0 + 3 * STEP, localName = "me")!!
        assertEquals(first, out.place.markCode)
        assertTrue(out.place.problem)
    }

    @Test fun newPlaceFromAnOldPhoneHasNoMarking() {
        val old = base.copy(id = 0, markCode = "junk", markAt = MARK_UNKNOWN)
        val out = Merge.merge(null, old, now = T0, localName = "me")!!
        assertNull(out.place.markCode)
        assertEquals(0L, out.place.markAt)
    }

    @Test fun twoUnitsForOneBoxBecomeAProblem() {
        val local = base.copy(markCode = first).stamp(Merge.Group.MARK, T0 + STEP)
        val remote = base.copy(id = 0, markCode = second).stamp(Merge.Group.MARK, T0 + 2 * STEP)
        val out = Merge.merge(local, remote, now = T0 + 3 * STEP, localName = "me")!!
        assertEquals(second, out.place.markCode)
        assertTrue(out.conflict)
        assertTrue(out.place.problem)
        assertTrue(out.place.problemNote.contains(MarkingSamples.FIRST_SERIAL))
        assertTrue(out.place.problemNote.contains(MarkingSamples.SECOND_SERIAL))
        // The note already holds the conflict: sending it back changes nothing.
        assertNull(Merge.merge(out.place, out.place.copy(id = 0), now = T0 + 4 * STEP, localName = "me"))
    }

    @Test fun removalWinsWhenLater() {
        val local = base.copy(markCode = first).stamp(Merge.Group.MARK, T0 + STEP)
        val remote = base.copy(id = 0, markCode = null).stamp(Merge.Group.MARK, T0 + 2 * STEP)
        val out = Merge.merge(local, remote, now = T0 + 3 * STEP, localName = "me")!!
        assertNull(out.place.markCode)
        assertFalse(out.conflict)
    }

    private companion object {
        const val T0 = 1_000_000L
        const val STEP = 1_000L
    }
}
