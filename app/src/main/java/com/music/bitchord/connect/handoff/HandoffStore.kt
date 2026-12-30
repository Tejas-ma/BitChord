package com.music.bitchord.connect.handoff

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.connect.ConnectStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A phone or computer this device trusts for handoff. */
@Serializable
data class TrustedDevice(
    val id: String,
    val name: String,
    /** Hex of the pairing key. Stored only in the encrypted store. */
    val secret: String,
    val kind: String = "phone",
    val pairedAt: Long = 0L,
)

/** Nearby Devices' identity and pairings. */
internal class HandoffStore private constructor(
    private val plain: SharedPreferences,
    private val secure: SharedPreferences,
) {
    val deviceId: String =
        plain.getString(KEY_ID, null) ?: java.util.UUID.randomUUID().toString().also { plain.edit().putString(KEY_ID, it).apply() }

    var enabled: Boolean
        get() = plain.getBoolean(KEY_ENABLED, true)
        set(value) = plain.edit().putBoolean(KEY_ENABLED, value).apply()

    var customName: String?
        get() = plain.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) = plain.edit().putString(KEY_NAME, value?.trim()?.take(60)?.takeIf { it.isNotEmpty() }).apply()

    fun paired(): List<TrustedDevice> =
        secure.getString(KEY_PAIRED, null)
            ?.let { runCatching { HandoffJson.decodeFromString(ListSerializer(TrustedDevice.serializer()), it) }.getOrNull() }
            .orEmpty()

    fun secretFor(id: String): String? = paired().firstOrNull { it.id == id }?.secret

    /** Returns false when the encrypted store refuses the write. */
    fun remember(device: TrustedDevice): Boolean {
        val out = listOf(device) + paired().filterNot { it.id == device.id }
        return secure.edit()
            .putString(KEY_PAIRED, HandoffJson.encodeToString(ListSerializer(TrustedDevice.serializer()), out))
            .commit()
    }

    fun forget(id: String) {
        secure.edit()
            .putString(KEY_PAIRED, HandoffJson.encodeToString(ListSerializer(TrustedDevice.serializer()), paired().filterNot { it.id == id }))
            .commit()
    }

    companion object {
        private const val PLAIN = "bitchord_nearby"
        private const val SECURE = "bitchord_nearby_secure"
        private const val KEY_ID = "device_id"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_NAME = "name"
        private const val KEY_PAIRED = "paired"

        fun open(context: Context): HandoffStore? {
            val secure = EncryptedPrefs.openSecure(context, SECURE) ?: return null
            return HandoffStore(context.getSharedPreferences(PLAIN, Context.MODE_PRIVATE), secure)
        }

        fun systemName(context: Context): String = ConnectStore.systemName(context)
    }
}

private val HandoffJson = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
