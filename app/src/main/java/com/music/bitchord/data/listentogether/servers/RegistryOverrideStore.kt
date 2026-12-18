package com.music.bitchord.data.listentogether.servers

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Persists the per-entry enable choices for registry servers, keyed by registry id. */
interface RegistryOverrideStore {
    fun load(): Map<String, Boolean>

    fun save(map: Map<String, Boolean>)
}

class InMemoryRegistryOverrideStore(initial: Map<String, Boolean> = emptyMap()) : RegistryOverrideStore {
    private var stored: Map<String, Boolean> = RegistryOverrideJson.sanitize(initial)

    override fun load(): Map<String, Boolean> = stored.toMap()

    override fun save(map: Map<String, Boolean>) {
        stored = RegistryOverrideJson.sanitize(map)
    }
}

/** Pure JSON codec and validation for overrides, testable without Android. */
object RegistryOverrideJson {
    const val MAX_ENTRIES = 200
    private val ID_REGEX = Regex("[a-z0-9-]{3,32}")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Boolean.serializer())

    fun validId(id: String): Boolean = ID_REGEX.matches(id)

    /** Keeps only valid registry ids, at most [MAX_ENTRIES], in iteration order. */
    fun sanitize(map: Map<String, Boolean>): Map<String, Boolean> {
        val out = LinkedHashMap<String, Boolean>()
        for ((id, enabled) in map) {
            if (out.size >= MAX_ENTRIES) break
            if (validId(id)) out[id] = enabled
        }
        return out
    }

    fun encode(map: Map<String, Boolean>): String =
        json.encodeToString(serializer, sanitize(map))

    /** Returns an empty map for corrupt or unreadable JSON instead of throwing. */
    fun decode(raw: String): Map<String, Boolean> =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()
            ?.let { sanitize(it) }
            ?: emptyMap()
}
