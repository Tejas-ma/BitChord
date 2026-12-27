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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
 * This object never throws at a caller: every disk and network step is caught,
 * the failure is kept in [lastError] for the screen to show, and the cached or
 * built-in theme stays in force. Only cancellation passes through.
 */
object MobileThemeStore {

    /** The branch the app publishes themes from. Explicit, never `latest`. */
    private const val REPO_ROOT =
        "https://raw.githubusercontent.com/Tejas-ma/BitChordThemes--Mobile/main"

    private const val CATALOG_FILE = "catalog.json"

    /**
     * The one theme that ships inside the app. It needs no file, so it is
     * always selectable — the fallback when the catalog cannot be read.
     */
    const val BUILT_IN_ID: String = "obsidian"

    private lateinit var root: File
    private lateinit var context: Context

    /** Disk work, never on the main thread. */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _catalog = MutableStateFlow<List<ThemeCatalogEntry>>(emptyList())
    val catalog = _catalog.asStateFlow()

    /** The theme in force, or null for the app's own look. */
    private val _active = MutableStateFlow<MobileThemeTokens?>(null)
    val active = _active.asStateFlow()

    /** What the last refresh or import did, for the row that asked for it. */
    private val _status = MutableStateFlow<ThemeStatus>(ThemeStatus.Idle)
    val status = _status.asStateFlow()

    /**
     * The last failure, in words a person can read, or null when all is well.
     * Never contains a message, a key or a token: only an operation name and
     * an exception message.
     */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    fun clearError() {
        _lastError.value = null
    }

    sealed interface ThemeStatus {
        data object Idle : ThemeStatus
        data class Downloaded(val count: Int) : ThemeStatus
        data class Offline(val count: Int) : ThemeStatus
        data class Failed(val message: String?) : ThemeStatus

        /** True when the reason is the connection, not the file. */
        val isOffline: Boolean get() = this is Offline
    }

    /**
     * Prepares the cache folder, then reads it and restores the chosen theme.
     *
     * The disk read and the JSON parse happen off the main thread: opening
     * Settings must never wait for a file. The built-in theme and an empty
     * catalog are already valid before the first byte is read.
     */
    fun init(context: Context) {
        this.context = context.applicationContext
        root = File(this.context.filesDir, "themes").apply { runCatching { mkdirs() } }
        io.launch {
            try {
                val cached = readCachedCatalog()
                if (cached.isNotEmpty()) _catalog.value = cached
                restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                recordError("cache", failure)
            }
        }
    }

    /** Re-reads the disk after an import replaced the whole preferences file. */
    fun restore() {
        if (!this::root.isInitialized) return
        val id = runCatching { AppSettings.mobileThemeId.value }.getOrNull() ?: return
        _active.value = if (id.isBlank()) null else runCatching { loadCached(id) }.getOrNull()
    }

    /**
     * Downloads the catalog and every theme it lists that is not cached yet.
     *
     * [allowMetered] is the caller's answer to "may this spend mobile data?".
     * Off, a cached file is used and a missing one is skipped — the catalog
     * that is already on disk stays in force either way.
     */
    suspend fun refresh(allowMetered: Boolean): ThemeStatus = withContext(Dispatchers.IO) {
        try {
            val result = performRefresh(allowMetered)
            _status.value = result
            result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            val text = recordError("refresh", failure)
            ThemeStatus.Failed(text).also { _status.value = it }
        }
    }

    private fun performRefresh(allowMetered: Boolean): ThemeStatus {
        val cached = readCachedCatalog()
        // Ask the server first, every time. The copy on disk is the fallback
        // for a failed or invalid answer, not a reason to skip the request.
        val fetched = fetch("$REPO_ROOT/$CATALOG_FILE", allowMetered)
        val entries = fetched?.let { MobileThemes.parseCatalog(it) }.orEmpty()
        if (entries.isNotEmpty()) {
            _lastError.value = null
            // Only a valid, non-empty catalog is written to disk.
            cacheCatalog(fetched!!)
            _catalog.value = entries
            return downloadThemes(entries, allowMetered)
        }
        if (fetched != null) {
            // The server answered, but not with a usable catalog. Keep the
            // cached list if there is one and show the real reason.
            val message = recordError(
                "catalog",
                IllegalStateException("server returned an empty or invalid catalog"),
            )
            _catalog.value = cached
            return ThemeStatus.Failed(message)
        }
        // No usable server answer: fall back to the cached list.
        _catalog.value = cached
        if (cached.isEmpty()) {
            val message = _lastError.value ?: recordError(
                "catalog",
                IllegalStateException("no network and no cached catalog"),
            )
            return ThemeStatus.Failed(message)
        }
        // The fetch failure is already in lastError; keep it so the banner
        // says why the cached list is being shown.
        return ThemeStatus.Offline(cached.size)
    }

    private fun downloadThemes(
        entries: List<ThemeCatalogEntry>,
        allowMetered: Boolean,
    ): ThemeStatus {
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
        if (_active.value != null) runCatching { restore() }
        return if (skipped > 0) {
            ThemeStatus.Offline(entries.size - skipped)
        } else {
            ThemeStatus.Downloaded(downloaded)
        }
    }

    /** Selects [id] from the cache, downloading it first if allowed to. */
    suspend fun select(id: String, allowMetered: Boolean): MobileThemeTokens? =
        withContext(Dispatchers.IO) {
            try {
                selectInner(id, allowMetered)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                recordError("select", failure)
                null
            }
        }

