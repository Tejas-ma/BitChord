package com.music.bitchord.data.listentogether.servers

/**
 * Builds the initial list for a legacy install:
 * - the legacy custom address becomes the enabled "My server" entry first, when valid;
 * - every valid default becomes a built-in entry: "Default", "Default 2", "Default 3", ...
 * - duplicate normalised addresses are removed.
 */
fun migrateIfNeeded(legacyCustom: String?, defaults: List<String>): List<ServerEntry> {
    val entries = mutableListOf<ServerEntry>()
    val seen = mutableSetOf<String>()

    if (!legacyCustom.isNullOrBlank()) {
        val result = ServerAddress.normalize(legacyCustom)
        if (result is ServerAddressResult.Valid) {
            val address = result.address
            seen.add(address)
            entries.add(
                ServerEntry.create(
                    label = ServerEntry.MY_SERVER_LABEL,
                    address = address,
                    enabled = true,
                    builtIn = false,
                ),
            )
        }
    }

    var builtInCount = 0
    for (raw in defaults) {
        val result = ServerAddress.normalize(raw)
        if (result is ServerAddressResult.Invalid) continue
        val address = (result as ServerAddressResult.Valid).address
        if (!seen.add(address)) continue
        builtInCount++
        val label = if (builtInCount == 1) "Default" else "Default $builtInCount"
        entries.add(
            ServerEntry.create(
                label = label,
                address = address,
                enabled = true,
                builtIn = true,
            ),
        )
        if (entries.size >= ServerPoolOptions.MAX_SERVERS) break
    }
    return entries.take(ServerPoolOptions.MAX_SERVERS)
}

/**
 * Loads the stored list; only when no list is stored yet, builds and persists it.
 * An already migrated list is returned unchanged.
 */
fun migrateIfNeeded(
    store: ServerListStore,
    legacyCustom: String?,
    defaults: () -> List<String>,
): List<ServerEntry> {
    store.load()?.let { return it }
    val initial = migrateIfNeeded(legacyCustom, defaults())
    store.save(initial)
    return initial
}
