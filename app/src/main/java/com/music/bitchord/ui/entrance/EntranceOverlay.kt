package com.music.bitchord.ui.entrance

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.R
import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Plain black, the same behind the splash and behind the clip. */
private val EntranceBackground = Color(0xFF000000)

/** Guards "no first frame" only. A frame that arrives is never cut by this. */
private const val FIRST_FRAME_TIMEOUT_MS = 1_500L
private const val FADE_FROM_MS = 3_100L
private const val FADE_MS = 250L

private enum class EntrancePhase { Off, Video, Fading }

/** The chosen clip and poster for this target. IDs are resolved at runtime. */
internal data class EntranceMedia(
    val videoRes: Int,
    val posterRes: Int,
    val framing: String,
)

/**
 * Picks the clip for the target. TV uses its own resources when present;
 * phones and tablets use the portrait clip baked into the app module.
 */
internal fun selectEntranceMedia(
    tv: Boolean,
    tvVideoRes: Int,
    tvPosterRes: Int,
    phoneVideoRes: Int,
    phonePosterRes: Int,
): EntranceMedia? = when {
    tv && tvVideoRes != 0 -> EntranceMedia(tvVideoRes, tvPosterRes, "tv")
    !tv && phoneVideoRes != 0 -> EntranceMedia(phoneVideoRes, phonePosterRes, "portrait")
    else -> null
}

private fun resolveEntranceMedia(context: Context, tv: Boolean): EntranceMedia? {
    val res = context.resources
    val pkg = context.packageName
    return selectEntranceMedia(
        tv = tv,
        tvVideoRes = res.getIdentifier("entrance_tv", "raw", pkg),
        tvPosterRes = res.getIdentifier("entrance_poster_tv", "drawable", pkg),
        phoneVideoRes = R.raw.entrance_portrait,
        phonePosterRes = R.drawable.entrance_poster_portrait,
    )
}

/** Whether the entrance clip plays with sound, and the reason when it does not. */
internal data class EntranceSoundDecision(
    val on: Boolean,
    val reason: String?,
)

/**
 * TV sound rules: play sound only when the startup setting is on, no other
 * music is active and the music stream volume is above zero. The phone
 * entrance stays silent. The player never requests audio focus.
 */
internal fun decideEntranceSound(
    tv: Boolean,
    startupEnabled: Boolean,
    musicActive: Boolean,
    streamVolume: Int,
): EntranceSoundDecision {
    if (!tv) return EntranceSoundDecision(false, "phone silent")
    if (!startupEnabled) return EntranceSoundDecision(false, "setting off")
    if (musicActive) return EntranceSoundDecision(false, "music active")
    if (streamVolume <= 0) return EntranceSoundDecision(false, "volume 0")
    return EntranceSoundDecision(true, null)
}

/**
 * The entrance's life belongs to the process, not to the composition.
 *
 * Onboarding starts or ends, the theme changes, the activity is recreated:
 * none of that may start, restart or cancel the clip. Only a fresh process
 * clears [played], and only the overlay itself clears [running].
 */
internal object EntranceState {
    @Volatile
    var played = false

    @Volatile
    var running = false

    /**
     * Read by the root composition: the app composes only after this is true.
     *
     * Composing BitChordApp underneath the clip put the whole app's first
     * composition, its view models and its media controller on the main thread
     * while the clip was decoding and drawing. The clip dropped frames for the
     * first seconds of every launch. The app is not delayed for long — the clip
     * is 3.4 s — and it is the whole point of an entrance that nothing else is
     * moving under it.
     */
    var finished by mutableStateOf(false)
        private set

    /** Claims the one play this process gets. False when another already took it. */
    @Synchronized
    fun claim(): Boolean {
        if (played) return false
        played = true
        return true
    }

    /** Lets the app compose. Called once, by whoever ends the entrance. */
    fun allowApp() {
        if (!finished) finished = true
    }
}

private fun entranceLog(message: String) = DebugLog.i("Entrance", "entrance: $message")

/** Milliseconds since this process started: how late the entrance really is. */
private fun sinceProcessStart(): Long = runCatching {
    SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
}.getOrDefault(-1L)

/**
 * A mark on the entrance's timeline from outside it, so a device log can show
 * whether something happened before, during or after the clip.
 */
internal fun entranceMark(message: String) =
    entranceLog("$message at +${sinceProcessStart()} ms")

