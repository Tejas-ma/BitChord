package com.music.bitchord.ui.icons

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.ui.player.PlayerSettings
import kotlin.math.PI
import kotlin.math.sin

/**
 * Heart glyph for liking. The filled heart rises from the bottom on like and
 * drains from the top on unlike over about 350 ms. First composition is
 * instant, so opening a screen never animates it. Reduce animations snaps.
 */
@Composable
fun LikeHeartIcon(
    liked: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = Color.White,
) {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val progress = remember { Animatable(if (liked) 1f else 0f) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(liked, reduceAnimation) {
        val target = if (liked) 1f else 0f
        if (!ready) {
            ready = true
            progress.snapTo(target)
        } else if (reduceAnimation) {
            progress.snapTo(target)
        } else {
            progress.animateTo(target, tween(durationMillis = 350))
        }
    }
    Box(
        modifier = modifier
            .size(size)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription }
            .graphicsLayer {
                val p = progress.value
                val bounce = if (liked) sin(p * PI).toFloat() * 0.12f else 0f
                scaleX = 1f + bounce
                scaleY = 1f + bounce
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = BitChordIcons.Heart,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.fillMaxSize(),
        )
        Icon(
            imageVector = BitChordIcons.HeartFilled,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    // Bottom-up fill on like, top-down drain on unlike: the
                    // same bottom-anchored clip works for both directions.
                    val visible = progress.value
                    clipRect(top = this.size.height * (1f - visible)) {
                        this@drawWithContent.drawContent()
                    }
                },
        )
    }
}
