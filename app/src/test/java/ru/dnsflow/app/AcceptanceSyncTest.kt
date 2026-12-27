package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.data.AcceptanceSyncProtocol
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.data.SessionParticipants

class AcceptanceSyncTest {
    @Test
    fun participantsMergeDeduplicatesAndPreservesOrder() {
        val merged = SessionParticipants.merge("Влад\nМакс", listOf("  Макс ", "Ольга", "", "Влад"))
        assertEquals("Влад\nМакс\nОльга", merged)
        assertEquals("Участники (3): Влад, Макс, Ольга", SessionParticipants.formatLine(SessionParticipants.parse(merged)))
        assertNull(SessionParticipants.formatLine(emptyList()))
    }

    @Test
    fun participantsOfCombinesSessionAndPlaces() {
        val s = Session(id = 1, title = "Т", createdAt = 1L, participants = "Влад\nАня")
        val p1 = Place(id = 1, sessionId = 1, position = 1, raw = "R1", format = "QR_CODE", scannedAt = 10L, scannedBy = "Макс")
        val p2 = Place(id = 2, sessionId = 1, position = 2, raw = "R2", format = "QR_CODE", scannedAt = 20L, scannedBy = "Влад")
        assertEquals(listOf("Влад", "Аня", "Макс"), SessionParticipants.of(s, listOf(p1, p2)))
    }

    @Test
    fun upsertAcceptanceJsonAndParsingRoundTrip() {
        val session = Session(
            id = 5,
            title = "Приёмка Тест",
            createdAt = 1000L,
            finishedAt = 2000L,
            uid = "uid-abc-123",
            splitParts = 2,
            participants = "Влад\nМакс",
        )
        val place = Place(
            id = 10,
            sessionId = 5,
            position = 1,
            raw = "GM|001",
            format = "QR_CODE",
            ean = "4600000000001",
            eanFormat = "EAN_13",
            scannedAt = 1100L,
            scannedBy = "Макс",
            problem = true,
            problemNote = "Помята коробка",
            verified = true,
            part = 1,
            updatedAt = 1500L,
        )
        val json = AcceptanceSyncProtocol.buildUpsertAcceptanceJson(
            deviceId = "dev-1",
            storeKey = "k123",
            session = session,
            allActivePlaces = listOf(place),
            placesToSend = listOf(place),
            updatedBy = "Влад",
            updatedAt = 2500L,
        )
        assertTrue(json.contains("\"action\":\"upsert_acceptance\""))
        assertTrue(json.contains("\"verifiedCount\":1"))
        assertTrue(json.contains("\"problemCount\":1"))

        val listJson = """
            {"ok":true,"format":"dnsflow-acceptances-v1","acceptances":[
              {"uid":"uid-abc-123","title":"Приёмка Тест","createdAt":1000,"finishedAt":2000,
               "placeCount":1,"eanCount":1,"problemCount":1,"verifiedCount":1,"splitParts":2,
               "participants":"Влад\nМакс","updatedBy":"Влад","updatedAt":2500,"deleted":false}
            ]}
        """.trimIndent()
        val parsedList = AcceptanceSyncProtocol.parseAcceptances(listJson)
        assertNotNull(parsedList)
        assertEquals(1, parsedList!!.size)
        assertEquals(listOf("Влад", "Макс"), parsedList[0].participants)
        assertEquals(1, parsedList[0].verifiedCount)
    }
}
