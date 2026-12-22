package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.SubHarmonicSettings

/** Octave-down sub-harmonic synthesizer. OFF by default. */
class SubHarmonicProcessor {
    @Volatile
    var settings: SubHarmonicSettings = SubHarmonicSettings()
        private set

    val isActive: Boolean get() = settings.isActive

    fun applySettings(value: SubHarmonicSettings) {
        settings = value
    }

    fun configure(sampleRate: Int, channelCount: Int) = Unit
    fun process(block: AudioBlock) = Unit
    fun flush() = Unit
    fun reset() = Unit
}
