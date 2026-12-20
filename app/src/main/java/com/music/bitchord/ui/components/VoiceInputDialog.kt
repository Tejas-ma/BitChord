package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.audio.AcrCloudConfig
import com.music.bitchord.audio.LiveLevelMeter
import com.music.bitchord.audio.RecognitionResult
import com.music.bitchord.audio.RecognitionStage
import com.music.bitchord.audio.SongRecognition
import com.music.bitchord.audio.speechToText
import com.music.bitchord.data.settings.AppSettings
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

private enum class Tab { VOICE, SONG }

/** The sheet's own palette: charcoal, matte grey and white, nothing else. */
private val SheetBackground = Color(0xFF161618)
private val SwitcherWell = Color(0xFF1C1C1E)
private val SelectedPill = Color(0xFF2C2C2E)
private val MutedText = Color(0xFF9A9AA0)

private val TWO_PI = (2.0 * PI).toFloat()
private const val WAVE_STEPS = 96
private const val MAX_FRAME_DT_NANOS = 100_000_000L

/** What the sheet is doing, so the waveform can show the right stage. */
internal enum class WaveStage { LISTENING, MATCHING, PROBLEM }

/** Start, middle and end colours of the horizontal stroke gradient. */
internal data class WavePalette(
    val startArgb: Long,
    val middleArgb: Long,
    val endArgb: Long,
    val amplitudeScale: Float,
)

private val ListeningPalette = WavePalette(0xFFFF4D8DL, 0xFF8B5CF6L, 0xFF22D3EEL, 1f)
private val MatchingPalette = WavePalette(0xFFF59E0BL, 0xFFF59E0BL, 0xFFFB923CL, 1f)
private val ProblemPalette = WavePalette(0xFFD89A9AL, 0xFFD89A9AL, 0xFFD89A9AL, 0.35f)

/** Deterministic stage palette mapping; the same stage always draws the same colours. */
internal fun paletteFor(stage: WaveStage): WavePalette = when (stage) {
    WaveStage.LISTENING -> ListeningPalette
    WaveStage.MATCHING -> MatchingPalette
    WaveStage.PROBLEM -> ProblemPalette
}

/**
 * Pure waveform maths, kept out of the draw code so JVM tests can check it.
 *
 * Levels and amplitudes are always 0..1. Smoothing is per display frame with
 * frame-time based attack and release, so the wave reacts at the same speed
 * whatever the screen refresh rate or microphone buffer rate is.
 */
internal object WaveDynamics {
    const val FLOOR_DRIVE = 0.12f
    const val AMPLITUDE_RANGE = 0.88f
    const val AMPLITUDE_EXPONENT = 0.6f
    const val REDUCE_RELEASE_MS = 200f
    const val MAX_FRAME_DT_SECONDS = 0.1f
    const val MAX_PHASE_STEP = 0.5f
    const val MAX_PHASE_SPEED = 4.8f
    const val MIN_LOBES = 1.25f
    const val MAX_LOBES = 1.55f
    const val BREATHING_DEPTH = 0.035f
    const val BREATHING_RADIANS_PER_SEC = 1.6f

    /** Base wave speed: one full cycle every 2.4 seconds, as before. */
    val BASE_PHASE_SPEED = (2.0 * PI / 2.4).toFloat()
    val PHASE_SPEED_GAIN = MAX_PHASE_SPEED - BASE_PHASE_SPEED

    private fun level(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)

    /** Per-layer attack and release time constants in milliseconds. */
    fun attackMs(layer: Int): Float = when (layer) {
        0 -> 25f
        1 -> 45f
        else -> 70f
    }

    fun releaseMs(layer: Int): Float = when (layer) {
        0 -> 140f
        1 -> 200f
        else -> 260f
    }

    /** One exponential smoothing step for a display frame. */
    fun smooth(
        current: Float,
        target: Float,
        dtSeconds: Float,
        attackMs: Float,
        releaseMs: Float,
    ): Float {
        val currentLevel = level(current)
        val targetLevel = level(target)
        if (!dtSeconds.isFinite() || dtSeconds <= 0f || currentLevel == targetLevel) return currentLevel
        val tauMs = if (targetLevel > currentLevel) attackMs.coerceAtLeast(0.001f) else releaseMs.coerceAtLeast(0.001f)
        val share = 1f - exp(-dtSeconds * 1000f / tauMs)
        return (currentLevel + (targetLevel - currentLevel) * share).coerceIn(0f, 1f)
    }

