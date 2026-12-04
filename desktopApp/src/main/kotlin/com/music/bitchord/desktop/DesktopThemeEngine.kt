package com.music.bitchord.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.awt.FileDialog
import java.awt.Frame
import java.io.FilenameFilter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * The active look and every look this install knows about.
 *
 * Three sources feed one catalogue: the built-in [BitLookThemes.preloaded] list, the
 * `.bitlook` files under the themes folder's `imported/`, and the copies of
 * `Tejas-ma/BitChordPC--Themes` under `github/`. The two folders live beside the rest of
 * the app's data (see [DesktopDirectories]) — `%APPDATA%\bitchord\themes` on Windows,
 * `~/Library/Application Support/bitchord/themes` on macOS and
 * `~/.local/share/bitchord/themes` on Linux (or `$XDG_DATA_HOME`).
 *
 * [active] is the single source of truth for the shell. Its value is also mirrored into a
 * Compose snapshot read by the palette accessors in `DesktopApp.kt`, which is how every
 * existing surface picks the new colours up without being rewritten to take a parameter.
 */
internal object DesktopThemeEngine {

    private const val KEY_ACTIVE_THEME = "bitlook_theme_id"

    private const val GITHUB_OWNER = "Tejas-ma"
    private const val GITHUB_REPO = "BitChordPC--Themes"
    private const val GITHUB_BRANCH = "main"
    private const val RAW_BASE =
        "https://raw.githubusercontent.com/$GITHUB_OWNER/$GITHUB_REPO/$GITHUB_BRANCH/"

    private val persistence = DesktopPersistence()

    private val _active = MutableStateFlow(BitLookThemes.default)
    val active: StateFlow<BitLookTheme> = _active.asStateFlow()

    /** Snapshot-backed mirror so plain colour accessors recompose when the look changes. */
    private var current by mutableStateOf(BitLookThemes.default)

    private val _catalogue = MutableStateFlow(BitLookThemes.preloaded)
    val catalogue: StateFlow<List<BitLookTheme>> = _catalogue.asStateFlow()

    /** A sentence for the gallery: what the last sync or import did. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    /** Newest modified time in `imported/`, so an edited file is noticed and re-read. */
    private var importedStamp: Long = -1L

    init {
        runCatching { ensureDirectories() }
        runCatching { refreshCatalogue() }
        val savedId = persistence.string(KEY_ACTIVE_THEME, "").ifBlank { BitLookThemes.default.id }
        val saved = _catalogue.value.firstOrNull { it.id == savedId } ?: BitLookThemes.default
        setActive(saved, persist = false)
    }

    /** The current theme for non-composable callers and colour accessors. */
    val theme: BitLookTheme get() = current

    val themesRoot: Path get() = DesktopDirectories.data.resolve("themes")
    val importedDirectory: Path get() = themesRoot.resolve("imported")
    val githubDirectory: Path get() = themesRoot.resolve("github")

    fun apply(id: String) {
        val theme = _catalogue.value.firstOrNull { it.id == id } ?: return
        setActive(theme, persist = true)
    }

    fun apply(theme: BitLookTheme) = setActive(theme, persist = true)

    private fun setActive(theme: BitLookTheme, persist: Boolean) {
        current = theme
        _active.value = theme
        if (persist) persistence.saveString(KEY_ACTIVE_THEME, theme.id)
    }

    /**
     * Re-reads both theme folders. Any theme that was active is re-resolved by id, so
     * editing an imported file in a text editor swaps the running look in place.
     */
    fun refreshCatalogue() {
        val imported = readThemeDirectory(importedDirectory, BitLookSource.IMPORTED)
        val github = readThemeDirectory(githubDirectory, BitLookSource.GITHUB)
        val seen = HashSet<String>()
        val merged = buildList {
            BitLookThemes.preloaded.forEach { if (seen.add(it.id)) add(it) }
            imported.forEach { if (seen.add(it.id)) add(it) }
            github.forEach { if (seen.add(it.id)) add(it) }
        }
        _catalogue.value = merged
        val activeId = _active.value.id
        val restored = merged.firstOrNull { it.id == activeId } ?: BitLookThemes.default
        // The same id can now point at a re-read instance; keeping the old object would keep the
        // old colours after a hot reload.
        if (restored !== _active.value) setActive(restored, persist = restored.id != activeId)
        importedStamp = directoryStamp(importedDirectory)
    }

    /** Polled by the shell; returns true when an imported file changed and was reloaded. */
    fun reloadImportedIfChanged(): Boolean {
        val stamp = directoryStamp(importedDirectory)
        if (stamp == importedStamp) return false
        importedStamp = stamp
        val activeId = _active.value.id
        runCatching { refreshCatalogue() }
        return _active.value.id == activeId
    }

