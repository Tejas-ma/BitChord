package com.music.bitchord.connect.handoff

/** One discovered peer's answer to the read-only status request. */
data class PeerPlaybackStatus(
    val deviceId: String,
    val deviceName: String,
    val paired: Boolean,
    val playing: Boolean,
    val since: Long,
)

/**
 * Rules for "Continue playback automatically". Kept free of platform code so
 * both the phone and the desktop choose a peer the same way.
 */
object AutoContinuePolicy {

    /** Whether an automatic pull may start now. */
    fun shouldAttempt(
        attempted: Boolean,
        localPlaying: Boolean,
        inCall: Boolean,
        manualPlayObserved: Boolean,
        discoveryDone: Boolean,
    ): Boolean = !attempted && !localPlaying && !inCall && !manualPlayObserved && discoveryDone

    /**
     * Picks the paired, actively playing peer whose playback started most
     * recently. Unpaired and paused peers are ignored.
     */
    fun chooseMostRecent(peers: List<PeerPlaybackStatus>): PeerPlaybackStatus? =
        peers.asSequence()
            .filter { it.paired && it.playing && it.since > 0L }
            .maxByOrNull { it.since }
}