    private fun selectInner(id: String, allowMetered: Boolean): MobileThemeTokens? {
        if (id.isBlank()) {
            AppSettings.setMobileThemeId("")
            _active.value = null
            return null
        }
        val cached = loadCached(id)
        val tokens = cached ?: run {
            val entry = _catalog.value.firstOrNull { it.id == id }
                ?: readCachedCatalog().firstOrNull { it.id == id }
                ?: return null
            val body = fetch("$REPO_ROOT/${entry.path}", allowMetered) ?: return null
            val parsed = MobileThemes.parse(body) ?: return null
            writeCache(entry.id, parsed.id.ifBlank { entry.id }, body)
            parsed
        }
        AppSettings.setMobileThemeId(id)
        _active.value = MobileThemes.enforceReadableText(tokens)
        return _active.value
    }

    /**
     * Imports a `.bitlook` file the user picked, from any document provider.
     * The file is copied into the cache so it keeps working offline, and the
     * parse is the same one the downloaded themes go through — a desktop
     * theme or a broken file is refused rather than half applied.
     */
    suspend fun importFrom(uri: Uri): Result<MobileThemeTokens> = withContext(Dispatchers.IO) {
        try {
            Result.success(importInner(uri))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            recordError("import", failure)
            Result.failure(failure)
        }
    }

    private fun importInner(uri: Uri): MobileThemeTokens {
        val text = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytes().decodeToString() }
            ?: error("empty file")
        val parsed = MobileThemes.parse(text) ?: error("not a mobile .bitlook theme")
        val id = parsed.id.ifBlank { "imported" }
        writeCache(id, id, text)
        _catalog.value = readCachedCatalog()
        val tokens = MobileThemes.enforceReadableText(parsed)
        AppSettings.setMobileThemeId(id)
        _active.value = tokens
        return tokens
    }

    private fun cacheFile(id: String): File = File(root, id + ".bitlook")

    private fun writeCache(key: String, id: String, text: String) {
        runCatching { cacheFile(key).writeText(text) }
        if (id != key) runCatching { cacheFile(id).writeText(text) }
    }

    /** The theme for [id] from the cache, the built-in one, or null. */
    private fun loadCached(id: String): MobileThemeTokens? {
        if (id == BUILT_IN_ID) return MobileThemes.DEFAULT
        val file = cacheFile(id)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return MobileThemes.parse(text)?.let(MobileThemes::enforceReadableText)
    }

    /**
     * One GET, or null when the connection is not allowed to be used or the
     * request failed. Every failure is recorded separately: a blocked
     * connection, an HTTP status with its code, and an exception each leave
     * their own readable line in [lastError].
     *
     * [allowMetered] is a manual request from the user: it bypasses both the
     * metered check and Data Saver, so "Check for new themes" works on mobile
     * data when the user asks for it. Automatic work passes `false`.
     */
    private fun fetch(url: String, allowMetered: Boolean): String? {
        if (!allowMetered) {
            val blocked = networkBlockReason()
            if (blocked != null) {
                recordError("fetch", java.io.IOException(blocked))
                return null
            }
        }
        return try {
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.isSuccessful) {
                    response.body.string()
                } else {
                    recordError("fetch", java.io.IOException("HTTP ${response.code} from $url"))
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            recordError("fetch", failure)
            null
        }
    }

    /** Why automatic downloads may not use this connection, or null when they may. */
    private fun networkBlockReason(): String? = runCatching {
        when {
            AppSettings.dataSaverEnabled.value -> "Data Saver is on; downloads blocked"
            AppSettings.meteredConnection.value == true -> "metered connection; downloads blocked"
            else -> null
        }
    }.getOrDefault("network settings unavailable")

    /**
     * Whether an automatic download may spend this connection. Reads the same
     * two settings the rest of the app gates on: a metered connection and Data
     * Saver. Cached themes never ask, and a manual refresh bypasses this.
     */
    fun networkAllowed(): Boolean = networkBlockReason() == null

    /** True when [id] is already on the device, so it can be used offline. */
    fun isCached(id: String): Boolean = runCatching {
        this::root.isInitialized &&
            (id == BUILT_IN_ID || cacheFile(id).isFile)
    }.getOrDefault(false)

    private fun readCachedCatalog(): List<ThemeCatalogEntry> {
        if (!this::root.isInitialized) return emptyList()
        val file = File(root, CATALOG_FILE)
        if (!file.isFile) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return MobileThemes.parseCatalog(text)
    }

    /**
     * Caches the catalog text beside the themes, so the list works offline.
     * Empty or invalid catalogs are never written and never replace the list.
     */
    fun cacheCatalog(text: String) {
        val entries = MobileThemes.parseCatalog(text)
        if (entries.isEmpty()) return
        if (this::root.isInitialized) {
            runCatching { File(root, CATALOG_FILE).writeText(text) }
        }
        _catalog.value = entries
    }

    /** Keeps one short, readable line about the failure; returns it. */
    private fun recordError(operation: String, failure: Throwable): String {
        val detail = (failure.message ?: failure::class.simpleName ?: "unknown error")
            .replace('\n', ' ')
            .take(200)
        val text = "$operation: $detail"
        _lastError.value = text
        return text
    }
}
