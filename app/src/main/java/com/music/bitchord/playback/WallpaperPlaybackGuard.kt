package com.music.bitchord.playback

/**
 * The live wallpaper's recovery state, kept out of the service class so the
 * retry rules can be tested without a surface.
 *
 * The wallpaper never draws through Surface.lockCanvas: a canvas-locked
 * surface cannot be handed to EGL. When GL fails the service releases the
 * renderer completely and retries on a later sync, so no surface-lifetime
 * canvas or GL failure flag can block video forever.
 */
internal class WallpaperPlaybackGuard {

    private var lastUrl: String? = null
    private var retriedUrl: String? = null

    /** A new sync pass: forget a retry for another URL. */
    fun onSync(url: String?) {
        onUrlChanged(url)
    }

    /** Reset the once-per-URL player retry when the clip changes. */
    fun onUrlChanged(url: String?) {
        if (url != lastUrl) {
            lastUrl = url
            retriedUrl = null
        }
    }

    enum class PlayerErrorAction { RETRY, NEXT_SOURCE }

    /** First error for a URL retries it; the next error asks for the next source. */
    fun onPlayerError(url: String): PlayerErrorAction {
        if (retriedUrl == url) return PlayerErrorAction.NEXT_SOURCE
        retriedUrl = url
        return PlayerErrorAction.RETRY
    }
}
