package com.music.bitchord.data.listentogether.servers

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

interface ServerListStore {
    /** Returns null when no list has been stored yet, or when stored data cannot be read. */
    fun load(): List<ServerEntry>?

    fun save(list: List<ServerEntry>)
}

class InMemoryServerListStore(initial: List<ServerEntry>? = null) : ServerListStore {
    private var stored: List<ServerEntry>? = initial?.take(ServerPoolOptions.MAX_SERVERS)

    override fun load(): List<ServerEntry>? = stored?.toList()

    override fun save(list: List<ServerEntry>) {
        stored = list.take(ServerPoolOptions.MAX_SERVERS).toList()
    }
}

/** Pure JSON codec for the stored list. Kept separate so it is testable without Android. */
object ServerListJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val serializer = ListSerializer(ServerEntry.serializer())

    fun encode(list: List<ServerEntry>): String =
        json.encodeToString(serializer, list.take(ServerPoolOptions.MAX_SERVERS))

    /** Returns null for corrupt JSON instead of throwing. */
    fun decode(raw: String): List<ServerEntry>? =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()
            ?.take(ServerPoolOptions.MAX_SERVERS)
}

/**
 * The only class in this package that uses Android APIs.
 *
 * It keeps the list as one JSON string in the existing listen-together preferences file.
 * The legacy server key is never read, changed or removed here.
 */
class PrefsServerListStore(context: Context) : ServerListStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun load(): List<ServerEntry>? {
        val raw = prefs.getString(KEY_SERVER_LIST, null) ?: return null
        return ServerListJson.decode(raw)
    }

    override fun save(list: List<ServerEntry>) {
        prefs.edit().putString(KEY_SERVER_LIST, ServerListJson.encode(list)).apply()
    }

    companion object {
        const val PREFS_FILE = "bitchord_listen_together"
        const val KEY_SERVER_LIST = "server_list_v1"
    }
}
