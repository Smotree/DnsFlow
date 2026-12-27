package ru.dnsflow.app.sync

import ru.dnsflow.app.BuildConfig
import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import ru.dnsflow.app.App
import ru.dnsflow.app.data.LookupStatus
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.sync.Protocol.str

/**
 * Live shared acceptance between phones standing next to each other, over Google Nearby
 * Connections (Bluetooth; Wi‑Fi only if allowed in the settings, see [LinkOptions]; no internet
 * or router needed). One phone hosts and shows an
 * invite QR; the others scan it and join. Every scan or edit is sent right away, the host
 * relays it to the rest, and on every (re)connect the full lists are exchanged both ways, so
 * whatever was done while out of range is caught up. Each phone always keeps its own full copy.
 * The shared mode is remembered per acceptance and resumes after an app restart.
 * The host also tells everyone who is in the team, so any phone can split the 1C check between
 * all of them ([applySplit]).
 */
object Sync {
    private const val TAG = "Sync"
    private const val SERVICE_ID = "ru.dnsflow.app.acceptance"
    private const val INVITE_PREFIX = "DNSFLOW-JOIN|"
    private const val ROLE_HOST = 1
    private const val ROLE_GUEST = 2

    /** Id of the host in a guest's team before the host told who it is (hosts before 2.4 never do). */
    private const val UNKNOWN_HOST_ID = "host"
    /** Prefix of a member id made from the link id, for phones before 2.4 that send no own id. */
    private const val LINK_ID_PREFIX = "link:"
    private const val NO_PERMISSIONS = "нет разрешений «Устройства поблизости» и «Местоположение» — нажмите здесь"
    private const val BLUETOOTH_OFF = "включите Bluetooth — нажмите здесь"
    private const val RENUMBER_DELAY_MS = 400L
    private const val PRODUCTS_PER_MESSAGE = 100

    enum class Role { NONE, HOST, GUEST }

    /** A phone linked directly to this one; [member] arrives with its hello. */
    data class Peer(val id: String, val name: String, val member: Member? = null) {
        fun asMember(): Member = member ?: Member(LINK_ID_PREFIX + id, name)
    }

