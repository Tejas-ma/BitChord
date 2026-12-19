package com.music.bitchord.data.listentogether.servers

enum class ServerSource { USER, BUILTIN, REGISTRY }

enum class ServerTier { OFFICIAL, COMMUNITY }

sealed interface ServerStatus {
    data object Unknown : ServerStatus
    data class Checking(val wakingUp: Boolean) : ServerStatus
    data class Up(val latencyMs: Long, val checkedAtMs: Long) : ServerStatus
    data class Down(val reason: String, val checkedAtMs: Long, val skipUntilMs: Long) : ServerStatus
    data class Full(val untilMs: Long) : ServerStatus
}

data class PoolServer(
    val entry: ServerEntry,
    val status: ServerStatus = ServerStatus.Unknown,
    val stale: Boolean = false,
) {
    override fun toString(): String = entry.label
}

sealed interface ProbeResult {
    data class Up(val latencyMs: Long) : ProbeResult
    data class Failed(val reason: String) : ProbeResult
}

sealed interface AddResult {
    data object Added : AddResult
    data class Invalid(val reason: String) : AddResult
    data object Duplicate : AddResult
    data object ListFull : AddResult
}

sealed interface CreateOutcome<out V> {
    data class Success<V>(val value: V) : CreateOutcome<V>
    data class Failover(val reason: String) : CreateOutcome<Nothing>
    data object ServerFull : CreateOutcome<Nothing>
    data class ClientError<V>(val value: V) : CreateOutcome<V>
}

sealed interface PoolCreateResult<out V> {
    data class Created<V>(val value: V, val address: String, val attempts: Int) : PoolCreateResult<V>
    data class ClientError<V>(val value: V) : PoolCreateResult<V>
    /** Keyed by server entry id (never by address), so no address can leak through it. */
    data class AllFailed(val perServerReasons: Map<String, String>) : PoolCreateResult<Nothing>
}

data class ServerPoolOptions(
    val probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
    val wakeRetryDelayMs: Long = WAKE_RETRY_DELAY_MS,
    val freshForMs: Long = FRESH_FOR_MS,
    val skipAfterFailures: Int = SKIP_AFTER_FAILURES,
    val skipForMs: Long = SKIP_FOR_MS,
    val fullForMs: Long = FULL_FOR_MS,
    val switchMarginMs: Long = SWITCH_MARGIN_MS,
    val maxCreateAttempts: Int = MAX_CREATE_ATTEMPTS,
    val maxServers: Int = MAX_SERVERS,
) {
    companion object {
        const val PROBE_TIMEOUT_MS = 3_000L
        const val WAKE_RETRY_DELAY_MS = 3_000L
        const val FRESH_FOR_MS = 60_000L
        const val SKIP_AFTER_FAILURES = 2
        const val SKIP_FOR_MS = 60_000L
        const val FULL_FOR_MS = 60_000L
        const val SWITCH_MARGIN_MS = 50L
        const val MAX_CREATE_ATTEMPTS = 4
        const val MAX_SERVERS = 12
    }
}
