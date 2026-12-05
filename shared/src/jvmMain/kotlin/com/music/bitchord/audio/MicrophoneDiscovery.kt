package com.music.bitchord.audio

import java.util.Locale
import java.util.prefs.Preferences
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine

/** Whether this desktop has a capture device the app can see at all. */
enum class MicAvailability {
    /** At least one mixer exposes a line in one of the formats [MicDiscoveryRules] probes. */
    AVAILABLE,

    /** No capture-capable mixer: a PC with no microphone, or no audio stack listening. */
    NO_DEVICE,
}

/** One capture device, as the Identify-song picker names it. */
data class MicrophoneDevice(
    /** Stable enough to remember between sessions: the mixer's own name. */
    val id: String,
    val name: String,
)

/**
 * The desktop's microphone list and the remembered choice.
 *
 * `AudioSystem.getTargetDataLine(format)` only ever asks the system's preferred
 * mixer, which on Linux is regularly a locked raw ALSA node (`hw:0,0`) that
 * refuses 16-bit capture while PipeWire/PulseAudio is running beside it. This
 * enumerates every mixer instead, orders the PulseAudio/PipeWire/default ones
 * first, and lets the listener pin one when a machine has several.
 *
 * Nothing here opens a line: [PcmRecorder] does that, using [orderedMixers].
 */
object DesktopMicrophones {

    /** The stored id meaning "let the priority order decide". */
    const val AUTOMATIC = ""

    private val preferences: Preferences =
        Preferences.userRoot().node("com.music.bitchord.desktop.audio")

    /** The pinned device id, or [AUTOMATIC]. */
    var selectedId: String
        get() = preferences.get(KEY_DEVICE, AUTOMATIC) ?: AUTOMATIC
        set(value) {
            preferences.put(KEY_DEVICE, value)
        }

    /** Every capture-capable mixer, best first. */
    fun devices(): List<MicrophoneDevice> = orderedMixers().map { mixer ->
        MicrophoneDevice(mixer.mixerInfo.name, describe(mixer))
    }

    /** Whether any capture line exists, regardless of the pinned choice. */
    fun availability(): MicAvailability =
        if (orderedMixers().isEmpty()) MicAvailability.NO_DEVICE else MicAvailability.AVAILABLE

    /**
     * The mixers worth asking, in order.
     *
     * A pinned device that has since been unplugged is dropped rather than
     * blocking capture, so the ordering falls back to the default chain.
     */
    internal fun orderedMixers(pinned: String = selectedId): List<Mixer> {
        val capture = AudioSystem.getMixerInfo().mapNotNull { info ->
            val mixer = runCatching { AudioSystem.getMixer(info) }.getOrNull() ?: return@mapNotNull null
            val supports = MicDiscoveryRules.FORMAT_CANDIDATES.any { (rate, channels) ->
                runCatching {
                    mixer.isLineSupported(
                        DataLine.Info(TargetDataLine::class.java, audioFormat(rate, channels)),
                    )
                }.getOrDefault(false)
            }
            if (supports) mixer else null
        }
        val ordered = if (pinned.isBlank()) {
            capture.sortedWith(
                compareBy<Mixer> { mixer ->
                    MicDiscoveryRules.mixerPriority(mixer.mixerInfo.name, mixer.mixerInfo.description)
                }.thenBy { it.mixerInfo.name.lowercase(Locale.ROOT) },
            )
        } else {
            capture.filter { it.mixerInfo.name == pinned } +
                capture.filterNot { it.mixerInfo.name == pinned }.sortedWith(
                    compareBy<Mixer> { mixer ->
                        MicDiscoveryRules.mixerPriority(mixer.mixerInfo.name, mixer.mixerInfo.description)
                    }.thenBy { it.mixerInfo.name.lowercase(Locale.ROOT) },
                )
        }
        return ordered
    }

    private fun describe(mixer: Mixer): String {
        val info = mixer.mixerInfo
        val description = info.description.orEmpty()
        return if (description.isBlank() || description == info.name) info.name else "${info.name} — $description"
    }

    private const val KEY_DEVICE = "recognition_microphone"
}

/**
 * The parts of mixer/format selection that do not touch audio hardware.
 *
 * Kept pure and internal so the fallback order — the thing that decides whether
 * a PipeWire laptop records at all — is covered by a unit test on a build
 * machine with no microphone.
 */
internal object MicDiscoveryRules {

    /**
     * Formats probed before reporting an open error, best first.
     *
     * 48 kHz is what PipeWire and PulseAudio almost always expose, 44.1 kHz is
     * the other common device rate, and 16 kHz is the recognisers' own rate.
     * Signed 16-bit little-endian is the only encoding probed: both matching
     * stages consume it, and asking for float or big-endian lines widens the
     * failure surface without producing a different capture.
     */
    val FORMAT_CANDIDATES: List<Pair<Int, Int>> = listOf(
        48_000 to 1,
        48_000 to 2,
        44_100 to 1,
        44_100 to 2,
        16_000 to 1,
        16_000 to 2,
        32_000 to 1,
    )

    /**
     * Sort weight for a mixer, lowest first.
     *
     * On every desktop the high-level servers are preferred over the raw ALSA
     * nodes they own: `hw:`/`plughw:` mixers are the ones that are busy or
     * locked while PipeWire is running. Weighting is harmless on Windows and
     * macOS, where the same names simply do not occur.
     */
    fun mixerPriority(name: String, description: String = ""): Int {
        val text = "${name} $description".lowercase(Locale.ROOT)
        return when {
            "pipewire" in text -> 0
            "pulse" in text -> 1
            "default" in text -> 2
            text.startsWith("hw:") || text.startsWith("plughw:") ||
                " hw:" in text || " plughw:" in text -> 4
            else -> 3
        }
    }

    /** The names in the order the recorder should try them, for tests and logging. */
    fun orderMixerNames(names: List<Pair<String, String>>): List<String> =
        names.sortedWith(
            compareBy<Pair<String, String>> { (name, description) ->
                mixerPriority(name, description)
            }.thenBy { it.first.lowercase(Locale.ROOT) },
        ).map { it.first }

    /** Whether a set of per-mixer support answers amounts to a usable microphone. */
    fun hasCaptureDevice(supported: List<Boolean>): Boolean = supported.any { it }
}

/** The signed 16-bit little-endian PCM format every candidate asks for. */
internal fun audioFormat(rate: Int, channels: Int): javax.sound.sampled.AudioFormat =
    javax.sound.sampled.AudioFormat(rate.toFloat(), 16, channels, true, false)
