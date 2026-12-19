package com.music.bitchord.data.listentogether.servers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private sealed interface ProbeAttempt {
    data class Done(val result: ProbeResult) : ProbeAttempt
    data object Timeout : ProbeAttempt
}

private data class ProbeTarget(val entry: ServerEntry, val registry: Boolean)

internal suspend fun ServerPool.refreshImpl() {
    val now = clock()
    val targets = synchronized(lock) {
        val checked = _servers.value.map { server ->
            val checkedAt = when (val status = server.status) {
                is ServerStatus.Up -> status.checkedAtMs
                is ServerStatus.Down -> status.checkedAtMs
                else -> null
            }
            server.copy(stale = checkedAt != null && now - checkedAt > options.freshForMs)
        }
        publishLocked(checked)
        val userTargets = checked.filter { it.entry.enabled }.map { ProbeTarget(it.entry, false) }
        val activeRegistry = _registryServers.value.filter {
            it.entry.enabled && registryActive(it.entry.id)
        }
        val official = activeRegistry
            .filter { it.entry.tier == ServerTier.OFFICIAL }
            .map { ProbeTarget(it.entry, true) }
        val community = activeRegistry
            .filter { it.entry.tier == ServerTier.COMMUNITY }
            .shuffled()
            .map { ProbeTarget(it.entry, true) }
        (userTargets + official + community).take(ServerPool.MAX_PROBE_TARGETS)
    }
    if (targets.isEmpty()) {
        synchronized(lock) { lastProbeAtMs = clock() }
        return
    }

    val results = coroutineScope {
        targets.map { target -> async { target to probeOne(target.entry) } }.awaitAll()
    }

    synchronized(lock) {
        lastProbeAtMs = clock()
        val byKey = results.associate { (target, result) ->
            (if (target.registry) "R:" else "U:") + target.entry.id to result
        }
        fun applyResult(server: PoolServer, result: ProbeResult?): PoolServer = when (result) {
            null -> server
            is ProbeResult.Up -> {
                failures.remove(server.entry.id)
                server.copy(status = ServerStatus.Up(result.latencyMs, clock()), stale = false)
            }
            is ProbeResult.Failed -> {
                failures.remove(server.entry.id)
                val checkedAt = clock()
                server.copy(
                    status = ServerStatus.Down(
                        result.reason,
                        checkedAt,
                        checkedAt + options.skipForMs,
                    ),
                    stale = false,
                )
            }
        }
        val updatedRegistry = _registryServers.value.map { server ->
            applyResult(server, byKey["R:" + server.entry.id])
        }
        _registryServers.value = updatedRegistry
        val updatedUser = _servers.value.map { server ->
            applyResult(server, byKey["U:" + server.entry.id])
        }
        publishLocked(updatedUser)
    }
}

internal suspend fun ServerPool.invalidateImpl() {
    synchronized(lock) {
        failures.clear()
        previousBestId = null
        _registryServers.value = _registryServers.value.map {
            it.copy(status = ServerStatus.Unknown, stale = false)
        }
        publishLocked(_servers.value.map { it.copy(status = ServerStatus.Unknown, stale = false) })
    }
    refresh()
}

internal suspend fun <V> ServerPool.createWithFallbackImpl(
    attempt: suspend (address: String) -> CreateOutcome<V>,
): PoolCreateResult<V> {
    val candidates = candidatesForCreate()
    val reasons = LinkedHashMap<String, String>()
    var attempts = 0
    for (entry in candidates) {
        if (attempts >= options.maxCreateAttempts) break
        attempts++
        when (val outcome = attempt(entry.address)) {
            is CreateOutcome.Success -> {
                synchronized(lock) { failures.remove(entry.id) }
                return PoolCreateResult.Created(outcome.value, entry.address, attempts)
            }
            is CreateOutcome.ClientError -> return PoolCreateResult.ClientError(outcome.value)
            is CreateOutcome.Failover -> {
                reasons[entry.id] = outcome.reason
                recordFailover(entry.id, outcome.reason)
            }
            CreateOutcome.ServerFull -> {
                reasons[entry.id] = "server_full"
                markFull(entry.id)
            }
        }
    }
    return PoolCreateResult.AllFailed(reasons)
}

private suspend fun ServerPool.probeOne(entry: ServerEntry): ProbeResult {
    return when (val first = probeTimed(entry.address)) {
        is ProbeAttempt.Done -> first.result
        ProbeAttempt.Timeout -> {
            synchronized(lock) {
                updateStatusLocked(entry.id) {
                    it.copy(status = ServerStatus.Checking(wakingUp = true), stale = false)
                }
            }
            delay(options.wakeRetryDelayMs)
            when (val second = probeTimed(entry.address)) {
                is ProbeAttempt.Done -> second.result
                ProbeAttempt.Timeout -> ProbeResult.Failed("timeout")
            }
        }
    }
}

private suspend fun ServerPool.probeTimed(address: String): ProbeAttempt {
    val result = withTimeoutOrNull(options.probeTimeoutMs) {
        try {
            probe(address)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ProbeResult.Failed(failure.message ?: "probe failed")
        }
    }
    return when (result) {
        null -> ProbeAttempt.Timeout
        is ProbeResult.Up -> ProbeAttempt.Done(result)
        is ProbeResult.Failed -> if (isTimeoutReason(result.reason)) ProbeAttempt.Timeout
        else ProbeAttempt.Done(result)
    }
}

private fun isTimeoutReason(reason: String): Boolean {
    val text = reason.lowercase()
    return "timeout" in text || "timed out" in text
}

private fun ServerPool.recordFailover(id: String, reason: String) {
    synchronized(lock) {
        val count = (failures[id] ?: 0) + 1
        failures[id] = count
        if (count >= options.skipAfterFailures) {
            val now = clock()
            updateStatusLocked(id) {
                it.copy(
                    status = ServerStatus.Down(reason, now, now + options.skipForMs),
                    stale = false,
                )
            }
        }
    }
}

private fun ServerPool.markFull(id: String) {
    synchronized(lock) {
        failures.remove(id)
        val until = clock() + options.fullForMs
        updateStatusLocked(id) {
            it.copy(status = ServerStatus.Full(until), stale = false)
        }
    }
}
