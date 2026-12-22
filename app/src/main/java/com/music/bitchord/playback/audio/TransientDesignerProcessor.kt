package com.music.bitchord.playback.audio

import com.music.bitchord.playback.dsp.TransientDesignerSettings

/** Stereo-linked transient designer. OFF by default and bit-exact when inactive. */
class TransientDesignerProcessor {
    @Volatile
    var settings: TransientDesignerSettings = TransientDesignerSettings()
        private set

    val isActive: Boolean get() = settings.isActive

    fun applySettings(value: TransientDesignerSettings) {
        settings = value
    }

    fun configure(sampleRate: Int, channelCount: Int) = Unit
    fun process(block: AudioBlock) = Unit
    fun flush() = Unit
    fun reset() = Unit
}
