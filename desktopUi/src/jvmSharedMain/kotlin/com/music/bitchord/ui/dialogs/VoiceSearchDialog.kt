package com.music.bitchord.ui.dialogs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.audio.DesktopMicrophones
import com.music.bitchord.audio.LiveLevelMeter
import com.music.bitchord.audio.MicrophoneDevice
import com.music.bitchord.audio.RecognitionResult
import com.music.bitchord.audio.RecognitionStage
import com.music.bitchord.audio.RecognizedSong
import com.music.bitchord.audio.SongRecognition
import com.music.bitchord.audio.speechToText
import com.music.bitchord.ui.player.PlayerSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Which of the microphone's two jobs a dialog was opened for. */
enum class VoiceAction { VOICE_SEARCH, IDENTIFY_SONG }

/** What the panel is doing right now; exactly one of these is on screen. */
private enum class VoiceStage {
    /** The microphone is open and the bars move with what it hears. */
    LISTENING,

    /** The capture is over and Shazam is being asked. */
    MATCHING,

    /** Speech was transcribed; the words can be searched for. */
    HEARD,

    /** Shazam named the track. */
    IDENTIFIED,

    /** A failure a retry can fix — or explain why it cannot. */
    PROBLEM,

    /** This build has no speech recogniser at all. */
    UNAVAILABLE,
}

/** How many recent amplitude readings the waveform keeps. */
private const val WAVE_BARS = 44

/** The panel's dark glass, matching the desktop player's own surfaces. */
private val GlassBackground = Color(0xF214141B)
private val GlassEdge = Color(0x33FFFFFF)
private val Accent = Color(0xFF7C8CFF)

/**
 * The desktop's microphone, in one panel: either speech-to-text into the search
 * field, or a Shazam listen that answers with a track to search for.
 *
 * The listening happens in a coroutine started when the panel opens, so the
 * panel itself only draws what that coroutine reports — a live waveform while
 * the microphone is open, a progress bar while Shazam is asked, the words or
 * the track it found, and a retry for anything that failed. Closing the panel
 * stops the microphone rather than waiting for the capture to finish.
 */
