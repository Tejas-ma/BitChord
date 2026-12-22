package com.music.bitchord.playback.audio

/**
 * One ordered stage of DspChain. Stages are fixed at construction; configure()
 * preallocates, process() never allocates.
 */
interface DspStage {
    val id: String
    val isActive: Boolean
    /** False only for read-only taps such as AnalysisTap. */
    val altersSignal: Boolean get() = true
    /** True for stages that only process stereo; mono/multichannel pass through. */
    val stereoOnly: Boolean get() = false
    val latencyFrames: Int get() = 0
    fun configure(sampleRate: Int, channelCount: Int)
    fun process(block: AudioBlock)
    fun flush()
    fun reset()
}
