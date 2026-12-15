/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.crypto

/**
 * Fixed vector from listen-hub docs/e2ee-test-vector.json at commit
 * 9c5bbbad83fb0a9af4433e116e7a5619d2d5634a.
 */
object ChatVectorFixture {
    const val KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    const val PARTY_CODE = "ABC123"
    const val MEMBER_ID = "m_01HZY4M8Q9Z8V0R7S5T2W3X4Y5"
    const val PLAINTEXT = "Hello, party! 👋"
    const val NONCE = "oKGio6Slpqeoqaqr"
    const val CT = "rn0QQSrnIs8DF_OqJlowQeEn9sWz5HoiAHcnOg4hhOGjtw"
    const val PLAINTEXT_BYTES = 18
    const val CIPHERTEXT_BYTES = 34
}
