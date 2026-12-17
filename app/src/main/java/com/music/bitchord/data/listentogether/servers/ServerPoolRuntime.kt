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

internal suspend fun ServerPool.refreshImpl() {
    val now = clock()
    val entries = synchronized(lock) {
        val checked = _servers.value.map { server ->
            val checkedAt = when (val status = server.status) {
                is ServerStatus.Up -> status.checkedAtMs
                is ServerStatus.Down -> status.checkedAtMs
                else -> null
            }
            server.copy(stale = checkedAt != null && now - checkedAt > options.freshForMs)
        }
        publishLocked(checked)
        checked.filter { it.entry.enabled }.map { it.entry }
    }
    if (entries.isEmpty()) {
        synchronized(lock) { lastProbeAtMs = clock() }
        return
    }

    val results = coroutineScope {
        entries.map { entry -> async { entry.id to probeOne(entry) } }.awaitAll()
    }

    synchronized(lock) {
        lastProbeAtMs = clock()
        val byId = results.toMap()
        val updated = _servers.value.map { server ->
            when (val result = byId[server.entry.id]) {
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
        }
        publishLocked(updated)
    }
}

internal suspend fun ServerPool.invalidateImpl() {
    synchronized(lock) {
        failures.clear()
        previousBestId = null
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