    fun smoothLayer(
        layer: Int,
        current: Float,
        target: Float,
        dtSeconds: Float,
        reduceAnimation: Boolean,
    ): Float = smooth(
        current = current,
        target = target,
        dtSeconds = dtSeconds,
        attackMs = attackMs(layer),
        releaseMs = if (reduceAnimation) REDUCE_RELEASE_MS else releaseMs(layer),
    )

    /** Perceptual curve: quiet speech sits visibly above the floor. */
    fun amplitudeCurve(level: Float): Float {
        val clamped = level(level)
        if (clamped <= 0f) return 0f
        return clamped.pow(AMPLITUDE_EXPONENT).coerceIn(0f, 1f)
    }

    /** Slow breathing lift, largest while the input is quiet. */
    fun breathingFor(level: Float, timeSeconds: Float): Float {
        val quiet = 1f - level(level)
        return BREATHING_DEPTH * quiet * (0.5f + 0.5f * sin(timeSeconds * BREATHING_RADIANS_PER_SEC))
    }

    /** Base drive (0.12 floor) plus a slow breathing lift when the input is quiet. */
    fun driveFor(level: Float, timeSeconds: Float, reduceAnimation: Boolean): Float {
        val clamped = level(level)
        val base = FLOOR_DRIVE + AMPLITUDE_RANGE * amplitudeCurve(clamped)
        if (reduceAnimation) return base.coerceIn(0f, 1f)
        return (base + breathingFor(clamped, timeSeconds)).coerceIn(0f, 1f)
    }

    /** Base speed plus a sound-driven boost, clamped so the wave never jerks. */
    fun phaseSpeed(level: Float, reduceAnimation: Boolean = false): Float {
        if (reduceAnimation) return BASE_PHASE_SPEED
        val boosted = BASE_PHASE_SPEED + PHASE_SPEED_GAIN * level(level)
        return boosted.coerceIn(BASE_PHASE_SPEED, MAX_PHASE_SPEED)
    }

    /** Phase step for one frame, with a bounded time step and a bounded step size. */
    fun phaseAdvance(level: Float, dtSeconds: Float, reduceAnimation: Boolean = false): Float {
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) return 0f
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_DT_SECONDS)
        return (phaseSpeed(level, reduceAnimation) * dt).coerceIn(0f, MAX_PHASE_STEP)
    }

    /** Lobe count rises slightly with level; reduce animation keeps the base shape. */
    fun lobeCount(level: Float, reduceAnimation: Boolean = false): Float {
        if (reduceAnimation) return MIN_LOBES
        return MIN_LOBES + (MAX_LOBES - MIN_LOBES) * level(level)
    }

    /** Mic ring scale, 1.0 to 1.08, driven by the smoothed level. */
    fun ringScale(level: Float): Float = 1f + 0.08f * level(level)
}

/**
 * The search field's microphone: say what to search for, or let the app name
 * what is playing, what was hummed or what was sung.
 *
 * There is no mode to choose. The song tab is one "identify" tap: the capture
 * runs once, Shazam answers a recording played out loud, and the same audio
 * falls through to ACRCloud (when keys are configured), the hummed melody and
 * finally the sung words inside [SongRecognition] — the sheet only shows which
 * stage is working and where the answer came from.
 *
 * Every answer ends in [onQuery] — the field is filled and the unified search
 * runs — so a match from any path lands on the same all-sources page instead of
 * sending the listener out to another app.
 *
 * The card is deliberately monochrome: a dark-glass sheet with one flowing
 * waveform, scaled by the microphone's RMS level. That is not decoration — a
 * recogniser that shows nothing for eight seconds reads as broken, and the
 * waveform is the only evidence the listener has that the microphone is open.
 */
