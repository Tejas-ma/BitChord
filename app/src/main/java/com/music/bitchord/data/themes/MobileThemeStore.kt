/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.themes

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.Http
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.themes.MobileThemeTokens
import com.music.bitchord.themes.MobileThemes
import com.music.bitchord.themes.ThemeCatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * The `.bitlook` themes this device has, and the one in force.
 *
 * Themes are published as files in `Tejas-ma/BitChordThemes--Mobile`, so the
 * catalog and each theme are plain GETs against the branch's raw URLs, cached
 * in `filesDir/themes/` under the name they were published with. Everything
 * downloaded stays usable with no network: the catalog and every theme read
 * from that cache first, and the network is asked only for a file that is not
 * there yet — and only when the connection is not metered.
 *
 * A theme picked from a file on the device ([importFrom]) is cached the same
 * way, so it survives a restart and works offline from the first moment.
 */
object MobileThemeStore {

    /** The branch the app publishes themes from. Explicit, never `latest`. */
    private const val REPO_ROOT =
        "https://raw.githubusercontent.com/Tejas-ma/BitChordThemes--Mobile/main"

    private const val CATALOG_FILE = "catalog.json"

    private lateinit var root: File
    private lateinit var context: Context

    private val _catalog = MutableStateFlow<List<ThemeCatalogEntry>>(emptyList())
    val catalog = _catalog.asStateFlow()

    /** The theme in force, or null for the app's own look. */
    private val _active = MutableStateFlow<MobileThemeTokens?>(null)
    val active = _active.asStateFlow()

    /** What the last refresh or import did, for the row that asked for it. */
    private val _status = MutableStateFlow<ThemeStatus>(ThemeStatus.Idle)
    val status = _status.asStateFlow()

    sealed interface ThemeStatus {
        data object Idle : ThemeStatus
        data class Downloaded(val count: Int) : ThemeStatus
        data class Offline(val count: Int) : ThemeStatus
        data class Failed(val message: String?) : ThemeStatus

        /** True when the reason is the connection, not the file. */
        val isOffline: Boolean get() = this is Offline
    }

    /** Reads the cache, then restores whichever theme was last chosen. */
    fun init(context: Context) {
        this.context = context.applicationContext
        root = File(this.context.filesDir, "themes").apply { mkdirs() }
        _catalog.value = readCachedCatalog()
        restore()
    }

    /** Re-reads the disk after an import replaced the whole preferences file. */
    fun restore() {
        if (!this::root.isInitialized) return
        val id = AppSettings.mobileThemeId.value
        _active.value = if (id.isBlank()) null else loadCached(id)
    }

    /**
     * Downloads the catalog and every theme it lists that is not cached yet.
     *
     * [allowMetered] is the caller's answer to "may this spend mobile data?".
     * Off, a cached file is used and a missing one is skipped — the catalog
     * that is already on disk stays in force either way.
     */
    suspend fun refresh(allowMetered: Boolean): ThemeStatus = withContext(Dispatchers.IO) {
        val onDisk = File(root, CATALOG_FILE).takeIf { it.isFile }
            ?.let { file -> runCatching { file.readText() }.getOrNull() }
        val text = onDisk ?: fetch("$REPO_ROOT/$CATALOG_FILE", allowMetered)
            ?: run {
                val cached = readCachedCatalog()
                _catalog.value = cached
                return@withContext if (cached.isEmpty()) {
                    ThemeStatus.Failed(null)
                } else {
                    ThemeStatus.Offline(cached.size)
                }
            }
        val entries = MobileThemes.parseCatalog(text)
        // The catalog that was just read is the one that works offline next
        // time, whichever way it arrived.
        if (text != onDisk) cacheCatalog(text)
        if (entries.isEmpty()) {
            val cached = readCachedCatalog()
            _catalog.value = cached
            return@withContext ThemeStatus.Failed(null)
        }
        _catalog.value = entries
        var downloaded = 0
        var skipped = 0
        for (entry in entries) {
            if (cacheFile(entry.id).exists()) continue
            val body = fetch("$REPO_ROOT/${entry.path}", allowMetered)
            if (body == null) {
                skipped++
                continue
            }
            // Only a file this build can actually parse is cached: a theme
            // that is another platform's never becomes selectable.
            val tokens = MobileThemes.parse(body) ?: continue
            writeCache(entry.id, tokens.id.ifBlank { entry.id }, body)
            downloaded++
        }
        _status.value = if (skipped > 0) {
            ThemeStatus.Offline(entries.size - skipped)
        } else {
            ThemeStatus.Downloaded(downloaded)
        }
        // A theme in force may have just arrived (or been replaced).
        if (_active.value != null) restore()
        _status.value
    }

