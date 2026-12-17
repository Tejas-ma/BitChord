package com.music.bitchord.data.listentogether.router

import com.music.bitchord.data.listentogether.servers.ServerStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds the server that holds a party code.
 *
 * Codes are normalised once and never leave this class except through the
 * preview callback. Nothing here logs, and every public value hides codes and
 * addresses from [toString].
 */
class CodeRouter(
    private val candidates: () -> List<RouteCandidate>,
    private val preview: suspend (address: String, code: String) -> PreviewOutcome,
    private val tagResolver: (code: String) -> String? = { null },
    private val trusted: (RouteCandidate) -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val options: RouterOptions = RouterOptions(),
) {
    private val lock = Any()
    private val negativeCache = mutableMapOf<Pair<String, String>, Long>()

    suspend fun findServer(code: String, includeUntrusted: Boolean = false): RouteResult {
        val normalized = normalizeCode(code) ?: return RouteResult.InvalidCode
        val raw = candidates()
        if (raw.isEmpty()) return RouteResult.NoServers

        val now = clock()
        val unique = dedupe(raw)
        var skipped = 0
        val allowed = mutableListOf<RouteCandidate>()
        for (candidate in unique) {
            val status = candidate.status
            if (status is ServerStatus.Down && now < status.skipUntilMs) {
                skipped++
                continue
            }
            if (!includeUntrusted && !(candidate.trustedByDefault && trusted(candidate))) {
                skipped++
                continue
            }
            allowed += candidate
        }
        if (allowed.isEmpty()) return RouteResult.NotFound(partial = skipped > 0)

        val ordered = order(allowed, tagResolver(normalized))
        val limited = if (ordered.size > options.maxAsked) {
            skipped += ordered.size - options.maxAsked
            ordered.take(options.maxAsked)
        } else {
            ordered
        }

        val toAsk = mutableListOf<RouteCandidate>()
        for (candidate in limited) {
            if (!isNegativeCached(normalized, candidate.id, now)) toAsk += candidate
        }
        if (toAsk.isEmpty()) return RouteResult.NotFound(partial = skipped > 0)

        return ask(normalized, toAsk, skipped)
    }

    private fun dedupe(raw: List<RouteCandidate>): List<RouteCandidate> {
        val ids = mutableSetOf<String>()
        val addresses = mutableSetOf<String>()
        val out = mutableListOf<RouteCandidate>()
        for (candidate in raw) {
            if (candidate.id in ids || candidate.address in addresses) continue
            ids += candidate.id
            addresses += candidate.address
            out += candidate
        }
        return out
    }

    private fun order(candidates: List<RouteCandidate>, tag: String?): List<RouteCandidate> {
        val out = mutableListOf<RouteCandidate>()
        val seen = mutableSetOf<String>()
        fun add(candidate: RouteCandidate?) {
            if (candidate != null && seen.add(candidate.id)) out += candidate
        }
        if (tag != null) {
            add(candidates.firstOrNull { it.id == tag } ?: candidates.firstOrNull { it.address == tag })
        }
        add(candidates.firstOrNull { it.isBest })
        for (candidate in candidates) add(candidate)
        return out
    }

    private fun isNegativeCached(code: String, serverId: String, now: Long): Boolean =
        synchronized(lock) {
            val key = code to serverId
            val expiry = negativeCache[key] ?: return false
            if (now < expiry) return true
            negativeCache.remove(key)
            false
        }

    private fun recordNegative(code: String, serverId: String) {
        if (options.negativeTtlMs <= 0L) return
        synchronized(lock) {
            negativeCache[code to serverId] = clock() + options.negativeTtlMs
        }
    }

    private sealed interface Event {
        data class Answer(val candidate: RouteCandidate, val outcome: PreviewOutcome) : Event
        data object GraceElapsed : Event
    }

    private data class FoundMatch(
        val candidate: RouteCandidate,
        val outcome: PreviewOutcome.Found,
    )

    private suspend fun ask(
        code: String,
        toAsk: List<RouteCandidate>,
        skipped: Int,
    ): RouteResult = coroutineScope {
        val events = Channel<Event>(Channel.UNLIMITED)
        val workers = mutableListOf<Job>()
        var nextIndex = 0
        var inFlight = 0
        var failed = 0
        var found = mutableListOf<FoundMatch>()
        var ambiguous = false
        var stopped = false
        var graceTimer: Job? = null

        fun launchMore() {
            while (!stopped && inFlight < options.maxParallel && nextIndex < toAsk.size) {
                val candidate = toAsk[nextIndex++]
                inFlight++
                val job = launch {
                    val outcome = askOne(candidate.address, code)
                    events.send(Event.Answer(candidate, outcome))
                }
                workers += job
            }
        }

        launchMore()

        var result: RouteResult? = null
        while (result == null) {
            if (inFlight == 0 && nextIndex >= toAsk.size) {
                result = when {
                    found.size >= 2 -> ambiguousResult(found)
                    found.size == 1 -> foundResult(found[0])
                    else -> RouteResult.NotFound(partial = failed > 0 || skipped > 0)
                }
                break
            }
            when (val event = events.receive()) {
                is Event.Answer -> {
                    inFlight--
                    val candidate = event.candidate
                    when (val outcome = event.outcome) {
                        is PreviewOutcome.Found -> {
                            found += FoundMatch(candidate, outcome)
                            if (found.size == 1) {
                                graceTimer = launch {
                                    delay(options.graceAfterFirstMs)
                                    events.send(Event.GraceElapsed)
                                }
                            } else if (found.size >= 2 && !ambiguous) {
                                ambiguous = true
                                stopped = true
                                graceTimer?.cancel()
                                graceTimer = null
                            }
                        }
                        PreviewOutcome.NotFound -> recordNegative(code, candidate.id)
                        is PreviewOutcome.Failed -> failed++
                    }
                    result = when {
                        ambiguous && inFlight == 0 -> ambiguousResult(found)
                        found.size == 1 && inFlight == 0 && nextIndex >= toAsk.size -> foundResult(found[0])
                        else -> {
                            launchMore()
                            null
                        }
                    }
                }
                Event.GraceElapsed -> {
                    graceTimer = null
                    if (!ambiguous && found.size == 1) result = foundResult(found[0])
                }
            }
        }

        stopped = true
        graceTimer?.cancel()
        workers.forEach { it.cancel() }
        events.close()
        result ?: RouteResult.NotFound(partial = failed > 0 || skipped > 0)
    }

    private suspend fun askOne(address: String, code: String): PreviewOutcome {
        return try {
            withTimeoutOrNull(options.previewTimeoutMs) {
                preview(address, code)
            } ?: PreviewOutcome.Failed("timeout")
        } catch (cancel: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cancel
            PreviewOutcome.Failed("cancelled")
        } catch (failure: Throwable) {
            PreviewOutcome.Failed(failure::class.simpleName ?: "failed")
        }
    }

    private fun foundResult(match: FoundMatch): RouteResult.Found =
        RouteResult.Found(
            candidateId = match.candidate.id,
            address = match.candidate.address,
            hostName = match.outcome.hostName,
            memberCount = match.outcome.memberCount,
            isFull = match.outcome.isFull,
        )

    private fun ambiguousResult(found: List<FoundMatch>): RouteResult.Ambiguous =
        RouteResult.Ambiguous(
            found.map { match ->
                AmbiguousMatch(
                    candidateId = match.candidate.id,
                    address = match.candidate.address,
                    hostName = match.outcome.hostName,
                )
            },
        )

    private fun normalizeCode(code: String): String? {
        val cleaned = code.filter { it.isLetterOrDigit() }.uppercase()
        return if (cleaned.length == CODE_LENGTH) cleaned else null
    }

    companion object {
        /** Matches ListenTogether.CODE_LENGTH and the existing preview code rule. */
        const val CODE_LENGTH = 6
    }
}
