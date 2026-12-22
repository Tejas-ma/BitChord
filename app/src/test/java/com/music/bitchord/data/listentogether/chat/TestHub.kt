/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.chat

import com.music.bitchord.data.listentogether.PartyMember
import com.music.bitchord.data.listentogether.keyshare.CountingRandom
import com.music.bitchord.data.listentogether.keyshare.FakeClock
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** How the relay counts frames from one sender. */
enum class LimiterModel {
    /** The Go server: token bucket, burst 5, refill 0.7 per second. */
    GoTokenBucket,

    /** The listen-hub: sliding window of 5 frames per 7000 ms. */
    SlidingWindow,

    /** The old loose relay: no limit at all. Use only when a test asks for it. */
    Loose,
}

/**
 * An in-memory party server for chat tests.
 *
 * It stamps the sender id, name and time on each chat frame, echoes nothing
 * back to the sender, and applies one of the real rate limits per sender,
 * shared by ordinary chat frames and key-sharing frames. Arrival jitter of
 * 20 to 150 ms comes from a fixed seed, and frames from one sender keep their
 * order.
 */
class TestHub(
    private val clock: FakeClock,
    private val model: LimiterModel = LimiterModel.GoTokenBucket,
    seed: Int = 7,
    /** Frames bigger than this get "chat_too_long". Max value means no limit. */
    private val maxFrameBytes: Int = Int.MAX_VALUE,
    /** When true, every other frame from a sender gets "chat_rate_limited". */
    private val rateErrorEveryOther: Boolean = false,
    /** The relay's member cap, as the real server has one. */
    private val maxMembers: Int = 10,
) {

    companion object {
        const val CODE = "ABC123"
        const val GO_BURST = 5.0
        const val GO_REFILL_PER_SECOND = 0.7
        const val WINDOW_FRAMES = 5
        const val WINDOW_MS = 7_000L
        const val MIN_JITTER_MS = 20
        const val MAX_JITTER_MS = 150
    }

    private data class Queued(
        val from: String,
        val frame: JsonObject,
        val deliverAtMs: Long,
        val onlyTo: String? = null,
    )

    private val random = Random(seed)
    private val queue = ArrayDeque<Queued>()
    private val lastAt = HashMap<String, Long>()
    private val names = LinkedHashMap<String, String>()
    private val members = LinkedHashMap<String, PartyMember>()

    private val goTokens = HashMap<String, Double>()
    private val goLast = HashMap<String, Long>()
    private val windowTimes = HashMap<String, ArrayDeque<Long>>()
    private val frameCount = HashMap<String, Int>()

    val boxes = LinkedHashMap<String, ChatInbox>()

    /** Frames the relay refused, per sender. Useful in a report. */
    val refusedFrames: MutableMap<String, Int> = HashMap()

    /** Members the relay turned away because the party was full. */
    val refusedFull: MutableList<String> = ArrayList()

    /** How many members the roster holds right now. */
    val rosterSize: Int get() = members.size

    fun addBox(memberId: String, displayName: String, isHost: Boolean = false): ChatInbox {
        names[memberId] = displayName
        members[memberId] = PartyMember(
            memberId = memberId,
            displayName = displayName,
            isHost = isHost,
            connected = true,
        )
        val box = ChatInbox(
            clock = clock::now,
            random = CountingRandom(memberId.hashCode()),
            delayFn = { _: Long -> },
        )
        boxes[memberId] = box
        return box
    }

    /**
     * Joins a member the way the real server does: a party at its cap answers
     * party_full, the member never enters the roster, and no frame from it is
     * passed on to anybody.
     */
    fun join(memberId: String, displayName: String, isHost: Boolean = false): Boolean {
        if (members.size >= maxMembers) {
            refusedFull.add(memberId)
            return false
        }
        addBox(memberId, displayName, isHost)
        welcome(memberId)
        return true
    }

    fun welcome(memberId: String, created: Boolean = false, features: Set<String> = setOf("chat", "chat-e2ee")) {
        val box = boxes.getValue(memberId)
        if (created) box.markCreatedParty()
        box.onWelcome(
            features = features,
            partyCode = CODE,
            serverBase = null,
            selfMemberId = memberId,
            send = { frame -> enqueue(memberId, frame); true },
        )
        deliverMembers()
    }

    /** A member leaves or is kicked: the server tells everyone the new list. */
    fun remove(memberId: String) {
        members.remove(memberId)
        deliverMembers()
    }

    fun deliverMembers() {
        val list = members.values.toList()
        val host = list.firstOrNull { it.isHost }?.memberId
        for ((id, box) in boxes) box.onMembers(list, id, host)
    }

    /** Sends one chat message from [memberId] through the server. */
    fun sendChat(memberId: String, text: String): SendResult =
        boxes.getValue(memberId).sendChat(text) { frame -> enqueue(memberId, frame); true }

    /**
     * Sends a message and reports, through [onFrameOut], the clock time at
     * which the frame that carries it left the client. The client may split a
     * frame, so this reports the first one.
     */
    fun sendChatTracked(memberId: String, text: String, onFrameOut: (Long) -> Unit): SendResult {
        var reported = false
        return boxes.getValue(memberId).sendChat(text) { frame ->
            enqueue(memberId, frame)
            if (!reported) {
                reported = true
                onFrameOut(clock.now())
            }
            true
        }
    }

    private fun jitterMs(): Long =
        (MIN_JITTER_MS + random.nextInt(MAX_JITTER_MS - MIN_JITTER_MS + 1)).toLong()

    private fun enqueue(from: String, frame: JsonObject, onlyTo: String? = null) {
        // A member that is not in the roster has no way in: a refused join, or
        // a member who already left, cannot reach anybody.
        if (from !in members) return
        var at = clock.now() + jitterMs()
        val last = lastAt[from]
        if (last != null && at < last) at = last
        lastAt[from] = at
        queue.addLast(Queued(from, frame, at, onlyTo))
    }

    private fun errorFrame(code: String): JsonObject = buildJsonObject {
        put("type", "error")
        put("error", code)
    }

    private fun delivered(from: String, frame: JsonObject): JsonObject = buildJsonObject {
        put("type", "chat")
        put("memberId", from)
        put("displayName", names[from] ?: from)
        put("atMs", clock.now())
        for ((key, value) in frame) {
            if (key != "type") put(key, value)
        }
    }

    private fun allowed(sender: String): Boolean {
        val now = clock.now()
        return when (model) {
            LimiterModel.Loose -> true
            LimiterModel.GoTokenBucket -> {
                val last = goLast[sender] ?: now
                val tokens = (goTokens[sender] ?: GO_BURST) +
                    ((now - last) / 1000.0) * GO_REFILL_PER_SECOND
                val capped = minOf(GO_BURST, tokens)
                goLast[sender] = now
                if (capped < 1.0) {
                    goTokens[sender] = capped
                    false
                } else {
                    goTokens[sender] = capped - 1.0
                    true
                }
            }
            LimiterModel.SlidingWindow -> {
                val times = windowTimes.getOrPut(sender) { ArrayDeque() }
                while (times.isNotEmpty() && now - times.first() >= WINDOW_MS) times.removeFirst()
                if (times.size >= WINDOW_FRAMES) {
                    false
                } else {
                    times.addLast(now)
                    true
                }
            }
        }
    }

    private fun frameSize(frame: JsonObject): Int =
        frame.toString().length

    /** Delivers every frame whose arrival time has come. Returns true when one moved. */
    fun drain(): Boolean {
        var moved = false
        while (true) {
            val head = queue.firstOrNull() ?: break
            if (head.deliverAtMs > clock.now()) break
            queue.removeFirst()
            moved = true
            deliver(head)
        }
        return moved
    }

    private fun deliver(sent: Queued) {
        val only = sent.onlyTo
        if (only != null) {
            boxes[only]?.onFrame(sent.frame)
            return
        }
        val type = sent.frame["type"]?.jsonPrimitive?.content
        if (type == "chat") {
            val seen = (frameCount[sent.from] ?: 0) + 1
            frameCount[sent.from] = seen
            if (rateErrorEveryOther && seen % 2 == 0) {
                refusedFrames[sent.from] = (refusedFrames[sent.from] ?: 0) + 1
                boxes[sent.from]?.onError(errorFrame("chat_rate_limited"))
                return
            }
            if (!allowed(sent.from)) {
                refusedFrames[sent.from] = (refusedFrames[sent.from] ?: 0) + 1
                boxes[sent.from]?.onError(errorFrame("chat_rate_limited"))
                return
            }
            if (frameSize(sent.frame) > maxFrameBytes) {
                refusedFrames[sent.from] = (refusedFrames[sent.from] ?: 0) + 1
                boxes[sent.from]?.onError(errorFrame("chat_too_long"))
                return
            }
        }
        val frame = delivered(sent.from, sent.frame)
        for ((id, box) in boxes) {
            if (id == sent.from) continue
            box.onFrame(frame)
        }
    }

    /** Runs the ticks until every listed box is quiet. */
    fun settle(vararg only: ChatInbox, steps: Int = 60, stepMs: Long = 600L) {
        val targets = if (only.isEmpty()) boxes.values.toList() else only.toList()
        repeat(steps) {
            drain()
            for (box in targets) box.tickKeyShare()
            clock.advance(stepMs)
            drain()
        }
        drain()
    }

    /**
     * Advances the clock in small steps until [predicate] is true.
     * Returns the elapsed milliseconds, or null after [timeoutMs].
     */
    fun advanceUntil(timeoutMs: Long, stepMs: Long = 50L, predicate: () -> Boolean): Long? {
        val start = clock.now()
        while (clock.now() - start <= timeoutMs) {
            drain()
            if (predicate()) return clock.now() - start
            clock.advance(stepMs)
            for (box in boxes.values) box.tickKeyShare()
            drain()
        }
        return if (predicate()) clock.now() - start else null
    }

    fun textOf(box: ChatInbox, index: Int): String? =
        (box.messages.value.getOrNull(index)?.content as? ChatContent.Text)?.text
}

/** The plain text of one frame, or null when it is not a plain chat frame. */
fun JsonObject.plainText(): String? {
    val text = this["text"] as? JsonPrimitive ?: return null
    if (!text.isString) return null
    return text.content
}
