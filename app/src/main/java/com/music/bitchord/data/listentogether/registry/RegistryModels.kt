package com.music.bitchord.data.listentogether.registry

enum class RegistryTier { OFFICIAL, COMMUNITY }

enum class RegistryServerStatus { ACTIVE, INACTIVE }

/** One server from a verified registry payload. [toString] prints only the label. */
data class RegistryServer(
    val id: String,
    val label: String,
    val address: String,
    val region: String,
    val tier: RegistryTier,
    val status: RegistryServerStatus,
    val operator: String,
) {
    override fun toString(): String = label
}

/** A trusted signing key: key id and standard-base64 SubjectPublicKeyInfo DER. */
data class TrustedKey(val keyId: String, val publicKey: String)

/** Owner-supplied registry location and keys. There is no built-in default. */
data class RegistryConfig(
    val url: String,
    val keys: List<TrustedKey>,
)

sealed interface VerifyResult {
    data class Valid(
        val servers: List<RegistryServer>,
        val seq: Long,
        val stale: Boolean,
        val skippedCount: Int,
    ) : VerifyResult

    data class Rejected(val reason: RegistryVerifier.Reason) : VerifyResult
}

sealed interface RegistryStatus {
    data object Off : RegistryStatus
    data class Ok(val seq: Long, val stale: Boolean) : RegistryStatus
    data class Failed(val reason: RegistryVerifier.Reason) : RegistryStatus
}

interface RegistryCacheStore {
    fun loadFile(): ByteArray?
    fun saveFile(bytes: ByteArray)
    fun loadSeq(): Long
    fun saveSeq(seq: Long)
}

class InMemoryRegistryCacheStore(
    initialFile: ByteArray? = null,
    initialSeq: Long = 0L,
) : RegistryCacheStore {
    private var file: ByteArray? = initialFile
    private var seq: Long = initialSeq

    override fun loadFile(): ByteArray? = file?.copyOf()
    override fun saveFile(bytes: ByteArray) { file = bytes.copyOf() }
    override fun loadSeq(): Long = seq
    override fun saveSeq(seq: Long) { this.seq = seq }
}

data class RegistryClientOptions(
    val refreshIntervalMs: Long = REFRESH_INTERVAL_MS,
    val maxFileBytes: Int = RegistryVerifier.MAX_FILE_BYTES,
) {
    companion object {
        const val REFRESH_INTERVAL_MS = 3_600_000L
    }
}
