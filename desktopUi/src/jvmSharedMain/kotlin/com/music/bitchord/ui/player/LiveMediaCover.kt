package com.music.bitchord.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlinx.coroutines.launch

/**
 * The live cover's slow breathing and drift, and the soft fade a new sleeve
 * arrives through.
 *
 * Only while "Live media cover" is on and "Reduce animation" is off. The motion
 * is a couple of percent of the picture, and it settles back to the still frame
 * as soon as playback pauses rather than freezing mid-sway.
 */
@Composable
internal fun Modifier.liveCoverMotion(key: Any?, playing: Boolean): Modifier {
    val live by PlayerSettings.liveMediaCoverEnabled.collectAsStateWithLifecycle()
    val animated by PlayerSettings.animatedLiveCoverEnabled.collectAsStateWithLifecycle()
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    if (!live || !animated || reduceAnimation) return this

    val breath by rememberInfiniteTransition(label = "liveCoverBreath").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9_000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "liveCoverBreathValue",
    )
    val drift by rememberInfiniteTransition(label = "liveCoverDrift").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 17_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "liveCoverDriftValue",
    )
    val settle by animateFloatAsState(
        targetValue = if (playing) 1f else 0f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "liveCoverSettle",
    )

    // A track change arrives through a soft fade and a small settle rather
    // than a cut: alpha comes up while the sleeve grows the last four percent.
    val arrival = remember { Animatable(1f) }
    val settleScale = remember { Animatable(1f) }
    var lastKey by remember { mutableStateOf(key) }
    LaunchedEffect(key) {
        if (key == lastKey) return@LaunchedEffect
        lastKey = key
        arrival.snapTo(0.35f)
        settleScale.snapTo(0.96f)
        launch { arrival.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing)) }
        launch { settleScale.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing)) }
    }

    val scale = settleScale.value * (1f + 0.028f * breath * settle)
    val pan = (drift - 0.5f) * 0.032f * settle
    return this.graphicsLayer {
        scaleX = scale + 0.008f * drift * settle
        scaleY = scale
        translationX = size.width * pan
        translationY = size.height * pan * 0.55f
        rotationZ = (drift - 0.5f) * 0.5f * settle
        alpha = arrival.value
    }
}

/** The sleeve's own colours, blooming out behind it while live covers are on. */
@Composable
internal fun LiveCoverAmbientGlow(
    imageUrl: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val live by PlayerSettings.liveMediaCoverEnabled.collectAsStateWithLifecycle()
    val animated by PlayerSettings.animatedLiveCoverEnabled.collectAsStateWithLifecycle()
    if (!live || !animated || imageUrl == null) return
    val palette = rememberArtworkPalette(imageUrl)
    val breath by rememberInfiniteTransition(label = "liveCoverGlow").animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6_500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "liveCoverGlowValue",
    )
    val drift by rememberInfiniteTransition(label = "liveCoverGlowDrift").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 21_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "liveCoverGlowDriftValue",
    )
    val intensity = if (playing) breath else 0.72f
    val glow = palette.accent
    val wash = palette.wash
    Canvas(modifier) {
        val sway = (drift - 0.5f) * size.minDimension * 0.10f
        val center = Offset(size.width / 2f + sway, size.height * 0.34f + sway * 0.4f)
        val radius = size.maxDimension * (0.76f + 0.04f * breath)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glow.copy(alpha = 0.22f * intensity),
                    glow.copy(alpha = 0.10f * intensity),
                    wash.copy(alpha = 0.04f * intensity),
                    Color.Transparent,
                ),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }
}
