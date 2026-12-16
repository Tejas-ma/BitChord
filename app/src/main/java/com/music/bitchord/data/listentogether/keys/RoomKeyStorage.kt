/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.keys

import com.music.bitchord.data.listentogether.crypto.Base64Url
import com.music.bitchord.data.listentogether.crypto.RoomKey
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** Persistent storage for party room keys, keyed by a hash of server and code. */
interface RoomKeyStorage {
    fun put(server: String, code: String, key: RoomKey, nowMs: Long)
    fun get(server: String, code: String, nowMs: Long): RoomKey?
    fun remove(server: String, code: String)
    fun purgeExpired(nowMs: Long)
    fun clear()
}

internal object RoomKeyFormat {
    const val MAX_ENTRIES = 16
    const val TTL_MS = 24L * 60 * 60 * 1000

    data class Entry(val key: RoomKey, val createdAt: Long) {
        override fun toString(): String = "Entry(redacted)"
    }

    fun normalizeServer(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed.trimEnd('/')
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return trimmed.trimEnd('/')
        val host = uri.host?.lowercase(Locale.ROOT) ?: return trimmed.trimEnd('/')
        val defaultPort = (scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443)
        val port = if (uri.port == -1 || defaultPort) "" else ":${uri.port}"
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return "$scheme://$host$port$path"
    }

    fun normalizeCode(raw: String): String = raw.trim().uppercase(Locale.ROOT)

    fun entryName(server: String, code: String): String {
        val input = normalizeServer(server) + "|" + normalizeCode(code)
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return Base64Url.encode(digest)
    }

    fun encode(key: RoomKey, nowMs: Long): String = key.toBase64Url() + "|" + nowMs

    fun decode(value: String?): Entry? {
        if (value == null) return null
        val separator = value.lastIndexOf('|')
        if (separator <= 0) return null
        val key = RoomKey.fromBase64Url(value.substring(0, separator)) ?: return null
        val createdAt = value.substring(separator + 1).toLongOrNull() ?: return null
        return Entry(key, createdAt)
    }

    fun isExpired(createdAt: Long, nowMs: Long): Boolean = nowMs - createdAt > TTL_MS

    fun expiredNames(all: Map<String, *>, nowMs: Long): List<String> =
        all.mapNotNull { (name, value) ->
            val entry = decode(value as? String)
            if (entry != null && isExpired(entry.createdAt, nowMs)) name else null
        }

    fun oldestNames(all: Map<String, *>, count: Int): List<String> {
        if (count <= 0) return emptyList()
        return all.mapNotNull { (name, value) ->
            decode(value as? String)?.let { name to it.createdAt }
        }.sortedBy { it.second }.take(count).map { it.first }
    }
}
