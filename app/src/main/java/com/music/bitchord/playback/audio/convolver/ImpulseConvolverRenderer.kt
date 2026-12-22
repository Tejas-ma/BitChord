package com.music.bitchord.playback.audio.convolver

/**
 * JNI bridge to the native uniform partitioned-FFT impulse-response convolver
 * (native/convolver/). Only user-supplied WAV IRs are loaded; no HRIR dataset
 * is bundled, so there is no binaural HRIR mode.
 *
 * [loadWavIr] runs on the control thread (parsing, resampling, normalization,
 * FFT partitioning). After that, [process] runs on the playback thread, takes
 * the Java array with critical access and performs no allocation or locking.
 */
class ImpulseConvolverRenderer(val sampleRate: Int) : ConvolverBackend {

    @Volatile
    private var handle: Long = if (available && sampleRate > 0) nativeCreate(sampleRate) else 0L

    override val isValid: Boolean
        get() = handle != 0L

    override val latencyFrames: Int
        get() {
            val h = handle
            return if (h != 0L) nativeLatencyFrames(h) else 0
        }

    override val irFrames: Int
        get() {
            val h = handle
            return if (h != 0L) nativeIrFrames(h) else 0
        }

    override fun loadWavIr(wav: ByteArray, sampleRate: Int): Int {
        val h = handle
        if (h == 0L || wav.isEmpty() || sampleRate != this.sampleRate) return 0
        return nativeLoadWav(h, wav, sampleRate)
    }

    /** Reserved yaw hook for a future HRIR renderer; no audio effect today. */
    override fun setYaw(degrees: Float) {
        val h = handle
        if (h != 0L) nativeSetYaw(h, degrees)
    }

    override val yawDegrees: Float
        get() {
            val h = handle
            return if (h != 0L) nativeYaw(h) else 0f
        }

    override fun process(interleaved: FloatArray, offsetFrames: Int, frames: Int, mix: Float) {
        val h = handle
        if (h == 0L || frames <= 0) return
        nativeProcess(h, interleaved, offsetFrames, frames, mix)
    }

    override fun flush() {
        val h = handle
        if (h != 0L) nativeClear(h)
    }

    override fun reset() {
        val h = handle
        if (h != 0L) nativeClear(h)
    }

    override fun close() {
        val h = handle
        handle = 0L
        if (h != 0L) nativeDestroy(h)
    }

    companion object {
        val available: Boolean = runCatching { System.loadLibrary("bitchord_convolver") }.isSuccess

        @JvmStatic private external fun nativeCreate(sampleRate: Int): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeLoadWav(handle: Long, wav: ByteArray, sampleRate: Int): Int
        @JvmStatic private external fun nativeLatencyFrames(handle: Long): Int
        @JvmStatic private external fun nativeIrFrames(handle: Long): Int
        @JvmStatic private external fun nativeSetYaw(handle: Long, degrees: Float)
        @JvmStatic private external fun nativeYaw(handle: Long): Float
        @JvmStatic private external fun nativeClear(handle: Long)
        @JvmStatic private external fun nativeProcess(
            handle: Long,
            interleaved: FloatArray,
            offsetFrames: Int,
            frames: Int,
            mix: Float,
        )
    }
}
