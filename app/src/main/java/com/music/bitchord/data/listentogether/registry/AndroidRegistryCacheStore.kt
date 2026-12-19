package com.music.bitchord.data.listentogether.registry

import android.content.Context
import java.io.File

/** The only registry class that uses Android APIs. Keeps the cache in private files. */
class AndroidRegistryCacheStore(context: Context) : RegistryCacheStore {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, FILE_NAME)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadFile(): ByteArray? =
        if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null

    override fun saveFile(bytes: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
    }

    override fun loadSeq(): Long = prefs.getLong(KEY_SEQ, 0L)

    override fun saveSeq(seq: Long) {
        prefs.edit().putLong(KEY_SEQ, seq).apply()
    }

    private companion object {
        const val FILE_NAME = "registry-cache.json"
        const val PREFS_NAME = "bitchord_registry"
        const val KEY_SEQ = "seq"
    }
}
