package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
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
import android.util.Log
import com.music.bitchord.BuildConfig
import com.music.bitchord.R
import com.music.bitchord.audio.AcrCloudConfig
import com.music.bitchord.audio.RecognitionResult
import com.music.bitchord.audio.RecognitionStage
import com.music.bitchord.audio.SongRecognition
import com.music.bitchord.audio.speechToText
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.themes.MobileThemeTokens
import com.music.bitchord.themes.ThemeBaseMode
import com.music.bitchord.ui.theme.LocalMobileTheme
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

private enum class Tab { VOICE, SONG }

private const val TWO_PI = (2.0 * PI).toFloat()
internal const val WAVE_STEPS = 100
private const val MAX_FRAME_DT_NANOS = 100_000_000L
private val MIC_BUTTON_SIZE = 72.dp

/** What the sheet is doing, so the waveform can show the right stage. */
internal enum class WaveStage { LISTENING, MATCHING, PROBLEM }

/**
 * Pure waveform maths, kept out of the draw code so JVM tests can check it.
 *
 * Levels and amplitudes are always 0..1. Smoothing is per display frame with
 * frame-time based attack and release, so the wave reacts at the same speed
 * whatever the screen refresh rate or microphone buffer rate is.
 */
internal object WaveDynamics {
    const val FLOOR_DRIVE = 0.08f
    const val AMPLITUDE_RANGE = 0.92f
    const val RIBBONS = 5
    const val RIBBON_TIME_RATE = 0.96f
    const val REDUCE_TIME_SCALE = 0.22f
    const val AMPLITUDE_EXPONENT = 0.6f
    const val SMOOTH_PER_FRAME = 0.18f
    const val SMOOTH_REFERENCE_HZ = 60f
    const val VOICE_DB_FLOOR = -2f
    const val VOICE_DB_CEILING = 10f
    const val VOICE_MAX_NOISE_FLOOR_DB = 4f
    const val SONG_RMS_GAIN = 4f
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
    fun attackMs(layer: Int): Float = 25f + 14f * layer.coerceIn(0, RIBBONS - 1)

    fun releaseMs(layer: Int): Float = 140f + 34f * layer.coerceIn(0, RIBBONS - 1)

