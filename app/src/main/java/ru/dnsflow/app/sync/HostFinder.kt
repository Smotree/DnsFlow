package ru.dnsflow.app.sync

import android.os.SystemClock
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Guest side: finds the host of the acceptance and gets back to it quickly after a drop.
 *
 * Discovery is started once and left running until connected: restarting a Bluetooth scan
 * throws away what was found and the connection being set up (and Android limits how often a
 * scan may start). A host in sight is asked again with [ReconnectBackoff] when the request or
 * the handshake fails; the scan is restarted only when nothing was seen for [STALE_SEARCH_MS].
 *
 * @param wanted whether a host is still needed: this phone is a guest and not connected.
 */
internal class HostFinder(
    private val client: ConnectionsClient,
    private val scope: CoroutineScope,
    private val serviceId: String,
    private val lifecycle: ConnectionLifecycleCallback,
    private val options: () -> LinkOptions,
    private val wanted: () -> Boolean,
    private val onError: (String, Exception) -> Unit,
) {
    private var hostPrefix = ""
    private var myEndpointName = ""

    /** Endpoints of our host seen by the running scan. */
    private val inSight = mutableSetOf<String>()
    private var discovering = false
    private var discoveryStartedAt = 0L
    private var attempt = 0
    private var retryJob: Job? = null
    private var watchdog: Job? = null

    /** Starts looking for the host whose endpoint name starts with [hostPrefix]. */
    fun start(hostPrefix: String, myEndpointName: String) {
        stop()
        this.hostPrefix = hostPrefix
        this.myEndpointName = myEndpointName
        search()
        watchdog = scope.launch {
            while (isActive) {
                delay(WATCHDOG_MS)
                val stale = SystemClock.elapsedRealtime() - discoveryStartedAt > STALE_SEARCH_MS
                if (wanted() && inSight.isEmpty() && (!discovering || stale)) search(restart = true)
            }
        }
    }

    /** Looks for the host unless already looking; [restart] begins a fresh scan. */
    fun search(restart: Boolean = false) {
        if (discovering && !restart) return
        client.stopDiscovery()
        inSight.clear()
        discovering = true
        discoveryStartedAt = SystemClock.elapsedRealtime()
        client.startDiscovery(serviceId, discovery, options().discovery())
            .addOnFailureListener { e ->
                // Already discovering (e.g. after a quick stop/start) is fine: results keep coming.
                if ((e as? ApiException)?.statusCode == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) return@addOnFailureListener
                discovering = false
                onError("Не удалось начать поиск телефона", e)
            }
    }

    /** Linked: no more scanning (it slows the link down), forget the attempts. */
    fun onConnected() {
        retryJob?.cancel()
        attempt = 0
        stopDiscovery()
    }

    /** The request or the handshake failed: ask the host in sight again, a little later each time. */
    fun onAttemptFailed() {
        retryJob?.cancel()
        val pause = ReconnectBackoff.delayMs(attempt++)
        retryJob = scope.launch {
            delay(pause)
            if (!wanted()) return@launch
            if (inSight.isEmpty()) search() else inSight.toList().forEach(::connect)
        }
    }

    /** The link dropped: start looking again right away. */
    fun onDisconnected() {
        attempt = 0
        search()
    }

    fun stop() {
        watchdog?.cancel()
        retryJob?.cancel()
        attempt = 0
        stopDiscovery()
    }

    private fun stopDiscovery() {
        runCatching { client.stopDiscovery() }
        discovering = false
        inSight.clear()
    }

    private fun connect(endpointId: String) {
        client.requestConnection(myEndpointName, endpointId, lifecycle, options().connection())
            .addOnFailureListener { e ->
                val code = (e as? ApiException)?.statusCode
                Log.w(TAG, "request to $endpointId failed: $code", e)
                if (code != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) onAttemptFailed()
            }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (!info.endpointName.startsWith(hostPrefix) || !wanted()) return
            inSight += endpointId
            connect(endpointId)
        }

        override fun onEndpointLost(endpointId: String) {
            inSight -= endpointId
        }
    }

    private companion object {
        const val TAG = "HostFinder"
        /** How often the search is checked on while no host is linked. */
        const val WATCHDOG_MS = 5_000L
        /** A scan that saw nothing this long is started afresh. */
        const val STALE_SEARCH_MS = 30_000L
    }
}
