package com.music.bitchord.audio

import java.io.File

/**
 * The phone's melody cache: a file in the app's own private storage.
 *
 * Private rather than shared storage on purpose — the cache names tracks the
 * listener hummed, and nothing outside the app needs to read it. Null until the
 * application has registered its context, which leaves the cache in memory for
 * a process that never did.
 */
actual fun melodySignatureFile(): File? {
    val context = AndroidVoiceInput.context() ?: return null
    return File(context.filesDir, "melody-signatures.json")
}