    /**
     * Validates and stores a `.bitlook` file, then applies it.
     *
     * The file is copied rather than linked, so moving or deleting the original does not
     * change what the app shows, and a theme that arrives with someone else's `source`
     * field is recorded as [BitLookSource.IMPORTED].
     */
    fun importFile(path: Path): Result<BitLookTheme> = runCatching {
        val text = Files.readString(path)
        val parsed = decodeBitLook(text)
        require(parsed.id.isNotBlank()) { "The theme has no id." }
        require(parsed.name.isNotBlank()) { "The theme has no name." }
        val imported = parsed.copy(
            id = parsed.id.bitLookFileId(),
            source = BitLookSource.IMPORTED,
        )
        ensureDirectories()
        val target = importedDirectory.resolve(imported.fileName)
        Files.writeString(target, BitLookJson.encodeToString(BitLookTheme.serializer(), imported))
        refreshCatalogue()
        val stored = _catalogue.value.firstOrNull { it.id == imported.id } ?: imported
        setActive(stored, persist = true)
        _status.value = "Imported ${stored.name}"
        stored
    }

    /** Deletes an imported or synced copy. Built-ins cannot be removed. */
    fun delete(theme: BitLookTheme): Boolean {
        val file = when (theme.source) {
            BitLookSource.IMPORTED -> importedDirectory.resolve(theme.fileName)
            BitLookSource.GITHUB -> githubDirectory.resolve(theme.fileName)
            BitLookSource.PRELOADED -> return false
        }
        return runCatching {
            Files.deleteIfExists(file)
            refreshCatalogue()
            _status.value = "Deleted ${theme.name}"
            true
        }.getOrDefault(false)
    }

    /** Writes any theme out as a shareable `.bitlook`, for a pull request or a friend. */
    fun exportTo(theme: BitLookTheme, target: Path): Boolean = runCatching {
        val file = if (target.fileName.toString().endsWith(".bitlook", ignoreCase = true)) {
            target
        } else {
            target.resolveSibling("${target.fileName}.bitlook")
        }
        file.parent?.let(Files::createDirectories)
        Files.writeString(file, BitLookJson.encodeToString(BitLookTheme.serializer(), theme))
        _status.value = "Exported ${theme.name}"
        true
    }.getOrDefault(false)

    /** A native picker filtered to `.bitlook`, as the cover pickers are filtered to images. */
    fun chooseImportFile(): Path? {
        val dialog = FileDialog(null as Frame?, "Import a .bitlook theme", FileDialog.LOAD)
        dialog.filenameFilter = FilenameFilter { _, name ->
            name.endsWith(".bitlook", ignoreCase = true)
        }
        dialog.isMultipleMode = false
        dialog.isVisible = true
        val file = dialog.file ?: return null
        val directory = dialog.directory ?: return null
        val chosen = Path.of(directory, file)
        insightsFor(chosen)
        return chosen
    }

