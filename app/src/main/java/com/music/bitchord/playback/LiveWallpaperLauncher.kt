package com.music.bitchord.playback

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Opens Android's own live wallpaper picker on [BitChordLiveWallpaperService].
 *
 * This is the only supported way to select a live wallpaper: the system sheet
 * asks whether it goes on the home or lock screen, and the listener answers.
 * The app never sets a live wallpaper silently, so every call here is either a
 * one-tap confirmation after a sub-option was turned on or an explicit tap on
 * the Appearance row.
 */
object LiveWallpaperLauncher {

    /** Whether [BitChordLiveWallpaperService] is the wallpaper currently in force. */
    fun isActive(context: Context): Boolean {
        return runCatching {
            val manager = context.getSystemService(WallpaperManager::class.java) ?: return@runCatching false
            manager.wallpaperInfo?.component ==
                ComponentName(context, BitChordLiveWallpaperService::class.java)
        }.getOrDefault(false)
    }

    /** Opens the picker for BitChord's live wallpaper, unless it is already active. */
    fun activateIfNeeded(context: Context) {
        if (isActive(context)) return
        openPicker(context)
    }

    fun openPicker(context: Context) {
        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(context, BitChordLiveWallpaperService::class.java),
            )
        runCatching { context.startActivity(intent) }
    }
}
