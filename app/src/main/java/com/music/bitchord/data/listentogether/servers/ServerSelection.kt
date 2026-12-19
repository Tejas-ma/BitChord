package com.music.bitchord.data.listentogether.servers

internal data class SelectionResult(
    val candidates: List<ServerEntry>,
    val previousBestId: String?,
)

/**
 * Orders the servers to try for a new party.
 *
 * - disabled servers are never returned;
 * - Down servers still inside skipUntilMs are dropped;
 * - Full servers (still inside untilMs) go last;
 * - among Up servers the previous best is kept unless another one is faster by more
 *   than the switch margin; without a previous best the first Up server is preferred;
 * - Unknown servers keep their list position.
 */
internal fun selectCandidates(
    servers: List<PoolServer>,
    nowMs: Long,
    previousBestId: String?,
    marginMs: Long,
): SelectionResult {
    val enabled = servers.filter { it.entry.enabled }
    val open = mutableListOf<PoolServer>()
    val full = mutableListOf<PoolServer>()

    for (server in enabled) {
        when (val status = server.status) {
            is ServerStatus.Down -> if (nowMs < status.skipUntilMs) continue
            is ServerStatus.Full -> if (nowMs < status.untilMs) {
                full.add(server)
                continue
            }
            else -> Unit
        }
        open.add(server)
    }

    val upIndices = open.indices.filter { open[it].status is ServerStatus.Up }
    if (upIndices.isEmpty()) {
        return SelectionResult(open.map { it.entry } + full.map { it.entry }, previousBestId)
    }

    fun latencyAt(index: Int): Long = (open[index].status as ServerStatus.Up).latencyMs

    var winnerIndex = upIndices.firstOrNull { open[it].entry.id == previousBestId } ?: upIndices.first()
    var winnerLatency = latencyAt(winnerIndex)
    for (index in upIndices) {
        if (index == winnerIndex) continue
        val latency = latencyAt(index)
        if (latency < winnerLatency - marginMs) {
            winnerIndex = index
            winnerLatency = latency
        }
    }

    val orderedUp = mutableListOf(open[winnerIndex])
    for (index in upIndices) {
        if (index != winnerIndex) orderedUp.add(open[index])
    }
    var upCursor = 0
    val reorderedOpen = open.map { server ->
        if (server.status is ServerStatus.Up) orderedUp[upCursor++] else server
    }

    return SelectionResult(
        candidates = reorderedOpen.map { it.entry } + full.map { it.entry },
        previousBestId = open[winnerIndex].entry.id,
    )
}
