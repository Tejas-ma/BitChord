/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.registry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** At most 2 active community servers per operator; official servers have no limit. */
class RegistryOperatorRuleTest {

    private val root = RegistryTestSigning.vector()

    private fun verify(servers: List<kotlinx.serialization.json.JsonObject>): VerifyResult.Valid {
        val signed = RegistryTestSigning.envelope(
            RegistryTestSigning.payload(servers),
            RegistryTestSigning.vectorPrivateKey(root),
            RegistryTestSigning.vectorKeyId(root),
        )
        val result = RegistryVerifier.verify(
            signed,
            listOf(
                TrustedKey(
                    RegistryTestSigning.vectorKeyId(root),
                    RegistryTestSigning.vectorPublicKey(root),
                ),
            ),
            1_796_083_200_000L,
            0L,
        )
        assertTrue("result was $result", result is VerifyResult.Valid)
        return result as VerifyResult.Valid
    }

    @Test
    fun `official servers from one operator are unlimited`() {
        val servers = (1..5).map {
            RegistryTestSigning.server("official-$it", operator = "one-operator")
        }
        val result = verify(servers)
        assertEquals(5, result.servers.size)
        assertEquals(0, result.skippedCount)
    }

    @Test
    fun `active community servers from one operator stop at two`() {
        val servers = (1..4).map {
            RegistryTestSigning.server("community-$it", tier = "community", operator = "one-operator")
        }
        val result = verify(servers)
        assertEquals(listOf("community-1", "community-2"), result.servers.map { it.id })
        assertEquals(2, result.skippedCount)
    }

    @Test
    fun `inactive community servers do not count`() {
        val servers = listOf(
            RegistryTestSigning.server("community-1", tier = "community", operator = "one-operator"),
            RegistryTestSigning.server(
                "community-2",
                tier = "community",
                status = "inactive",
                operator = "one-operator",
            ),
            RegistryTestSigning.server("community-3", tier = "community", operator = "one-operator"),
            RegistryTestSigning.server("community-4", tier = "community", operator = "one-operator"),
        )
        val result = verify(servers)
        assertEquals(
            listOf("community-1", "community-2", "community-3"),
            result.servers.map { it.id },
        )
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun `two operators each get their own two community servers`() {
        val servers = (1..3).map {
            RegistryTestSigning.server("a-$it", tier = "community", operator = "op-a")
        } + (1..3).map {
            RegistryTestSigning.server("b-$it", tier = "community", operator = "op-b")
        }
        val result = verify(servers)
        assertEquals(4, result.servers.size)
        assertEquals(2, result.skippedCount)
    }

    @Test
    fun `official entries do not use up the community allowance`() {
        val servers = listOf(
            RegistryTestSigning.server("official-1", operator = "one-operator"),
            RegistryTestSigning.server("official-2", operator = "one-operator"),
            RegistryTestSigning.server("community-1", tier = "community", operator = "one-operator"),
            RegistryTestSigning.server("community-2", tier = "community", operator = "one-operator"),
            RegistryTestSigning.server("community-3", tier = "community", operator = "one-operator"),
        )
        val result = verify(servers)
        assertEquals(4, result.servers.size)
        assertEquals(listOf("community-1", "community-2"), result.servers.filter {
            it.tier == RegistryTier.COMMUNITY
        }.map { it.id })
        assertEquals(1, result.skippedCount)
    }
}
