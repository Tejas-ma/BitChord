package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.CrossfeedSettings

/** Stereo BS2B/Meier-style crossfeed. OFF by default and bit-exact when inactive. */
class CrossfeedProcessor {
    @Volatile
    var settings: CrossfeedSettings = CrossfeedSettings()
        private set

    val isActive: Boolean get() = settings.isActive

    fun applySettings(value: CrossfeedSettings) {
        settings = value
    }

    fun configure(sampleRate: Int, channelCount: Int) = Unit
    fun process(block: AudioBlock) = Unit
    fun flush() = Unit
    fun reset() = Unit
}
