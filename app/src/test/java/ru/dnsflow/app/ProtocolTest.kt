package ru.dnsflow.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.data.MARK_UNKNOWN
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
        val msg = JSONObject(Protocol.hello("uid", "Машина", team[1]).toString())
        assertEquals(team[1], Protocol.readHelloMember(msg))
        // Phones before 2.4 send only the title.
        assertNull(Protocol.readHelloMember(JSONObject().put("t", "hello").put("uid", "uid").put("title", "x")))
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
        assertEquals(MARK_UNKNOWN, back.markAt)
    }
}
