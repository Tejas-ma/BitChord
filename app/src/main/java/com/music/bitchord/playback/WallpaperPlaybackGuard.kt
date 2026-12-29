package com.music.bitchord.playback

/**
 * The live wallpaper's recovery state, kept out of the service class so the
 * retry rules can be tested without a surface.
 *
 * A GL start failure or a Canvas fallback used to block video for the whole
 * life of a surface, which meant the only way back to video was reapplying the
 * wallpaper. [onSync] clears both so every resync (song change, becoming
 * visible, a settings change, the periodic power check) can try GL again.
 */
internal class WallpaperPlaybackGuard {

    var glStartFailedForSurface: Boolean = false
        private set
    var surfaceUsedCanvas: Boolean = false
        private set

    private var lastUrl: String? = null
    private var retriedUrl: String? = null

    /** A new sync pass: let GL try this surface again and forget a retry for another URL. */
    fun onSync(url: String?) {
        glStartFailedForSurface = false
        surfaceUsedCanvas = false
        onUrlChanged(url)
    }

    /** Reset the once-per-URL player retry when the clip changes. */
    fun onUrlChanged(url: String?) {
        if (url != lastUrl) {
            lastUrl = url
            retriedUrl = null
        }
    }

    fun onGlStartFailed() {
        glStartFailedForSurface = true
    }

    fun onCanvasUsed() {
        surfaceUsedCanvas = true
    }

    val glUsable: Boolean
        get() = !glStartFailedForSurface && !surfaceUsedCanvas

    enum class PlayerErrorAction { RETRY, NEXT_SOURCE }

    /** First error for a URL retries it; the next error asks for the next source. */
    fun onPlayerError(url: String): PlayerErrorAction {
        if (retriedUrl == url) return PlayerErrorAction.NEXT_SOURCE
        retriedUrl = url
        return PlayerErrorAction.RETRY
    }
}
