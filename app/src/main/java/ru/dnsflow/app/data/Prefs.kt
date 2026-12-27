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

    /** Put places with a marking code or EAN before places without them (in review and splitting). */
    var codesFirst: Boolean
        get() = sp.getBoolean(KEY_CODES_FIRST, true)
        set(v) = sp.edit { putBoolean(KEY_CODES_FIRST, v) }

    /** Spread bulky appliances (КБТ) evenly across parts when splitting an acceptance. */
    var balanceKbt: Boolean
        get() = sp.getBoolean(KEY_BALANCE_KBT, true)
        set(v) = sp.edit { putBoolean(KEY_BALANCE_KBT, v) }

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

    /** Modules currently visible on the home screen (never empty). */
    var enabledModules: Set<AppModule>
        get() = AppModule.parseEnabled(sp.getStringSet(KEY_ENABLED_MODULES, null))
        set(v) = sp.edit { putStringSet(KEY_ENABLED_MODULES, v.ifEmpty { setOf(AppModule.RECEIVE) }.map { it.name }.toSet()) }

    /** Order of the modules on the home screen. */
    var moduleOrder: List<AppModule>
        get() = AppModule.parseOrder(sp.getString(KEY_MODULE_ORDER, null))
        set(v) = sp.edit { putString(KEY_MODULE_ORDER, v.joinToString(",") { it.name }) }

    /** Auto-show the compact "Где?" floating button on Веб-база product cards. */
    var overlayWhereEnabled: Boolean
        get() = sp.getBoolean(KEY_OVERLAY_WHERE, true)
        set(v) = sp.edit { putBoolean(KEY_OVERLAY_WHERE, v) }

    /** Last selected Bluetooth thermal label printer (e.g. Xprinter XP-P323B). */
    var btPrinterAddress: String
        get() = sp.getString(KEY_BT_PRINTER_ADDR, "").orEmpty()
        set(v) = sp.edit { putString(KEY_BT_PRINTER_ADDR, v) }

    var btPrinterName: String
        get() = sp.getString(KEY_BT_PRINTER_NAME, "").orEmpty()
        set(v) = sp.edit { putString(KEY_BT_PRINTER_NAME, v) }

    /** Saved position of the draggable "Где?" button over Веб-база (in px; -1 = default). */
    var whereBtnX: Int
        get() = sp.getInt(KEY_WHERE_X, -1)
        set(v) = sp.edit { putInt(KEY_WHERE_X, v) }

    var whereBtnY: Int
        get() = sp.getInt(KEY_WHERE_Y, -1)
        set(v) = sp.edit { putInt(KEY_WHERE_Y, v) }

    /** Free shared "Ячейки" и "Приёмки" database (Google Sheets + Apps Script / optional GitHub raw mirror). */
    var cellsBridgeUrl: String
        get() = sp.getString(KEY_CELLS_BRIDGE_URL, DEFAULT_CELLS_BRIDGE_URL).orEmpty()
        set(v) = sp.edit { putString(KEY_CELLS_BRIDGE_URL, v.trim()) }

    var cellsSnapshotUrl: String
        get() = sp.getString(KEY_CELLS_SNAPSHOT_URL, "").orEmpty()
        set(v) = sp.edit { putString(KEY_CELLS_SNAPSHOT_URL, v.trim()) }

    var cellsStoreKey: String
        get() = sp.getString(KEY_CELLS_STORE_KEY, "").orEmpty()
        set(v) = sp.edit { putString(KEY_CELLS_STORE_KEY, v.trim()) }

    var cellsLastSyncAt: Long
        get() = sp.getLong(KEY_CELLS_LAST_SYNC, 0L)
        set(v) = sp.edit { putLong(KEY_CELLS_LAST_SYNC, v) }

    var cellsDirtyKeys: Set<String>
        get() = sp.getStringSet(KEY_CELLS_DIRTY_KEYS, emptySet())!!.toSet()
        set(v) = sp.edit { putStringSet(KEY_CELLS_DIRTY_KEYS, v) }

    /** Acceptance UIDs queued for background upload to the shared Google Sheet. */
    var dirtyAcceptanceUids: Set<String>
        get() = sp.getStringSet(KEY_DIRTY_ACCEPTANCES, emptySet())!!.toSet()
        set(v) = sp.edit { putStringSet(KEY_DIRTY_ACCEPTANCES, v) }

    var acceptancesLastSyncAt: Long
        get() = sp.getLong(KEY_ACCEPTANCES_LAST_SYNC, 0L)
        set(v) = sp.edit { putLong(KEY_ACCEPTANCES_LAST_SYNC, v) }

    private companion object {
        const val KEY_SHOW_HINTS = "showHints"
        const val KEY_DISMISSED_HINTS = "dismissedHints"
        const val KEY_SYNC_USE_WIFI = "syncUseWifi"
        const val KEY_DEVICE_ID = "deviceId"
        const val KEY_CODES_FIRST = "codesFirst"
        const val KEY_BALANCE_KBT = "balanceKbt"
        const val KEY_ENABLED_MODULES = "enabledModules"
        const val KEY_MODULE_ORDER = "moduleOrder"
        const val KEY_OVERLAY_WHERE = "overlayWhereEnabled"
        const val KEY_BT_PRINTER_ADDR = "btPrinterAddress"
        const val KEY_BT_PRINTER_NAME = "btPrinterName"
        const val KEY_WHERE_X = "whereBtnX"
        const val KEY_WHERE_Y = "whereBtnY"
        const val KEY_CELLS_BRIDGE_URL = "cellsBridgeUrl"
        const val DEFAULT_CELLS_BRIDGE_URL =
            "https://script.google.com/macros/s/AKfycbya9iszHzg8EklfYpqe905fAmmgEtAE93lOwgzJzY_oLDT55WUf312aqeAmlXR5XsZv/exec"
        const val KEY_CELLS_SNAPSHOT_URL = "cellsSnapshotUrl"
        const val KEY_CELLS_STORE_KEY = "cellsStoreKey"
        const val KEY_CELLS_LAST_SYNC = "cellsLastSyncAt"
        const val KEY_CELLS_DIRTY_KEYS = "cellsDirtyKeys"
        const val KEY_DIRTY_ACCEPTANCES = "dirtyAcceptanceUids"
        const val KEY_ACCEPTANCES_LAST_SYNC = "acceptancesLastSyncAt"
    }
}