/**
 * Plays `res/raw/entrance_*` over the app once per cold start. The app keeps
 * loading underneath: this only draws on top and never waits for anything,
 * and it is composed outside every screen and outside onboarding's state.
 *
 * @param tv true on Android TV, which looks up its own `entrance_tv` raw and
 *   `entrance_poster_tv` drawable resources at runtime and may play sound.
 */
@Composable
fun EntranceOverlay(tv: Boolean = false) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    if (activity == null) {
        // Nothing to play over: never leave the app waiting for this.
        LaunchedEffect(Unit) { EntranceState.allowApp() }
        return
    }
    val enabled by AppSettings.startupAnimation.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val media = remember(context, tv) { resolveEntranceMedia(context, tv) }
    val framing = media?.framing ?: if (tv) "tv" else "portrait"
    var phase by remember { mutableStateOf(EntrancePhase.Off) }
    // The clip keeps its own shape: portrait clips get black side bars in a
    // landscape window, and the reverse. 0 until the first size is known.
    var videoAspect by remember { mutableStateOf(0f) }
    var fading by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var soundOn by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    // Ends the play and says why. Quiet when another path already spoke.
    val remove: (String?) -> Unit = { reason ->
        if (EntranceState.running) {
            EntranceState.running = false
            if (reason != null) {
                if (reason == "finished") entranceLog("done") else entranceLog("skipped($reason)")
            }
        }
        done = true
        phase = EntrancePhase.Off
        // After the fade, so the app's first composition cannot stutter it.
        EntranceState.allowApp()
    }

    // Only the first composition starts it. Nothing here reads onboarding,
    // the navigator or any screen state.
    LaunchedEffect(media) {
        entranceLog("composed at +${sinceProcessStart()} ms")
        if (media == null) {
            entranceLog("skipped(no video)")
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        if (!enabled) {
            entranceLog("skipped(setting off)")
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        if (!isPlainLaunch(activity.intent)) {
            entranceLog("skipped(launch intent)")
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        val musicActive = musicPlaying(context)
        if (musicActive && !tv) {
            entranceLog("skipped(music playing)")
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        if (reduceAnimation || systemAnimationsOff(context)) {
            entranceLog("skipped(reduce motion)")
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        if (!EntranceState.claim()) {
            EntranceState.allowApp()
            return@LaunchedEffect
        }
        val sound = decideEntranceSound(
            tv = tv,
            startupEnabled = enabled,
            musicActive = musicActive,
            streamVolume = musicVolume(context),
        )
        soundOn = sound.on
        if (tv) {
            if (sound.on) entranceLog("sound on") else entranceLog("sound off(${sound.reason})")
        }
        EntranceState.running = true
        entranceLog("start $framing at +${sinceProcessStart()} ms")
        phase = EntrancePhase.Video
    }

    // Leaving the composition mid-play is the one removal no effect can see.
    // The app must still come up: nothing is left to play over it.
    DisposableEffect(Unit) {
        onDispose {
            if (EntranceState.running) {
                EntranceState.running = false
                entranceLog("skipped(composition left)")
            }
            EntranceState.allowApp()
        }
    }

    // Backgrounding the app ends the play; it must not resume on return.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && EntranceState.running) {
                runCatching { remove("backgrounded") }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val skip: () -> Unit = {
        if (phase == EntrancePhase.Video && !fading) {
            entranceLog("skipped(user skip)")
            fading = true
        }
    }
    BackHandler(enabled = !done && phase != EntrancePhase.Off) { skip() }

    // The player is held only while its phase runs. Leaving the phase cancels
    // this effect, which releases it at once.
    LaunchedEffect(phase, textureView, media, soundOn) {
        val view = textureView
        val chosen = media
        if (phase != EntrancePhase.Video || view == null || chosen == null) return@LaunchedEffect
        val player = runCatching {
            ExoPlayer.Builder(context)
                // Never asks for audio focus: the entrance is silent.
                .setAudioAttributes(AudioAttributes.DEFAULT, false)
                .build()
        }.getOrNull()
        if (player == null) {
            remove("no player")
            return@LaunchedEffect
        }
        try {
            val rendered = CompletableDeferred<Unit>()
            player.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    val width = videoSize.width * videoSize.pixelWidthHeightRatio
                    if (width > 0f && videoSize.height > 0) videoAspect = width / videoSize.height
                }

                override fun onRenderedFirstFrame() {
                    if (!rendered.isCompleted) rendered.complete(Unit)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!rendered.isCompleted) rendered.completeExceptionally(error)
                }
            })
            // TV may play the clip's own sound; never request or duck focus.
            player.volume = if (tv && soundOn) 1f else 0f
            player.setVideoTextureView(view)
            player.setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://${context.packageName}/${chosen.videoRes}")))
            player.repeatMode = Player.REPEAT_MODE_OFF
            // Prepared paused. The clip's clock used to start here, while the
            // decoder was still warming up: the first frame to reach the screen
            // was already 935 ms into a 3.4 s clip, so the opening second was
            // never seen. Waiting for frame 0 first makes the clip start where
            // it was cut.
            val preparedAt = SystemClock.elapsedRealtime()
            player.prepare()

            // Only "no first frame" is on a clock. Once a frame is up, the clip
            // runs to its end.
            var arrived = awaitFirstFrame(rendered)
            if (!arrived) {
                // Some decoders only paint once playing. Fall back to the old
                // order rather than lose the clip.
                player.play()
                arrived = awaitFirstFrame(rendered)
            }
            if (!arrived) {
                remove("no first frame")
                return@LaunchedEffect
            }
            val waitMs = SystemClock.elapsedRealtime() - preparedAt
            entranceLog("first frame $waitMs ms")
            // Now, and only now, does the clip's own time begin: prepared and
            // paused, frame 0 is already on screen when playback starts.
            player.play()
            delay(FADE_FROM_MS)
            fading = true
            delay(FADE_MS)
            remove("finished")
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            remove("playback failed")
        } finally {
            runCatching { player.release() }
        }
    }

    // A skip also fades, so the page underneath arrives the same way.
    LaunchedEffect(fading) {
        if (!fading) return@LaunchedEffect
        delay(FADE_MS)
        remove(null)
    }

    if (phase != EntrancePhase.Off && !done) {
        val shownAlpha by animateFloatAsState(
            targetValue = if (fading) 0f else 1f,
            animationSpec = tween(durationMillis = FADE_MS.toInt()),
            label = "entranceFade",
        )
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shownAlpha }
                .background(EntranceBackground)
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    val skipKey = event.key == Key.Enter ||
                        event.key == Key.Spacebar ||
                        event.key == Key.DirectionCenter ||
                        event.key == Key.Escape ||
                        event.key == Key.Back ||
                        event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    if (event.type == KeyEventType.KeyDown && skipKey) {
                        skip()
                        true
                    } else {
                        false
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { skip() },
            contentAlignment = Alignment.Center,
        ) {
            if (phase == EntrancePhase.Video) {
                AndroidView(
                    // Fit, not fill: the clip is shown whole and the rest is
                    // the black behind it. Nothing before the first frame but
                    // that black.
                    modifier = if (videoAspect > 0f) {
                        Modifier.aspectRatio(videoAspect).fillMaxSize()
                    } else {
                        Modifier.fillMaxSize()
                    },
                    factory = { ctx -> TextureView(ctx).also { textureView = it } },
                )
            }
        }
    }
}

