package com.music.bitchord.data.listentogether.registry

import com.music.bitchord.data.listentogether.crypto.Base64Url
import java.net.URI
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Verifies a signed registry file exactly as docs/REGISTRY.md describes. */
object RegistryVerifier {
    enum class Reason(val wire: String) {
        FILE_TOO_LARGE("file-too-large"),
        INVALID_ENVELOPE("invalid-envelope"),
        UNKNOWN_KEY("unknown-key"),
        SIGNATURE_INVALID("signature-invalid"),
        INVALID_PAYLOAD("invalid-payload"),
        PAYLOAD_VERSION("payload-version"),
        EXPIRED("expired"),
        ISSUED_IN_FUTURE("issued-in-future"),
        SEQ_ROLLBACK("seq-rollback"),
        FETCH_FAILED("fetch-failed"),
    }

    const val MAX_FILE_BYTES = 256 * 1024
    const val STALE_GRACE_MS = 14L * 24L * 60L * 60L * 1000L
    const val MAX_FUTURE_ISSUE_MS = 24L * 60L * 60L * 1000L
    private const val MAX_SERVERS = 200
    private const val MAX_ACTIVE_PER_OPERATOR = 2
    private val ID_REGEX = Regex("^[a-z0-9-]{3,32}$")
    private val OPERATOR_REGEX = Regex("^[A-Za-z0-9-]{1,39}$")
    private val DNS_LABEL_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val FORBIDDEN_SUFFIXES = listOf(".local", ".internal", ".lan", ".home.arpa")

    fun verify(
        file: ByteArray,
        keys: List<TrustedKey>,
        nowMs: Long,
        lastAcceptedSeq: Long,
    ): VerifyResult {
        if (file.size >= MAX_FILE_BYTES) return rejected(Reason.FILE_TOO_LARGE)
        return try {
            verifySteps(file, keys, nowMs, lastAcceptedSeq)
        } catch (_: Throwable) {
            rejected(Reason.INVALID_ENVELOPE)
        }
    }

    private fun rejected(reason: Reason): VerifyResult = VerifyResult.Rejected(reason)