@Composable
fun VoiceInputDialog(
    onDismiss: () -> Unit,
    /** Fill the search field with this and search. */
    onQuery: (String) -> Unit,
    /**
     * Stops BitChord before the microphone opens.
     *
     * Without it the app recognises its own output: a track playing through the
     * speaker is the loudest thing the microphone hears, so "what is this?"
     * answers with the song already on screen, and a hum is buried under it.
     */
    onPausePlayback: () -> Unit = {},
) {
    val context = LocalContext.current
    val speech = remember { speechToText() }
    val recognition = remember { SongRecognition() }

    val acrCloudHost by AppSettings.acrCloudHost.collectAsStateWithLifecycle()
    val acrCloudAccessKey by AppSettings.acrCloudAccessKey.collectAsStateWithLifecycle()
    val acrCloudAccessSecret by AppSettings.acrCloudAccessSecret.collectAsStateWithLifecycle()
    val acrCloudEnabled by AppSettings.acrCloudEnabled.collectAsStateWithLifecycle()
    // The switch and the three fields are one answer; read it through the
    // setting's own gate so the sheet cannot drift from the settings row.
    val acrCloudReady = acrCloudEnabled && AppSettings.hasValidAcrCloudConfig
    val acrCloud = remember(acrCloudReady, acrCloudHost, acrCloudAccessKey, acrCloudAccessSecret) {
        if (acrCloudReady) {
            AcrCloudConfig(host = acrCloudHost, accessKey = acrCloudAccessKey, accessSecret = acrCloudAccessSecret)
        } else {
            null
        }
    }

    var tab by remember { mutableStateOf(Tab.VOICE) }
    var listening by remember { mutableStateOf(false) }
    var matching by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf(RecognitionStage.FINGERPRINT) }
    var heard by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    // One meter for the sheet, reset per attempt: the capture's raw RMS and
    // the speech recogniser's own scale both go through it, so the waveform
    // moves the same way whichever tab is listening. Smoothing is disabled in
    // the meter (attack/release = 1) because the draw loop now does the visible
    // attack and release at display frame rate; noise floor and normalisation
    // are unchanged.
    val meter = remember { LiveLevelMeter(attack = 1f, release = 1f) }
    val rawLevel = remember { AtomicInteger(0) }

    /** A recognised answer: fill the field, run the search, and get out of the way. */
    fun searchAndClose(query: String) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) onQuery(trimmed)
        onDismiss()
    }

    LaunchedEffect(tab, attempt, acrCloud) {
        listening = true
        matching = false
        stage = RecognitionStage.FINGERPRINT
        rawLevel.set(0)
        heard = ""
        problem = null
        // The capture thread hands over a level per audio buffer — dozens a
        // second at 48 kHz. The newest normalised level goes into an atomic
        // holder with a non-blocking store; the draw loop reads it once per
        // display frame and does all visible attack and release there.
        meter.reset()
        val publishLevel: (Float) -> Unit = { value ->
            rawLevel.set(meter.accept(value).toRawBits())
        }
        // Paused before the capture starts, not after: the first second of a
        // Shazam capture is the one that matters most.
        onPausePlayback()
        // One microphone, one owner. A recogniser left alive by the previous
        // attempt holds the microphone — and Android's green indicator — and
        // the song capture then reads a line that never starts, which is
        // exactly the flat waveform this sheet must never show. Every path
        // begins by tearing down whatever the last one opened.
        runCatching { speech.cancel() }
        runCatching { recognition.stop() }
        try {
            when (tab) {
                Tab.VOICE -> {
                    if (!speech.isAvailable) {
                        problem = context.getString(R.string.voice_no_recognizer)
                        return@LaunchedEffect
                    }
                    val text = speech.listen(
                        onPartial = { heard = it },
                        onRms = publishLevel,
                    )
                    if (text.isNullOrBlank()) {
                        problem = context.getString(R.string.voice_nothing_heard)
                    } else {
                        searchAndClose(text)
                    }
                }

                Tab.SONG -> when (
                    val result = recognition.listen(
                        acrCloud = acrCloud,
                        onAmplitude = publishLevel,
                        onCaptureComplete = { matching = true },
                        onStage = { started -> stage = started },
                    )
                ) {
                    is RecognitionResult.Match -> searchAndClose(result.song.searchQuery)

                    is RecognitionResult.NoMatch -> problem =
                        result.hint ?: context.getString(R.string.song_no_match)

                    RecognitionResult.Silent -> problem = context.getString(R.string.song_silent)

                    RecognitionResult.Unsupported -> problem = context.getString(R.string.song_mic_unavailable)

                    RecognitionResult.NoMicrophone -> problem = context.getString(R.string.song_mic_unavailable)

                    is RecognitionResult.Failed -> problem = result.reason
                }
            }
        } finally {
            listening = false
            matching = false
            rawLevel.set(0)
            meter.reset()
            // Also covers a cancelled capture: the microphone must not stay
            // open because a coroutine has not resumed yet.
            runCatching { recognition.stop() }
            runCatching { speech.cancel() }
        }
    }

    // The microphone has to go quiet the moment the sheet does, not when the
    // cancelled coroutine next resumes: Android's green indicator is the thing
    // being asked about, and a recogniser left alive holds it for seconds.
    DisposableEffect(Unit) {
        onDispose {
            runCatching { recognition.stop() }
            runCatching { speech.cancel() }
        }
    }

    val shape = RoundedCornerShape(28.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 440.dp)
                        .navigationBarsPadding()
                        .clip(shape)
                        .background(SheetBackground.copy(alpha = 0.98f))
                        .border(1.dp, Color.White.copy(alpha = 0.09f), shape)
                        // Swallows taps on the sheet itself; only the scrim dismisses.
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = {},
                        )
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TabSwitcher(
                        tab = tab,
                        onTab = { chosen ->
                            if (chosen != tab) {
                                tab = chosen
                                attempt++
                            }
                        },
                    )

                    Spacer(Modifier.height(18.dp))
                    val waveStage = when {
                        problem != null -> WaveStage.PROBLEM
                        matching -> WaveStage.MATCHING
                        else -> WaveStage.LISTENING
                    }
                    FlowingWaveform(
                        rawLevel = rawLevel,
                        listening = listening,
                        stage = waveStage,
                    )
                    Spacer(Modifier.height(14.dp))

                    val status = problem ?: when {
                        matching -> when (stage) {
                            RecognitionStage.MELODY -> stringResource(R.string.song_matching_melody)
                            RecognitionStage.LYRICS -> stringResource(R.string.song_matching_lyrics)
                            else -> stringResource(R.string.song_matching)
                        }
                        tab == Tab.VOICE -> stringResource(R.string.voice_listening)
                        else -> stringResource(R.string.song_listening)
                    }
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
                        color = if (problem != null) Color(0xFFD89A9A) else Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center,
                    )

                    if (problem == null && heard.isNotBlank() && tab == Tab.VOICE) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "\u201C$heard\u201D",
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (problem != null && tab == Tab.SONG && !acrCloudReady) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.acrcloud_not_configured),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = MutedText,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (problem != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActionPill(
                                label = stringResource(R.string.try_again),
                                emphasised = true,
                                onClick = { attempt++ },
                            )
                            TextButton(onClick = onDismiss) {
                                Text(
                                    text = stringResource(R.string.close),
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }

                    if (problem == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            ActionPill(
                                label = stringResource(R.string.close),
                                emphasised = true,
                                onClick = onDismiss,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The two-tab switcher that leads the sheet: Voice, or Song. */
@Composable
private fun TabSwitcher(tab: Tab, onTab: (Tab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SwitcherWell)
            .padding(3.dp),
    ) {
        TabButton(
            label = stringResource(R.string.voice_tab),
            selected = tab == Tab.VOICE,
            onClick = { onTab(Tab.VOICE) },
            modifier = Modifier.weight(1f),
        )
        TabButton(
            label = stringResource(R.string.song_tab),
            selected = tab == Tab.SONG,
            onClick = { onTab(Tab.SONG) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) SelectedPill else Color.Transparent)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick,
            )
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.W600 else FontWeight.W400,
            ),
            color = if (selected) Color.White else MutedText,
        )
    }
}

