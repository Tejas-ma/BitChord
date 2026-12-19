/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.invite

import com.music.bitchord.data.listentogether.crypto.RoomKey
import java.net.URI
import java.util.Locale

/**
 * Reads the room key from an invite link. Pure JVM: no Android APIs.
 *
 * Supported shapes:
 * 1. bitchord://party/<CODE>?server=...&k=<KEY> and/or #k=<KEY>
 * 2. https://<any host>/invite/<CODE>?server=..#k=<KEY>
 *
 * For an https link the key is read from the fragment only. A "k" in the query
 * never reaches the server and is reported as [InviteKeyResult.Invalid.Reason.KeyInQuery].
 */
object InviteKeyParser {

    private const val CODE_LENGTH = 6
    private const val KEY_PARAM = "k"

    private val CUSTOM_PATH = Regex("""^/([A-Za-z0-9]{$CODE_LENGTH})$""")
    private val HTTPS_PATH = Regex("""^/invite/([A-Za-z0-9]{$CODE_LENGTH})$""")

    private data class Shape(
        val code: String,
        val customScheme: Boolean,
        val rawQuery: String?,
        val rawFragment: String?,
    )

    /** Parses [link] and returns the key result. Never throws. */
    fun parse(link: String): InviteKeyResult {
        val shape = runCatching { parseShape(link) }.getOrNull() ?: return InviteKeyResult.Absent
        return runCatching { readKey(shape) }
            .getOrElse { InviteKeyResult.Absent }
    }

    /** Returns the normalized party code of a valid invite shape, for tests. */
    fun parseCode(link: String): String? =
        runCatching { parseShape(link)?.code }.getOrNull()

    private fun readKey(shape: Shape): InviteKeyResult {
        val queryKeys = extractAll(shape.rawQuery, KEY_PARAM)
        val fragmentKeys = extractAll(shape.rawFragment, KEY_PARAM)

        if (shape.customScheme) {
            val all = queryKeys + fragmentKeys
            if (all.isEmpty()) return InviteKeyResult.Absent
            return decodeSingle(all)
        }

        if (fragmentKeys.isNotEmpty()) {
            // The query is ignored when a fragment key exists.
            return decodeSingle(fragmentKeys)
        }
        if (queryKeys.isNotEmpty()) {
            return InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.KeyInQuery)
        }
        return InviteKeyResult.Absent
    }

    private fun decodeSingle(values: List<String>): InviteKeyResult {
        val distinct = values.distinct()
        if (distinct.size > 1) {
            return InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.Conflict)
        }
        val text = distinct.first()
        if (text.isEmpty()) {
            return InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.BadKey)
        }
        val key = RoomKey.fromBase64Url(text)
            ?: return InviteKeyResult.Invalid(InviteKeyResult.Invalid.Reason.BadKey)
        return InviteKeyResult.Found(key)
    }

    private fun parseShape(link: String): Shape? {
        if (link.isBlank()) return null
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host.isBlank()) return null
        val path = uri.rawPath ?: return null

        if (scheme == "bitchord" && host == "party") {
            val match = CUSTOM_PATH.matchEntire(path) ?: return null
            return Shape(
                code = match.groupValues[1].uppercase(Locale.ROOT),
                customScheme = true,
                rawQuery = uri.rawQuery,
                rawFragment = uri.rawFragment,
            )
        }

        if (scheme == "https") {
            val match = HTTPS_PATH.matchEntire(path) ?: return null
            return Shape(
                code = match.groupValues[1].uppercase(Locale.ROOT),
                customScheme = false,
                rawQuery = uri.rawQuery,
                rawFragment = uri.rawFragment,
            )
        }

        return null
    }

    private fun extractAll(raw: String?, name: String): List<String> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split('&').mapNotNull { part ->
            if (part.isEmpty()) return@mapNotNull null
            val separator = part.indexOf('=')
            val key = if (separator >= 0) part.substring(0, separator) else part
            if (!key.equals(name, ignoreCase = true)) return@mapNotNull null
            if (separator >= 0) part.substring(separator + 1) else ""
        }
    }
}
