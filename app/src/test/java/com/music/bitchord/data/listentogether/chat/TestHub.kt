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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * An in-memory party server for chat tests.
 *
 * It stamps the sender id, name and time on each chat frame, echoes nothing
 * back to the sender, and applies the server's chat rate limit (3 frames per
 * 5 s) by answering the sender with a "chat_rate_limited" error frame.
 */
class TestHub(private val clock: FakeClock) {

    companion object {
        const val CODE = "ABC123"
        const val RATE_MAX_FRAMES = 10
        const val RATE_WINDOW_MS = 5_000L
    }

    private data class Queued(val from: String, val frame: JsonObject, val onlyTo: String? = null)

    private val queue = ArrayDeque<Queued>()
    private val chatTimes = ArrayDeque<Long>()
    private val names = LinkedHashMap<String, String>()
    private val members = LinkedHashMap<String, PartyMember>()

    val boxes = LinkedHashMap<String, ChatInbox>()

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

    fun membersFrame(): JsonObject = buildJsonObject {
        put("type", "members")
        put("members", JsonArray(members.values.map { member ->
            buildJsonObject {
                put("memberId", member.memberId)
                put("displayName", member.displayName)
                put("isHost", member.isHost)
                put("connected", member.connected)
            }
        }))
        put("maxMembers", 9)
    }

    private fun enqueue(from: String, frame: JsonObject) {
        val type = frame["type"]?.jsonPrimitive?.content
        if (type == "chat") {
            val now = clock.now()
            while (chatTimes.isNotEmpty() && now - chatTimes.first() >= RATE_WINDOW_MS) {
                chatTimes.removeFirst()
            }
            if (chatTimes.size >= RATE_MAX_FRAMES) {
                queue.addLast(Queued("", errorFrame("chat_rate_limited"), onlyTo = from))
                return
            }
            chatTimes.addLast(now)
        }
        queue.addLast(Queued(from, frame))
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

    /** Delivers everything queued. Returns true when at least one frame moved. */
    fun drain(maxSteps: Int = 4_000): Boolean {
        var steps = 0
        var moved = false
        while (queue.isNotEmpty() && steps++ < maxSteps) {
            moved = true
            val sent = queue.removeFirst()
            val only = sent.onlyTo
            if (only != null) {
                boxes[only]?.onFrame(sent.frame)
                continue
            }
            val frame = delivered(sent.from, sent.frame)
            for ((id, box) in boxes) {
                if (id == sent.from) continue
                box.onFrame(frame)
            }
        }
        return moved
    }

    /** Runs the ticks until every listed box is quiet. */
    fun settle(vararg only: ChatInbox, steps: Int = 60, stepMs: Long = 600L) {
        val targets = if (only.isEmpty()) boxes.values.toList() else only.toList()
        repeat(steps) {
            drain()
            for (box in targets) box.tickKeyShare()
            clock.advance(stepMs)
        }
        drain()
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
