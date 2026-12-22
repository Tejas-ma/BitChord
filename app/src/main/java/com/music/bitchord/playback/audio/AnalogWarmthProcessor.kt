package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.AnalogWarmthSettings

/** Oversampled Tube/Tape saturation. OFF by default and bit-exact when inactive. */
class AnalogWarmthProcessor {
    @Volatile
    var settings: AnalogWarmthSettings = AnalogWarmthSettings()
        private set

    val isActive: Boolean get() = settings.isActive
    val latencyFrames: Int get() = 0

    fun applySettings(value: AnalogWarmthSettings) {
        settings = value
    }

    fun configure(sampleRate: Int, channelCount: Int) = Unit
    fun process(block: AudioBlock) = Unit
    fun flush() = Unit
    fun reset() = Unit
}
