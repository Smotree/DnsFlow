package ru.dnsflow.app.sync

import android.util.Log
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.ui.Photos
import java.io.File

/**
 * Photos of the shared acceptance go to every phone in the background, the files as they were
 * saved. They have the lowest priority: one file at a time, and only after the link was quiet
 * for a moment, so places and everything else are never held up behind a photo.
 *
 * On connect both phones send the list of photos they have (and deleted); each then sends what
 * the other lacks. Deleting a photo is local: a copy the colleague already has stays there. A
 * photo deleted before it was fully sent was taken by mistake: its transfer is cancelled and the
 * colleague does not keep it.
 */
internal class PhotoSync(
    private val client: ConnectionsClient,
    private val scope: CoroutineScope,
    /** The shared acceptance now: its id and uid, or null when not sharing. */
    private val current: () -> Pair<Long, String>?,
    /** Time of the last data message sent (places, products...): photos wait for a quiet link. */
    private val lastMessageAt: () -> Long,
    private val sendTo: (List<String>, JSONObject) -> Unit,
    /** Linked phones now: a photo received from one is offered to the others. */
    private val peers: () -> List<String>,
) {
    private val app get() = App.instance

    private data class Outgoing(val endpoint: String, val name: String, val raw: String)

    private val queue = Channel<Outgoing>(Channel.UNLIMITED)
    private val queued = mutableSetOf<Pair<String, String>>()
    /** The file being sent now and how its transfer ended. */
    private var inFlight: Triple<Long, String, CompletableDeferred<Boolean>>? = null

    /** Incoming: file payloads by id, and the photo each one is (from its announcement). */
    private val files = mutableMapOf<Long, Payload>()
    private val announced = mutableMapOf<Long, Pair<String, String>>()

    private val _pending = MutableStateFlow(0)
    /** Photos still to send from this phone (for the banner). */
    val pending: StateFlow<Int> = _pending

    private var worker: Job? = null

    private fun start() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            for (o in queue) {
                // Dropped meanwhile: deleted here, or that phone left.
                if (!queued.remove(o.endpoint to o.name)) continue
                runCatching { sendOne(o) }.onFailure { Log.w(TAG, "photo ${o.name} not sent", it) }
                _pending.value = queued.size
            }
        }
    }

    /** Photos of this phone in the shared acceptance: file name → cargo-place code. */
    private suspend fun mine(sessionId: Long): Map<String, String> =
        app.dao.placesWithDeleted(sessionId)
            .filter { !it.deleted }
            .flatMap { p -> Photos.names(p).map { it to p.raw } }
            .toMap()

    /** Tells [endpoints] which photos this phone has, so they send what it lacks and vice versa. */
    fun announce(endpoints: List<String>, reply: Boolean = false) {
        val (sessionId, uid) = current() ?: return
        if (endpoints.isEmpty()) return
        scope.launch { sendTo(endpoints, Protocol.photos(uid, mine(sessionId), app.prefs.deletedPhotos, reply)) }
    }

    suspend fun onList(from: String, msg: JSONObject) {
        val (sessionId, _) = current() ?: return
        val theirs = Protocol.readPhotos(msg)
        val mine = mine(sessionId)
        Protocol.photosToSend(mine, theirs).forEach { (name, raw) -> enqueue(Outgoing(from, name, raw)) }
        // The other phone has photos this one has neither kept nor deleted: ask for them.
        val known = mine.keys + app.prefs.deletedPhotos
        if (!theirs.reply && theirs.have.keys.any { it !in known }) announce(listOf(from), reply = true)
    }

    private fun enqueue(o: Outgoing) {
        if (!queued.add(o.endpoint to o.name)) return
        _pending.value = queued.size
        start()
        queue.trySend(o)
    }

    private suspend fun sendOne(o: Outgoing) {
        val (_, uid) = current() ?: return
        // Lowest priority: wait until no other data went out for a moment.
        while (System.currentTimeMillis() - lastMessageAt() < QUIET_MS) delay(QUIET_MS / 2)
        if (o.name in app.prefs.deletedPhotos) return
        val file = Photos.file(app, o.name)
        if (!file.exists()) return
        val payload = Payload.fromFile(file)
        val done = CompletableDeferred<Boolean>()
        inFlight = Triple(payload.id, o.name, done)
        sendTo(listOf(o.endpoint), Protocol.photo(uid, o.raw, o.name, payload.id))
        client.sendPayload(o.endpoint, payload).addOnFailureListener { done.complete(false) }
        done.await()
        inFlight = null
    }

    /** A photo deleted here: not sent from now on, and a transfer still running is cancelled. */
    fun deleted(name: String) {
        queued.removeAll { it.second == name }
        _pending.value = queued.size
        inFlight?.takeIf { it.second == name }?.let { (id, _, _) -> client.cancelPayload(id) }
    }

    fun onAnnounce(msg: JSONObject) {
        announced[msg.getLong("pid")] = msg.getString("name") to msg.getString("raw")
    }

    fun onFile(payload: Payload) {
        files[payload.id] = payload
    }

    fun onUpdate(from: String, update: PayloadTransferUpdate) {
        val id = update.payloadId
        val status = update.status
        if (status == PayloadTransferUpdate.Status.IN_PROGRESS) return
        // Outgoing: the file being sent finished one way or another.
        inFlight?.takeIf { it.first == id }?.third?.complete(status == PayloadTransferUpdate.Status.SUCCESS)
        // Incoming: keep a complete photo; a cancelled one was deleted by mistake over there.
        val payload = files.remove(id) ?: return
        val meta = announced.remove(id)
        if (status != PayloadTransferUpdate.Status.SUCCESS || meta == null) {
            discard(payload)
            return
        }
        scope.launch { if (save(payload, meta.first, meta.second)) announce(peers() - from) }
    }

    /** Keeps a received photo with its place; true when it is now on this phone. */
    private suspend fun save(payload: Payload, name: String, raw: String): Boolean {
        val (sessionId, _) = current() ?: return false.also { discard(payload) }
        if (name in app.prefs.deletedPhotos) return false.also { discard(payload) }
        val target = Photos.file(app, name)
        val copied = withContext(Dispatchers.IO) {
            runCatching {
                val f = payload.asFile() ?: return@runCatching false
                val uri = f.asUri()
                if (uri != null) {
                    app.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } } != null
                } else {
                    @Suppress("DEPRECATION")
                    f.asJavaFile()?.copyTo(target, overwrite = true) != null
                }
            }.getOrDefault(false)
        }
        discard(payload)
        if (!copied) {
            target.delete()
            return false
        }
        // Places normally arrive before their photos; a photo of an unknown place comes again next time.
        if (!Repo.attachReceivedPhoto(sessionId, raw, name)) {
            target.delete()
            return false
        }
        return true
    }

    /** Removes Nearby's own copy of a received file. */
    private fun discard(payload: Payload) {
        runCatching {
            val f = payload.asFile() ?: return
            f.asUri()?.let { app.contentResolver.delete(it, null, null) }
            @Suppress("DEPRECATION")
            f.asJavaFile()?.let(File::delete)
        }
    }

    /** A phone left: what was queued for it is offered again on the next connect. */
    fun dropPeer(endpoint: String) {
        queued.removeAll { it.first == endpoint }
        _pending.value = queued.size
    }

    fun reset() {
        queued.clear()
        files.values.forEach(::discard)
        files.clear()
        announced.clear()
        inFlight?.let { client.cancelPayload(it.first) }
        _pending.value = 0
    }

    private companion object {
        const val TAG = "PhotoSync"
        /** The link must be quiet this long before the next photo goes. */
        const val QUIET_MS = 1500L
    }
}
