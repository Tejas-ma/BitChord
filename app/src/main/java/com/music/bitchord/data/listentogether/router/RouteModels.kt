package com.music.bitchord.data.listentogether.router

import com.music.bitchord.data.listentogether.servers.ServerStatus

/**
 * One server that may be asked for a party code.
 *
 * [toString] names only the id: addresses and codes must never leak through logs.
 */
data class RouteCandidate(
    val id: String,
    val address: String,
    val status: ServerStatus = ServerStatus.Unknown,
    val isBest: Boolean = false,
    val trustedByDefault: Boolean = true,
) {
    override fun toString(): String = "RouteCandidate(id=$id)"
}

/** What asking one server's preview endpoint told us. */
sealed interface PreviewOutcome {
    data class Found(
        val hostName: String?,
        val memberCount: Int?,
        val isFull: Boolean,
    ) : PreviewOutcome

    data object NotFound : PreviewOutcome

    data class Failed(val reason: String) : PreviewOutcome
}

sealed interface RouteResult {
    data class Found(
        val candidateId: String,
        val address: String,
        val hostName: String?,
        val memberCount: Int?,
        val isFull: Boolean,
    ) : RouteResult {
        override fun toString(): String = "Found(candidateId=$candidateId)"
    }

    data class Ambiguous(val matches: List<AmbiguousMatch>) : RouteResult {
        override fun toString(): String =
            "Ambiguous(matches=${matches.joinToString(prefix = "[", postfix = "]")})"
    }

    data class NotFound(val partial: Boolean) : RouteResult

    data object InvalidCode : RouteResult

    data object NoServers : RouteResult
}

data class AmbiguousMatch(
    val candidateId: String,
    val address: String,
    val hostName: String?,
) {
    override fun toString(): String = "AmbiguousMatch(candidateId=$candidateId)"
}

/** All timing and fan-out limits for [CodeRouter]. */
data class RouterOptions(
    val maxAsked: Int = MAX_ASKED,
    val maxParallel: Int = MAX_PARALLEL,
    val previewTimeoutMs: Long = PREVIEW_TIMEOUT_MS,
    val graceAfterFirstMs: Long = GRACE_AFTER_FIRST_MS,
    val negativeTtlMs: Long = NEGATIVE_TTL_MS,
) {
    companion object {
        const val MAX_ASKED = 8
        const val MAX_PARALLEL = 4
        const val PREVIEW_TIMEOUT_MS = 3_500L
        const val GRACE_AFTER_FIRST_MS = 400L
        const val NEGATIVE_TTL_MS = 10_000L
    }
}
