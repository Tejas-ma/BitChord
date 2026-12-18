package com.music.bitchord.data.listentogether.registry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fetches, verifies and caches the signed server list.
 *
 * A null config or a config without keys turns the feature off: no fetch is
 * made and the status stays [RegistryStatus.Off]. Failed refreshes keep the
 * last good cache and entries.
 */
class RegistryClient(
    private val fetch: suspend (url: String) -> ByteArray?,
    private val cache: RegistryCacheStore,
    private val configProvider: () -> RegistryConfig?,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val options: RegistryClientOptions = RegistryClientOptions(),
) {
    private val _entries = MutableStateFlow<List<RegistryServer>>(emptyList())
    val entries: StateFlow<List<RegistryServer>> = _entries.asStateFlow()

    private val _status = MutableStateFlow<RegistryStatus>(RegistryStatus.Off)
    val status: StateFlow<RegistryStatus> = _status.asStateFlow()

    @Volatile
    var lastRefreshAtMs: Long = 0L
        private set

    init {
        loadCached()
    }

    private fun loadCached() {
        val config = configProvider()
        if (config == null || config.keys.isEmpty()) {
            _status.value = RegistryStatus.Off
            return
        }
        val bytes = cache.loadFile() ?: return
        when (val result = RegistryVerifier.verify(bytes, config.keys, clock(), cache.loadSeq())) {
            is VerifyResult.Valid -> {
                _entries.value = result.servers
                _status.value = RegistryStatus.Ok(result.seq, result.stale)
            }
            is VerifyResult.Rejected -> {
                _entries.value = emptyList()
                _status.value = RegistryStatus.Failed(result.reason)
            }
        }
    }

    suspend fun refresh(force: Boolean = false) {
        val config = configProvider()
        if (config == null || config.keys.isEmpty()) {
            _status.value = RegistryStatus.Off
            return
        }
        val now = clock()
        if (!force && lastRefreshAtMs != 0L && now - lastRefreshAtMs < options.refreshIntervalMs) return
        lastRefreshAtMs = now

        val bytes = try {
            fetch(config.url)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (bytes == null) {
            _status.value = RegistryStatus.Failed(RegistryVerifier.Reason.FETCH_FAILED)
            return
        }
        if (bytes.size >= options.maxFileBytes) {
            _status.value = RegistryStatus.Failed(RegistryVerifier.Reason.FILE_TOO_LARGE)
            return
        }

        when (val result = RegistryVerifier.verify(bytes, config.keys, now, cache.loadSeq())) {
            is VerifyResult.Valid -> {
                cache.saveFile(bytes)
                cache.saveSeq(result.seq)
                _entries.value = result.servers
                _status.value = RegistryStatus.Ok(result.seq, result.stale)
            }
            is VerifyResult.Rejected -> {
                _status.value = RegistryStatus.Failed(result.reason)
            }
        }
    }
}
