package ru.dnsflow.app.sync

import org.json.JSONArray
import org.json.JSONObject
import ru.dnsflow.app.data.UNKNOWN_AT
import ru.dnsflow.app.data.Place

/** Messages exchanged between phones (JSON). Pure so tests can run the same encoding. */
object Protocol {
    /** Places per message; Nearby byte payloads are limited to 32 KB. */
    const val CHUNK = 40

    fun places(uid: String, places: List<Place>, localName: String): JSONObject = JSONObject()
        .put("t", PLACES).put("uid", uid)
        .put("places", JSONArray().apply { places.forEach { put(placeToJson(it, localName)) } })

    // Message types ("t").
    const val HELLO = "hello"
    const val PLACES = "places"
    const val PRODUCTS = "products"
    const val SPLIT = "split"
    const val ROSTER = "roster"
    const val PHOTOS = "photos"
    const val PHOTO = "photo"

    /**
     * Which photos this phone has ([have]: photo file name → cargo-place code) and which it
     * deleted ([gone], never to be sent back). [reply] answers a list and gets no answer itself.
     */
    fun photos(uid: String, have: Map<String, String>, gone: Set<String>, reply: Boolean): JSONObject = JSONObject()
        .put("t", PHOTOS).put("uid", uid).put("reply", reply)
        .put("have", JSONArray().apply { have.forEach { (name, raw) -> put(JSONObject().put("name", name).put("raw", raw)) } })
        .put("gone", JSONArray().apply { gone.forEach { put(it) } })

    data class PhotoList(val have: Map<String, String>, val gone: Set<String>, val reply: Boolean) {
        /** Names the other phone knows about, kept or deleted: nothing of these is sent to it. */
        val known: Set<String> get() = have.keys + gone
    }

    fun readPhotos(msg: JSONObject): PhotoList {
        val have = msg.optJSONArray("have") ?: JSONArray()
        val gone = msg.optJSONArray("gone") ?: JSONArray()
        return PhotoList(
            have = (0 until have.length()).map { have.getJSONObject(it) }.associate { it.getString("name") to it.getString("raw") },
            gone = (0 until gone.length()).map { gone.getString(it) }.toSet(),
            reply = msg.optBoolean("reply"),
        )
    }

    /** Photos of [mine] (name → place code) the other phone has neither kept nor deleted. */
    fun photosToSend(mine: Map<String, String>, theirs: PhotoList): Map<String, String> = mine.filterKeys { it !in theirs.known }

    /** Announces the file payload [payloadId]: photo [name] of cargo place [raw]. */
    fun photo(uid: String, raw: String, name: String, payloadId: Long): JSONObject = JSONObject()
        .put("t", PHOTO).put("uid", uid).put("raw", raw).put("name", name).put("pid", payloadId)

    /** First message on a new link: the acceptance title and who this phone is. */
    fun hello(uid: String, title: String, me: Member, version: Int): JSONObject = JSONObject()
        .put("t", HELLO).put("uid", uid).put("title", title).put("dev", me.id).put("name", me.name).put("ver", version)

    /** App version (versionCode) of the sender of a hello; 0 from phones before 2.6. */
    fun readHelloVersion(msg: JSONObject): Int = msg.optInt("ver")

    /** The sender of a hello; null from phones before 2.4, which do not send their id. */
    fun readHelloMember(msg: JSONObject): Member? =
        msg.str("dev")?.let { Member(it, msg.optString("name")) }

    /** Host → everyone: all phones of the shared acceptance, the host first. */
    fun roster(uid: String, team: List<Member>): JSONObject = JSONObject()
        .put("t", ROSTER).put("uid", uid)
        .put("members", JSONArray().apply { team.forEach { put(JSONObject().put("dev", it.id).put("name", it.name)) } })

    fun readRoster(msg: JSONObject): List<Member> {
        val arr = msg.optJSONArray("members") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { Member(it.getString("dev"), it.optString("name")) }
    }

    /**
     * The 1C check split. [recipientPart] is the part of the phone the message goes to: phones
     * before 2.4 read only "parts" and "part"; newer ones take their part from the assignment.
     */
    fun split(uid: String, plan: SplitPlan, recipientPart: Int): JSONObject = JSONObject()
        .put("t", SPLIT).put("uid", uid).put("parts", plan.parts).put("part", recipientPart)
        .put("assign", JSONObject().apply { plan.assignment.forEach { (id, part) -> put(id, part) } })

    /** The plan in a split message; null for a malformed one. Old phones send no assignment. */
    fun readSplit(msg: JSONObject): SplitPlan? {
        val parts = msg.optInt("parts").coerceAtLeast(1).takeIf { it <= SplitPlan.MAX_PARTS } ?: return null
        val assign = msg.optJSONObject("assign")
        val map = assign?.keys()?.asSequence()?.associateWith { assign.optInt(it) }.orEmpty()
        return SplitPlan(parts, map)
    }

    fun readPlaces(msg: JSONObject): List<Place> {
        val arr = msg.getJSONArray("places")
        return (0 until arr.length()).map { placeFromJson(arr.getJSONObject(it)) }
    }

    fun placeToJson(p: Place, localName: String): JSONObject = JSONObject()
        .put("raw", p.raw).put("format", p.format)
        .put("ean", p.ean ?: JSONObject.NULL).put("eanFormat", p.eanFormat ?: JSONObject.NULL)
        .put("scannedAt", p.scannedAt).put("scannedBy", p.scannedBy.ifBlank { localName })
        .put("problem", p.problem).put("problemNote", p.problemNote).put("problemResolved", p.problemResolved)
        .put("verified", p.verified).put("updatedAt", p.updatedAt).put("deleted", p.deleted).put("part", p.part)
        .put("pieces", p.pieces).put("extraEans", p.extraEans)
        .put("eanAt", p.eanAt).put("problemAt", p.problemAt).put("partAt", p.partAt)
        .put("piecesAt", p.piecesAt).put("deletedAt", p.deletedAt)
        .put("markCode", p.markCode ?: JSONObject.NULL).put("markAt", p.markAt)
        .put("comment", p.comment).put("commentAt", p.commentAt)

    fun placeFromJson(o: JSONObject) = Place(
        sessionId = 0, position = 0,
        raw = o.getString("raw"), format = o.optString("format", "QR_CODE"),
        ean = o.str("ean"), eanFormat = o.str("eanFormat"),
        scannedAt = o.optLong("scannedAt"), scannedBy = o.optString("scannedBy"),
        problem = o.optBoolean("problem"), problemNote = o.optString("problemNote"),
        problemResolved = o.optBoolean("problemResolved"), verified = o.optBoolean("verified"),
        updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted"), part = o.optInt("part"),
        pieces = o.optInt("pieces", 1).coerceAtLeast(1), extraEans = o.optString("extraEans"),
        // Absent from phones before 2.2: 0 falls back to updatedAt.
        eanAt = o.optLong("eanAt"), problemAt = o.optLong("problemAt"), partAt = o.optLong("partAt"),
        piecesAt = o.optLong("piecesAt"), deletedAt = o.optLong("deletedAt"),
        // Phones before 2.6 do not send it: their copy must not wipe a marking code here.
        markCode = o.str("markCode"), markAt = o.timeOrUnknown("markAt"),
        // Phones before 2.7: same for the comment.
        comment = o.optString("comment"), commentAt = o.timeOrUnknown("commentAt"),
    )

    /** Edit time of a group, or [UNKNOWN_AT] when the sender's version has no such group. */
    private fun JSONObject.timeOrUnknown(key: String): Long = if (has(key)) optLong(key) else UNKNOWN_AT

    fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
}
