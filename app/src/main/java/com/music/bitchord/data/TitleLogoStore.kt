package com.music.bitchord.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A custom title logo on disk, plus the hash that invalidates image caches when it changes. */
data class TitleLogo(
    val path: String,
    val hash: String,
)

/**
 * The account's local overlay of album and playlist title logos.
 *
 * Separate from [PlaylistCoverStore] because the two are different pictures: a
 * cover is a square, centre-cropped and re-encoded; a title logo is the
 * release's wordmark, drawn with [androidx.compose.ui.layout.ContentScale.Fit]
 * over the header, and its transparent pixels are the point. So the PNG is
 * copied byte for byte instead of being cropped or re-encoded — decoding and
 * re-encoding would risk flattening the alpha channel the whole feature exists
 * for.
 *
 * Keys match [PlaylistCoverStore]'s normalisation (a local playlist's page id
 * and its model id are the same collection), and albums, playlists and local
 * albums all share this one registry: their ids never collide.
 */
object TitleLogoStore {
    private const val PREF_NAME = "bitchord_title_logos"
    private const val KEY_LOGOS = "logos_json"
    private const val DIRECTORY = "title_logos"

    /** The largest PNG this store will copy, checked while streaming. */
    private const val MAX_LOGO_BYTES = 16 * 1024 * 1024

    /** The eight bytes every PNG starts with; anything else is refused. */
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    private val _logos = MutableStateFlow<Map<String, TitleLogo>>(emptyMap())
    val logos = _logos.asStateFlow()

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        load()
    }

    /** The same key a playlist's page and its model id share. */
    fun keyFor(collectionId: String): String =
        collectionId.trim().removePrefix("local:playlist:").removePrefix("VL")

    /** This collection's logo, or null when it has none or its file is gone. */
    fun logoFor(collectionId: String?): TitleLogo? {
        val raw = collectionId?.takeIf(String::isNotBlank) ?: return null
        val key = keyFor(raw)
        val logo = _logos.value[key] ?: raw.trim().takeIf { it != key }?.let { _logos.value[it] }
        return logo?.takeIf { File(it.path).isFile }
    }

    /**
     * Copies the picked PNG into this collection's own file, preserving it
     * exactly as encoded so alpha stays intact.
     *
     * Android hands the picker's result back as a `content://` URI, so the
     * bytes are read now rather than relying on a permission that does not
     * outlive the activity result.
     */
    suspend fun setLogo(collectionId: String, sourceUriOrPath: String): Result<TitleLogo> = runCatching {
        require(this::appContext.isInitialized) { "TitleLogoStore has not been initialised" }
        val key = keyFor(collectionId)
        require(key.isNotBlank()) { "A collection id is required" }
        val logo = withContext(Dispatchers.IO) { writeLogo(key, sourceUriOrPath) }
        _logos.value = _logos.value + (key to logo)
        persist()
        logo
    }

    suspend fun removeLogo(collectionId: String): Result<Unit> = runCatching {
        val key = keyFor(collectionId)
        require(key.isNotBlank()) { "A collection id is required" }
        withContext(Dispatchers.IO) { logoFile(key).delete() }
        _logos.value = _logos.value - key
        persist()
    }

    /** [sourceUriOrPath] read as a PNG, checked, and written atomically. */
    private fun writeLogo(key: String, sourceUriOrPath: String): TitleLogo {
        val bytes = readBytes(sourceUriOrPath)
        require(bytes.size > PNG_SIGNATURE.size) { "The selected file is empty" }
        require(PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }) {
            "The selected file is not a PNG image"
        }
        val directory = logoDirectory()
        if (!directory.isDirectory && !directory.mkdirs()) {
            error("The title logo folder could not be created")
        }
        val target = File(directory, fileName(key))
        val temporary = File(directory, "${target.name}.tmp")
        try {
            temporary.writeBytes(bytes)
            if (target.exists() && !target.delete()) {
                error("The existing title logo could not be replaced")
            }
            check(temporary.renameTo(target)) { "The title logo could not be saved" }
        } finally {
            temporary.delete()
        }
        return TitleLogo(target.absolutePath, sha256(target))
    }

    /**
     * The picked PNG, copied in bounded chunks rather than read whole.
     *
     * A gallery or a file manager will happily hand over a 60 MB PNG; reading it
     * with `readBytes()` allocated all of that at once and could take the process
     * down before the size check the callers show ever ran. The cap is generous
     * for a wordmark (which is drawn a few hundred dp wide) and keeps the copy
     * from becoming the crash it is meant to prevent. No bitmap is created here:
     * the bytes are stored exactly as encoded so the alpha channel survives.
     */
    private fun readBytes(source: String): ByteArray {
        val uri = Uri.parse(source)
        val stream: InputStream? = try {
            if (uri.scheme == "content" || uri.scheme == "file") {
                appContext.contentResolver.openInputStream(uri)
            } else {
                File(source).takeIf { it.isFile }?.inputStream()
            }
        } catch (security: SecurityException) {
            error("The selected image is not readable: ${security.message ?: "permission denied"}")
        }
        val input = stream ?: error("The selected image could not be opened")
        return input.use { opened ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = opened.read(buffer)
                if (read <= 0) break
                total += read
                require(total <= MAX_LOGO_BYTES) {
                    "That image is too large. Choose a PNG smaller than 16 MB."
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun load() {
        val stored = prefs.getString(KEY_LOGOS, null) ?: return
        runCatching {
            val json = JSONObject(stored)
            val map = LinkedHashMap<String, TitleLogo>()
            json.keys().forEach { key ->
                val entry = json.optJSONObject(key) ?: return@forEach
                val path = entry.optString("path").takeIf(String::isNotBlank) ?: return@forEach
                val hash = entry.optString("hash").takeIf(String::isNotBlank) ?: return@forEach
                map[key] = TitleLogo(path, hash)
            }
            _logos.value = map
        }.onFailure { _logos.value = emptyMap() }
    }

    private fun persist() {
        val json = JSONObject()
        _logos.value.forEach { (key, logo) ->
            json.put(key, JSONObject().put("path", logo.path).put("hash", logo.hash))
        }
        prefs.edit().putString(KEY_LOGOS, json.toString()).apply()
    }

    private fun logoDirectory(): File = File(appContext.filesDir, DIRECTORY)

    /** A file name legal on every target, derived from the collection key. */
    private fun fileName(key: String): String =
        key.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "collection" }.take(120) + ".png"

    private fun logoFile(key: String): File = File(logoDirectory(), fileName(key))

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }
}
