package com.music.bitchord.audio

import java.io.File

/**
 * The desktop's melody cache: `~/.bitchord/melody-signatures.json`.
 *
 * One path for Windows, macOS and Linux rather than each OS's idiom, because
 * the file is an implementation detail of recognition rather than something a
 * user opens — and a single path is one place to clear when a hum was taught
 * wrong. Failure to resolve a home directory leaves the cache in memory.
 */
actual fun melodySignatureFile(): File? {
    val home = System.getProperty("user.home").orEmpty()
    if (home.isBlank()) return null
    return File(File(home, ".bitchord"), "melody-signatures.json")
}
