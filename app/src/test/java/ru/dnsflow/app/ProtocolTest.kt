package ru.dnsflow.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.data.UNKNOWN_AT
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.sync.Member
import ru.dnsflow.app.sync.Protocol
import ru.dnsflow.app.sync.SplitPlan

class ProtocolTest {
    private val team = listOf(Member("host-id", "Старший"), Member("g1", "Коля"))

    @Test fun rosterRoundTrip() {
        val msg = JSONObject(Protocol.roster("uid", team).toString())
        assertEquals(Protocol.ROSTER, msg.getString("t"))
        assertEquals(team, Protocol.readRoster(msg))
    }

    @Test fun helloCarriesWhoSentIt() {
        val msg = JSONObject(Protocol.hello("uid", "Машина", team[1], version = 17).toString())
        assertEquals(team[1], Protocol.readHelloMember(msg))
        assertEquals(17, Protocol.readHelloVersion(msg))
        // Phones before 2.4 send only the title; before 2.6 no version, read as 0 (older than any).
        val old = JSONObject().put("t", "hello").put("uid", "uid").put("title", "x")
        assertNull(Protocol.readHelloMember(old))
        assertEquals(0, Protocol.readHelloVersion(old))
    }

    @Test fun splitKeepsTheAssignmentAndTheOldFields() {
        val plan = SplitPlan.even(team, parts = 3)
        val msg = JSONObject(Protocol.split("uid", plan, recipientPart = 2).toString())
        // Old phones read only these two.
        assertEquals(3, msg.getInt("parts"))
        assertEquals(2, msg.getInt("part"))
        assertEquals(plan, Protocol.readSplit(msg))
    }

    @Test fun splitFromAnOldPhoneHasNoAssignment() {
        val plan = Protocol.readSplit(JSONObject().put("t", "split").put("uid", "u").put("parts", 2).put("part", 2))
        assertEquals(SplitPlan(2, emptyMap()), plan)
        assertNull(Protocol.readSplit(JSONObject().put("parts", SplitPlan.MAX_PARTS + 1)))
    }

    @Test fun markingCodeTravelsByteForByte() {
        val code = Marking.normalize(MarkingSamples.FIRST)
        val place = Place(sessionId = 0, position = 0, raw = "mst1", format = "QR_CODE", scannedAt = 1, markCode = code, markAt = 5)
        val back = Protocol.placeFromJson(JSONObject(Protocol.placeToJson(place, "me").toString()))
        assertEquals(code, back.markCode)
        assertEquals(5L, back.markAt)
    }

    @Test fun placeFromAPhoneBeforeMarkingsIsFlagged() {
        val old = JSONObject().put("raw", "mst1").put("ean", JSONObject.NULL)
        val back = Protocol.placeFromJson(old)
        assertNull(back.markCode)
        assertEquals(UNKNOWN_AT, back.markAt)
    }

    @Test fun photosGoOnlyWhereTheyAreMissing() {
        val mine = mapOf("a.jpg" to "mst1", "b.jpg" to "mst2", "c.jpg" to "mst2")
        // The colleague has a.jpg and deleted b.jpg: only c.jpg goes, b.jpg is never sent back.
        val msg = JSONObject(Protocol.photos("uid", mapOf("a.jpg" to "mst1"), setOf("b.jpg"), reply = false).toString())
        val theirs = Protocol.readPhotos(msg)
        assertEquals(mapOf("c.jpg" to "mst2"), Protocol.photosToSend(mine, theirs))
        assertEquals(false, theirs.reply)
        // A list from a phone that has nothing yet asks for everything.
        val empty = Protocol.readPhotos(JSONObject(Protocol.photos("uid", emptyMap(), emptySet(), reply = true).toString()))
        assertEquals(mine, Protocol.photosToSend(mine, empty))
    }

    @Test fun photoAnnouncementNamesItsFile() {
        val msg = JSONObject(Protocol.photo("uid", "mst1", "a.jpg", 42L).toString())
        assertEquals(Protocol.PHOTO, msg.getString("t"))
        assertEquals(42L, msg.getLong("pid"))
        assertEquals("a.jpg", msg.getString("name"))
    }
}
