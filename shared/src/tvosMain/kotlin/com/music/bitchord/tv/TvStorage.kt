package com.music.bitchord.tv

import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDefaults

/**
 * The App Group store the tvOS app and the Top Shelf extension share.
 *
 * A Top Shelf extension is a separate process, so anything the app wants it to
 * draw has to be written before the extension runs. The App Group defaults
 * suite is that hand-off: the app writes a small snapshot of the shelves it is
 * showing, and the extension reads it. Without the entitlement — an unsigned
 * build, or the simulator — the suite is unavailable and this quietly falls
 * back to standard defaults, so nothing crashes on a developer machine.
 */
internal object TvStorage {

    private const val GROUP = "group.com.bitchord.tv"
    private const val SHELF_KEY = "top-shelf.snapshot"
    private const val ITEMS_KEY = "top-shelf.items"
    private const val SETTINGS_PREFIX = "bitchord."

    private val defaults: NSUserDefaults
        get() = NSUserDefaults(suiteName = GROUP) ?: NSUserDefaults.standardUserDefaults

    /** Whether the App Group suite is actually available on this build. */
    val shared: Boolean
        get() = NSUserDefaults(suiteName = GROUP) != null

    fun string(key: String): String? = defaults.stringForKey(SETTINGS_PREFIX + key)

    fun putString(key: String, value: String?) {
        val full = SETTINGS_PREFIX + key
        if (value == null) defaults.removeObjectForKey(full) else defaults.setObject(value, forKey = full)
    }

    /** The last shelf snapshot the app published, JSON-encoded. */
    fun shelfSnapshot(): String? = defaults.stringForKey(SHELF_KEY)

    fun saveShelfSnapshot(json: String) {
        defaults.setObject(json, forKey = SHELF_KEY)
    }

    /**
     * The handful of cards the Top Shelf draws, JSON-encoded.
     *
     * Separate from the whole-shelf snapshot above: the extension only ever
     * paints a dozen cards, and keeping them apart means a large home response
     * never has to be decoded in the extension's short launch window.
     */
    fun itemsSnapshot(): String? = defaults.stringForKey(ITEMS_KEY)

    fun saveItemsSnapshot(json: String) {
        defaults.setObject(json, forKey = ITEMS_KEY)
    }

    /**
     * The shared container, when the entitlement is present. Reserved for
     * larger payloads (artwork caches); the shelf snapshot itself stays in
     * defaults, which both processes read without opening a file.
     */
    fun containerPath(): String? =
        NSFileManager.defaultManager
            .containerURLForSecurityApplicationGroupIdentifier(GROUP)
            ?.path
}
