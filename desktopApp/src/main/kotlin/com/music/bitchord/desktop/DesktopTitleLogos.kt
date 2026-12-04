package com.music.bitchord.desktop

import androidx.compose.runtime.mutableStateMapOf
import java.awt.FileDialog
import java.awt.Frame
import java.io.FilenameFilter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import javax.swing.JOptionPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A custom album or playlist title logo on disk, plus the hash that invalidates its artwork cache entry. */
data class DesktopTitleLogo(
    val path: String,
    val hash: String,
)

/**
 * Desktop's local title-logo overlay for albums and playlists.
 *
 * Kept apart from [DesktopPlaylistCovers] because a logo is not a cover: it is
 * the release's wordmark, drawn with `ContentScale.Fit` over the header, and
 * its transparent pixels are the whole point. The PNG is therefore copied
 * byte for byte — never cropped, scaled, or re-encoded — so alpha survives.
 *
 * Album, playlist and local album ids all key the same map, exactly as on the
 * phone, and the collection page looks a logo up by its own browse id.
 */
object DesktopTitleLogos {
    private const val KEY_LOGOS = "title_logos"
    private const val DELIMITER = "#"
    private const val MAX_FILE_NAME_LENGTH = 120

    /** The eight bytes every PNG starts with; anything else is refused. */
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private val persistence = DesktopPersistence()
    private val _logos = mutableStateMapOf<String, DesktopTitleLogo>()
    @Volatile
    private var loaded = false

    init {
        ensureLoaded()
    }

    /** Read by Compose, so setting or removing a logo redraws the header. */
    val logos: Map<String, DesktopTitleLogo>
        get() {
            ensureLoaded()
            return _logos
        }

    /** The same normalisation [DesktopPlaylistCovers] uses for playlist ids. */
    fun keyFor(collectionId: String): String =
        collectionId.trim().removePrefix("local:playlist:").removePrefix("VL")

    /** The file a logo lives in, as a `file:` URL the artwork loader can read. */
    fun fileUrlFor(path: Path): String = path.toAbsolutePath().toUri().toString()

    /** The logo of [browseId] as a `file:` URL, or null when it has none. */
    fun logoUrlFor(browseId: String?): String? =
        logoFor(browseId)?.let { logo -> runCatching { fileUrlFor(Path.of(logo.path)) }.getOrNull() }

    fun logoFor(collectionId: String?): DesktopTitleLogo? {
        val raw = collectionId?.takeIf(String::isNotBlank) ?: return null
        ensureLoaded()
        val key = keyFor(raw)
        val logo = _logos[key] ?: raw.trim().takeIf { it != key }?.let { _logos[it] }
        return logo?.takeIf { Files.isRegularFile(Path.of(it.path)) }
    }

    /**
     * Copies [source] into this collection's logo file, preserving the PNG
     * exactly so transparency is untouched.
     */
    suspend fun setLogo(collectionId: String, source: Path): Result<DesktopTitleLogo> {
        ensureLoaded()
        val key = keyFor(collectionId)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                require(key.isNotBlank()) { "A collection id is required" }
                require(Files.isRegularFile(source)) { "The selected image no longer exists" }
                val bytes = Files.readAllBytes(source)
                require(bytes.size > PNG_SIGNATURE.size) { "The selected file is empty" }
                require(PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }) {
                    "The selected file is not a PNG image"
                }
                val directory = logoDirectory()
                Files.createDirectories(directory)
                val target = directory.resolve(logoFileName(key))
                val temporary = directory.resolve("${target.fileName}.tmp")
                try {
                    Files.write(temporary, bytes)
                    runCatching {
                        Files.move(
                            temporary,
                            target,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    }.getOrElse {
                        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(temporary)
                }
                DesktopTitleLogo(target.toAbsolutePath().toString(), sha256(target))
            }
        }
        result.onSuccess { logo ->
            _logos[key] = logo
            persist()
        }
        return result
    }

    suspend fun removeLogo(collectionId: String): Result<Unit> {
        ensureLoaded()
        val key = keyFor(collectionId)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                Files.deleteIfExists(logoDirectory().resolve(logoFileName(key)))
                Unit
            }
        }
        result.onSuccess {
            _logos.remove(key)
            persist()
        }
        return result
    }

    /** A native file chooser filtered to PNG, the only format this store accepts. */
    fun chooseLogoFile(): Path? {
        val dialog = FileDialog(null as Frame?, "Choose PNG title logo", FileDialog.LOAD)
        dialog.filenameFilter = FilenameFilter { _, name -> name.substringAfterLast('.', "").equals("png", true) }
        dialog.isMultipleMode = false
        dialog.isVisible = true
        val file = dialog.file ?: return null
        val directory = dialog.directory ?: return null
        val chosen = Path.of(directory, file)
        // The native filter is advisory on Windows; check again and say what is
        // accepted instead of failing later with a decode error.
        val extension = chosen.fileName?.toString()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (extension != "png") {
            JOptionPane.showMessageDialog(
                null,
                "BitChord needs a transparent PNG for a title logo.",
                "Unsupported image",
                JOptionPane.WARNING_MESSAGE,
            )
            return null
        }
        return chosen
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            persistence.string(KEY_LOGOS, "").lineSequence().forEach { line ->
                val fields = line.split(DELIMITER)
                if (fields.size != 3) return@forEach
                val key = decode(fields[0]).ifBlank { return@forEach }
                val path = decode(fields[1]).ifBlank { return@forEach }
                val hash = fields[2].ifBlank { return@forEach }
                _logos[key] = DesktopTitleLogo(path, hash)
            }
        }
    }

    private fun persist() {
        val value = _logos.entries.joinToString("\n") { (key, logo) ->
            listOf(encode(key), encode(logo.path), logo.hash).joinToString(DELIMITER)
        }
        persistence.saveString(KEY_LOGOS, value)
    }

    private fun logoDirectory(): Path =
        DesktopDirectories.ensure(DesktopDirectories.data).resolve("title_logos")

    /** A file name legal on every target — Windows included. */
    internal fun logoFileNameFor(key: String): String = logoFileName(key)

    private fun logoFileName(key: String): String {
        val cleaned = key.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimEnd('.', ' ')
            .ifBlank { "collection" }
            .take(MAX_FILE_NAME_LENGTH)
        return "$cleaned.png"
    }

    private fun sha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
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

    private fun encode(value: String): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decode(value: String): String =
        runCatching {
            String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
        }.getOrDefault("")
}
