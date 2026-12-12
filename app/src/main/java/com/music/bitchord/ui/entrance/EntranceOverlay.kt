package com.music.bitchord.ui.entrance

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.R
import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** The video's own background, so the overlay and the first frame are the same colour. */
private val EntranceBackground = Color(0xFF071115)

private const val FIRST_FRAME_TIMEOUT_MS = 1_500L
private const val FADE_FROM_MS = 3_100L
private const val FADE_MS = 250L
private const val POSTER_HOLD_MS = 400L

private enum class EntrancePhase { Off, Poster, Video, Fading }

/**
 * The entrance plays once per process. Rotation, a theme change or any other
 * recreation finds this already claimed and draws nothing.
 */
internal object EntranceSession {
    @Volatile
    private var played = false

    fun claim(): Boolean {
        if (played) return false
        played = true
        return true
    }
}

private fun entranceLog(message: String) = DebugLog.i("Entrance", "entrance: $message")

/**
 * Plays `res/raw/entrance_*` over the app once per cold start. The app keeps
 * loading underneath: this only draws on top and never waits for anything.
 *
 * @param landscapeOnly the TV app has one framing; phones and tablets pick by
 *   the window's own shape.
 */
@Composable
fun EntranceOverlay(landscapeOnly: Boolean = false) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() } ?: return
    val enabled by AppSettings.startupAnimation.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    val portrait = !landscapeOnly && configuration.screenWidthDp < configuration.screenHeightDp

    var phase by remember { mutableStateOf(EntrancePhase.Off) }
    var done by remember { mutableStateOf(false) }
    var firstFrame by remember { mutableStateOf(false) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var alpha by remember { mutableFloatStateOf(1f) }
    val focus = remember { FocusRequester() }

    // Leaving the screen releases the player at once, as the player itself is
    // held only while its phase is alive.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                done = true
                phase = EntrancePhase.Off
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!enabled) {
            entranceLog("skipped (setting off)")
            return@LaunchedEffect
        }
        if (!isPlainLaunch(activity.intent)) {
            entranceLog("skipped (launch intent)")
            return@LaunchedEffect
        }
        if (musicPlaying(context)) {
            entranceLog("skipped (music playing)")
            return@LaunchedEffect
        }
        if (!EntranceSession.claim()) return@LaunchedEffect
        entranceLog("start ${if (portrait) "portrait" else "landscape"}")
        phase = if (reduceAnimation || highPerformance || systemAnimationsOff(context)) {
            EntrancePhase.Poster
        } else {
            EntrancePhase.Video
        }
    }

    val skip: () -> Unit = {
        if (phase == EntrancePhase.Video || phase == EntrancePhase.Poster) {
            phase = EntrancePhase.Fading
        }
    }
    BackHandler(enabled = !done && phase != EntrancePhase.Off) { skip() }

    // The player is held only while its phase runs. Leaving the phase cancels
    // this effect, which releases it at once.
    LaunchedEffect(phase, textureView) {
        val view = textureView
        if (phase != EntrancePhase.Video || view == null) return@LaunchedEffect
        val player = runCatching {
            ExoPlayer.Builder(context)
                // Never asks for audio focus: the entrance is silent.
                .setAudioAttributes(AudioAttributes.DEFAULT, false)
                .build()
        }.getOrNull()
        if (player == null) {
            entranceLog("skipped (no player)")
            phase = EntrancePhase.Fading
            return@LaunchedEffect
        }
        try {
            val rendered = CompletableDeferred<Unit>()
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    if (!rendered.isCompleted) rendered.complete(Unit)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!rendered.isCompleted) rendered.completeExceptionally(error)
                }
            })
            player.volume = 0f
            player.setVideoTextureView(view)
            val res = if (portrait) R.raw.entrance_portrait else R.raw.entrance_landscape
            val startedAt = SystemClock.elapsedRealtime()
            player.setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://${context.packageName}/$res")))
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.prepare()
            player.play()

            val arrived = withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) {
                runCatching { rendered.await() }.isSuccess
            } ?: false
            if (!arrived) {
                entranceLog("skipped (no first frame)")
                phase = EntrancePhase.Fading
                return@LaunchedEffect
            }
            firstFrame = true
            val afterMs = SystemClock.elapsedRealtime() - startedAt
            entranceLog("first frame $afterMs")
            delay((FADE_FROM_MS - afterMs).coerceAtLeast(0L))
            phase = EntrancePhase.Fading
        } catch (_: Throwable) {
            entranceLog("skipped (playback failed)")
            phase = EntrancePhase.Fading
        } finally {
            runCatching { player.release() }
        }
    }

    LaunchedEffect(phase) {
        when (phase) {
            EntrancePhase.Poster -> {
                delay(POSTER_HOLD_MS)
                phase = EntrancePhase.Fading
            }

            EntrancePhase.Fading -> {
                delay(FADE_MS)
                done = true
                phase = EntrancePhase.Off
                entranceLog("done")
            }

            else -> Unit
        }
    }

    if (phase != EntrancePhase.Off && !done) {
        val shownAlpha by animateFloatAsState(
            targetValue = if (phase == EntrancePhase.Fading) 0f else 1f,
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
                        event.key == Key.Back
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
        ) {
            if (phase == EntrancePhase.Video) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> TextureView(ctx).also { textureView = it } },
                )
            }
            if (!firstFrame) {
                Image(
                    painter = painterResource(
                        if (portrait) {
                            R.drawable.entrance_poster_portrait
                        } else {
                            R.drawable.entrance_poster_landscape
                        },
                    ),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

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
