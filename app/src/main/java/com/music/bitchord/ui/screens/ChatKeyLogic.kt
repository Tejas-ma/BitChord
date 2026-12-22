/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.screens

import com.music.bitchord.R
import com.music.bitchord.data.listentogether.chat.ChatAvailability
import com.music.bitchord.data.listentogether.chat.KeyRefuseReason
import com.music.bitchord.data.listentogether.chat.KeyStatus
import com.music.bitchord.data.listentogether.keyshare.DistributionPolicy

/** What the key panel shows under the message feed. */
sealed interface KeyPanel {
    /** No encrypted chat here, or nothing to say. */
    data object None : KeyPanel

    /** Asking for the key: spinner and "Getting the key...". */
    data object Waiting : KeyPanel

    /** A key is held: one quiet row plus the controls. */
    data object Ready : KeyPanel

    /** The party refused the key. */
    data class Refused(val reason: KeyRefuseReason) : KeyPanel

    /** No answer yet: offer the invite link. */
    data object NoKey : KeyPanel

    /** The server's frame limit is too small for the handshake. */
    data object LimitTooLow : KeyPanel
}

/** The panel for one status and availability. Waiting needs the key to be missing. */
fun keyPanel(status: KeyStatus, availability: ChatAvailability): KeyPanel = when {
    availability == ChatAvailability.Unavailable -> KeyPanel.None
    availability == ChatAvailability.PlainOnly -> KeyPanel.None
    status is KeyStatus.Received -> KeyPanel.Ready
    availability == ChatAvailability.EncryptedReady -> KeyPanel.Ready
    status is KeyStatus.Waiting -> KeyPanel.Waiting
    status is KeyStatus.Refused -> KeyPanel.Refused(status.reason)
    status is KeyStatus.NoKey -> KeyPanel.NoKey
    status is KeyStatus.ServerLimitTooLow -> KeyPanel.LimitTooLow
    else -> KeyPanel.None
}

/** The manual paste field is only a fallback, never while the key is on its way. */
fun showPasteField(availability: ChatAvailability, status: KeyStatus): Boolean =
    availability == ChatAvailability.EncryptedNeedsKey &&
        (status is KeyStatus.NoKey || status is KeyStatus.Refused)

/** Text of a panel row, or null when the row has no text. */
fun keyPanelTextRes(panel: KeyPanel): Int? = when (panel) {
    KeyPanel.None, KeyPanel.Ready -> null
    KeyPanel.Waiting -> R.string.listen_together_key_waiting
    KeyPanel.NoKey -> R.string.listen_together_key_no_key
    KeyPanel.LimitTooLow -> R.string.listen_together_key_limit_low
    is KeyPanel.Refused -> when (panel.reason) {
        KeyRefuseReason.NeedsInviteLink -> R.string.listen_together_key_needs_link
        KeyRefuseReason.Declined -> R.string.listen_together_key_declined
        KeyRefuseReason.Other -> R.string.listen_together_key_refused_other
    }
}

/** The six digits as "123 456", or null when there is no code. */
fun formatSafetyCode(raw: String?): String? {
    val digits = raw?.filter { it.isDigit() } ?: return null
    if (digits.length != 6) return raw?.trim()?.takeIf { it.isNotEmpty() }
    return digits.substring(0, 3) + " " + digits.substring(3)
}

/** The digits one by one, for a screen reader. */
fun spellSafetyCode(code: String?): String? =
    code?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }?.toCharArray()
        ?.joinToString(" ")

/** One member who asked for the key, oldest first. */
data class KeyRequest(val memberId: String, val displayName: String)

/** Adds a request. A member who already asked is not added twice. */
fun addKeyRequest(current: List<KeyRequest>, request: KeyRequest): List<KeyRequest> {
    if (current.any { it.memberId == request.memberId }) return current
    return current + request
}

/** Drops one member's request, after allow or deny. */
fun removeKeyRequest(current: List<KeyRequest>, memberId: String): List<KeyRequest> =
    current.filterNot { it.memberId == memberId }

/** Drops the requests of members who left the party. */
fun retainKeyRequests(current: List<KeyRequest>, memberIds: Set<String>): List<KeyRequest> =
    current.filter { it.memberId in memberIds }

/** Only the host manages keys, and only where encrypted chat is possible. */
fun canManageKeys(isHost: Boolean, availability: ChatAvailability): Boolean =
    isHost && availability != ChatAvailability.Unavailable && availability != ChatAvailability.PlainOnly

/** One policy choice for the host control. */
data class PolicyChoice(
    val policy: DistributionPolicy,
    val labelRes: Int,
    val hintRes: Int,
)

val POLICY_CHOICES: List<PolicyChoice> = listOf(
    PolicyChoice(
        DistributionPolicy.Auto,
        R.string.listen_together_key_policy_auto,
        R.string.listen_together_key_policy_auto_hint,
    ),
    PolicyChoice(
        DistributionPolicy.Ask,
        R.string.listen_together_key_policy_ask,
        R.string.listen_together_key_policy_ask_hint,
    ),
    PolicyChoice(
        DistributionPolicy.Private,
        R.string.listen_together_key_policy_private,
        R.string.listen_together_key_policy_private_hint,
    ),
)

/** A stable tag for a status, so the invite links can be read again on a change. */
fun keyStatusTag(status: KeyStatus): String = when (status) {
    KeyStatus.Idle -> "idle"
    KeyStatus.Waiting -> "waiting"
    is KeyStatus.Received -> "received"
    KeyStatus.NoKey -> "no_key"
    KeyStatus.ServerLimitTooLow -> "limit_low"
    is KeyStatus.Refused -> "refused"
}

/**
 * Links must be rebuilt whenever the party or the held key changes.
 * Received(different version) is a different key, so the version is in the tag.
 */
fun inviteRefreshToken(code: String?, status: KeyStatus): String {
    val version = (status as? KeyStatus.Received)?.version
    return "${code.orEmpty()}|${keyStatusTag(status)}|${version?.toString() ?: "unknown"}"
}

/** True when the invite sheet should warn that the link carries the key. */
fun inviteCarriesKey(status: KeyStatus): Boolean = status is KeyStatus.Received

/**
 * The one-line key status for the party-screen chat card, or null when the
 * message list should be shown instead.
 */
fun chatCardKeyLine(
    availability: ChatAvailability,
    status: KeyStatus,
    hostApprovalPending: Boolean,
): Int? = when {
    availability != ChatAvailability.EncryptedNeedsKey -> null
    hostApprovalPending -> R.string.listen_together_key_waiting_approval
    status is KeyStatus.Waiting -> R.string.listen_together_key_waiting_card
    status is KeyStatus.ServerLimitTooLow -> R.string.listen_together_key_limit_low
    status is KeyStatus.Refused -> R.string.listen_together_key_needs_link
    else -> R.string.listen_together_key_no_key_card
}