    /** Time advance of the ribbon phase: about 0.96 per second, slowed by reduce animation. */
    fun ribbonTimeAdvance(dtSeconds: Float, reduceAnimation: Boolean = false): Float {
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) return 0f
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_DT_SECONDS)
        val scale = if (reduceAnimation) REDUCE_TIME_SCALE else 1f
        return dt * RIBBON_TIME_RATE * scale
    }

    /** Half the ribbon height at p (0..1) for layer i (0..4), at time t and level. */
    fun ribbonHeight(
        p: Float,
        layer: Int,
        t: Float,
        level: Float,
        halfHeight: Float,
    ): Float {
        val clampedP = if (p.isNaN()) 0f else p.coerceIn(0f, 1f)
        val i = layer.coerceIn(0, RIBBONS - 1).toFloat()
        val shape = sin(PI.toFloat() * clampedP).pow(2f)
        val fold = 1f - 0.12f * i
        val wave = kotlin.math.abs(sin(clampedP * (7f + 1.7f * i) - t * (3f + 0.6f * i) + i))
        return shape * level.coerceIn(0f, 1f) * halfHeight * fold * wave
    }

    /** Smoothed level plus the idle floor, scaled by the stage's amplitude. */
    fun ribbonLevel(smoothed: Float, amplitudeScale: Float = 1f): Float =
        (FLOOR_DRIVE + AMPLITUDE_RANGE * level(smoothed) * amplitudeScale).coerceIn(0f, 1f)

    /** Ribbon fill alpha: 0.22 on dark, 0.28 on light. */
    fun ribbonFillAlpha(isDark: Boolean): Float = if (isDark) 0.22f else 0.28f

    /** Error state keeps only a low, quiet wave. */
    fun errorAmplitudeScale(): Float = 0.22f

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

    /**
     * Absolute mic level to 0..1 for the song tab: min(1, rms * 4).
     * No peak normalisation and no power curve.
     */
    fun songLevel(rms: Float): Float {
        if (!rms.isFinite()) return 0f
        return (rms * SONG_RMS_GAIN).coerceIn(0f, 1f)
    }

    /**
     * Voice tab: the recogniser reports dB roughly -2 (silence) to 10 (loud).
     * Map room noise floor..10 to 0..1.
     */
    fun voiceLevel(db: Float, noiseFloorDb: Float): Float {
        if (!db.isFinite()) return 0f
        val floor = if (noiseFloorDb.isFinite()) {
            noiseFloorDb.coerceIn(VOICE_DB_FLOOR, VOICE_MAX_NOISE_FLOOR_DB)
        } else {
            VOICE_DB_FLOOR
        }
        val top = maxOf(VOICE_DB_CEILING, floor + 1f)
        return ((db - floor) / (top - floor)).coerceIn(0f, 1f)
    }

    /**
     * Tracks the room's noise floor in dB: drops quickly when the room gets
     * quieter, rises slowly over sustained room-level sound, and ignores loud
     * speech so a spoken sentence cannot raise the floor.
     */
    fun nextNoiseFloor(floorDb: Float, db: Float, dtSeconds: Float): Float {
        val floor = if (floorDb.isFinite()) {
            floorDb.coerceIn(VOICE_DB_FLOOR, VOICE_MAX_NOISE_FLOOR_DB)
        } else {
            VOICE_DB_FLOOR
        }
        if (!db.isFinite() || !dtSeconds.isFinite() || dtSeconds <= 0f) return floor
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_DT_SECONDS)
        return if (db < floor) {
            (floor + (db - floor) * (1f - exp(-dt * 18f))).coerceAtLeast(VOICE_DB_FLOOR)
        } else {
            val near = minOf(db, floor + 2f).coerceAtMost(VOICE_MAX_NOISE_FLOOR_DB)
            floor + (near - floor) * (1f - exp(-dt * 0.35f))
        }
    }

    /**
     * One display-frame smoothing step: 0.18 per 60 Hz frame, adjusted for the
     * actual frame time. This is the only smoothing the ribbons use.
     */
    fun smoothInput(current: Float, target: Float, dtSeconds: Float): Float {
        val cur = level(current)
        val tar = level(target)
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) return cur
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_DT_SECONDS)
        val frames = dt * SMOOTH_REFERENCE_HZ
        val share = 1f - (1f - SMOOTH_PER_FRAME).pow(frames)
        return (cur + (tar - cur) * share).coerceIn(0f, 1f)
    }

    /** Ribbon phase step: slower when quiet, faster when loud. */
    fun ribbonPhaseAdvance(level: Float, dtSeconds: Float, reduceAnimation: Boolean = false): Float {
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) return 0f
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_DT_SECONDS)
        val scale = if (reduceAnimation) REDUCE_TIME_SCALE else 1f
        val speed = 0.35f + 0.65f * level(level)
        return dt * RIBBON_TIME_RATE * speed * scale
    }

    /** Kept for older callers and tests, but the ribbon draw path no longer uses it. */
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
    var manuallyStopped by remember { mutableStateOf(false) }
    // The mic level is absolute: no LiveLevelMeter peak normalisation and no
    // pow(0.6) curve. The draw loop applies one frame-time smoothing step.
    val rawLevel = remember { AtomicInteger(0) }
    val noiseFloorDb = remember { AtomicInteger(WaveDynamics.VOICE_DB_FLOOR.toRawBits()) }
    val lastInputNanos = remember { AtomicLong(0L) }
    val lastInputLogNanos = remember { AtomicLong(0L) }

    /** A recognised answer: fill the field, run the search, and get out of the way. */
    fun searchAndClose(query: String) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) onQuery(trimmed)
        onDismiss()
    }

    LaunchedEffect(tab, attempt, acrCloud) {
        manuallyStopped = false
        listening = true
        matching = false
        stage = RecognitionStage.FINGERPRINT
        rawLevel.set(0)
        noiseFloorDb.set(WaveDynamics.VOICE_DB_FLOOR.toRawBits())
        lastInputNanos.set(0L)
        heard = ""
        problem = null
        // The capture thread hands over a level per audio buffer — dozens a
        // second at 48 kHz. The newest absolute level goes into an atomic
        // holder with a non-blocking store; the draw loop reads it once per
        // display frame and applies the 0.18/frame smoothing there.
        val publishLevel: (Float) -> Unit = { value ->
            val now = System.nanoTime()
            val mapped = if (tab == Tab.VOICE) {
                val previous = lastInputNanos.get()
                val dt = if (previous == 0L) 0.05f else {
                    ((now - previous) / 1_000_000_000.0).toFloat().coerceIn(0.005f, 0.5f)
                }
                lastInputNanos.set(now)
                val floor = WaveDynamics.nextNoiseFloor(
                    floorDb = Float.fromBits(noiseFloorDb.get()),
                    db = value,
                    dtSeconds = dt,
                )
                noiseFloorDb.set(floor.toRawBits())
                WaveDynamics.voiceLevel(value, floor)
            } else {
                WaveDynamics.songLevel(value)
            }
            rawLevel.set(mapped.toRawBits())
            if (BuildConfig.DEBUG) {
                val previousLog = lastInputLogNanos.get()
                if (now - previousLog > 100_000_000L && lastInputLogNanos.compareAndSet(previousLog, now)) {
                    Log.d(
                        "VoiceWave",
                        "${if (tab == Tab.VOICE) "voice" else "song"} raw=$value target=$mapped" +
                            if (tab == Tab.VOICE) " floor=${Float.fromBits(noiseFloorDb.get())} dB" else " rms",
                    )
                }
            }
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
                        if (!manuallyStopped) problem = context.getString(R.string.voice_nothing_heard)
                    } else if (!manuallyStopped) {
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
                    is RecognitionResult.Match -> if (!manuallyStopped) searchAndClose(result.song.searchQuery)

                    is RecognitionResult.NoMatch -> if (!manuallyStopped) problem =
                        result.hint ?: context.getString(R.string.song_no_match)

                    RecognitionResult.Silent -> if (!manuallyStopped) problem = context.getString(R.string.song_silent)

                    RecognitionResult.Unsupported -> if (!manuallyStopped) problem = context.getString(R.string.song_mic_unavailable)

                    RecognitionResult.NoMicrophone -> if (!manuallyStopped) problem = context.getString(R.string.song_mic_unavailable)

                    is RecognitionResult.Failed -> if (!manuallyStopped) problem = result.reason
                }
            }
        } finally {
            listening = false
            matching = false
            rawLevel.set(0)
            noiseFloorDb.set(WaveDynamics.VOICE_DB_FLOOR.toRawBits())
            lastInputNanos.set(0L)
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
        val scheme = MaterialTheme.colorScheme
        val sheetMaxHeight = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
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
                        .heightIn(max = sheetMaxHeight)
                        .navigationBarsPadding()
                        .clip(shape)
                        .background(scheme.surfaceContainerHigh)
                        .border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), shape)
                        // Swallows taps on the sheet itself; only the scrim dismisses.
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = {},
                        )
                        .verticalScroll(rememberScrollState())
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

                    Spacer(Modifier.height(14.dp))

                    // Recognised words are the largest thing on the sheet and update live.
                    if (heard.isNotBlank() && problem == null && tab == Tab.VOICE) {
                        Text(
                            text = "\u201C$heard\u201D",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 24.sp,
                                lineHeight = 30.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = scheme.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                    }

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
                    Spacer(Modifier.height(10.dp))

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
                        color = if (problem != null) scheme.error else scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    if (problem != null && tab == Tab.SONG && !acrCloudReady) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.acrcloud_not_configured),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    val active = listening || matching
                    Box(
                        modifier = Modifier
                            .size(MIC_BUTTON_SIZE)
                            .clip(CircleShape)
                            .background(scheme.primary)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                            ) {
                                if (active) {
                                    manuallyStopped = true
                                    runCatching { recognition.stop() }
                                    runCatching { speech.cancel() }
                                    listening = false
                                    matching = false
                                } else {
                                    manuallyStopped = false
                                    attempt++
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = scheme.onPrimary,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.close),
                            color = scheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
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
            .background(MaterialTheme.colorScheme.surfaceContainer)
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
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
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
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Per-frame render state. Only the draw lambda reads it. */
private class WaveRenderState {
    val smoothed = FloatArray(WaveDynamics.RIBBONS)
    var lastFrameNanos = 0L
    var phase = 0f
    var elapsedSeconds = 0f
    var lastLogNanos = 0L
}

/**
 * The centre of the sheet: five filled, mirrored ribbons. Each layer is a
 * closed top and bottom edge, filled with the theme waveform gradient. The
 * level is read inside the draw lambda only, so the sheet does not recompose
 * on every microphone reading.
 */
@Composable
private fun FlowingWaveform(rawLevel: AtomicInteger, listening: Boolean, stage: WaveStage) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val mobile = LocalMobileTheme.current
    val isDark = mobile?.baseMode?.let { it == ThemeBaseMode.DARK }
        ?: (scheme.surface.luminance() < 0.5f)
    val start = if (stage == WaveStage.PROBLEM) {
        scheme.error
    } else {
        mobile?.let { Color(it.waveformStart) } ?: scheme.primary
    }
    val end = if (stage == WaveStage.PROBLEM) {
        scheme.error
    } else {
        mobile?.let { Color(it.waveformEnd) } ?: scheme.secondary
    }
    val amplitudeScale = if (stage == WaveStage.PROBLEM) WaveDynamics.errorAmplitudeScale() else 1f
    WaveformBody(
        rawLevel = rawLevel,
        listening = listening,
        stage = stage,
        reduceAnimation = reduceAnimation,
        previewLevel = null,
        startColor = start,
        endColor = end,
        amplitudeScale = amplitudeScale,
        isDark = isDark,
    )
}