    /** A save picker for exporting; returns the path the caller should write to. */
    fun chooseExportTarget(suggestedName: String): Path? {
        val chooser = JFileChooser().apply {
            dialogTitle = "Export .bitlook theme"
            fileFilter = FileNameExtensionFilter("BitChord themes (*.bitlook)", "bitlook")
            selectedFile = java.io.File("$suggestedName.bitlook")
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val chosen = chooser.selectedFile ?: return null
        return chosen.toPath().let { path ->
            if (path.fileName.toString().endsWith(".bitlook", ignoreCase = true)) path
            else path.resolveSibling("${path.fileName}.bitlook")
        }
    }

    /** Import from the native picker, reporting parse failures the way the cover picker does. */
    fun importWithDialog(): BitLookTheme? {
        val path = chooseImportFile() ?: return null
        return importFile(path).fold(
            onSuccess = { it },
            onFailure = { error ->
                JOptionPane.showMessageDialog(
                    null,
                    "That file is not a valid .bitlook theme: ${error.message ?: "unreadable JSON"}",
                    "Could not import theme",
                    JOptionPane.WARNING_MESSAGE,
                )
                null
            },
        )
    }

    fun exportWithDialog(theme: BitLookTheme) {
        val target = chooseExportTarget(theme.id.bitLookFileId()) ?: return
        if (!exportTo(theme, target)) {
            JOptionPane.showMessageDialog(
                null,
                "The theme could not be written to $target.",
                "Could not export theme",
                JOptionPane.WARNING_MESSAGE,
            )
        }
    }

    /**
     * Pulls `index.json` and every `.bitlook` it links from the public themes repository.
     *
     * An unreachable repository is not an error state: whatever was cached on a previous
     * sync stays in the catalogue and the gallery says so. A repository with no usable
     * entries behaves the same way.
     */
    suspend fun refreshFromGithub() {
        if (_syncing.value) return
        _syncing.value = true
        val client = HttpClient(CIO) {
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
            }
        }
        try {
            val index = client.get(RAW_BASE + "index.json").let { response ->
                if (!response.status.isSuccess()) error("index.json returned ${response.status.value}")
                response.bodyAsText()
            }
            val paths = parseIndex(paths = themePaths(index))
            if (paths.isEmpty()) {
                _status.value = "The themes repository lists no themes; showing cached looks."
                return
            }
            val fetched = mutableListOf<BitLookTheme>()
            val failures = mutableListOf<String>()
            paths.forEach { path ->
                val url = if (path.startsWith("http://") || path.startsWith("https://")) {
                    path
                } else {
                    RAW_BASE + path.removePrefix("./")
                }
                runCatching {
                    val response = client.get(url)
                    if (!response.status.isSuccess()) error("${response.status.value}")
                    val theme = decodeBitLook(response.bodyAsText())
                    theme.copy(
                        id = theme.id.bitLookFileId(),
                        source = BitLookSource.GITHUB,
                    )
                }.onSuccess { fetched += it }
                    .onFailure { failures += path }
            }
            if (fetched.isEmpty()) {
                _status.value = "No remote theme could be read; showing cached looks."
                return
            }
            ensureDirectories()
            // Replace the cache whole: a theme removed upstream should disappear here too.
            runCatching {
                Files.list(githubDirectory).use { stream ->
                    stream.filter { it.fileName.toString().endsWith(".bitlook", ignoreCase = true) }
                        .forEach { Files.deleteIfExists(it) }
                }
            }
            fetched.distinctBy { it.id }.forEach { theme ->
                Files.writeString(
                    githubDirectory.resolve(theme.fileName),
                    BitLookJson.encodeToString(BitLookTheme.serializer(), theme),
                )
            }
            refreshCatalogue()
            _status.value = if (failures.isEmpty()) {
                "Synced ${fetched.size} themes from $GITHUB_OWNER/$GITHUB_REPO"
            } else {
                "Synced ${fetched.size} themes; ${failures.size} could not be read"
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            _status.value = "Offline — showing ${githubCachedCount()} cached look(s)."
        } finally {
            client.close()
            _syncing.value = false
        }
    }

    fun clearStatus() {
        _status.value = null
    }

    private fun ensureDirectories() {
        Files.createDirectories(importedDirectory)
        Files.createDirectories(githubDirectory)
    }

    private fun githubCachedCount(): Int =
        runCatching {
            Files.list(githubDirectory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".bitlook", ignoreCase = true) }.count()
            }
        }.getOrDefault(0L).toInt()

    private fun readThemeDirectory(directory: Path, source: BitLookSource): List<BitLookTheme> =
        runCatching {
            Files.createDirectories(directory)
            val files = Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".bitlook", ignoreCase = true) }
                    .sorted()
                    .toList()
            }
            files.mapNotNull { file ->
                runCatching {
                    val parsed = decodeBitLook(Files.readString(file))
                    parsed.copy(id = parsed.id.bitLookFileId(), source = source)
                }.getOrNull()
            }
        }.getOrDefault(emptyList())

    /** Newest modification time of a directory and the `.bitlook` files in it. */
    private fun directoryStamp(directory: Path): Long = runCatching {
        if (!Files.isDirectory(directory)) return -1L
        val files = Files.list(directory).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".bitlook", ignoreCase = true) }
                .map { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
                .toList()
        }
        (files.maxOrNull() ?: 0L) + runCatching { Files.getLastModifiedTime(directory).toMillis() }.getOrDefault(0L)
    }.getOrDefault(-1L)

    /** Advisory extension check; the parse is what really validates the file. */
    private fun insightsFor(path: Path) {
        if (!path.fileName.toString().endsWith(".bitlook", ignoreCase = true)) {
            JOptionPane.showMessageDialog(
                null,
                "BitChord themes are .bitlook files.",
                "Unsupported file",
                JOptionPane.WARNING_MESSAGE,
            )
        }
    }

    /**
     * Reads the paths in the repository's index.
     *
     * The index is allowed to be a plain array of paths, an object with a `themes`/`files`/
     * `items` array, or an array of objects with `path`/`file`/`url`. Anything else yields
     * nothing and leaves the cache alone.
     */
    private fun themePaths(index: String): List<String> = runCatching {
        val root = Json.parseToJsonElement(index)
        pathsIn(root)
    }.getOrDefault(emptyList())

    private fun pathsIn(element: kotlinx.serialization.json.JsonElement): List<String> = when (element) {
        is JsonArray -> element.flatMap(::pathsIn)
        is JsonObject -> {
            val nested = element["themes"] ?: element["files"] ?: element["items"]
            if (nested != null) {
                pathsIn(nested)
            } else {
                val direct = element["path"] ?: element["file"] ?: element["url"]
                listOfNotNull(direct?.jsonPrimitive?.contentOrNull)
            }
        }
        is JsonPrimitive -> listOfNotNull(element.contentOrNull)
        else -> emptyList()
    }

    private fun parseIndex(paths: List<String>): List<String> =
        paths.map(String::trim)
            .filter { it.isNotBlank() && (it.endsWith(".bitlook") || it.startsWith("http")) }
            .distinct()

    /** Copy helper kept for callers that want to stage a file without importing it yet. */
    fun stage(source: Path, target: Path): Path {
        target.parent?.let(Files::createDirectories)
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        return target
    }
}

/** The look in force for whichever composable is reading it. */
internal val LocalBitLookTheme = staticCompositionLocalOf { BitLookThemes.default }