@Composable
fun VoiceSearchDialog(
    action: VoiceAction,
    onDismiss: () -> Unit,
    /** Put [text] in the search field and run the search. */
    onQuery: (String) -> Unit,
    /**
     * Offered when this build has no speech recogniser, so the microphone's
     * other job — which does work here — is one tap away rather than a trip
     * back to the search field.
     */
    onIdentifySong: (() -> Unit)? = null,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf(VoiceStage.LISTENING) }
    var partial by remember { mutableStateOf("") }
    var heard by remember { mutableStateOf<String?>(null) }
    var identified by remember { mutableStateOf<RecognizedSong?>(null) }
    var matchedStage by remember { mutableStateOf(RecognitionStage.FINGERPRINT) }
    var heardLyrics by remember { mutableStateOf<String?>(null) }
    var liveStage by remember { mutableStateOf(RecognitionStage.FINGERPRINT) }
    var problem by remember { mutableStateOf<String?>(null) }
    var captureProgress by remember { mutableFloatStateOf(0f) }
    val levels = remember { mutableStateListOf<Float>() }
    // The input picker: only worth showing when the machine actually has more
    // than one capture mixer, which is common on Linux (PipeWire plus the raw
    // ALSA nodes it owns) and on a desktop with an interface and a webcam.
    var devices by remember { mutableStateOf<List<MicrophoneDevice>>(emptyList()) }
    var selectedDevice by remember { mutableStateOf(DesktopMicrophones.selectedId) }

    val recognition = remember { SongRecognition() }
    val speech = remember { speechToText() }
    val meter = remember { LiveLevelMeter() }

    LaunchedEffect(action, attempt) {
        stage = VoiceStage.LISTENING
        partial = ""
        heard = null
        identified = null
        matchedStage = RecognitionStage.FINGERPRINT
        heardLyrics = null
        liveStage = RecognitionStage.FINGERPRINT
        problem = null
        captureProgress = 0f
        levels.clear()
        // The raw readings on both paths go through the same meter, so the song
        // capture's RMS is drawn on the recogniser's scale instead of sitting
        // near the bottom of the panel.
        meter.reset()
        when (action) {
            VoiceAction.VOICE_SEARCH -> {
                if (!speech.isAvailable) {
                    stage = VoiceStage.UNAVAILABLE
                    return@LaunchedEffect
                }
                val text = speech.listen(
                    // The words appear as they are recognised, rather than only
                    // once the recogniser decides the sentence is over.
                    onPartial = { partial = it },
                    onRms = { reading -> levels.push(meter.accept(reading)) },
                )
                if (text.isNullOrBlank()) {
                    stage = VoiceStage.PROBLEM
                    problem = "Nothing was heard. Try again, a little closer to the microphone."
                } else {
                    heard = text
                    stage = VoiceStage.HEARD
                }
            }

            VoiceAction.IDENTIFY_SONG -> {
                when (
                    val result = recognition.listen(
                        onAmplitude = { level ->
                            levels.push(meter.accept(level))
                            // The capture is a fixed few seconds; the bar is how
                            // much of it has been heard rather than a guess.
                            captureProgress = (captureProgress + 1f / (CAPTURE_BAR_TICKS)).coerceIn(0f, 1f)
                        },
                        onCaptureComplete = { stage = VoiceStage.MATCHING },
                        // Which fallback is working, so "matching" is never a
                        // single unexplained spinner: the cascade tries the
                        // recording, a configured ACRCloud, the hummed melody
                        // and then the sung words, in that order.
                        onStage = { started -> liveStage = started },
                    )
                ) {
                    is RecognitionResult.Match -> {
                        identified = result.song
                        matchedStage = result.stage
                        heardLyrics = result.heardLyrics
                        stage = VoiceStage.IDENTIFIED
                    }

                    is RecognitionResult.NoMatch -> {
                        stage = VoiceStage.PROBLEM
                        problem = result.hint
                            ?: "Nothing recognised that. Try again while the track plays, or hum or sing a line of it."
                    }

                    RecognitionResult.NoMicrophone -> {
                        stage = VoiceStage.PROBLEM
                        problem = "No microphone detected. Connect one, or enable an input in " +
                            "your system's sound settings, then choose Try again."
                    }

                    RecognitionResult.Silent -> {
                        stage = VoiceStage.PROBLEM
                        problem = "That was silence — turn the music up, or hold the microphone closer."
                    }

                    RecognitionResult.Unsupported -> {
                        stage = VoiceStage.PROBLEM
                        problem = "No microphone is available to this build."
                    }

                    is RecognitionResult.Failed -> {
                        stage = VoiceStage.PROBLEM
                        problem = result.reason.ifBlank {
                            "The microphone could not be opened. It may be in use by another " +
                                "app, blocked by a permission prompt, or not support the " +
                                "formats BitChord records. Try again, or pick another input."
                        }
                    }
                }
            }
        }
    }

    // Enumerated off the UI thread: asking every mixer what it supports can walk
    // the whole audio stack, and on a fresh PipeWire session it is not instant.
    LaunchedEffect(Unit) {
        devices = withContext(Dispatchers.IO) {
            runCatching { DesktopMicrophones.devices() }.getOrDefault(emptyList())
        }
    }

    // Closing the panel releases the microphone now, rather than when the
    // cancelled capture next resumes.
    DisposableEffect(action) {
        onDispose {
            speech.cancel()
            recognition.stop()
            // Nothing of this attempt's level survives it: the next sheet opens
            // on a flat line rather than on the last frame of this one.
            meter.reset()
        }
    }

    val listening = stage == VoiceStage.LISTENING || stage == VoiceStage.MATCHING

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GlassBackground,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(
                            color = if (listening) Accent else GlassEdge,
                            shape = RoundedCornerShape(50),
                        ),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (action == VoiceAction.IDENTIFY_SONG) "Identify song" else "Voice search",
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Waveform(
                    levels = levels,
                    active = stage == VoiceStage.LISTENING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .padding(top = 4.dp),
                )
                if (action == VoiceAction.IDENTIFY_SONG && devices.size > 1) {
                    MicrophonePicker(
                        devices = devices,
                        selectedId = selectedDevice,
                        onSelect = { id ->
                            selectedDevice = id
                            DesktopMicrophones.selectedId = id
                            // Re-opens with the chosen mixer; the previous line is
                            // closed by the old attempt's dispose before this runs.
                            attempt++
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))
                when (stage) {
                    VoiceStage.LISTENING -> {
                        Text(
                            text = if (action == VoiceAction.IDENTIFY_SONG) {
                                "Listening… hold the music up to the microphone."
                            } else {
                                partial.ifBlank { "Listening… say what you want to hear." }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.86f),
                        )
                        if (action == VoiceAction.IDENTIFY_SONG) {
                            Spacer(Modifier.height(10.dp))
                            // How much of the fixed capture has been recorded, so five
                            // seconds of listening does not look like a hang.
                            LinearProgressIndicator(
                                progress = { captureProgress },
                                modifier = Modifier.fillMaxWidth(),
                                color = Accent,
                                trackColor = Color.White.copy(alpha = 0.12f),
                            )
                        }
                    }

                    VoiceStage.MATCHING -> {
                        Text(
                            when (liveStage) {
                                RecognitionStage.FINGERPRINT -> "Checking which track that is…"
                                RecognitionStage.ACRCLOUD -> "Checking the hum against ACRCloud…"
                                RecognitionStage.MELODY -> "Matching the melody…"
                                RecognitionStage.LYRICS -> "Matching the words to a track…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.86f),
                        )
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Accent,
                            trackColor = Color.White.copy(alpha = 0.12f),
                        )
                    }

                    VoiceStage.HEARD -> {
                        Text(
                            "Heard",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.55f),
                            letterSpacing = 1.2.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            heard.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    VoiceStage.IDENTIFIED -> {
                        Text(
                            "That's",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.55f),
                            letterSpacing = 1.2.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            identified?.title.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        identified?.artist?.takeIf(String::isNotBlank)?.let { artist ->
                            Text(
                                artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                        }
                        heardLyrics?.takeIf(String::isNotBlank)?.let { words ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "\u201C$words\u201D",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when (matchedStage) {
                                RecognitionStage.FINGERPRINT -> "Matched from the recording itself."
                                RecognitionStage.ACRCLOUD -> "Matched through ACRCloud."
                                RecognitionStage.MELODY -> "Matched from the melody you hummed."
                                RecognitionStage.LYRICS -> "Matched from the words you sang."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.5f),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Searching your sources will find it on whichever catalogue has it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.5f),
                        )
                    }

                    VoiceStage.PROBLEM -> {
                        Text(
                            problem.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Nothing was saved. Trying again starts a fresh listen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.5f),
                        )
                    }

                    VoiceStage.UNAVAILABLE -> {
                        Text(
                            "This build has no speech recogniser, so voice search cannot listen. " +
                                "Identify song records the microphone and asks Shazam, which works here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (stage) {
                    VoiceStage.IDENTIFIED -> {
                        TextButton(onClick = { attempt++ }) { Text("Try again") }
                        TextButton(onClick = {
                            identified?.let { onQuery(it.searchQuery) }
                            onDismiss()
                        }) { Text("Search for it") }
                    }

                    VoiceStage.HEARD -> {
                        TextButton(onClick = { attempt++ }) { Text("Try again") }
                        TextButton(onClick = {
                            onQuery(heard.orEmpty())
                            onDismiss()
                        }) { Text("Search") }
                    }

                    VoiceStage.PROBLEM -> {
                        TextButton(onClick = onDismiss) { Text("Close") }
                        TextButton(onClick = { attempt++ }) { Text("Try again") }
                    }

                    VoiceStage.UNAVAILABLE -> {
                        TextButton(onClick = onDismiss) { Text("Close") }
                        if (onIdentifySong != null) {
                            TextButton(onClick = {
                                onIdentifySong()
                            }) { Text("Identify a song") }
                        }
                    }

                    VoiceStage.LISTENING -> {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        TextButton(onClick = { attempt++ }) { Text("Start over") }
                    }

                    VoiceStage.MATCHING -> {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                    }
                }
            }
        },
    )
}

