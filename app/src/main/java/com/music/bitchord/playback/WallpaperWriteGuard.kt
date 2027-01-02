package com.music.bitchord.playback

/**
 * Whether BitChord's live wallpaper is selected as the system or lock screen
 * wallpaper. Independent of whether an engine is currently visible.
 */
enum class LiveWallpaperSelectionState {
    SELECTED,
    NOT_SELECTED,
    UNKNOWN,
}

/** What kind of write the still-image cover painter is about to make. */
enum class WallpaperWriteAction(val label: String) {
    BITMAP("setBitmap"),
    STREAM("setStream"),
    CLEAR("clear"),
}

/**
 * Pure decisions shared by the still-image painter and its tests.
 *
 * Writing a still lock-screen image while BitChord's own live wallpaper is
 * selected replaces that live wallpaper. The writer therefore only runs when:
 * - Animated live cover is off, and
 * - Selection is definitely NOT_SELECTED.
 *
 * Hidden engine visibility, a freshly restarted process, or an unreadable
 * WallpaperManager all keep selection separate from visibility and never grant
 * permission to write.
 */
object WallpaperWriteGuard {

    fun shouldWriteStill(
        animatedLiveCover: Boolean,
        selection: LiveWallpaperSelectionState,
    ): Boolean = !animatedLiveCover && selection == LiveWallpaperSelectionState.NOT_SELECTED

    /** Null when the write may proceed; otherwise the reason it is skipped. */
    fun skipReason(
        animatedLiveCover: Boolean,
        selection: LiveWallpaperSelectionState,
    ): String? = when {
        animatedLiveCover -> "animated live cover is on"
        selection == LiveWallpaperSelectionState.SELECTED -> "BitChord live wallpaper is selected"
        selection == LiveWallpaperSelectionState.UNKNOWN -> "live wallpaper selection is unknown"
        else -> null
    }

    /**
     * Android 14+ can host separate home and lock live wallpapers, so both
     * flags are inspected. Older versions only report one wallpaper info, and
     * remember that the listener picked BitChord's live wallpaper earlier.
     */
    fun decideSelection(
        android14OrNewer: Boolean,
        systemMatches: Boolean,
        lockMatches: Boolean,
        otherWallpaperReported: Boolean,
        persistedChosen: Boolean,
    ): LiveWallpaperSelectionState {
        if (systemMatches || lockMatches) return LiveWallpaperSelectionState.SELECTED
        if (android14OrNewer) {
            return LiveWallpaperSelectionState.NOT_SELECTED
        }
        if (otherWallpaperReported) return LiveWallpaperSelectionState.NOT_SELECTED
        return if (persistedChosen) {
            LiveWallpaperSelectionState.SELECTED
        } else {
            LiveWallpaperSelectionState.NOT_SELECTED
        }
    }
}
