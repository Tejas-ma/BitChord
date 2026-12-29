package com.music.bitchord.data.listentogether

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A setQueue request after the server's track and byte limits are applied. */
data class PartyQueuePlan(
    val tracks: List<PartyTrack>,
    val index: Int,
    val total: Int,
    val shortened: Boolean,
) {
    val dropped: Int get() = total - tracks.size
}

/** A queueAdd request after the server's track and byte limits are applied. */
data class PartyQueueAddPlan(
    val tracks: List<PartyTrack>,
    val total: Int,
    val shortened: Boolean,
) {
    val dropped: Int get() = total - tracks.size
}

/**
 * The party server's queue limits, enforced before a WebSocket frame is sent.
 *
 * The server accepts at most 26 tracks in a queue and rejects any WebSocket
 * message over 16 KB. A track carries a title, artist, artwork URL and id, so
 * 26 valid tracks can still encode past 16 KB; the list is trimmed until the
 * exact control frame fits.
 */
object PartyQueueLimits {
    const val MAX_QUEUE_TRACKS = 26
    const val MAX_UPCOMING_TRACKS = 25
    const val MAX_FRAME_BYTES = 16 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val trackListSerializer = ListSerializer(PartyTrack.serializer())

    fun setQueueFrameBytes(tracks: List<PartyTrack>, index: Int): Int {
        val frame = buildJsonObject {
            put("type", "control")
            put("action", "setQueue")
            put("queue", json.encodeToJsonElement(trackListSerializer, tracks))
            put("queueIndex", index)
        }
        return frame.toString().encodeToByteArray().size
    }

    fun queueAddFrameBytes(tracks: List<PartyTrack>, playNext: Boolean): Int {
        val frame = buildJsonObject {
            put("type", "control")
            put("action", "queueAdd")
            put("tracks", json.encodeToJsonElement(trackListSerializer, tracks))
            put("playNext", playNext)
        }
        return frame.toString().encodeToByteArray().size
    }

    fun planSetQueue(
        tracks: List<PartyTrack>,
        index: Int,
        maxTracks: Int = MAX_QUEUE_TRACKS,
        maxBytes: Int = MAX_FRAME_BYTES,
    ): PartyQueuePlan {
        val total = tracks.size
        if (total == 0) return PartyQueuePlan(emptyList(), index, 0, shortened = false)
        var limited = tracks.take(maxTracks.coerceAtLeast(1))
        var limitedIndex = when {
            index in limited.indices -> index
            index < 0 -> -1
            else -> limited.lastIndex
        }
        while (limited.size > 1 && setQueueFrameBytes(limited, limitedIndex) > maxBytes) {
            limited = limited.dropLast(1)
            if (limitedIndex >= limited.size) limitedIndex = limited.lastIndex
        }
        return PartyQueuePlan(
            tracks = limited,
            index = limitedIndex,
            total = total,
            shortened = limited.size < total,
        )
    }

    fun planQueueAdd(
        tracks: List<PartyTrack>,
        playNext: Boolean = false,
        maxTracks: Int = MAX_UPCOMING_TRACKS,
        maxBytes: Int = MAX_FRAME_BYTES,
    ): PartyQueueAddPlan {
        val total = tracks.size
        if (total == 0) return PartyQueueAddPlan(emptyList(), 0, shortened = false)
        var limited = tracks.take(maxTracks.coerceAtLeast(1))
        while (limited.size > 1 && queueAddFrameBytes(limited, playNext) > maxBytes) {
            limited = limited.dropLast(1)
        }
        return PartyQueueAddPlan(
            tracks = limited,
            total = total,
            shortened = limited.size < total,
        )
    }
}