@Composable
private fun WaveformBody(
    rawLevel: AtomicInteger?,
    listening: Boolean,
    stage: WaveStage,
    reduceAnimation: Boolean,
    previewLevel: Float?,
    startColor: Color,
    endColor: Color,
    amplitudeScale: Float,
    isDark: Boolean,
) {
    val paths = remember { Array(WaveDynamics.RIBBONS) { Path() } }
    val renderState = remember { WaveRenderState() }
    val frameNanos = remember { mutableLongStateOf(0L) }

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
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val brush = Brush.horizontalGradient(
                        colors = listOf(startColor, endColor),
                        startX = 0f,
                        endX = size.width,
                    )
                    val fillAlpha = WaveDynamics.ribbonFillAlpha(isDark)
                    onDrawBehind {
                        val now = frameNanos.longValue
                        val raw = when {
                            previewLevel != null -> previewLevel
                            else -> Float.fromBits(rawLevel?.get() ?: 0)
                        }
                        val target = raw.coerceIn(0f, 1f)
                        if (previewLevel != null) {
                            var i = 0
                            while (i < WaveDynamics.RIBBONS) {
                                renderState.smoothed[i] = target
                                i++
                            }
                            renderState.lastFrameNanos = 0L
                            renderState.phase = 0f
                            renderState.elapsedSeconds = 0f
                        } else if (!listening) {
                            val hold = if (stage == WaveStage.PROBLEM) 0.18f else 0f
                            var i = 0
                            while (i < WaveDynamics.RIBBONS) {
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
                            // One smoothing step for every ribbon: 0.18 per
                            // 60 Hz frame, adjusted for actual frame time.
                            val drawn = WaveDynamics.smoothInput(
                                current = renderState.smoothed[0],
                                target = target,
                                dtSeconds = dt,
                            )
                            var i = 0
                            while (i < WaveDynamics.RIBBONS) {
                                renderState.smoothed[i] = drawn
                                i++
                            }
                            renderState.phase += WaveDynamics.ribbonPhaseAdvance(
                                level = drawn,
                                dtSeconds = dt,
                                reduceAnimation = reduceAnimation,
                            )
                            if (renderState.phase > TWO_PI) renderState.phase -= TWO_PI
                            renderState.elapsedSeconds += dt
                            if (BuildConfig.DEBUG && now - renderState.lastLogNanos > 100_000_000L) {
                                renderState.lastLogNanos = now
                                Log.d("VoiceWave", "raw=$target drawn=$drawn phase=${renderState.phase}")
                            }
                        }

                        val pulse = if (reduceAnimation || stage != WaveStage.MATCHING) {
                            1f
                        } else {
                            0.72f + 0.28f * (0.5f + 0.5f * sin(renderState.elapsedSeconds * TWO_PI / 2.6f))
                        }
                        val width = size.width
                        val height = size.height
                        val midY = height / 2f
                        val halfHeight = height / 2f

                        var layer = 0
                        while (layer < WaveDynamics.RIBBONS) {
                            val level = WaveDynamics.ribbonLevel(renderState.smoothed[layer], amplitudeScale) *
                                pulse
                            val path = paths[layer]
                            path.rewind()
                            var step = 0
                            // Top edge left to right.
                            while (step <= WAVE_STEPS) {
                                val p = step / WAVE_STEPS.toFloat()
                                val h = WaveDynamics.ribbonHeight(
                                    p = p,
                                    layer = layer,
                                    t = renderState.phase,
                                    level = level,
                                    halfHeight = halfHeight,
                                )
                                val x = width * p
                                val y = midY - h
                                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                step++
                            }
                            // Bottom edge right to left.
                            step = WAVE_STEPS
                            while (step >= 0) {
                                val p = step / WAVE_STEPS.toFloat()
                                val h = WaveDynamics.ribbonHeight(
                                    p = p,
                                    layer = layer,
                                    t = renderState.phase,
                                    level = level,
                                    halfHeight = halfHeight,
                                )
                                path.lineTo(width * p, midY + h)
                                step--
                            }
                            path.close()
                            drawPath(path = path, brush = brush, alpha = fillAlpha)
                            layer++
                        }
                    }
                },
        )
    }
}

