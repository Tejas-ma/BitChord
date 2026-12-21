/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keyshare

const val DEFAULT_MAX_FRAME_BYTES = 1280
const val MIN_SERVER_FRAME_BYTES = 256
const val MAX_KEY_VERSION = 255
const val RATE_MAX_ENTRIES_PER_FRAME = 255

/** Host distribution setting. The default is AUTO. */
enum class DistributionPolicy { Auto, Ask, Private }

/** A member from the server's members frame. */
data class RosterMember(
    val memberId: String,
    val isHost: Boolean,
    val connected: Boolean = true,
    val displayName: String = "",
)

/** Every timing constant used by the session. */
data class KeyShareTiming(
    val helloRetryDelaysMs: List<Long> = listOf(3000, 3000, 6000, 6000, 12000),
    val helloBatchMs: Long = 500,
    val helloRequestAnswerMaxMs: Long = 1500,
    val ladderStepMs: Long = 2000,
    val ladderJitterMaxMs: Long = 200,
    val rekeyUnknownWaitMs: Long = 3000,
    val rekeyMinIntervalMs: Long = 2000,
    val keyGraceMs: Long = 30000,
    val refuseCooldownMs: Long = 60000,
    val askTimeoutMs: Long = 60000,
    val tieWindowMs: Long = 5000,
    val rateWindowMs: Long = 5000,
    val rateMaxFrames: Int = 3,
    val rateBackoffInitialMs: Long = 1000,
    val rateBackoffMaxMs: Long = 8000,
    val rateBackoffResetMs: Long = 10000,
    val tokenBurst: Double = 5.0,
    val tokenRefillPerSecond: Double = 0.7,
)

val DEFAULT_TIMING: KeyShareTiming = KeyShareTiming()

/** Every input the session needs. */
class KeyShareOptions(
    val partyCode: String,
    val memberId: String,
    val nowMs: () -> Long,
    val random: RandomSource,
    val keyPairSource: KeyPairSource = JcaKeyPairSource,
    val maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
    val policy: DistributionPolicy = DistributionPolicy.Auto,
    val timing: KeyShareTiming = DEFAULT_TIMING,
    /** Room key from the invite link fragment, or null. */
    val initialKey: ByteArray? = null,
    /** Version from the invite link; 0 means unknown. */
    val initialKeyVersion: Int = 0,
    /** Creator flow: make version 1 on start when no key is present. */
    val createKey: Boolean = false,
)

enum class KeyChangeReason { Created, Initial, Distributed, Received }

enum class RefuseReasonName { NeedsInviteLink, Declined, Other }

fun refuseReasonName(reason: Int): RefuseReasonName = when (reason) {
    REFUSE_PRIVATE_ROOM -> RefuseReasonName.NeedsInviteLink
    REFUSE_DECLINED -> RefuseReasonName.Declined
    else -> RefuseReasonName.Other
}

/** Output events, with the reference names. They never contain key material. */
sealed interface KeyShareEvent

data object KeyNeeded : KeyShareEvent
data class KeyReceived(val version: Int) : KeyShareEvent
data class KeyChanged(val version: Int, val reason: KeyChangeReason) : KeyShareEvent
data class SafetyCode(val version: Int, val digits: Int, val code: String) : KeyShareEvent
data object NoKey : KeyShareEvent
data class KeyRefused(
    val memberId: String,
    val reason: RefuseReasonName,
    val reasonCode: Int,
) : KeyShareEvent
data class KeyRequested(val memberId: String, val displayName: String) : KeyShareEvent
data class KeyTooLong(val memberId: String) : KeyShareEvent
data object ServerLimitTooLow : KeyShareEvent
data object KeyVersionLimit : KeyShareEvent

data class KeyChange(val version: Int, val reason: KeyChangeReason)

/** One frame to send: nonce and ciphertext as unpadded base64url. */
data class OutgoingFrame(val nonce: String, val ct: String, val message: KeyShareMessage)

class Outputs {
    val frames: MutableList<OutgoingFrame> = mutableListOf()
    val events: MutableList<KeyShareEvent> = mutableListOf()
    val keyChanges: MutableList<KeyChange> = mutableListOf()
}

data class ReceiveResult(val handled: Boolean, val outputs: Outputs)

/** A chat frame. Send it only after release() returns true. */
interface ChatFrameRequest {
    val nonce: String
    val ct: String
    fun release(): Boolean
}
