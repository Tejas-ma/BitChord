package com.music.bitchord.data.listentogether.servers

import android.content.Context

/** The only new class in this package that uses Android APIs. */
class PrefsRegistryOverrideStore(context: Context) : RegistryOverrideStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PrefsServerListStore.PREFS_FILE, Context.MODE_PRIVATE)

    override fun load(): Map<String, Boolean> {
        val raw = runCatching { prefs.getString(KEY_OVERRIDES, null) }.getOrNull()
            ?: return emptyMap()
        return RegistryOverrideJson.decode(raw)
    }

    override fun save(map: Map<String, Boolean>) {
        runCatching {
            prefs.edit().putString(KEY_OVERRIDES, RegistryOverrideJson.encode(map)).apply()
        }
    }

    companion object {
        const val KEY_OVERRIDES = "registry_overrides_v1"
    }
}
