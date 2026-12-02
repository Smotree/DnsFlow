package ru.dnsflow.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.Merge
import ru.dnsflow.app.data.Merge.stamp
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Search
import ru.dnsflow.app.data.UNKNOWN_AT
import ru.dnsflow.app.sync.Protocol

/** The free comment of a place ("это Атлант", a local code) travels between phones and is never wiped by old ones. */
class CommentMergeTest {
    private val base = Place(id = 1, sessionId = 1, position = 105, raw = "mst045768093", format = "QR_CODE", scannedAt = T0, updatedAt = T0)

    @Test fun commentFromAnotherPhoneArrives() {
        val remote = base.copy(id = 0, comment = "Атлант").stamp(Merge.Group.COMMENT, T0 + STEP)
        val out = Merge.merge(base, remote, now = T0 + 2 * STEP, localName = "me")!!
        assertEquals("Атлант", out.place.comment)
        assertFalse(out.conflict)
    }

    @Test fun laterEditWinsAndOtherGroupsStay() {
        val local = base.copy(comment = "локальный 1234567").stamp(Merge.Group.COMMENT, T0 + 2 * STEP)
        // Another phone marked a problem later but its comment is older: the comment stays, the problem arrives.
        val remote = base.copy(id = 0, comment = "старый", problem = true, problemNote = "мятая")
            .stamp(Merge.Group.COMMENT, T0 + STEP).stamp(Merge.Group.PROBLEM, T0 + 3 * STEP)
        val out = Merge.merge(local, remote, now = T0 + 4 * STEP, localName = "me")!!
        assertEquals("локальный 1234567", out.place.comment)
        assertTrue(out.place.problem)
    }

    @Test fun phoneBeforeCommentsNeverWipesOne() {
        val local = base.copy(comment = "Атлант").stamp(Merge.Group.COMMENT, T0 + STEP)
        val old = Protocol.placeFromJson(
            JSONObject().put("raw", base.raw).put("problem", true).put("updatedAt", T0 + 2 * STEP)
        )
        assertEquals(UNKNOWN_AT, old.commentAt)
        val out = Merge.merge(local, old, now = T0 + 3 * STEP, localName = "me")!!
        assertEquals("Атлант", out.place.comment)
        assertTrue(out.place.problem)
    }

    @Test fun commentTravelsInTheProtocol() {
        val p = base.copy(comment = "Атлант").stamp(Merge.Group.COMMENT, T0 + STEP)
        val back = Protocol.placeFromJson(JSONObject(Protocol.placeToJson(p, "me").toString()))
        assertEquals("Атлант", back.comment)
        assertEquals(T0 + STEP, back.commentAt)
    }

    @Test fun searchFindsTheCommentAndALocalCodeInIt() {
        val p = base.copy(comment = "Атлант, локальный 1234567")
        assertTrue(Search.matches(p, null, "атлант"))
        assertTrue(Search.matches(p, null, "1234567"))
    }

    private companion object {
        const val T0 = 1_000_000L
        const val STEP = 1_000L
    }
}