/** One stroke of the waveform: how it sits, how fast it moves, how bright it is. */
private data class WaveLayer(
    val alpha: Float,
    val scale: Float,
    val speed: Float,
    val shift: Float,
    val strokeDp: Float,
)

private val WaveLayers = arrayOf(
    WaveLayer(alpha = 0.92f, scale = 1f, speed = 1f, shift = 0f, strokeDp = 2.2f),
    WaveLayer(alpha = 0.36f, scale = 0.74f, speed = 1.23f, shift = 1.6f, strokeDp = 1.4f),
    WaveLayer(alpha = 0.18f, scale = 1.16f, speed = 0.86f, shift = 3.2f, strokeDp = 1.1f),
)

/** Per-frame render state. Only the draw lambda and graphicsLayer read it. */
private class WaveRenderState {
    val smoothed = floatArrayOf(0f, 0f, 0f)
    var lastFrameNanos = 0L
    var phase = 0f
    var elapsedSeconds = 0f
}

/**
 * The centre of the sheet: three smooth sine strokes, tapered to nothing at
 * both edges, coloured by stage and swelling with the microphone's RMS level.
 * A small microphone badge sits over the middle. The level is read inside the
 * draw lambda only, so the sheet does not recompose on every new reading.
 */
@Composable
private fun FlowingWaveform(rawLevel: AtomicInteger, listening: Boolean, stage: WaveStage) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    WaveformBody(
        rawLevel = rawLevel,
        listening = listening,
        stage = stage,
        reduceAnimation = reduceAnimation,
        previewLevel = null,
    )
}

