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

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Test-only signing helpers. The private key comes from the test vector, which
 * is public on purpose and is never trusted by the app.
 */
internal object RegistryTestSigning {

    fun vector(): JsonObject {
        val stream = RegistryTestSigning::class.java.classLoader
            .getResourceAsStream("registry-test-vector.json")
            ?: error("registry-test-vector.json fixture is missing")
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        return Json.parseToJsonElement(text).jsonObject
    }

    fun vectorKeyId(root: JsonObject): String = root["keyId"]!!.jsonPrimitive.content

    fun vectorPublicKey(root: JsonObject): String = root["publicKey"]!!.jsonPrimitive.content

    fun vectorPrivateKey(root: JsonObject): String = root["privateKey"]!!.jsonPrimitive.content

    /** One server entry as the registry payload carries it. */
    fun server(
        id: String,
        tier: String = "official",
        status: String = "active",
        operator: String = "operator-$id",
        address: String = "https://$id.example",
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("label", "Label $id")
        put("address", address)
        put("region", "global")
        put("tier", tier)
        put("status", status)
        put("operator", operator)
    }

    fun payload(servers: List<JsonObject>, seq: Long = 1_796_083_200L): JsonObject = buildJsonObject {
        put("v", 1)
        put("seq", seq)
        put("issuedAtMs", 1_796_083_200_000L)
        put("expiresAtMs", 1_798_675_200_000L)
        put("servers", JsonArray(servers))
    }

    /** Signs [payload] with [privateKeyBase64] and wraps it in the envelope. */
    fun envelope(
        payload: JsonObject,
        privateKeyBase64: String,
        keyId: String,
    ): ByteArray {
        val payloadBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val keyBytes = Base64.getDecoder().decode(privateKeyBase64)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(key)
        signer.update(payloadBytes)
        val signature = signer.sign()
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val envelope = buildJsonObject {
            put("keyId", keyId)
            put("payload", encoder.encodeToString(payloadBytes))
            put("sig", encoder.encodeToString(signature))
        }
        return envelope.toString().toByteArray(Charsets.UTF_8)
    }
}
