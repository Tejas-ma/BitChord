package com.music.bitchord.data.listentogether.servers

import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.ServerUrlError
import com.music.bitchord.data.listentogether.ServerUrlValidationResult
import java.net.URI
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class ServerEntry(
    val id: String,
    val label: String,
    val address: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val source: ServerSource = ServerSource.USER,
    val tier: ServerTier = ServerTier.OFFICIAL,
) {
    /** User, builtin and official registry servers are trusted by default; community registry servers are not. */
    val trustedByDefault: Boolean
        get() = source != ServerSource.REGISTRY || tier == ServerTier.OFFICIAL

    override fun toString(): String = label

    companion object {
        const val MY_SERVER_LABEL = "My server"

        fun create(
            label: String,
            address: String,
            enabled: Boolean = true,
            builtIn: Boolean = false,
            source: ServerSource = if (builtIn) ServerSource.BUILTIN else ServerSource.USER,
            tier: ServerTier = ServerTier.OFFICIAL,
        ): ServerEntry = ServerEntry(newId(), label, address, enabled, builtIn, source, tier)

        /** A random 8-character lowercase hex id. */
        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(8)
    }
}

sealed interface ServerAddressResult {
    data class Valid(val address: String) : ServerAddressResult
    data class Invalid(val reason: String) : ServerAddressResult
}

object ServerAddress {
    /**
     * Applies the existing listen-together server URL sanitising, then the list rules:
     * no cleartext unless allowed, no userinfo/query/fragment, lowercase host, no default port.
     */
    fun normalize(raw: String, allowCleartext: Boolean = false): ServerAddressResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ServerAddressResult.Invalid("Address is empty")

        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val authority = candidate.substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (authority.contains('@')) return ServerAddressResult.Invalid("Userinfo is not allowed")

        val validated = when (val result = ListenTogether.parseAndNormalizeServerUrl(trimmed)) {
            is ServerUrlValidationResult.Valid -> result.normalizedUrl
            is ServerUrlValidationResult.Invalid -> return ServerAddressResult.Invalid(reasonFor(result.error))
        }
        if (validated.isBlank()) return ServerAddressResult.Invalid("Invalid host")

        val scheme = validated.substringBefore("://").lowercase()
        if (scheme == "http" && !allowCleartext) {
            return ServerAddressResult.Invalid("Cleartext HTTP is not allowed")
        }
        if (scheme != "http" && scheme != "https") {
            return ServerAddressResult.Invalid("Invalid scheme")
        }

        val uri = runCatching { URI(validated) }.getOrNull()
            ?: return ServerAddressResult.Invalid("Invalid server address")
        if (uri.rawUserInfo != null) return ServerAddressResult.Invalid("Userinfo is not allowed")
        if (!uri.rawQuery.isNullOrEmpty() || validated.contains('?')) {
            return ServerAddressResult.Invalid("Query is not allowed")
        }
        if (!uri.rawFragment.isNullOrEmpty() || validated.contains('#')) {
            return ServerAddressResult.Invalid("Fragment is not allowed")
        }

        val port = uri.port
        val defaultPort = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        val cleaned = if (!defaultPort) validated else {
            val prefixEnd = validated.indexOf("://") + 3
            val authorityEnd = validated.indexOf('/', prefixEnd).let { if (it < 0) validated.length else it }
            val hostAuthority = validated.substring(prefixEnd, authorityEnd)
            val withoutPort = hostAuthority.substringBeforeLast(':')
            validated.replaceRange(prefixEnd, authorityEnd, withoutPort)
        }
        return ServerAddressResult.Valid(cleaned)
    }

    private fun reasonFor(error: ServerUrlError): String = when (error) {
        ServerUrlError.Whitespace -> "Address contains whitespace"
        ServerUrlError.InvalidScheme -> "Invalid scheme"
        ServerUrlError.InvalidHost -> "Invalid host"
        ServerUrlError.InvalidPort -> "Invalid port"
        ServerUrlError.InvalidPath -> "Invalid path"
        ServerUrlError.HasPath -> "Path is not allowed"
        ServerUrlError.HasQuery -> "Query is not allowed"
        ServerUrlError.HasFragment -> "Fragment is not allowed"
        ServerUrlError.Malformed -> "Malformed address"
    }
}
