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
import java.net.URLEncoder

/** The shareable web link and the in-app link for one party. */
data class InviteLinks(
    val webLink: String,
    val appLink: String,
) {
    /** Prints no link and no key. */
    override fun toString(): String = "InviteLinks(redacted)"
}

/** Builds invite links that round-trip through [InviteKeyParser]. */
object InviteLinkBuilder {

    fun build(
        code: String,
        serverBase: String?,
        key: RoomKey?,
        publicInviteBase: String,
    ): InviteLinks {
        val base = publicInviteBase.trimEnd('/')
        val encodedServer = serverBase?.let { encode(it) }
        val encodedKey = key?.toBase64Url()

        val web = buildString {
            append(base).append('/').append(code)
            if (encodedServer != null) append("?server=").append(encodedServer)
            if (encodedKey != null) append("#k=").append(encodedKey)
        }

        val app = buildString {
            append("bitchord://party/").append(code)
            if (encodedServer != null) {
                append("?server=").append(encodedServer)
                if (encodedKey != null) append("&k=").append(encodedKey)
            } else if (encodedKey != null) {
                append("?k=").append(encodedKey)
            }
        }

        return InviteLinks(webLink = web, appLink = app)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
