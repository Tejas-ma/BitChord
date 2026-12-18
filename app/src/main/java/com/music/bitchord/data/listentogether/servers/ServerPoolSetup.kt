package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.ListenTogether
import kotlinx.coroutines.CoroutineScope

/** Migrates the legacy setting once, then builds a pool over the stored list. */
fun createServerPool(
    scope: CoroutineScope,
    store: ServerListStore,
    probe: suspend (address: String) -> ProbeResult,
    clock: () -> Long,
    legacyCustom: String?,
    defaultServer: String,
    overrideStore: RegistryOverrideStore = InMemoryRegistryOverrideStore(),
): ServerPool {
    migrateIfNeeded(store, legacyCustom) { listOf(defaultServer) }
    return ServerPool(scope, store, probe, clock, overrideStore = overrideStore)
}

/**
 * Maps a create failure to a pool outcome.
 * Reuses the existing eligibility rule through [isEligibleForFallback]; only 503
 * server_full/code_exhausted is treated as ServerFull and never retried.
 */
fun createOutcomeForFailure(
    error: Throwable,
    isEligibleForFallback: (Throwable) -> Boolean,
): CreateOutcome<Throwable> = when {
    error is ListenTogether.PartyException && error.statusCode == 503 &&
        (error.code == "server_full" || error.code == "code_exhausted") -> CreateOutcome.ServerFull
    isEligibleForFallback(error) -> CreateOutcome.Failover(error.message ?: "failed")
    else -> CreateOutcome.ClientError(error)
}
