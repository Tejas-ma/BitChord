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

/**
 * Owner-approved public registry location and signing key.
 *
 * These are public values, not secrets. There is no private key here, and
 * there must never be one: this file ships in the app.
 */
object RegistryDefaults {
    const val REGISTRY_URL =
        "https://raw.githubusercontent.com/yubnrl1234-commits/Listen-hub-/registry-data/servers.signed.json"
    const val KEY_ID = "k1"
    const val PUBLIC_KEY_BASE64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE3hEDkxyAXm+2Bfnut5nMhzwVWgON8A392Df8IiFYmsZ8lj/AKeLj8JWaxH57wdRiQBtWQMxbHgLwDSnAKJJ0FA=="

    /** The registry config, or null when the URL is blank or there is no key. */
    fun config(
        url: String = REGISTRY_URL,
        keyId: String = KEY_ID,
        publicKey: String = PUBLIC_KEY_BASE64,
    ): RegistryConfig? {
        val cleanUrl = url.trim()
        val cleanKeyId = keyId.trim()
        val cleanKey = publicKey.trim()
        if (cleanUrl.isEmpty() || cleanKeyId.isEmpty() || cleanKey.isEmpty()) return null
        return RegistryConfig(cleanUrl, listOf(TrustedKey(cleanKeyId, cleanKey)))
    }
}