/**
 * The microphone's input picker, shown only when the machine has more than one.
 *
 * On Linux this is the difference between PipeWire's working line and a raw
 * `hw:` node that refuses capture; on Windows and macOS it lets somebody pick
 * the interface they are actually listening through.
 */
@Composable
private fun MicrophonePicker(
    devices: List<MicrophoneDevice>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = devices.firstOrNull { it.id == selectedId }?.name
        ?: "Automatic"
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                "Input: $label",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Automatic") },
                onClick = {
                    open = false
                    onSelect(DesktopMicrophones.AUTOMATIC)
                },
            )
            devices.forEach { device ->
                DropdownMenuItem(
                    text = { Text(device.name, maxLines = 1) },
                    onClick = {
                        open = false
                        onSelect(device.id)
                    },
                )
            }
        }
    }
}

/**
 * A live, mirrored bar waveform fed by the capture's own amplitude readings.
 *
 * Each bar eases toward its latest reading rather than jumping to it — a fast
 * attack and a slower release, which is how a hardware level meter behaves — so
 * a voice or a track reads as movement instead of a flicker. When the sheet is
 * not listening (matching, an error, no microphone) the bars fall back to a thin
 * centre line, and "Reduce animation" removes the easing loop altogether and
 * draws the flat line directly.
 *
 * The readings themselves are already normalised to 0..1 by [LiveLevelMeter]
 * and the capture's [com.music.bitchord.audio.amplitudeOf], so this only has to
 * smooth and draw them.
 */