    private fun verifySteps(
        file: ByteArray,
        keys: List<TrustedKey>,
        nowMs: Long,
        lastAcceptedSeq: Long,
    ): VerifyResult {
        val envelope = runCatching {
            Json.parseToJsonElement(file.toString(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return rejected(Reason.INVALID_ENVELOPE)

        val keyId = envelope.stringField("keyId")?.takeIf { it.isNotEmpty() }
            ?: return rejected(Reason.INVALID_ENVELOPE)
        val payloadText = envelope.stringField("payload")?.takeIf { it.isNotEmpty() }
            ?: return rejected(Reason.INVALID_ENVELOPE)
        val sigText = envelope.stringField("sig")?.takeIf { it.isNotEmpty() }
            ?: return rejected(Reason.INVALID_ENVELOPE)

        val trusted = keys.firstOrNull { it.keyId == keyId }
            ?: return rejected(Reason.UNKNOWN_KEY)
        val payloadBytes = Base64Url.decode(payloadText) ?: return rejected(Reason.INVALID_ENVELOPE)
        val sigBytes = Base64Url.decode(sigText) ?: return rejected(Reason.INVALID_ENVELOPE)

        if (!verifySignature(payloadBytes, sigBytes, trusted.publicKey)) {
            return rejected(Reason.SIGNATURE_INVALID)
        }

        val payload = runCatching {
            Json.parseToJsonElement(payloadBytes.toString(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return rejected(Reason.INVALID_PAYLOAD)

        val version = payload.longField("v") ?: return rejected(Reason.INVALID_PAYLOAD)
        if (version != 1L) return rejected(Reason.PAYLOAD_VERSION)

        val expiresAtMs = payload.longField("expiresAtMs") ?: return rejected(Reason.INVALID_PAYLOAD)
        val stale = if (nowMs < expiresAtMs) {
            false
        } else {
            if (nowMs - expiresAtMs >= STALE_GRACE_MS) return rejected(Reason.EXPIRED)
            true
        }

        val issuedAtMs = payload.longField("issuedAtMs") ?: return rejected(Reason.INVALID_PAYLOAD)
        if (issuedAtMs > nowMs + MAX_FUTURE_ISSUE_MS) {
            return rejected(Reason.ISSUED_IN_FUTURE)
        }

        val seq = payload.longField("seq") ?: return rejected(Reason.INVALID_PAYLOAD)
        if (seq < lastAcceptedSeq) return rejected(Reason.SEQ_ROLLBACK)

        val array = payload["servers"] as? JsonArray ?: return rejected(Reason.INVALID_PAYLOAD)
        val accepted = mutableListOf<RegistryServer>()
        val seenIds = mutableSetOf<String>()
        val seenAddresses = mutableSetOf<String>()
        val activeByOperator = mutableMapOf<String, Int>()
        var skipped = 0

        for (element in array) {
            if (accepted.size >= MAX_SERVERS) {
                skipped++
                continue
            }
            val entry = parseEntry(element)
            if (entry == null) {
                skipped++
                continue
            }
            if (entry.id in seenIds || entry.address in seenAddresses) {
                skipped++
                continue
            }
            // At most 2 active community servers per operator. Official servers have no limit.
            if (entry.status == RegistryServerStatus.ACTIVE && entry.tier == RegistryTier.COMMUNITY) {
                val count = activeByOperator[entry.operator] ?: 0
                if (count >= MAX_ACTIVE_PER_OPERATOR) {
                    skipped++
                    continue
                }
                activeByOperator[entry.operator] = count + 1
            }
            seenIds += entry.id
            seenAddresses += entry.address
            accepted += entry
        }

        return VerifyResult.Valid(accepted, seq, stale, skipped)
    }

    private fun verifySignature(payload: ByteArray, signature: ByteArray, publicKeyBase64: String): Boolean {
        return try {
            val keyBytes = Base64.getDecoder().decode(publicKeyBase64)
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(key)
            verifier.update(payload)
            verifier.verify(signature)
        } catch (_: Exception) {
            false
        }
    }

    private fun parseEntry(element: Any?): RegistryServer? {
        val obj = element as? JsonObject ?: return null
        val id = obj.stringField("id") ?: return null
        if (!ID_REGEX.matches(id)) return null
        val label = obj.stringField("label") ?: return null
        if (label.isEmpty() || label.length > 40) return null
        val rawAddress = obj.stringField("address") ?: return null
        val address = normalizeAddress(rawAddress) ?: return null
        val region = obj.stringField("region") ?: return null
        if (region.isEmpty() || region.length > 24) return null
        val tier = when (obj.stringField("tier")) {
            "official" -> RegistryTier.OFFICIAL
            "community" -> RegistryTier.COMMUNITY
            else -> return null
        }
        val status = when (obj.stringField("status")) {
            "active" -> RegistryServerStatus.ACTIVE
            "inactive" -> RegistryServerStatus.INACTIVE
            else -> return null
        }
        val operator = obj.stringField("operator") ?: return null
        if (!OPERATOR_REGEX.matches(operator)) return null
        return RegistryServer(id, label, address, region, tier, status, operator)
    }

    /** Applies the registry address rules, which win over the looser user-list sanitiser. */
    internal fun normalizeAddress(raw: String): String? {
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawUserInfo != null || raw.contains('@')) return null
        if (uri.rawQuery != null || raw.contains('?') || uri.rawFragment != null || raw.contains('#')) return null

        val host = uri.host?.lowercase() ?: return null
        if (host.isEmpty() || host.length > 253) return null
        if (host == "localhost" || host.endsWith(".localhost")) return null
        if (FORBIDDEN_SUFFIXES.any { host.endsWith(it) }) return null
        if (host.contains(':') || host.startsWith('[') || host.endsWith(']')) return null
        val labels = host.split('.')
        if (labels.any { !DNS_LABEL_REGEX.matches(it) }) return null
        if (labels.all { label -> label.all { it.isDigit() } }) return null
        if (isIpv4Like(host)) return null

        val port = uri.port
        if (port != -1 && port !in 1..65535) return null
        val authority = raw.substringAfter("://").substringBefore('/')
        if (authority.endsWith(':')) return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val portPart = if (port != -1 && port != 443) ":$port" else ""
        val prefix = "https:" + "//"
        return "$prefix$host$portPart$path"
    }

    private fun JsonObject.stringField(name: String): String? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun JsonObject.longField(name: String): Long? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.content.toLongOrNull()
    }

    private fun isIpv4Like(host: String): Boolean =
        Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)
}
