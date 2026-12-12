package com.music.bitchord.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The toggles read far from the Settings sheet that sets them.
 *
 * Mirrors Android's `AppSettings` for these few: a composable deep in the player or the lyrics
 * pane can collect one without it being threaded down through every caller.
 */
internal object DesktopAppearanceSettings {

    private fun flag(key: String, default: Boolean) =
        MutableStateFlow(DesktopPersistence().boolean(key, default))

    private val _reduceAnimation = flag(KEY_REDUCE_ANIMATION, false)
    private val _startupAnimation = flag(KEY_STARTUP_ANIMATION, true)
    private val _reduceDynamicBlur = flag(KEY_REDUCE_DYNAMIC_BLUR, false)
    private val _hideVolumeBar = flag(KEY_HIDE_VOLUME_BAR, false)
    private val _ambientBackdrop = flag(KEY_AMBIENT_BACKDROP, false)
    private val _liveMediaCoverEnabled = flag(KEY_LIVE_MEDIA_COVER, false)
    private val _animatedLiveCoverEnabled = flag(KEY_ANIMATED_LIVE_COVER, false)
    private val _liveCoverLyricsEnabled = flag(KEY_LIVE_COVER_LYRICS, false)
    // BitChord's own Canvas, off by default, and the two options under the
    // Spotify Canvas setup that also govern it.
    private val _canvasEnabled = flag(KEY_CANVAS_ENABLED, false)
    private val _spotifyCanvasAutoHide = flag(KEY_SPOTIFY_CANVAS_AUTO_HIDE, true)
    private val _prioritizeSpotifyCanvas = flag(KEY_PRIORITIZE_SPOTIFY_CANVAS, false)

    init {
        // The two sub-options cannot both be on; a stored pair settles on the
        // animated cover rather than drawing both.
        if (_animatedLiveCoverEnabled.value && _liveCoverLyricsEnabled.value) {
            write(KEY_LIVE_COVER_LYRICS, false, _liveCoverLyricsEnabled)
        }
    }

    /** Freezes the main player's gradient instead of drifting. */
    val reduceAnimation: StateFlow<Boolean> = _reduceAnimation

    /** Plays the short entrance animation once per app launch. */
    val startupAnimation: StateFlow<Boolean> = _startupAnimation

    /** Swaps frosted glass for solid fills across the app. */
    val reduceDynamicBlur: StateFlow<Boolean> = _reduceDynamicBlur

    /** Removes the volume slider from the main player. */
    val hideVolumeBar: StateFlow<Boolean> = _hideVolumeBar

    /** Diffuses current artwork colors under the window glass chrome like Apple Music. */
    val ambientBackdrop: StateFlow<Boolean> = _ambientBackdrop

    /** Breathes the sleeve and follows track changes with the desktop wallpaper. */
    val liveMediaCoverEnabled: StateFlow<Boolean> = _liveMediaCoverEnabled

    /** Breathes the sleeve; meaningful only while [liveMediaCoverEnabled] is on. */
    val animatedLiveCoverEnabled: StateFlow<Boolean> = _animatedLiveCoverEnabled

    /** Draws the current lyric line on the live wallpaper; mutually exclusive with the animated cover. */
    val liveCoverLyricsEnabled: StateFlow<Boolean> = _liveCoverLyricsEnabled

    /** BitChord's ~15s highlight Canvas — a separate switch from animated artwork. */
    val canvasEnabled: StateFlow<Boolean> = _canvasEnabled

    /** Auto-hides the player controls while a Canvas — Spotify's or BitChord's — is presenting. */
    val spotifyCanvasAutoHide: StateFlow<Boolean> = _spotifyCanvasAutoHide

    /** Tries Spotify Canvas first, then BitChord's own, before the other providers. */
    val prioritizeSpotifyCanvas: StateFlow<Boolean> = _prioritizeSpotifyCanvas

    fun setReduceAnimation(value: Boolean) = write(KEY_REDUCE_ANIMATION, value, _reduceAnimation)

    fun setStartupAnimation(value: Boolean) = write(KEY_STARTUP_ANIMATION, value, _startupAnimation)

    fun setReduceDynamicBlur(value: Boolean) = write(KEY_REDUCE_DYNAMIC_BLUR, value, _reduceDynamicBlur)

    fun setHideVolumeBar(value: Boolean) = write(KEY_HIDE_VOLUME_BAR, value, _hideVolumeBar)

    fun setAmbientBackdrop(value: Boolean) = write(KEY_AMBIENT_BACKDROP, value, _ambientBackdrop)

    fun setLiveMediaCoverEnabled(value: Boolean) =
        write(KEY_LIVE_MEDIA_COVER, value, _liveMediaCoverEnabled)

    fun setAnimatedLiveCoverEnabled(value: Boolean) {
        write(KEY_ANIMATED_LIVE_COVER, value, _animatedLiveCoverEnabled)
        if (value) write(KEY_LIVE_COVER_LYRICS, false, _liveCoverLyricsEnabled)
    }

    fun setLiveCoverLyricsEnabled(value: Boolean) {
        write(KEY_LIVE_COVER_LYRICS, value, _liveCoverLyricsEnabled)
        if (value) write(KEY_ANIMATED_LIVE_COVER, false, _animatedLiveCoverEnabled)
    }

    fun setCanvasEnabled(value: Boolean) = write(KEY_CANVAS_ENABLED, value, _canvasEnabled)

    fun setSpotifyCanvasAutoHide(value: Boolean) =
        write(KEY_SPOTIFY_CANVAS_AUTO_HIDE, value, _spotifyCanvasAutoHide)

    fun setPrioritizeSpotifyCanvas(value: Boolean) =
        write(KEY_PRIORITIZE_SPOTIFY_CANVAS, value, _prioritizeSpotifyCanvas)

    private fun write(key: String, value: Boolean, into: MutableStateFlow<Boolean>) {
        DesktopPersistence().saveBoolean(key, value)
        into.value = value
    }

    internal const val KEY_REDUCE_ANIMATION = "reduce_animation"
    internal const val KEY_STARTUP_ANIMATION = "startup_animation"
    internal const val KEY_REDUCE_DYNAMIC_BLUR = "reduce_dynamic_blur"
    internal const val KEY_HIDE_VOLUME_BAR = "hide_volume_bar"
    internal const val KEY_AMBIENT_BACKDROP = "ambient_backdrop"
    internal const val KEY_LIVE_MEDIA_COVER = "live_media_cover_enabled"
    internal const val KEY_ANIMATED_LIVE_COVER = "animated_live_cover_enabled"
    internal const val KEY_LIVE_COVER_LYRICS = "live_cover_lyrics_enabled"
    internal const val KEY_CANVAS_ENABLED = "canvas_enabled"
    internal const val KEY_SPOTIFY_CANVAS_AUTO_HIDE = "spotify_canvas_auto_hide"
    internal const val KEY_PRIORITIZE_SPOTIFY_CANVAS = "prioritize_spotify_canvas"
}