    data class State(
        val role: Role = Role.NONE,
        val sessionId: Long = 0,
        val uid: String = "",
        val hostName: String = "",
        val peers: List<Peer> = emptyList(),
        val searching: Boolean = false,
        val error: String? = null,
        val me: Member? = null,
        /** The team as the host last sent it (guests only). */
        val roster: List<Member> = emptyList(),
        /** Linked phones with an older app: they may still lose data or switch Wi-Fi on. */
        val outdated: List<String> = emptyList(),
    ) {
        /** Every phone of the shared acceptance, this one included, the host first. */
        val team: List<Member>
            get() = when (role) {
                Role.NONE -> emptyList()
                Role.HOST -> listOfNotNull(me) + peers.map { it.asMember() }
                Role.GUEST -> roster.ifEmpty {
                    listOf(peers.firstOrNull()?.asMember() ?: Member(UNKNOWN_HOST_ID, hostName)) + listOfNotNull(me)
                }
            }

        /** At least one other phone is linked right now. */
        val connected: Boolean get() = peers.isNotEmpty()
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val app get() = App.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client: ConnectionsClient by lazy { Nearby.getConnectionsClient(app) }
    private val names = mutableMapOf<String, String>()
    /** When the last data message went out; photos wait for a quiet link. */
    @Volatile private var lastSentAt = 0L
    private val photos: PhotoSync by lazy {
        PhotoSync(
            client, scope,
            current = { _state.value.takeIf { it.role != Role.NONE }?.let { it.sessionId to it.uid } },
            lastMessageAt = { lastSentAt },
            sendTo = ::sendTo,
            peers = { _state.value.peers.map { it.id } },
        )
    }

    /** Photos of the shared acceptance still to send from this phone. */
    val photosPending: kotlinx.coroutines.flow.StateFlow<Int> get() = photos.pending

    /** A photo was added on this phone: offer it to the linked phones. */
    fun photoAdded(sessionId: Long) {
        val s = _state.value
        if (s.role == Role.NONE || s.sessionId != sessionId) return
        photos.announce(s.peers.map { it.id })
    }

    /** A photo was deleted on this phone: a transfer of it that has not finished is called off. */
    fun photoDeleted(name: String) = photos.deleted(name)

    /** Read on every start, so a change in the settings applies from the next connection. */
    private fun link() = LinkOptions(app.prefs.syncUseWifi)

    val permissions: Array<String>
        get() = buildList {
            if (Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            // Nearby still asks for location on many phones and Android versions when searching
            // (error 8034 MISSING_PERMISSION_ACCESS_COARSE_LOCATION), so it is requested everywhere.
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()

    /** Searching for nearby phones needs the phone's location switch on, too. */
    fun locationOn(): Boolean = app.getSystemService(android.location.LocationManager::class.java)
        ?.let { androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } ?: true

    private fun hasPermissions() = permissions.all {
        ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Bluetooth is switched on (or not needed: Wi-Fi is allowed). */
    fun bluetoothReady(): Boolean = !link().needsBluetooth ||
        runCatching { app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull() != false

    /** What stops the link from starting, as a banner text; null when it can start. */
    private fun startProblem(): String? = when {
        !hasPermissions() -> NO_PERMISSIONS
        !bluetoothReady() -> BLUETOOTH_OFF
        else -> null
    }

    private fun myName() = app.prefs.deviceName
    private fun me() = Member(app.prefs.deviceId, myName())
    private fun tag(uid: String) = uid.take(8)
    private fun endpointName(uid: String) = tag(uid) + "|" + myName()
    private fun displayName(endpointName: String) = endpointName.substringAfter('|')

    fun inviteText(s: State) = INVITE_PREFIX + s.uid + "|" + s.hostName

    fun isInvite(raw: String) = raw.startsWith(INVITE_PREFIX)

    /**
     * Restores the shared mode of [session] after an app restart. Missing permissions show up
     * as an error in the banner (tap = ask again) instead of silently staying offline.
     */
    fun resume(session: Session) {
        if (session.syncRole == 0 || _state.value.role != Role.NONE) return
        if (session.syncRole == ROLE_HOST) startHost(session) else startGuest(session.id, session.uid, session.syncHost)
    }

    /** Tries again after the user granted permissions or turned location on. */
    fun retry() {
        val s = _state.value
        when (s.role) {
            Role.GUEST -> discover(restart = true)
            Role.HOST -> scope.launch { app.dao.session(s.sessionId)?.let { startHost(it) } }
            Role.NONE -> Unit
        }
    }

    // ---- Host ----

    fun host(sessionId: Long) {
        scope.launch {
            val session = ensureUid(sessionId) ?: return@launch
            if (_state.value.role == Role.HOST && _state.value.sessionId == sessionId) return@launch
            remember(session.copy(syncRole = ROLE_HOST, syncHost = ""))
            startHost(session)
        }
    }

    private fun startHost(session: Session) {
        disconnectAll()
        _state.value = State(Role.HOST, session.id, session.uid, myName(), me = me())
        startProblem()?.let { problem ->
            _state.update { it.copy(error = problem) }
            return
        }
        client.startAdvertising(endpointName(session.uid), SERVICE_ID, lifecycle, link().advertising())
            .addOnFailureListener { fail("не удалось включить приём подключений", it) }
    }

    // ---- Guest ----

    /**
     * Joins the acceptance from an invite QR and returns the local session for it. With
     * [fromSessionId] the places already scanned here are brought into the shared acceptance.
     */
    suspend fun join(invite: String, fromSessionId: Long? = null): Long? {
        val parts = invite.removePrefix(INVITE_PREFIX).split('|', limit = 2)
        val uid = parts.getOrNull(0)?.takeIf { it.length >= 8 } ?: return null
        val hostName = parts.getOrNull(1).orEmpty()
        val dao = app.dao
        val existing = dao.sessionByUid(uid)
        val from = fromSessionId?.let { dao.session(it) }
        val sessionId = when {
            existing != null && from != null && from.id != existing.id -> {
                // Both exist: move this acceptance's places into the shared one.
                Repo.absorbSession(from.id, existing.id)
                existing.id
            }
            existing != null -> existing.id
            from != null -> from.id.also { dao.updateSession(from.copy(uid = uid)) }
            else -> dao.insertSession(
                Session(title = "Совместная приёмка ($hostName)", createdAt = System.currentTimeMillis(), uid = uid)
            )
        }
        dao.session(sessionId)?.let { remember(it.copy(syncRole = ROLE_GUEST, syncHost = hostName)) }
        startGuest(sessionId, uid, hostName)
        return sessionId
    }

    /** Guest: keeps looking for the host while out of range and reconnects as soon as it is back. */
    private val finder: HostFinder by lazy {
        HostFinder(
            client, scope, SERVICE_ID, lifecycle, options = ::link,
            wanted = { _state.value.role == Role.GUEST && !_state.value.connected },
            onError = ::fail,
        )
    }

    private fun startGuest(sessionId: Long, uid: String, hostName: String) {
        disconnectAll()
        _state.value = State(Role.GUEST, sessionId, uid, hostName, me = me())
        discover(restart = true)
    }

    /** Checks what the search needs, then starts it ([restart]: a fresh scan even if one runs). */
    private fun discover(restart: Boolean = false) {
        val s = _state.value
        if (s.role != Role.GUEST) return
        startProblem()?.let { problem ->
            _state.update { it.copy(searching = false, error = problem) }
            return
        }
        if (!locationOn()) {
            _state.update { it.copy(searching = false, error = "включите геолокацию в шторке телефона — без неё поиск не работает") }
            return
        }
        _state.update { it.copy(searching = true, error = null) }
        if (restart) finder.start(hostPrefix = tag(s.uid) + "|", myEndpointName = endpointName(s.uid)) else finder.search()
    }

    /** Leaves the shared mode for good (the user pressed "disconnect"). */
    fun stop() {
        val id = _state.value.sessionId
        disconnectAll()
        if (id != 0L) scope.launch { app.dao.session(id)?.let { app.dao.updateSession(it.copy(syncRole = 0)) } }
    }

    private fun disconnectAll() {
        finder.stop()
        runCatching {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        }
        names.clear()
        photos.reset()
        _state.value = State()
    }

    private suspend fun remember(session: Session) {
        app.dao.updateSession(session)
        app.dao.clearSyncRoleExcept(session.id)
    }

    // ---- Connection handling ----

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            val s = _state.value
            if (s.role == Role.NONE || !info.endpointName.startsWith(tag(s.uid) + "|")) {
                client.rejectConnection(endpointId)
                return
            }
            names[endpointId] = displayName(info.endpointName)
            client.acceptConnection(endpointId, payloads)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (!result.status.isSuccess) {
                names.remove(endpointId)
                if (_state.value.role == Role.GUEST) finder.onAttemptFailed()
                return
            }
            _state.update {
                it.copy(peers = it.peers.filter { p -> p.id != endpointId } + Peer(endpointId, names[endpointId] ?: "?"), searching = false)
            }
            if (_state.value.role == Role.GUEST) finder.onConnected()
            broadcastRoster()
            recordTeamParticipants()
            scope.launch {
                sendFullState(endpointId)
                photos.announce(listOf(endpointId))
            }
        }

        override fun onDisconnected(endpointId: String) {
            names.remove(endpointId)
            photos.dropPeer(endpointId)
            _state.update { it.copy(peers = it.peers.filter { p -> p.id != endpointId }) }
            broadcastRoster()
            if (_state.value.role == Role.GUEST && !_state.value.connected) {
                _state.update { it.copy(searching = true) }
                finder.onDisconnected()
            }
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type == Payload.Type.FILE) {
                photos.onFile(payload)
                return
            }
            val bytes = payload.asBytes() ?: return
            scope.launch {
                runCatching { handle(endpointId, JSONObject(String(bytes, Charsets.UTF_8))) }
                    .onFailure { Log.w(TAG, "bad message", it) }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = photos.onUpdate(endpointId, update)
    }

    private suspend fun handle(from: String, msg: JSONObject) {
        val s = _state.value
        if (msg.optString("uid") != s.uid) return
        when (msg.optString("t")) {
            Protocol.HELLO -> {
                if (Protocol.readHelloVersion(msg) < BuildConfig.VERSION_CODE) {
                    val name = msg.optString("name").ifBlank { s.peers.firstOrNull { it.id == from }?.name ?: "коллеги" }
                    _state.update { st -> st.copy(outdated = (st.outdated + name).distinct()) }
                }
                Protocol.readHelloMember(msg)?.let { member ->
                    // The same phone back on a new link before the old one timed out: drop the old one.
                    val stale = s.peers.filter { it.id != from && it.member?.id == member.id }
                    stale.forEach { runCatching { client.disconnectFromEndpoint(it.id) } }
                    _state.update { st ->
                        st.copy(peers = st.peers.filter { it !in stale }.map { if (it.id == from) it.copy(member = member) else it })
                    }
                    broadcastRoster()
                    recordTeamParticipants()
                }
                if (s.role == Role.GUEST) app.dao.session(s.sessionId)?.let { local ->
                    val title = msg.optString("title")
                    if (title.isNotBlank() && local.title != title) app.dao.updateSession(local.copy(title = title))
                }
            }
            Protocol.PHOTOS -> photos.onList(from, msg)
            Protocol.PHOTO -> photos.onAnnounce(msg)
            Protocol.ROSTER -> if (s.role == Role.GUEST) {
                _state.update { it.copy(roster = Protocol.readRoster(msg)) }
                recordTeamParticipants()
            }
            Protocol.PLACES -> {
                val res = Repo.applyRemote(s.sessionId, Protocol.readPlaces(msg), renumber = false)
                if (res.reorder) scheduleRenumber(s.sessionId)
                // Places marked as a problem here go back to everyone, the sender included.
                if (res.conflicts.isNotEmpty()) send(res.conflicts)
                // The host relays what was new for it to the other phones.
                if (s.role == Role.HOST) {
                    val conflictIds = res.conflicts.map { it.id }.toSet()
                    send(res.changed.filter { it.id !in conflictIds }, except = from)
                }
            }
            Protocol.PRODUCTS -> {
                val arr = msg.getJSONArray("items")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val ean = o.getString("ean")
                    val local = app.dao.product(ean)
                    if (local == null || local.status != LookupStatus.FOUND) {
                        app.dao.upsertProduct(Product(ean, LookupStatus.FOUND, code = o.str("code"), name = o.str("name"), url = o.str("url")))
                    }
                }
            }
            Protocol.SPLIT -> {
                val plan = Protocol.readSplit(msg) ?: return
                // Phones before 2.4 send only this phone's part, newer ones the whole assignment.
                val mine = s.me?.id?.let { plan.assignment[it] } ?: msg.optInt("part")
                saveMyPart(s.sessionId, plan.parts, mine)
                if (s.role == Role.HOST) sendSplit(plan, except = from)
            }
        }
    }

    private var renumberJob: Job? = null

    /** Renumbers once the burst of incoming messages is over (a full exchange is many messages). */
    private fun scheduleRenumber(sessionId: Long) {
        renumberJob?.cancel()
        renumberJob = scope.launch {
            delay(RENUMBER_DELAY_MS)
            Repo.renumber(sessionId)
        }
    }

    private suspend fun sendFullState(endpointId: String) {
        val s = _state.value
        val session = app.dao.session(s.sessionId) ?: return
        sendTo(listOf(endpointId), Protocol.hello(s.uid, session.title, me(), BuildConfig.VERSION_CODE))
        val places = app.dao.placesWithDeleted(s.sessionId)
        places.chunked(Protocol.CHUNK).forEach { sendTo(listOf(endpointId), Protocol.places(s.uid, it, myName())) }
        val eans = places.mapNotNull { it.ean }.toSet()
        val products = app.dao.productsOnce().filter { it.ean in eans && it.status == LookupStatus.FOUND }
        products.chunked(PRODUCTS_PER_MESSAGE).forEach { chunk ->
            sendTo(listOf(endpointId), JSONObject().put("t", Protocol.PRODUCTS).put("uid", s.uid).put("items", JSONArray().apply {
                chunk.forEach { put(JSONObject().put("ean", it.ean).put("code", it.code).put("name", it.name).put("url", it.url)) }
            }))
        }
    }

    /** Called by [Repo] after every local change. */
    fun publish(sessionId: Long, places: List<Place>) {
        val s = _state.value
        if (s.role == Role.NONE || s.sessionId != sessionId || places.isEmpty()) return
        send(places)
    }

    /**
     * Splits the 1C check of the shared acceptance by [plan] (from any phone of the team): the
     * places get their parts here and reach the others as usual, and every phone learns its own
     * part; the host passes the plan on to the rest. Returns once this phone's part is saved.
     */
    suspend fun applySplit(
        plan: SplitPlan,
        codesFirst: Boolean = app.prefs.codesFirst,
        balanceKbt: Boolean = app.prefs.balanceKbt,
    ) {
        val s = _state.value
        if (s.role == Role.NONE) return
        Repo.split(s.sessionId, plan.parts, codesFirst = codesFirst, balanceKbt = balanceKbt)
        saveMyPart(s.sessionId, plan.parts, s.me?.let { plan.partOf(it.id) } ?: 0)
        sendSplit(plan, except = null)
    }

    private suspend fun saveMyPart(sessionId: Long, parts: Int, part: Int) {
        if (parts > 1) Repo.setMyPart(sessionId, parts, part) else Repo.setMyPart(sessionId, 0, 0)
    }

    /** The plan to every linked phone but [except], each with its own part for older phones. */
    private fun sendSplit(plan: SplitPlan, except: String?) {
        val s = _state.value
        s.peers.filter { it.id != except }.forEach { peer ->
            sendTo(listOf(peer.id), Protocol.split(s.uid, plan, recipientPart = plan.partOf(peer.asMember().id)))
        }
    }

    /** Host: tells every guest who is in the team, after anyone joined, left or introduced itself. */
    private fun broadcastRoster() {
        val s = _state.value
        if (s.role != Role.HOST || s.peers.isEmpty()) return
        sendTo(s.peers.map { it.id }, Protocol.roster(s.uid, s.team))
    }

    /** Persists all currently connected phone names into the session so history always shows them. */
    private fun recordTeamParticipants() {
        val s = _state.value
        if (s.role == Role.NONE || s.sessionId == 0L) return
        val names = s.team.map { it.name }.filter { it.isNotBlank() }
        if (names.isEmpty()) return
        scope.launch { Repo.recordParticipants(s.sessionId, names) }
    }

    private fun send(places: List<Place>, except: String? = null) {
        val s = _state.value
        val targets = s.peers.map { it.id }.filter { it != except }
        if (targets.isEmpty() || places.isEmpty()) return
        places.chunked(Protocol.CHUNK).forEach { sendTo(targets, Protocol.places(s.uid, it, myName())) }
    }

    private fun sendTo(endpoints: List<String>, msg: JSONObject) {
        if (endpoints.isEmpty()) return
        lastSentAt = System.currentTimeMillis()
        client.sendPayload(endpoints, Payload.fromBytes(msg.toString().toByteArray(Charsets.UTF_8)))
            .addOnFailureListener { Log.w(TAG, "send failed", it) }
    }

    private suspend fun ensureUid(sessionId: Long): Session? {
        val s = app.dao.session(sessionId) ?: return null
        if (s.uid.isNotBlank()) return s
        return s.copy(uid = java.util.UUID.randomUUID().toString()).also { app.dao.updateSession(it) }
    }

    private fun fail(text: String, e: Exception) {
        Log.w(TAG, text, e)
        _state.update { it.copy(error = "$text — ${plainReason(e)}", searching = false) }
    }

    /** Nearby's status codes in words a worker can act on; the raw code stays in the log. */
    private fun plainReason(e: Exception): String = when ((e as? com.google.android.gms.common.api.ApiException)?.statusCode) {
        8007 -> "Bluetooth не отвечает: выключите и снова включите его, затем нажмите здесь"
        8034, 8033, 8032 -> "нет разрешений «Устройства поблизости» или «Местоположение»: нажмите здесь"
        8001, 8002 -> "связь уже запускается, подождите несколько секунд"
        8011, 8012 -> "второй телефон пропал из виду: держите телефоны рядом"
        else -> "нажмите здесь, чтобы попробовать ещё раз"
    }
}
