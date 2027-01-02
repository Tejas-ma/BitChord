package com.music.bitchord.playback

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.os.Build

/**
 * Answers whether BitChord's live wallpaper is selected, independently of
 * whether any engine is visible. On Android 14+ both home and lock wallpaper
 * info are checked. On older releases the one reported wallpaper is checked and
 * a successful choice is persisted so a process restart does not mistake the
 * live wallpaper for a still one.
 */
object LiveWallpaperSelection {

    private const val PREFS = "live_wallpaper_selection"
    private const val KEY_CHOSEN = "chosen"

    fun component(context: Context): ComponentName =
        ComponentName(context, BitChordLiveWallpaperService::class.java)

    fun state(context: Context): LiveWallpaperSelectionState {
        val app = context.applicationContext
        val manager = runCatching { WallpaperManager.getInstance(app) }.getOrNull()
            ?: return LiveWallpaperSelectionState.UNKNOWN
        val target = component(app)
        val android14 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        return runCatching {
            if (android14) {
                val system = manager.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)
                val lock = manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)
                val matchesSystem = system?.component == target
                val matchesLock = lock?.component == target
                val other = (system != null && !matchesSystem) || (lock != null && !matchesLock)
                val state = WallpaperWriteGuard.decideSelection(
                    android14OrNewer = true,
                    systemMatches = matchesSystem,
                    lockMatches = matchesLock,
                    otherWallpaperReported = other,
                    persistedChosen = wasChosen(app),
                )
                if (state == LiveWallpaperSelectionState.SELECTED) markChosen(app)
                state
            } else {
                val info = manager.wallpaperInfo
                val matches = info?.component == target
                val other = info != null && !matches
                val state = WallpaperWriteGuard.decideSelection(
                    android14OrNewer = false,
                    systemMatches = matches,
                    lockMatches = false,
                    otherWallpaperReported = other,
                    persistedChosen = wasChosen(app),
                )
                if (matches) markChosen(app) else if (other) clearChosen(app)
                state
            }
        }.getOrDefault(LiveWallpaperSelectionState.UNKNOWN)
    }

    /** Our service was created or shown: remember that the listener chose it. */
    fun markChosen(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CHOSEN, true)
                .apply()
        }
    }

    fun clearChosen(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CHOSEN, false)
                .apply()
        }
    }

    private fun wasChosen(context: Context): Boolean =
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_CHOSEN, false)
        }.getOrDefault(false)
}