    /** Selects [id] from the cache, downloading it first if allowed to. */
    suspend fun select(id: String, allowMetered: Boolean): MobileThemeTokens? =
        withContext(Dispatchers.IO) {
            if (id.isBlank()) {
                AppSettings.setMobileThemeId("")
                _active.value = null
                return@withContext null
            }
            val cached = loadCached(id)
            val tokens = cached ?: run {
                val entry = _catalog.value.firstOrNull { it.id == id }
                    ?: readCachedCatalog().firstOrNull { it.id == id }
                    ?: return@withContext null
                val body = fetch("$REPO_ROOT/${entry.path}", allowMetered) ?: return@withContext null
                val parsed = MobileThemes.parse(body) ?: return@withContext null
                writeCache(entry.id, parsed.id.ifBlank { entry.id }, body)
                parsed
            }
            AppSettings.setMobileThemeId(id)
            _active.value = MobileThemes.enforceReadableText(tokens)
            _active.value
        }

    /**
     * Imports a `.bitlook` file the user picked, from any document provider.
     * The file is copied into the cache so it keeps working offline, and the
     * parse is the same one the downloaded themes go through — a desktop
     * theme or a broken file is refused rather than half applied.
     */
    suspend fun importFrom(uri: Uri): Result<MobileThemeTokens> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: error("empty file")
            val parsed = MobileThemes.parse(text) ?: error("not a mobile .bitlook theme")
            val id = parsed.id.ifBlank { "imported" }
            writeCache(id, id, text)
            _catalog.value = readCachedCatalog()
            val tokens = MobileThemes.enforceReadableText(parsed)
            AppSettings.setMobileThemeId(id)
            _active.value = tokens
            tokens
        }
    }

    private fun cacheFile(id: String): File = File(root, "$id.bitlook")

    private fun writeCache(key: String, id: String, text: String) {
        runCatching { cacheFile(key).writeText(text) }
        if (id != key) runCatching { cacheFile(id).writeText(text) }
    }

    private fun loadCached(id: String): MobileThemeTokens? {
        val file = cacheFile(id)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return MobileThemes.parse(text)?.let(MobileThemes::enforceReadableText)
    }

    /** One GET, or null when the connection is not allowed to be used. */
    private fun fetch(url: String, allowMetered: Boolean): String? {
        if (!allowMetered && !networkAllowed()) return null
        return runCatching {
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    /**
     * Whether a download may spend this connection. Reads the same two
     * settings the rest of the app gates on: a metered connection and Data
     * Saver. Cached themes never ask.
     */
    fun networkAllowed(): Boolean =
        AppSettings.meteredConnection.value != true && !AppSettings.dataSaverEnabled.value

    /** True when [id] is already on the device, so it can be used offline. */
    fun isCached(id: String): Boolean = this::root.isInitialized && cacheFile(id).isFile

    private fun readCachedCatalog(): List<ThemeCatalogEntry> {
        val file = File(root, CATALOG_FILE)
        if (!file.isFile) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return MobileThemes.parseCatalog(text)
    }

    /** Caches the catalog text beside the themes, so the list works offline. */
    fun cacheCatalog(text: String) {
        if (!this::root.isInitialized) return
        runCatching { File(root, CATALOG_FILE).writeText(text) }
        _catalog.value = MobileThemes.parseCatalog(text)
    }
}