@Composable
private fun WaveformBody(
    rawLevel: AtomicInteger?,
    listening: Boolean,
    stage: WaveStage,
    reduceAnimation: Boolean,
    previewLevel: Float?,
) {
    val palette = paletteFor(stage)
    val paths = remember { Array(3) { Path() } }
    val renderState = remember { WaveRenderState() }
    val frameNanos = remember { mutableLongStateOf(0L) }

    // One frame tick per display frame. The state is read only in draw and
    // graphicsLayer lambdas, so it redraws without recomposing the sheet.
    LaunchedEffect(listening, previewLevel) {
        if (listening && previewLevel == null) {
            while (true) {
                withFrameNanos { now -> frameNanos.longValue = now }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(124.dp),
        contentAlignment = Alignment.Center,
    ) {
        key(palette) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color(palette.startArgb),
                                Color(palette.middleArgb),
                                Color(palette.endArgb),
                            ),
                            startX = -size.width * 0.25f,
                            endX = size.width * 1.25f,
                        )
                        val mainStyles = Array(3) {
                            Stroke(width = WaveLayers[it].strokeDp.dp.toPx(), cap = StrokeCap.Round)
                        }
                        val glowStyles = Array(3) {
                            Stroke(width = WaveLayers[it].strokeDp.dp.toPx() * 2f, cap = StrokeCap.Round)
                        }
                        onDrawBehind {
                            val now = frameNanos.longValue
                            val raw = when {
                                previewLevel != null -> previewLevel
                                else -> Float.fromBits(rawLevel?.get() ?: 0)
                            }
                            val target = raw.coerceIn(0f, 1f)
                            if (previewLevel != null) {
                                val powered = WaveDynamics.amplitudeCurve(target)
                                var i = 0
                                while (i < 3) {
                                    renderState.smoothed[i] = powered
                                    i++
                                }
                                renderState.lastFrameNanos = 0L
                                renderState.phase = 0f
                                renderState.elapsedSeconds = 0f
                            } else if (!listening) {
                                val hold = if (stage == WaveStage.PROBLEM) {
                                    WaveDynamics.amplitudeCurve(0.18f)
                                } else {
                                    0f
                                }
                                var i = 0
                                while (i < 3) {
                                    renderState.smoothed[i] = hold
                                    i++
                                }
                                renderState.lastFrameNanos = 0L
                            } else {
                                val dt = if (renderState.lastFrameNanos == 0L) {
                                    0f
                                } else {
                                    ((now - renderState.lastFrameNanos)
                                        .coerceIn(0L, MAX_FRAME_DT_NANOS)) / 1_000_000_000f
                                }
                                renderState.lastFrameNanos = now
                                val powered = WaveDynamics.amplitudeCurve(target)
                                var i = 0
                                while (i < 3) {
                                    renderState.smoothed[i] = WaveDynamics.smoothLayer(
                                        layer = i,
                                        current = renderState.smoothed[i],
                                        target = powered,
                                        dtSeconds = dt,
                                        reduceAnimation = reduceAnimation,
                                    )
                                    i++
                                }
                                renderState.phase += WaveDynamics.phaseAdvance(target, dt, reduceAnimation)
                                if (renderState.phase > TWO_PI) renderState.phase -= TWO_PI
                                renderState.elapsedSeconds += dt
                            }

                            val pulse = if (reduceAnimation || stage != WaveStage.MATCHING) {
                                1f
                            } else {
                                0.78f + 0.22f * (0.5f + 0.5f * sin(renderState.elapsedSeconds * TWO_PI / 2.6f))
                            }
                            val drift = if (reduceAnimation) {
                                0f
                            } else {
                                sin(renderState.elapsedSeconds * TWO_PI / 8f) * size.width * 0.12f
                            }
                            val lobes = WaveDynamics.lobeCount(target, reduceAnimation)
                            val width = size.width
                            val height = size.height
                            val midY = height / 2f

                            var layer = 0
                            while (layer < 3) {
                                val spec = WaveLayers[layer]
                                val breathing = if (reduceAnimation || stage == WaveStage.PROBLEM) {
                                    0f
                                } else {
                                    WaveDynamics.breathingFor(target, renderState.elapsedSeconds)
                                }
                                val drive = (WaveDynamics.FLOOR_DRIVE +
                                    WaveDynamics.AMPLITUDE_RANGE * renderState.smoothed[layer] * palette.amplitudeScale +
                                    breathing * palette.amplitudeScale).coerceIn(0f, 1f)
                                val amplitude = height * 0.21f * drive * spec.scale
                                val path = paths[layer]
                                path.rewind()
                                val spatial = TWO_PI * lobes * spec.speed
                                var step = 0
                                while (step <= WAVE_STEPS) {
                                    val t = step / WAVE_STEPS.toFloat()
                                    val taper = sin(PI.toFloat() * t)
                                    val wave = sin(t * spatial + renderState.phase + spec.shift)
                                    val x = width * t - drift
                                    val y = midY + wave * amplitude * taper
                                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                    step++
                                }
                                layer++
                            }

                            val canvas = drawContext.canvas
                            canvas.save()
                            if (drift != 0f) canvas.translate(drift, 0f)
                            layer = 0
                            while (layer < 3) {
                                drawPath(
                                    path = paths[layer],
                                    brush = brush,
                                    alpha = (0.18f * pulse).coerceIn(0f, 1f),
                                    style = glowStyles[layer],
                                )
                                layer++
                            }
                            layer = 0
                            while (layer < 3) {
                                val brightness = 0.70f + 0.30f * renderState.smoothed[layer]
                                drawPath(
                                    path = paths[layer],
                                    brush = brush,
                                    alpha = (WaveLayers[layer].alpha * brightness * pulse).coerceIn(0f, 1f),
                                    style = mainStyles[layer],
                                )
                                layer++
                            }
                            canvas.restore()
                        }
                    },
            )
        }
        Box(
            modifier = Modifier
                .size(54.dp)
                .background(SheetBackground, CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(54.dp)
                .graphicsLayer {
                    val frame = frameNanos.longValue
                    val scale = if (frame == Long.MIN_VALUE) 1f else WaveDynamics.ringScale(renderState.smoothed[0])
                    scaleX = scale
                    scaleY = scale
                }
                .border(1.5.dp, Color(palette.startArgb).copy(alpha = 0.55f), CircleShape),
        )
    }
}

