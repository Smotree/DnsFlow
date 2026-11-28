package ru.dnsflow.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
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
}