@Composable
private fun Waveform(
    levels: List<Float>,
    active: Boolean,
    modifier: Modifier,
) {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val shown = remember {
        mutableStateListOf<Float>().apply { repeat(WAVE_BARS) { add(0f) } }
    }
    LaunchedEffect(active, reduceAnimation) {
        if (reduceAnimation) {
            // No easing loop: a still frame at the current average, or a flat line
            // when there is nothing to show.
            val average = if (active) {
                levels.takeLast(WAVE_BARS).average().takeIf { !it.isNaN() }?.toFloat() ?: 0f
            } else {
                0f
            }
            for (index in shown.indices) shown[index] = average.coerceIn(0f, 1f)
            return@LaunchedEffect
        }
        while (isActive) {
            withFrameNanos { }
            val source = levels.toList()
            val start = (source.size - WAVE_BARS).coerceAtLeast(0)
            for (index in shown.indices) {
                val target = if (active) {
                    source.getOrNull(start + index)?.coerceIn(0f, 1f) ?: 0f
                } else {
                    0f
                }
                val current = shown[index]
                val share = if (target > current) 0.30f else 0.09f
                shown[index] = current + (target - current) * share
            }
        }
    }

    Canvas(modifier) {
        val count = WAVE_BARS
        val step = size.width / count
        val barWidth = (step * 0.52f).coerceAtLeast(1f)
        val mid = size.height / 2f
        val tallest = shown.maxOrNull() ?: 0f
        if (!active || tallest < 0.01f) {
            // Calm, not empty: a hairline reads as "waiting" where a blank box
            // reads as broken.
            drawRoundRect(
                color = Accent.copy(alpha = 0.22f),
                topLeft = Offset(0f, mid - barWidth / 2f),
                size = Size(size.width, barWidth),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
            return@Canvas
        }
        for (index in 0 until count) {
            val level = shown[index].coerceIn(0f, 1f)
            val half = (size.height / 2f) * (level * 0.94f + 0.03f)
            drawRoundRect(
                color = Accent.copy(alpha = 0.9f),
                topLeft = Offset(index * step + (step - barWidth) / 2f, mid - half),
                size = Size(barWidth, half * 2f),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

/** Keeps the newest [WAVE_BARS] readings, dropping the oldest as they age out. */
private fun SnapshotStateList<Float>.push(level: Float) {
    add(level.coerceIn(0f, 1f))
    if (size > WAVE_BARS * 2) {
        removeAll(subList(0, size - WAVE_BARS * 2).toList())
    }
}

/**
 * Roughly how many amplitude readings the five-second capture makes, so the
 * progress bar fills at about the pace the recording is actually filling.
 */
private const val CAPTURE_BAR_TICKS = 120f
