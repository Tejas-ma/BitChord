package com.music.bitchord.playback.dsp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide observable status for the DSP chain (written by PlaybackService). */
object DspStatusBus {
    private val _status = MutableStateFlow(DspStatus())
    val status: StateFlow<DspStatus> = _status.asStateFlow()

    fun publish(status: DspStatus) {
        _status.value = status
    }
}
