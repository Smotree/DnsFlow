package ru.dnsflow.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin protocol for saving and reading acceptances in the free Google Sheets + Apps Script
 * bridge (reusing the same `cellsBridgeUrl` / `cellsStoreKey` as "Ячейки").
 */
object AcceptanceSyncProtocol {
    const val FORMAT = "dnsflow-acceptances-v1"
    const val MAX_PLACES_PER_BATCH = 250

    /** Lightweight summary of an acceptance stored in the shared Google Sheet. */
    data class RemoteAcceptance(
        val uid: String,
        val title: String,
        val createdAt: Long,
        val finishedAt: Long?,
        val placeCount: Int,
        val eanCount: Int,
        val problemCount: Int,
        val verifiedCount: Int,
        val splitParts: Int,
        val participants: List<String>,
        val updatedBy: String,
        val updatedAt: Long,
        val deleted: Boolean = false,
    )

    data class RemoteAcceptanceDetail(
        val summary: RemoteAcceptance,
        val places: List<Place>,
    )

    fun buildUpsertAcceptanceJson(
        deviceId: String,
        storeKey: String,
        session: Session,
        allActivePlaces: List<Place>,
        placesToSend: List<Place>,
        updatedBy: String,
        updatedAt: Long = System.currentTimeMillis(),
        deleted: Boolean = false,
        products: Map<String, Product> = emptyMap(),
    ): String {
        val participants = SessionParticipants.of(session, allActivePlaces)
        val root = JSONObject()
            .put("action", "upsert_acceptance")
            .put("deviceId", deviceId)
        if (storeKey.isNotBlank()) root.put("storeKey", storeKey)

        val summary = JSONObject()
            .put("uid", session.uid)
            .put("title", session.title)
            .put("createdAt", session.createdAt)
            .put("finishedAt", session.finishedAt ?: JSONObject.NULL)
            .put("placeCount", allActivePlaces.size)
            .put("eanCount", allActivePlaces.count { it.ean != null })
            .put("problemCount", allActivePlaces.count { it.problem && !it.problemResolved })
            .put("verifiedCount", allActivePlaces.count { it.verified })
            .put("splitParts", session.splitParts)
            .put("participants", SessionParticipants.serialize(participants))
            .put("updatedBy", updatedBy)
            .put("updatedAt", updatedAt)
            .put("deleted", deleted)
        root.put("acceptance", summary)

        val pArr = JSONArray()
        for (p in placesToSend) {
            val prod = p.ean?.let(products::get)
            pArr.put(
                JSONObject()
                    .put("uid", session.uid)
                    .put("raw", p.raw)
                    .put("format", p.format)
                    .put("position", p.position)
                    .put("ean", p.ean ?: JSONObject.NULL)
                    .put("eanFormat", p.eanFormat ?: JSONObject.NULL)
                    .put("markCode", p.markCode ?: JSONObject.NULL)
                    .put("pieces", p.pieces.coerceAtLeast(1))
                    .put("extraEans", p.extraEans)
                    .put("scannedAt", p.scannedAt)
                    .put("scannedBy", p.scannedBy.ifBlank { updatedBy })
                    .put("problem", p.problem)
                    .put("problemNote", p.problemNote)
                    .put("problemResolved", p.problemResolved)
                    .put("comment", p.comment)
                    .put("verified", p.verified)
                    .put("part", p.part)
                    .put("deleted", p.deleted)
                    .put("updatedAt", maxOf(p.updatedAt, p.scannedAt))
                    .put("productCode", prod?.code.orEmpty())
                    .put("productName", prod?.name.orEmpty())
            )
        }
        root.put("places", pArr)
        return root.toString()
    }

    fun parseAcceptances(json: String): List<RemoteAcceptance>? = runCatching {
        val root = JSONObject(json)
        if (root.has("ok") && !root.optBoolean("ok", true)) return null
        val arr = root.optJSONArray("acceptances") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                parseSummary(arr.getJSONObject(i))?.let(::add)
            }
        }
    }.getOrNull()

    fun parseAcceptanceDetail(json: String): RemoteAcceptanceDetail? = runCatching {
        val root = JSONObject(json)
        if (root.has("ok") && !root.optBoolean("ok", true)) return null
        val summaryObj = root.optJSONObject("acceptance") ?: return null
        val summary = parseSummary(summaryObj) ?: return null
        val pArr = root.optJSONArray("places") ?: JSONArray()
        val places = buildList {
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                val raw = o.optString("raw")
                if (raw.isEmpty()) continue
                val ts = o.optLong("updatedAt")
                add(
                    Place(
                        sessionId = 0,
                        position = o.optInt("position", i + 1),
                        raw = raw,
                        format = o.optString("format", "QR_CODE"),
                        ean = o.optNonBlank("ean"),
                        eanFormat = o.optNonBlank("eanFormat"),
                        markCode = o.optNonBlank("markCode"),
                        pieces = o.optInt("pieces", 1).coerceAtLeast(1),
                        extraEans = o.optString("extraEans"),
                        scannedAt = o.optLong("scannedAt", ts),
                        scannedBy = o.optString("scannedBy"),
                        problem = o.optBoolean("problem"),
                        problemNote = o.optString("problemNote"),
                        problemResolved = o.optBoolean("problemResolved"),
                        comment = o.optString("comment"),
                        verified = o.optBoolean("verified"),
                        part = o.optInt("part"),
                        deleted = o.optBoolean("deleted"),
                        updatedAt = ts,
                        eanAt = ts,
                        problemAt = ts,
                        partAt = ts,
                        piecesAt = ts,
                        deletedAt = ts,
                        markAt = ts,
                        commentAt = ts,
                    )
                )
            }
        }
        RemoteAcceptanceDetail(summary, places)
    }.getOrNull()

    private fun parseSummary(o: JSONObject): RemoteAcceptance? {
        val uid = o.optString("uid").trim()
        if (uid.isEmpty()) return null
        val finished = if (o.isNull("finishedAt")) null else o.optLong("finishedAt").takeIf { it > 0 }
        return RemoteAcceptance(
            uid = uid,
            title = o.optString("title").ifBlank { "Приёмка" },
            createdAt = o.optLong("createdAt"),
            finishedAt = finished,
            placeCount = o.optInt("placeCount"),
            eanCount = o.optInt("eanCount"),
            problemCount = o.optInt("problemCount"),
            verifiedCount = o.optInt("verifiedCount"),
            splitParts = o.optInt("splitParts"),
            participants = SessionParticipants.parse(o.optString("participants")),
            updatedBy = o.optString("updatedBy"),
            updatedAt = o.optLong("updatedAt"),
            deleted = o.optBoolean("deleted", false),
        )
    }

    private fun JSONObject.optNonBlank(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}
