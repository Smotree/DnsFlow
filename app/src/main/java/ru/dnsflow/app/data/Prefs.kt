package ru.dnsflow.app.data

import android.content.Context
import androidx.core.content.edit

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** After a cargo place, ask for the product EAN. */
    var askEan: Boolean
        get() = sp.getBoolean("askEan", true)
        set(v) = sp.edit { putBoolean("askEan", v) }

    /** Look products up on dns-shop.ru in the background. */
    var autoLookup: Boolean
        get() = sp.getBoolean("autoLookup", true)
        set(v) = sp.edit { putBoolean("autoLookup", v) }

    var sound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) = sp.edit { putBoolean("sound", v) }

    var vibrate: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(v) = sp.edit { putBoolean("vibrate", v) }

    /** Shown on places merged from this phone into someone else's acceptance. */
    var deviceName: String
        get() = sp.getString("deviceName", null)?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL
        set(v) = sp.edit { putString("deviceName", v.trim()) }

    /** Photos deleted on this phone: never taken back from the colleague's copy. */
    var deletedPhotos: Set<String>
        get() = sp.getStringSet("deletedPhotos", emptySet())!!.toSet()
        set(v) = sp.edit { putStringSet("deletedPhotos", v) }

    /** The worker typed a name; otherwise the phone model ("M2101K7BNY") stands in for it. */
    val hasOwnName: Boolean get() = !sp.getString("deviceName", null).isNullOrBlank()

    /** One-time new search of "not on site" products when 2.6 started accepting product variants. */
    var notFoundRechecked26: Boolean
        get() = sp.getBoolean("notFoundRechecked26", false)
        set(v) = sp.edit { putBoolean("notFoundRechecked26", v) }

    /** One-time re-check of products found before the stale-page fix (1.8). */
    var lookupRechecked: Boolean
        get() = sp.getBoolean("lookupRecheckedV18", false)
        set(v) = sp.edit { putBoolean("lookupRecheckedV18", v) }

    /** versionCode whose "Что нового" was read; 0 = never shown. */
    var whatsNewSeen: Int
        get() = sp.getInt("whatsNewSeen", 0)
        set(v) = sp.edit { putInt("whatsNewSeen", v) }

    /** Max screen brightness while showing codes for the 1C scanner. */
    var reviewBrightness: Boolean
        get() = sp.getBoolean("reviewBrightness", true)
        set(v) = sp.edit { putBoolean("reviewBrightness", v) }

    /** Also show the EAN barcode during review (to scan it into 1C). */
    var reviewShowEan: Boolean
        get() = sp.getBoolean("reviewShowEan", true)
        set(v) = sp.edit { putBoolean("reviewShowEan", v) }

    /** Show one-time tips on the screens (each can still be closed on its own). */
    var showHints: Boolean
        get() = sp.getBoolean(KEY_SHOW_HINTS, true)
        set(v) = sp.edit { putBoolean(KEY_SHOW_HINTS, v) }

    /** Keys of the tips the user closed with "Понятно". */
    var dismissedHints: Set<String>
        get() = sp.getStringSet(KEY_DISMISSED_HINTS, null).orEmpty().toSet()
        set(v) = sp.edit { putStringSet(KEY_DISMISSED_HINTS, v) }

    /**
     * Shared acceptance may use Wi-Fi besides Bluetooth: faster for long lists, but Google Play
     * services then turn the phone's Wi-Fi on, and the phone joins its saved network by itself.
     */
    var syncUseWifi: Boolean
        get() = sp.getBoolean(KEY_SYNC_USE_WIFI, false)
        set(v) = sp.edit { putBoolean(KEY_SYNC_USE_WIFI, v) }

    /** Stable id of this phone in a shared acceptance: names can repeat, ids do not. */
    val deviceId: String
        get() = sp.getString(KEY_DEVICE_ID, null) ?: java.util.UUID.randomUUID().toString().also { id ->
            sp.edit { putString(KEY_DEVICE_ID, id) }
        }

    private companion object {
        const val KEY_SHOW_HINTS = "showHints"
        const val KEY_DISMISSED_HINTS = "dismissedHints"
        const val KEY_SYNC_USE_WIFI = "syncUseWifi"
        const val KEY_DEVICE_ID = "deviceId"
    }
}