@Composable
private fun WaveformPreview(level: Float, stage: WaveStage, isDark: Boolean = true) {
    val scheme = if (isDark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()
    MaterialTheme(colorScheme = scheme) {
        Box(
            modifier = Modifier
                .size(width = 360.dp, height = 160.dp)
                .background(scheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            WaveformBody(
                rawLevel = null,
                listening = false,
                stage = stage,
                reduceAnimation = false,
                previewLevel = level,
                startColor = if (stage == WaveStage.PROBLEM) scheme.error else scheme.primary,
                endColor = if (stage == WaveStage.PROBLEM) scheme.error else scheme.secondary,
                amplitudeScale = if (stage == WaveStage.PROBLEM) WaveDynamics.errorAmplitudeScale() else 1f,
                isDark = isDark,
            )
        }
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

@Preview(name = "Waveform light", showBackground = true)
@Composable
private fun WaveformLightPreview() = WaveformPreview(level = 0.6f, stage = WaveStage.LISTENING, isDark = false)

/** A rounded pill used by the sheet's actions. */
@Composable
private fun ActionPill(
    label: String,
    emphasised: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (emphasised) scheme.surfaceContainerHigh else scheme.surfaceContainer)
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
            color = if (emphasised) scheme.onSurface else scheme.onSurfaceVariant,
        )
    }
}
