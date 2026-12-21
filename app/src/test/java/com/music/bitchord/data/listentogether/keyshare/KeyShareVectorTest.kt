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

import com.music.bitchord.data.listentogether.crypto.Base64Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KeyShareVectorTest {
    private val vector: JsonObject = Json
        .parseToJsonElement(File("src/test/resources/keyshare-test-vector.json").readText())
        .jsonObject

    private val party = vector.str("partyCode")
    private val roomKey = b64(vector.str("roomKey"))
    private val members = vector.obj("members")

    private fun member(name: String): JsonObject = members.obj(name)
    private fun memberId(name: String): String = member(name).str("memberId")
    private fun memberPublic(name: String): ByteArray = b64(member(name).str("publicKey"))

    @Test
    fun `hello with proof matches the vector`() {
        val section = vector.obj("helloWithProof")
        val publicKey = b64(section.str("publicKey"))
        val proof = KeyShareCrypto.roomKeyProof(roomKey, party, section.str("memberId"), publicKey)
        assertEquals(section.str("expectedProof"), Base64Url.encode(proof))
        val message = encodeHello(HelloMessage(publicKey, section.int("keyVersion"), proof))
        assertEquals(section.str("expectedMessage"), Base64Url.encode(message))
    }

    @Test
    fun `hello without proof and zero proof match the vector`() {
        val section = vector.obj("helloWithoutProof")
        val publicKey = b64(section.str("publicKey"))
        val zero = ByteArray(KeyShareCrypto.PROOF_BYTES)
        val message = encodeHello(HelloMessage(publicKey, 0, zero))
        assertEquals(section.str("expectedMessage"), Base64Url.encode(message))

        val hostPublic = memberPublic("host")
        val zeroHost = encodeHello(HelloMessage(hostPublic, 0, zero))
        assertEquals(section.str("expectedZeroProofMessage"), Base64Url.encode(zeroHost))
    }

    @Test
    fun `hello with unknown version matches the vector`() {
        val section = vector.obj("helloWithUnknownVersion")
        val publicKey = b64(section.str("publicKey"))
        val proof = KeyShareCrypto.roomKeyProof(roomKey, party, section.str("memberId"), publicKey)
        assertEquals(section.str("expectedProof"), Base64Url.encode(proof))
        val message = encodeHello(HelloMessage(publicKey, 0, proof))
        assertEquals(section.str("expectedMessage"), Base64Url.encode(message))
    }

    @Test
    fun `refuse frames match the vector`() {
        val section = vector.obj("refuse")
        for (name in listOf("privateRoom", "declined", "other")) {
            val case = section.obj(name)
            val encoded = encodeRefuse(case.int("reason"))
            assertEquals(name, case.str("expectedMessage"), Base64Url.encode(encoded))
            val decoded = decodeMessage(encoded) as RefuseMessage
            assertEquals(case.int("reason"), decoded.reason)
        }
    }

    @Test
    fun `safety code matches the vector`() {
        val safety = vector.obj("safety")
        val digits = KeyShareCrypto.safetyCodeNumber(roomKey, party, safety.int("keyVersion"))
        assertEquals(safety.int("expectedDigits"), digits)
        assertEquals(safety.str("expectedCode"), KeyShareCrypto.formatSafetyCode(digits))
    }

    @Test
    fun `key frame wraps and encodes exactly`() {
        val section = vector.obj("keyFrame")
        val version = section.int("keyVersion")
        val distributor = section.str("distributorMemberId")
        val ephemeralPrivate = hex(section.str("ephemeralPrivateKey"))
        val ephemeralPublic = b64(section.str("ephemeralPublicKey"))
        val groupKey = b64(section.str("roomKey"))
        val entries = mutableListOf<KeyEntry>()
        for (element in section.get("entries")!!.jsonArray) {
            val entry = element.jsonObject
            val recipientId = entry.str("recipientMemberId")
            val nonce = b64(entry.str("nonce"))
            val wrapped = KeyShareCrypto.wrapRoomKey(
                roomKey = groupKey,
                keyVersion = version,
                partyCode = party,
                distributorMemberId = distributor,
                recipientMemberId = recipientId,
                distributorEphemeralPrivateKey = ephemeralPrivate,
                recipientPublicKey = b64(entry.str("recipientPublicKey")),
                nonce = nonce,
            )
            assertEquals(entry.str("expectedWrapped"), Base64Url.encode(wrapped))
            entries.add(KeyEntry(recipientId, nonce, wrapped))
        }
        val message = KeyMessage(version, ephemeralPublic, entries)
        assertEquals(section.str("expectedMessage"), Base64Url.encode(encodeKey(message)))
    }

    @Test
    fun `key frame unwraps to the vector room key`() {
        val section = vector.obj("keyFrame")
        val unwrap = section.obj("unwrap")
        val entries = section.get("entries")!!.jsonArray
        val entry = entries[unwrap.int("entryIndex")].jsonObject
        val result = KeyShareCrypto.unwrapRoomKey(
            wrapped = b64(entry.str("expectedWrapped")),
            nonce = b64(entry.str("nonce")),
            keyVersion = section.int("keyVersion"),
            partyCode = party,
            distributorMemberId = section.str("distributorMemberId"),
            recipientMemberId = unwrap.str("recipientMemberId"),
            recipientPrivateKey = hex(unwrap.str("recipientPrivateKey")),
            distributorPublicKey = b64(unwrap.str("distributorPublicKey")),
        )
        assertArrayEquals(b64(unwrap.str("expectedRoomKey")), result)
    }

    @Test
    fun `negative key wrap vectors reject`() {
        val section = vector.obj("keyFrame")
        val entries = section.get("entries")!!.jsonArray
        val version = section.int("keyVersion")
        val distributor = section.str("distributorMemberId")
        val distributorPublic = b64(section.str("ephemeralPublicKey"))
        val negative = vector.obj("negative")

        val tampered = negative.obj("tamperedEntry")
        val tamperedEntry = entries[tampered.int("entryIndex")].jsonObject
        assertNull(
            KeyShareCrypto.unwrapRoomKey(
                b64(tampered.str("tamperedWrapped")),
                b64(tamperedEntry.str("nonce")),
                version,
                party,
                distributor,
                tampered.str("recipientMemberId"),
                hex(tampered.str("recipientPrivateKey")),
                distributorPublic,
            ),
        )

        val wrongRecipient = negative.obj("wrongRecipient")
        val aliceEntry = entries[wrongRecipient.int("entryIndex")].jsonObject
        assertNull(
            KeyShareCrypto.unwrapRoomKey(
                b64(aliceEntry.str("expectedWrapped")),
                b64(aliceEntry.str("nonce")),
                version,
                party,
                distributor,
                wrongRecipient.str("recipientMemberId"),
                hex(wrongRecipient.str("recipientPrivateKey")),
                distributorPublic,
            ),
        )

        val wrongParty = negative.obj("wrongPartyCode")
        val bobEntry = entries[wrongParty.int("entryIndex")].jsonObject
        assertNull(
            KeyShareCrypto.unwrapRoomKey(
                b64(bobEntry.str("expectedWrapped")),
                b64(bobEntry.str("nonce")),
                version,
                wrongParty.str("partyCode"),
                distributor,
                wrongParty.str("recipientMemberId"),
                hex(wrongParty.str("recipientPrivateKey")),
                distributorPublic,
            ),
        )

        val downgrade = negative.obj("versionDowngrade")
        assertFalse(downgrade.int("incomingVersion") > downgrade.int("currentVersion"))
    }

    @Test
    fun `negative proof vector rejects`() {
        val bad = vector.obj("negative").obj("badProof")
        val publicKey = b64(bad.str("publicKey"))
        assertFalse(
            KeyShareCrypto.verifyRoomKeyProof(
                b64(bad.str("tamperedProof")),
                b64(bad.str("wrongRoomKey")),
                party,
                bad.str("memberId"),
                publicKey,
            ),
        )
    }

    @Test
    fun `private mode proofs and hello decisions match the vector`() {
        val section = vector.obj("privateMode")
        val currentKey = b64(section.str("currentRoomKey"))
        val olderKey = b64(section.str("olderRoomKey"))
        val version = section.int("currentKeyVersion")

        val proofs = section.obj("currentKeyProofs")
        for ((id, element) in proofs) {
            val publicKey = memberPublic(nameForId(id))
            assertTrue(
                id,
                KeyShareCrypto.verifyRoomKeyProof(
                    b64(element.jsonPrimitive.content),
                    currentKey,
                    party,
                    id,
                    publicKey,
                ),
            )
        }
        val olderCase = section.get("cases")!!.jsonArray
            .map { it.jsonObject }
            .first { it.str("name") == "older version proof rejected" }
        val bobPublic = memberPublic("bob")
        assertFalse(
            KeyShareCrypto.verifyRoomKeyProof(
                b64(olderCase.str("expectedProof")),
                currentKey,
                party,
                olderCase.str("memberId"),
                bobPublic,
            ),
        )
        assertTrue(
            KeyShareCrypto.verifyRoomKeyProof(
                b64(olderCase.str("expectedProof")),
                olderKey,
                party,
                olderCase.str("memberId"),
                bobPublic,
            ),
        )

        val clock = FakeClock()
        val host = KeyShareSession(
            KeyShareOptions(
                partyCode = party,
                memberId = section.str("hostMemberId"),
                nowMs = clock::now,
                random = CountingRandom(),
                policy = DistributionPolicy.Private,
                initialKey = currentKey,
                initialKeyVersion = version,
                timing = DEFAULT_TIMING.copy(helloBatchMs = 0),
            ),
        )
        val roster = listOf(
            RosterMember(section.str("hostMemberId"), true),
            RosterMember(memberId("alice"), false),
            RosterMember(memberId("bob"), false),
            RosterMember(memberId("carol"), false),
            RosterMember(memberId("dave"), false),
        )
        host.start(roster)
        val counter = NonceCounter()

        fun hello(keyVersion: Int, proof: ByteArray, publicKey: ByteArray): HelloMessage =
            HelloMessage(publicKey, keyVersion, proof)

        fun served(message: HelloMessage, from: String): Boolean {
            val result = host.receiveFrame(from, counter.next(), Base64Url.encode(encodeMessage(message)))
            // "serve" means the HELLO was accepted, not refused.
            return result.handled && result.outputs.events.none { it is KeyRefused }
        }

        fun refused(message: HelloMessage, from: String): Boolean {
            val result = host.receiveFrame(from, counter.next(), Base64Url.encode(encodeMessage(message)))
            return result.outputs.events.any { it is KeyRefused && it.reasonCode == REFUSE_PRIVATE_ROOM }
        }

        // current key proof accepted
        assertTrue(
            served(
                hello(version, b64(proofs.str(memberId("alice"))), memberPublic("alice")),
                memberId("alice"),
            ),
        )
        // older version proof rejected
        assertTrue(
            refused(
                hello(olderCase.int("keyVersion"), b64(olderCase.str("expectedProof")), bobPublic),
                memberId("bob"),
            ),
        )
        // admitted returning member served: carol already passed a proof
        assertTrue(
            served(
                hello(version, b64(proofs.str(memberId("carol"))), memberPublic("carol")),
                memberId("carol"),
            ),
        )
        assertTrue(
            served(
                hello(0, ByteArray(KeyShareCrypto.PROOF_BYTES), memberPublic("carol")),
                memberId("carol"),
            ),
        )
        // kicked (not admitted) member refused
        assertTrue(
            refused(
                hello(0, ByteArray(KeyShareCrypto.PROOF_BYTES), memberPublic("dave")),
                memberId("dave"),
            ),
        )
        // version 0 with a valid current proof
        assertTrue(
            served(
                hello(0, b64(proofs.str(memberId("alice"))), memberPublic("alice")),
                memberId("alice"),
            ),
        )
    }

    private fun nameForId(id: String): String = when (id) {
        memberId("alice") -> "alice"
        memberId("bob") -> "bob"
        memberId("carol") -> "carol"
        memberId("dave") -> "dave"
        else -> "host"
    }

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
    private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int
    private fun JsonObject.bool(key: String): Boolean = getValue(key).jsonPrimitive.boolean
    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject
    private fun b64(text: String): ByteArray = Base64Url.decode(text) ?: error("bad base64url in vector")
    private fun hex(text: String): ByteArray = hexToBytes(text)
}
