package com.music.bitchord.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A custom title logo on disk, plus the hash that invalidates image caches when it changes. */
data class TitleLogo(
    val path: String,
    val hash: String,
    val animated: Boolean = false,
)

/** The only image formats a title logo may use. */
internal enum class LogoFormat(val extension: String) {
    PNG("png"),
    GIF("gif"),
}

internal const val MAX_LOGO_BYTES = 16 * 1024 * 1024
internal const val MAX_GIF_BYTES = 8 * 1024 * 1024
internal const val MAX_GIF_SIDE = 2048

private val PNG_SIGNATURE = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
)
private val GIF87A_SIGNATURE = "GIF87a".encodeToByteArray()
private val GIF89A_SIGNATURE = "GIF89a".encodeToByteArray()

/** Detects a PNG or GIF from its leading bytes; anything else is null. */
internal fun detectLogoFormat(bytes: ByteArray): LogoFormat? {
    if (bytes.size >= PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }) {
        return LogoFormat.PNG
    }
    if (bytes.size >= GIF87A_SIGNATURE.size &&
        (GIF87A_SIGNATURE.indices.all { bytes[it] == GIF87A_SIGNATURE[it] } ||
            GIF89A_SIGNATURE.indices.all { bytes[it] == GIF89A_SIGNATURE[it] })
    ) {
        return LogoFormat.GIF
    }
    return null
}

/** A file name legal on every target, derived from the collection key. */
internal fun titleLogoFileBase(key: String): String =
    key.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "collection" }.take(120)

internal fun titleLogoFileName(key: String, format: LogoFormat): String =
    "${titleLogoFileBase(key)}.${format.extension}"

/** Error text for a GIF over the byte cap, or null when it fits. */
internal fun gifSizeError(byteCount: Int): String? =
    if (byteCount > MAX_GIF_BYTES) "That GIF is too large (max 8 MB)." else null

/** Error text for either format over its byte cap, or null when it fits. */
internal fun logoSizeError(format: LogoFormat, byteCount: Int): String? = when (format) {
    LogoFormat.GIF -> gifSizeError(byteCount)
    LogoFormat.PNG -> if (byteCount > MAX_LOGO_BYTES) {
        "That image is too large. Choose a PNG smaller than 16 MB."
    } else {
        null
    }
}

/** Error text for invalid or oversized GIF bounds, or null when they fit. */
internal fun gifDimensionError(width: Int, height: Int): String? = when {
    width <= 0 || height <= 0 -> "Choose a PNG or GIF image."
    maxOf(width, height) > MAX_GIF_SIDE -> "That GIF is larger than 2048 px."
    else -> null
}

/** Parses the stored map, including old entries that have no `animated` flag. */
internal fun parseStoredTitleLogos(raw: String): Map<String, TitleLogo> {
    val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyMap()
    val map = LinkedHashMap<String, TitleLogo>()
    for ((key, element) in root) {
        val entry = element as? JsonObject ?: continue
        val path = entry["path"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: continue
        val hash = entry["hash"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: continue
        val animated = entry["animated"]?.jsonPrimitive?.booleanOrNull
            ?: path.endsWith(".gif", ignoreCase = true)
        map[key] = TitleLogo(path, hash, animated)
    }
    return map
}

/** Replaces the logo file for [key], keeping exactly one extension on disk. */
internal fun replaceLogoFile(
    directory: File,
    key: String,
    format: LogoFormat,
    bytes: ByteArray,
): TitleLogo {
    if (!directory.isDirectory && !directory.mkdirs()) {
        error("The title logo folder could not be created")
    }
    val target = File(directory, titleLogoFileName(key, format))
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
    val other = LogoFormat.entries.firstOrNull { it != format }
    if (other != null) {
        File(directory, titleLogoFileName(key, other)).delete()
    }
    return TitleLogo(target.absolutePath, sha256(target), format == LogoFormat.GIF)
}

/** Deletes both possible logo files for [key]. */
internal fun removeLogoFiles(directory: File, key: String) {
    for (format in LogoFormat.entries) {
        File(directory, titleLogoFileName(key, format)).delete()
    }
}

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

/**
 * The account's local overlay of album and playlist title logos.
 *
 * Separate from [PlaylistCoverStore] because the two are different pictures: a
 * cover is a square, centre-cropped and re-encoded; a title logo is the
 * release's wordmark, drawn with [androidx.compose.ui.layout.ContentScale.Fit]
 * over the header, and its transparent pixels are the point. So the PNG or GIF
 * is copied byte for byte instead of being cropped or re-encoded — decoding and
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
     * Copies the picked PNG or GIF into this collection's own file, preserving
     * it exactly as encoded so alpha stays intact.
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
        withContext(Dispatchers.IO) { removeLogoFiles(logoDirectory(), key) }
        _logos.value = _logos.value - key
        persist()
    }

    /** [sourceUriOrPath] read as PNG or GIF, checked, and written atomically. */
    private fun writeLogo(key: String, sourceUriOrPath: String): TitleLogo {
        val (bytes, format) = readCheckedBytes(sourceUriOrPath)
        return replaceLogoFile(logoDirectory(), key, format, bytes)
    }

    /** Reads the source with a cap that matches its detected format. */
    private fun readCheckedBytes(source: String): Pair<ByteArray, LogoFormat> {
        val uri = Uri.parse(source)
        val opened: InputStream = try {
            if (uri.scheme == "content" || uri.scheme == "file") {
                appContext.contentResolver.openInputStream(uri)
            } else {
                File(source).takeIf { it.isFile }?.inputStream()
            }
        } catch (security: SecurityException) {
            error("The selected image is not readable: ${security.message ?: "permission denied"}")
        } ?: error("The selected image is not readable")
        opened.use { input ->
            val header = ByteArray(8)
            var headerLen = 0
            while (headerLen < header.size) {
                val read = input.read(header, headerLen, header.size - headerLen)
                if (read <= 0) break
                headerLen += read
            }
            val format = detectLogoFormat(header.copyOf(headerLen))
                ?: error("Choose a PNG or GIF image.")
            val limit = if (format == LogoFormat.GIF) MAX_GIF_BYTES else MAX_LOGO_BYTES
            val output = ByteArrayOutputStream(minOf(limit, 64 * 1024))
            output.write(header, 0, headerLen)
            var total = headerLen
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                logoSizeError(format, total)?.let { error(it) }
                output.write(buffer, 0, read)
            }
            val bytes = output.toByteArray()
            if (format == LogoFormat.GIF) {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                gifDimensionError(options.outWidth, options.outHeight)?.let { error(it) }
            }
            return bytes to format
        }
    }

    private fun load() {
        val stored = prefs.getString(KEY_LOGOS, null) ?: return
        _logos.value = runCatching { parseStoredTitleLogos(stored) }.getOrDefault(emptyMap())
    }

    private fun persist() {
        val json = buildJsonObject {
            _logos.value.forEach { (key, logo) ->
                put(key, buildJsonObject {
                    put("path", logo.path)
                    put("hash", logo.hash)
                    put("animated", logo.animated)
                })
            }
        }
        prefs.edit().putString(KEY_LOGOS, json.toString()).apply()
    }

    private fun logoDirectory(): File = File(appContext.filesDir, DIRECTORY)
}
