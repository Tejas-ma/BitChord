package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.LoudnessCompensationMath
import com.music.bitchord.playback.dsp.LoudnessCompensationSettings
import com.music.bitchord.playback.dsp.LoudnessCompensationMath.ShelfGains

/** Relative equal-loudness shelf compensation. OFF by default. */
class LoudnessCompensationProcessor {
    @Volatile
    var settings: LoudnessCompensationSettings = LoudnessCompensationSettings()
        private set

    @Volatile
    var bassGainDb: Float = 0f
        private set
    @Volatile
    var trebleGainDb: Float = 0f
        private set

    val isActive: Boolean get() = settings.isActive

    fun applySettings(value: LoudnessCompensationSettings) {
        settings = value
        recompute()
    }

    fun setPlaybackLevels(musicStreamVolume: Float, playerVolume: Float) {
        this.musicStreamVolume = musicStreamVolume
        this.playerVolume = playerVolume
        recompute()
    }

    private var musicStreamVolume = 1f
    private var playerVolume = 1f

    private fun recompute() {
        val gains: ShelfGains = LoudnessCompensationMath.shelfGains(musicStreamVolume, playerVolume, settings)
        bassGainDb = gains.bassDb
        trebleGainDb = gains.trebleDb
    }

    fun configure(sampleRate: Int, channelCount: Int) = Unit
    fun process(block: AudioBlock) = Unit
    fun flush() = Unit
    fun reset() = Unit
}
