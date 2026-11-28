package ru.dnsflow.app.sync

import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionOptions
import com.google.android.gms.nearby.connection.ConnectionType
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.Strategy

/**
 * Which radios Nearby may use for the link between the phones.
 *
 * NON_DISRUPTIVE alone was not enough: it only promises not to drop the phone's current
 * connections, but Google Play services still switched Wi-Fi on to look for the other phone
 * over Wi-Fi and to upgrade the link to Wi-Fi Direct / hotspot — and a phone with Wi-Fi on joins
 * its saved network by itself. Low power restricts advertising, discovery and the link to
 * Bluetooth Low Energy, so Wi-Fi is never touched. With [useWifi] the faster Wi-Fi mediums are
 * allowed again (still non-disruptive), for very long lists.
 */
class LinkOptions(private val useWifi: Boolean) {
    private val lowPower get() = !useWifi

    /** Bluetooth must be on by hand: with low power Nearby does not switch radios. */
    val needsBluetooth: Boolean get() = lowPower

    fun advertising(): AdvertisingOptions = AdvertisingOptions.Builder()
        .setStrategy(STRATEGY)
        .setConnectionType(ConnectionType.NON_DISRUPTIVE)
        .setLowPower(lowPower)
        .build()

    fun discovery(): DiscoveryOptions = DiscoveryOptions.Builder()
        .setStrategy(STRATEGY)
        .setLowPower(lowPower)
        .build()

    fun connection(): ConnectionOptions = ConnectionOptions.Builder()
        .setConnectionType(ConnectionType.NON_DISRUPTIVE)
        .setLowPower(lowPower)
        .build()

    private companion object {
        /** One phone hosts, the others connect to it. */
        val STRATEGY: Strategy = Strategy.P2P_STAR
    }
}
