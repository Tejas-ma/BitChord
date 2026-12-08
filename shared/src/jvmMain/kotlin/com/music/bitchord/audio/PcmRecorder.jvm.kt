package com.music.bitchord.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine
import kotlin.math.roundToInt

/**
 * The desktop's microphone, read through `javax.sound.sampled`.
 *
 * The requested line is 16-bit mono little-endian, but the opened line's own
 * [AudioFormat] is the authority: some mixers refuse 16 kHz and hand back a
 * 44.1/48 kHz line instead, and a few expose only a stereo line. The returned
 * [PcmRecording] carries that actual rate, so the recognisers resample from it
 * rather than mislabelling it.
 *
 * Candidates are probed rather than assumed: every capture-capable mixer is
 * enumerated (PulseAudio/PipeWire/default first on Linux), and each one is asked
 * for 48, 44.1 and 16 kHz in mono and stereo before an open error is reported.
 *
 * A machine with no capture device (or no permission to use one) answers
 * [isAvailable] false rather than throwing.
 */
actual class PcmRecorder actual constructor() {

    /**
     * Whether any mixer exposes a capture line in a format this recorder probes.
     *
     * Enumerated rather than asked of the system default: a PC with no
     * microphone has no capture-capable mixer at all, which is the state the
     * Identify-song sheet reports as "No microphone detected" instead of an
     * open error.
     */
    actual val isAvailable: Boolean
        get() = runCatching {
            DesktopMicrophones.availability() == MicAvailability.AVAILABLE
        }.getOrDefault(false)

    /**
     * The line in flight, if any, so [stop] can close it from another thread.
     *
     * Volatile because the capture loop (an IO thread) publishes it and the
     * sheet's dispose (the UI thread) reads it: without the barrier the close
     * path could still see null and leave the line open.
     */
    @Volatile
    private var active: TargetDataLine? = null

    actual fun stop() {
        val line = active ?: return
        active = null
        runCatching { line.stop() }
        runCatching { line.flush() }
        runCatching { line.close() }
    }

    actual suspend fun record(
        durationMs: Int,
        onAmplitude: (Float) -> Unit,
        checkpointMs: Int,
        onCheckpoint: ((PcmRecording) -> Unit)?,
    ): PcmRecording? =
        withContext(Dispatchers.IO) {
            if (durationMs <= 0) return@withContext null
            // A cancelled attempt leaves its blocking `read` running on another
            // IO thread — a coroutine cancellation cannot interrupt it — so its
            // line is still open when the listener presses Retry. Closing it
            // first both frees the device for the new line and makes that read
            // return an error, which is what finally releases it.
            stop()
            // Every capture-capable mixer, in platform priority order, then every
            // supported PCM format on it. A raw ALSA node that is busy simply
            // falls through to PulseAudio/PipeWire on the next turn of the loop.
            val mixers = runCatching { DesktopMicrophones.orderedMixers() }.getOrDefault(emptyList())
            for (mixer in mixers) {
                for ((rate, channels) in MicDiscoveryRules.FORMAT_CANDIDATES) {
                    val line = openLine(mixer, rate, channels) ?: continue
                    val recording = readLine(line, durationMs, onAmplitude, checkpointMs, onCheckpoint)
                    if (recording != null) return@withContext recording
                }
            }
            null
        }

    /** Reads one window from [line], or null when this line produced nothing. */
    private fun readLine(
        line: TargetDataLine,
        durationMs: Int,
        onAmplitude: (Float) -> Unit,
        checkpointMs: Int,
        onCheckpoint: ((PcmRecording) -> Unit)?,
    ): PcmRecording? {
        active = line
        val format = line.format
        val rate = format.sampleRate.roundToInt()
        val channels = format.channels
        val bytesPerSample = format.sampleSizeInBits / 8
        val frameSize = format.frameSize
        if (rate <= 0 || channels <= 0 || bytesPerSample != 2 || frameSize <= 0) {
            active = null
            release(line)
            return null
        }

        val framesWanted = (rate.toLong() * durationMs / 1_000L).toInt()
        if (framesWanted <= 0) {
            active = null
            release(line)
            return null
        }
        val samples = ShortArray(framesWanted)
        // The line's wake-up transient is read and dropped, as on the phone:
        // the mixer has to be drained while it settles, but the ramp in from
        // silence only dilutes the fingerprint.
        var leadRemaining = (rate.toLong() * LEAD_IN_TRIM_MS / 1_000L).toInt()
        val checkpointFrames = if (onCheckpoint != null && checkpointMs > 0) {
            (rate.toLong() * checkpointMs / 1_000L).toInt()
        } else {
            0
        }
        var checkpointFired = false
        // Multiple of the frame size so read() never splits a frame.
        val bytes = ByteArray(maxOf(4_096, frameSize * 512).let { it - it % frameSize })
        var written = 0
        try {
            line.start()
            if (!line.isRunning) return null
            while (written < framesWanted) {
                val maxBytes = minOf(bytes.size, (framesWanted - written) * frameSize)
                if (maxBytes <= 0) break
                val read = line.read(bytes, 0, maxBytes)
                if (read <= 0) break
                val frames = read / frameSize
                if (frames <= 0) break
                val chunkStart = written
                for (frame in 0 until frames) {
                    var sum = 0
                    for (channel in 0 until channels) {
                        val at = frame * frameSize + channel * bytesPerSample
                        val first = bytes[at].toInt() and 0xFF
                        val second = bytes[at + 1].toInt() and 0xFF
                        val value = if (format.isBigEndian) {
                            ((first shl 8) or second).toShort()
                        } else {
                            ((second shl 8) or first).toShort()
                        }
                        sum += value.toInt()
                    }
                    if (leadRemaining > 0) {
                        leadRemaining--
                        continue
                    }
                    samples[written++] = (sum / channels).toShort()
                    if (written >= framesWanted) break
                }
                if (written > chunkStart) onAmplitude(amplitudeOf(samples, chunkStart, written))
                if (!checkpointFired && onCheckpoint != null && checkpointFrames > 0 && written >= checkpointFrames) {
                    checkpointFired = true
                    // The caller must hand this to another coroutine and return:
                    // fingerprinting here would stall the reads.
                    onCheckpoint(PcmRecording(samples.copyOf(written), rate))
                }
            }
        } catch (unavailable: Exception) {
            return null
        } finally {
            // Only clear the field if it is still this line: a retry that opened
            // its own line in the meantime must keep it, or [stop] would go on
            // looking at a line that has already been closed.
            if (active === line) active = null
            release(line)
        }
        return if (written <= 0) null else PcmRecording(samples.copyOf(written), rate)
    }

    /**
     * Opens the line for one candidate, or null when the mixer refuses it.
     *
     * The line's returned format may still differ from the requested one;
     * [readLine] reads it back and tags the samples with it.
     */
    private fun openLine(mixer: Mixer, rate: Int, channels: Int): TargetDataLine? {
        val format = formatAt(rate, channels)
        val info = DataLine.Info(TargetDataLine::class.java, format)
        if (!runCatching { mixer.isLineSupported(info) }.getOrDefault(false)) return null
        val line = try {
            mixer.getLine(info) as? TargetDataLine
        } catch (unavailable: Exception) {
            null
        } ?: return null
        return try {
            line.open(format)
            line
        } catch (unavailable: Exception) {
            // Busy, permission-denied and format-refused mixers all land here;
            // the next mixer/format is still worth trying.
            runCatching { line.close() }
            null
        }
    }

    /**
     * Stops the line, discards what is still buffered and closes it.
     *
     * Flush rather than drain: drain waits for the buffered frames to be
     * played, which on a capture line nobody is reading means the close hangs
     * for as long as the buffer lasts. Nothing needs those last frames — the
     * capture window is already full when this runs.
     */
    private fun release(line: TargetDataLine) {
        runCatching { line.stop() }
        runCatching { line.flush() }
        runCatching { line.close() }
    }

    private fun formatAt(rate: Int, channels: Int): AudioFormat =
        AudioFormat(rate.toFloat(), 16, channels, true, false)

}
