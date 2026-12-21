package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.registry.RegistryServer
import com.music.bitchord.data.listentogether.registry.RegistryServerStatus
import com.music.bitchord.data.listentogether.registry.RegistryTier
import com.music.bitchord.data.listentogether.registry.RegistryVerifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ServerPool(
    private val scope: CoroutineScope,
    private val store: ServerListStore,
    internal val probe: suspend (address: String) -> ProbeResult,
    internal val clock: () -> Long = { System.currentTimeMillis() },
    internal val options: ServerPoolOptions = ServerPoolOptions(),
    private val overrideStore: RegistryOverrideStore = InMemoryRegistryOverrideStore(),
) {
    internal val lock = Any()
    internal val failures = mutableMapOf<String, Int>()
    internal var previousBestId: String? = null
    internal var lastProbeAtMs: Long = 0L
    private var autoRefreshJob: Job? = null
    private var foregroundJob: Job? = null

    internal val _servers = MutableStateFlow<List<PoolServer>>(emptyList())
    internal val _registryServers = MutableStateFlow<List<PoolServer>>(emptyList())
    private val _displayServers = MutableStateFlow<List<PoolServer>>(emptyList())
    val servers: StateFlow<List<PoolServer>> = _displayServers.asStateFlow()
    internal val registryById = mutableMapOf<String, RegistryServer>()
    internal val registryOverrides = mutableMapOf<String, Boolean>()

    private val _best = MutableStateFlow<ServerEntry?>(null)
    val best: StateFlow<ServerEntry?> = _best.asStateFlow()

    init {
        synchronized(lock) {
            registryOverrides.putAll(RegistryOverrideJson.sanitize(overrideStore.load()))
            publishLocked(
                store.load().orEmpty().take(options.maxServers).map { PoolServer(it) },
            )
        }
    }

    internal fun publishLocked(updated: List<PoolServer>) {
        _servers.value = updated
        _displayServers.value = updated + _registryServers.value
        val selection = selectCandidates(updated, clock(), previousBestId, options.switchMarginMs)
        previousBestId = selection.previousBestId
        _best.value = selection.candidates.firstOrNull()
    }

    internal fun registryActive(id: String): Boolean = registryById[id]?.status != RegistryServerStatus.INACTIVE

    /** Same server under the registry's stricter address rules, or under the list's own text. */
    private fun sameAddress(left: String, right: String): Boolean {
        if (left.equals(right, ignoreCase = true)) return true
        val a = RegistryVerifier.normalizeAddress(left) ?: left.trim().trimEnd('/').lowercase()
        val b = RegistryVerifier.normalizeAddress(right) ?: right.trim().trimEnd('/').lowercase()
        return a == b
    }

    /** Registry entries stay separate from the saved user list; only overrides live by id. */
    fun setRegistryEntries(entries: List<RegistryServer>) {
        synchronized(lock) {
            val known = _servers.value.map { it.entry.address }
            // A registry entry for an address the user already has adds nothing:
            // the user's entry keeps its flags, enabled state and position.
            val limited = entries
                .take(MAX_REGISTRY_SERVERS)
                .distinctBy { it.id }
                .filter { registry -> known.none { sameAddress(it, registry.address) } }
            val oldById = _registryServers.value.associateBy { it.entry.id }
            registryById.clear()
            limited.forEach { registryById[it.id] = it }
            val ids = limited.map { it.id }.toSet()
            val before = registryOverrides.size
            registryOverrides.keys.retainAll(ids)
            if (registryOverrides.size != before) overrideStore.save(registryOverrides.toMap())
            _registryServers.value = limited.map { reg ->
                val enabled = registryOverrides[reg.id] ?: (reg.tier == RegistryTier.OFFICIAL)
                val entry = ServerEntry(
                    id = reg.id,
                    label = reg.label,
                    address = reg.address,
                    enabled = enabled,
                    builtIn = false,
                    source = ServerSource.REGISTRY,
                    tier = if (reg.tier == RegistryTier.OFFICIAL) ServerTier.OFFICIAL else ServerTier.COMMUNITY,
                )
                val old = oldById[reg.id]
                if (old != null && old.entry.address == reg.address) old.copy(entry = entry) else PoolServer(entry)
            }
            _displayServers.value = _servers.value + _registryServers.value
            if (_servers.value.isEmpty()) {
                _best.value = _registryServers.value
                    .firstOrNull { it.entry.enabled && registryActive(it.entry.id) }?.entry
            }
        }
    }

    private fun persistLocked(updated: List<PoolServer>) {
        store.save(updated.map { it.entry })
        publishLocked(updated)
    }

    internal fun updateStatusLocked(id: String, transform: (PoolServer) -> PoolServer) {
        val current = _servers.value
        val index = current.indexOfFirst { it.entry.id == id }
        if (index >= 0) {
            val next = current.toMutableList()
            next[index] = transform(current[index])
            publishLocked(next)
            return
        }
        val regCurrent = _registryServers.value
        val regIndex = regCurrent.indexOfFirst { it.entry.id == id }
        if (regIndex < 0) return
        val regNext = regCurrent.toMutableList()
        regNext[regIndex] = transform(regCurrent[regIndex])
        _registryServers.value = regNext
        _displayServers.value = _servers.value + regNext
    }

    fun add(label: String, address: String, allowCleartext: Boolean = false): AddResult {
        val result = ServerAddress.normalize(address, allowCleartext)
        if (result is ServerAddressResult.Invalid) return AddResult.Invalid(result.reason)
        val normalized = (result as ServerAddressResult.Valid).address
        synchronized(lock) {
            val current = _servers.value
            if (current.any { it.entry.address == normalized }) return AddResult.Duplicate
            if (current.size >= options.maxServers) return AddResult.ListFull
            val name = label.trim().ifBlank { "Server" }
            val entry = ServerEntry.create(name, normalized)
            persistLocked(current + PoolServer(entry))
            return AddResult.Added
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            val current = _servers.value
            val next = current.filterNot { it.entry.id == id }
            if (next.size == current.size) return
            failures.remove(id)
            if (previousBestId == id) previousBestId = null
            persistLocked(next)
        }
    }

    fun reorder(ids: List<String>) {
        synchronized(lock) {
            val current = _servers.value
            val byId = current.associateBy { it.entry.id }
            val ordered = ids.mapNotNull { byId[it] }.distinctBy { it.entry.id }
            val orderedIds = ordered.map { it.entry.id }.toSet()
            val next = ordered + current.filter { it.entry.id !in orderedIds }
            if (next.map { it.entry.id } != current.map { it.entry.id }) persistLocked(next)
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        synchronized(lock) {
            val current = _servers.value
            val index = current.indexOfFirst { it.entry.id == id }
            if (index < 0) {
                if (id !in registryById) return
                registryOverrides[id] = enabled
                overrideStore.save(registryOverrides.toMap())
                _registryServers.value = _registryServers.value.map { server ->
                    if (server.entry.id == id) server.copy(entry = server.entry.copy(enabled = enabled)) else server
                }
                _displayServers.value = current + _registryServers.value
                return
            }
            if (current[index].entry.enabled == enabled) return
            val next = current.toMutableList()
            next[index] = current[index].copy(entry = current[index].entry.copy(enabled = enabled))
            persistLocked(next)
        }
    }

    fun rename(id: String, label: String) {
        val name = label.trim()
        if (name.isEmpty()) return
        synchronized(lock) {
            val current = _servers.value
            val index = current.indexOfFirst { it.entry.id == id }
            if (index < 0 || current[index].entry.label == name) return
            val next = current.toMutableList()
            next[index] = current[index].copy(entry = current[index].entry.copy(label = name))
            persistLocked(next)
        }
    }

    /** Keeps the "My server" entry in step with the legacy server_url setting. */
    fun setLegacyServer(address: String?) {
        val raw = address?.trim().orEmpty()
        if (raw.isEmpty()) {
            synchronized(lock) {
                val current = _servers.value
                val next = current.filterNot {
                    !it.entry.builtIn && it.entry.label == ServerEntry.MY_SERVER_LABEL
                }
                if (next.size != current.size) {
                    val kept = next.map { it.entry.id }.toSet()
                    current.map { it.entry.id }.filter { it !in kept }.forEach { failures.remove(it) }
                    persistLocked(next)
                }
            }
            return
        }
        val result = ServerAddress.normalize(
            raw,
            allowCleartext = raw.startsWith("http://", ignoreCase = true),
        )
        if (result is ServerAddressResult.Invalid) return
        val normalized = (result as ServerAddressResult.Valid).address
        synchronized(lock) {
            val current = _servers.value
            val myIndex = current.indexOfFirst {
                !it.entry.builtIn && it.entry.label == ServerEntry.MY_SERVER_LABEL
            }
            val myId = if (myIndex >= 0) current[myIndex].entry.id else null
            val otherIndex = current.indexOfFirst {
                it.entry.id != myId && it.entry.address == normalized
            }
            val next = current.toMutableList()
            when {
                otherIndex >= 0 -> {
                    if (myIndex >= 0) {
                        next.removeAt(myIndex)
                        failures.remove(myId)
                    }
                    val i = next.indexOfFirst { it.entry.id == current[otherIndex].entry.id }
                    if (i >= 0 && !next[i].entry.enabled) {
                        next[i] = next[i].copy(entry = next[i].entry.copy(enabled = true))
                    }
                }
                myIndex >= 0 -> {
                    val old = next[myIndex]
                    next[myIndex] = old.copy(
                        entry = old.entry.copy(address = normalized, enabled = true),
                        status = ServerStatus.Unknown,
                        stale = false,
                    )
                    failures.remove(old.entry.id)
                }
                current.size >= options.maxServers -> return
                else -> {
                    val entry = ServerEntry.create(
                        ServerEntry.MY_SERVER_LABEL,
                        normalized,
                        enabled = true,
                        builtIn = false,
                    )
                    next.add(0, PoolServer(entry))
                }
            }
            persistLocked(next)
        }
    }

    suspend fun refresh() = refreshImpl()

    suspend fun invalidate() = invalidateImpl()

    fun onForeground() {
        val now = clock()
        synchronized(lock) {
            if (foregroundJob?.isActive == true) return
            if (_displayServers.value.none { it.entry.enabled }) return
            val last = lastProbeAtMs
            if (last != 0L && now - last <= STALE_ON_RESUME_MS) return
            foregroundJob = scope.launch { invalidate() }
        }
    }

    fun candidatesForCreate(): List<ServerEntry> = synchronized(lock) {
        val selection = selectCandidates(
            _servers.value,
            clock(),
            previousBestId,
            options.switchMarginMs,
        )
        previousBestId = selection.previousBestId
        val now = clock()
        val activeRegistry = _registryServers.value.filter {
            val status = it.status
            it.entry.enabled && registryActive(it.entry.id) &&
                !(status is ServerStatus.Down && now < status.skipUntilMs)
        }
        fun registryGroup(tier: ServerTier): List<ServerEntry> {
            val group = activeRegistry.filter { it.entry.tier == tier }
            val (full, open) = group.partition {
                val status = it.status
                status is ServerStatus.Full && now < status.untilMs
            }
            return (open + full).map { it.entry }
        }
        val official = registryGroup(ServerTier.OFFICIAL)
        val community = registryGroup(ServerTier.COMMUNITY)
        val result = selection.candidates + official + community
        _best.value = result.firstOrNull()
        result.toList()
    }

    suspend fun <V> createWithFallback(
        attempt: suspend (address: String) -> CreateOutcome<V>,
    ): PoolCreateResult<V> = createWithFallbackImpl(attempt)

    fun startAutoRefresh(intervalMs: Long) {
        if (intervalMs <= 0) return
        synchronized(lock) {
            autoRefreshJob?.cancel()
            autoRefreshJob = scope.launch {
                while (isActive) {
                    delay(intervalMs)
                    runCatching { refresh() }
                }
            }
        }
    }

    fun stopAutoRefresh() {
        synchronized(lock) {
            autoRefreshJob?.cancel()
            autoRefreshJob = null
        }
    }

    companion object {
        const val STALE_ON_RESUME_MS = 30_000L
        const val MAX_REGISTRY_SERVERS = 50
        const val MAX_PROBE_TARGETS = 8
    }
}