/** Waits for the first frame; false on the timeout or a player error. */
private suspend fun awaitFirstFrame(rendered: CompletableDeferred<Unit>): Boolean =
    withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) {
        runCatching { rendered.await() }.isSuccess
    } ?: false

/** True for a plain launcher start: no share, deep link, widget or notification request. */
private fun isPlainLaunch(intent: Intent?): Boolean {
    val launch = intent ?: return true
    if (launch.action != null && launch.action != Intent.ACTION_MAIN) return false
    if (launch.data != null) return false
    val categories = launch.categories
    if (!categories.isNullOrEmpty() &&
        Intent.CATEGORY_LAUNCHER !in categories &&
        Intent.CATEGORY_LEANBACK_LAUNCHER !in categories
    ) {
        return false
    }
    val extras = launch.extras ?: return true
    return extras.keySet().none { key ->
        listOf("widget", "notification", "track", "media", "deep", "share", "play").any {
            key.contains(it, ignoreCase = true)
        }
    }
}

private fun musicPlaying(context: Context): Boolean = runCatching {
    (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive
}.getOrDefault(false)

private fun musicVolume(context: Context): Int = runCatching {
    (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        .getStreamVolume(AudioManager.STREAM_MUSIC)
}.getOrDefault(0)

private fun systemAnimationsOff(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f
}.getOrDefault(false)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
