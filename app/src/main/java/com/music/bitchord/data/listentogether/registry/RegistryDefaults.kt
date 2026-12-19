package com.music.bitchord.data.listentogether.registry

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Owner-approved public registry location and signing key. No private key lives here. */
object RegistryDefaults {
    private const val URL =
        "https://raw.githubusercontent.com/yubnrl1234-commits/Listen-hub-/registry-data/servers.signed.json"
    private const val KEY_ID = "k1"
    private const val PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAJeEu6DXoYgSAytkhabJv0d/IGwOnUAB7/xWubivCP+cpKoc5IBD1QMxX9/w7xc9obRMHWCwC2wE5aZ2+rYajw=="

    fun config(): RegistryConfig? = config(URL, KEY_ID, PUBLIC_KEY)

    fun config(url: String, keyId: String, publicKey: String): RegistryConfig? {
        if (url.isBlank() || keyId.isBlank() || !isValidPublicKey(publicKey)) return null
        return RegistryConfig(url, listOf(TrustedKey(keyId, publicKey)))
    }

    /** Strict standard base64, 91-byte SubjectPublicKeyInfo DER, and a P-256 EC public key. */
    private fun isValidPublicKey(publicKeyBase64: String): Boolean = try {
        val bytes = Base64.getDecoder().decode(publicKeyBase64)
        if (bytes.size != 91) return false
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
        true
    } catch (_: Exception) {
        false
    }
}