@Composable
private fun WaveformPreview(level: Float, stage: WaveStage) {
    Box(
        modifier = Modifier
            .size(width = 360.dp, height = 160.dp)
            .background(SheetBackground),
        contentAlignment = Alignment.Center,
    ) {
        WaveformBody(
            rawLevel = null,
            listening = false,
            stage = stage,
            reduceAnimation = false,
            previewLevel = level,
        )
    }
}

@Preview(name = "Waveform quiet", showBackground = true)
@Composable
private fun WaveformQuietPreview() = WaveformPreview(level = 0.12f, stage = WaveStage.LISTENING)

@Preview(name = "Waveform loud", showBackground = true)
@Composable
private fun WaveformLoudPreview() = WaveformPreview(level = 0.95f, stage = WaveStage.LISTENING)

@Preview(name = "Waveform matching", showBackground = true)
@Composable
private fun WaveformMatchingPreview() = WaveformPreview(level = 0.55f, stage = WaveStage.MATCHING)

@Preview(name = "Waveform problem", showBackground = true)
@Composable
private fun WaveformProblemPreview() = WaveformPreview(level = 0.2f, stage = WaveStage.PROBLEM)

/** A small dark pill used by the sheet's actions. */
@Composable
private fun ActionPill(
    label: String,
    emphasised: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (emphasised) SelectedPill else Color.White.copy(alpha = 0.07f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.sp,
                fontWeight = if (emphasised) FontWeight.W600 else FontWeight.W400,
            ),
            color = if (emphasised) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.70f),
        )
    }
}
