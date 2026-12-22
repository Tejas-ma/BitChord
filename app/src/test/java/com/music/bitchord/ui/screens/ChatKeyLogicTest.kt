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

import com.music.bitchord.data.listentogether.chat.ChatAvailability
import com.music.bitchord.data.listentogether.chat.KeyRefuseReason
import com.music.bitchord.data.listentogether.chat.KeyStatus
import com.music.bitchord.data.listentogether.keyshare.DistributionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatKeyLogicTest {

    @Test
    fun everyStatusHasAPanel() {
        assertEquals(KeyPanel.None, keyPanel(KeyStatus.Idle, ChatAvailability.EncryptedNeedsKey))
        assertEquals(KeyPanel.Waiting, keyPanel(KeyStatus.Waiting, ChatAvailability.EncryptedNeedsKey))
        assertEquals(KeyPanel.Ready, keyPanel(KeyStatus.Received(1), ChatAvailability.EncryptedNeedsKey))
        assertEquals(KeyPanel.NoKey, keyPanel(KeyStatus.NoKey, ChatAvailability.EncryptedNeedsKey))
        assertEquals(
            KeyPanel.LimitTooLow,
            keyPanel(KeyStatus.ServerLimitTooLow, ChatAvailability.EncryptedNeedsKey),
        )
        for (reason in KeyRefuseReason.values()) {
            assertEquals(
                KeyPanel.Refused(reason),
                keyPanel(KeyStatus.Refused(reason), ChatAvailability.EncryptedNeedsKey),
            )
        }
    }

    @Test
    fun aHeldKeyWinsOverAStaleWaitingStatus() {
        assertEquals(KeyPanel.Ready, keyPanel(KeyStatus.Waiting, ChatAvailability.EncryptedReady))
    }

    @Test
    fun noPanelWhereThereIsNoEncryptedChat() {
        for (status in listOf(KeyStatus.Waiting, KeyStatus.NoKey, KeyStatus.ServerLimitTooLow)) {
            assertEquals(KeyPanel.None, keyPanel(status, ChatAvailability.PlainOnly))
            assertEquals(KeyPanel.None, keyPanel(status, ChatAvailability.Unavailable))
        }
    }

    @Test
    fun pasteFieldIsOnlyAFallback() {
        assertTrue(showPasteField(ChatAvailability.EncryptedNeedsKey, KeyStatus.NoKey))
        assertTrue(
            showPasteField(
                ChatAvailability.EncryptedNeedsKey,
                KeyStatus.Refused(KeyRefuseReason.Declined),
            ),
        )
        assertFalse(showPasteField(ChatAvailability.EncryptedNeedsKey, KeyStatus.Waiting))
        assertFalse(showPasteField(ChatAvailability.EncryptedReady, KeyStatus.Received(1)))
        assertFalse(showPasteField(ChatAvailability.PlainOnly, KeyStatus.NoKey))
    }

    @Test
    fun everyPanelWithTextHasStrings() {
        assertNull(keyPanelTextRes(KeyPanel.None))
        assertNull(keyPanelTextRes(KeyPanel.Ready))
        assertTrue(keyPanelTextRes(KeyPanel.Waiting) != 0)
        assertTrue(keyPanelTextRes(KeyPanel.NoKey) != 0)
        assertTrue(keyPanelTextRes(KeyPanel.LimitTooLow) != 0)
        val refused = KeyRefuseReason.values().map { keyPanelTextRes(KeyPanel.Refused(it)) }
        assertEquals(refused.size, refused.distinct().size)
        assertTrue(refused.none { it == 0 || it == null })
    }

    @Test
    fun safetyCodeIsReadInTwoGroups() {
        assertEquals("123 456", formatSafetyCode("123456"))
        assertEquals("123 456", formatSafetyCode("123 456"))
        assertEquals("123 456", formatSafetyCode(" 123-456 "))
        assertEquals("1 2 3 4 5 6", spellSafetyCode("123 456"))
        assertNull(formatSafetyCode(null))
        assertNull(spellSafetyCode(null))
    }

    @Test
    fun requestsAreQueuedOncePerMember() {
        var queue = emptyList<KeyRequest>()
        queue = addKeyRequest(queue, KeyRequest("a", "Maya"))
        queue = addKeyRequest(queue, KeyRequest("b", "Sam"))
        queue = addKeyRequest(queue, KeyRequest("a", "Maya"))
        assertEquals(listOf("a", "b"), queue.map { it.memberId })
        assertEquals("a", queue.first().memberId)
        queue = removeKeyRequest(queue, "a")
        assertEquals(listOf("b"), queue.map { it.memberId })
        assertEquals(emptyList<KeyRequest>(), retainKeyRequests(queue, emptySet()))
        assertTrue(retainKeyRequests(queue, setOf("b")).isNotEmpty())
    }

    @Test
    fun onlyTheHostManagesKeys() {
        assertTrue(canManageKeys(true, ChatAvailability.EncryptedReady))
        assertFalse(canManageKeys(false, ChatAvailability.EncryptedReady))
        assertFalse(canManageKeys(true, ChatAvailability.PlainOnly))
        assertFalse(canManageKeys(true, ChatAvailability.Unavailable))
    }

    @Test
    fun policyChoicesCoverEveryPolicy() {
        assertEquals(
            DistributionPolicy.values().toList(),
            POLICY_CHOICES.map { it.policy },
        )
    }

    @Test
    fun inviteTokenChangesWithTheKey() {
        val noKey = inviteRefreshToken("ABC123", KeyStatus.NoKey)
        val waiting = inviteRefreshToken("ABC123", KeyStatus.Waiting)
        val first = inviteRefreshToken("ABC123", KeyStatus.Received(1))
        val second = inviteRefreshToken("ABC123", KeyStatus.Received(2))
        assertEquals(4, setOf(noKey, waiting, first, second).size)
        assertFalse(inviteCarriesKey(KeyStatus.NoKey))
        assertTrue(inviteCarriesKey(KeyStatus.Received(1)))
    }

    @Test
    fun chatCardWithNoKeySaysSo() {
        assertEquals(
            com.music.bitchord.R.string.listen_together_key_no_key_card,
            chatCardKeyLine(ChatAvailability.EncryptedNeedsKey, KeyStatus.NoKey, false),
        )
        assertEquals(
            com.music.bitchord.R.string.listen_together_key_waiting_card,
            chatCardKeyLine(ChatAvailability.EncryptedNeedsKey, KeyStatus.Waiting, false),
        )
        assertEquals(
            com.music.bitchord.R.string.listen_together_key_waiting_approval,
            chatCardKeyLine(ChatAvailability.EncryptedNeedsKey, KeyStatus.Waiting, true),
        )
        assertNull(chatCardKeyLine(ChatAvailability.EncryptedReady, KeyStatus.Received(1), false))
    }
}
