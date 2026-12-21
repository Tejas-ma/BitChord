package com.music.bitchord.ui.components

import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.gif.repeatCount
import coil3.request.ImageRequest
import com.music.bitchord.data.TitleLogo
import com.music.bitchord.data.settings.AppSettings

/**
 * Draws a custom title logo. PNGs use the same request and cache keys as
 * before. A GIF is decoded with a per-request animated decoder only while the
 * screen is at least STARTED and animations are not reduced; otherwise the
 * static first frame is requested without the animated decoder.
 */
@Composable
fun TitleLogoImage(
    logo: TitleLogo?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    var started by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val systemAnimationsOff = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    val animate = logo?.animated == true && started && !reduceAnimation && !systemAnimationsOff
    val model = remember(context, logo?.path, logo?.hash, logo?.animated, animate) {
        logo?.let { current ->
            val baseKey = "title-logo:${current.path}:${current.hash}"
            // The static first frame needs its own memory entry so it cannot
            // reuse an animated drawable from the same hash.
            val memoryKey = if (current.animated && !animate) "$baseKey:static" else baseKey
            ImageRequest.Builder(context)
                .data(java.io.File(current.path))
                .memoryCacheKey(memoryKey)
                .diskCacheKey(baseKey)
                .apply {
                    if (animate) {
                        decoderFactory(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                AnimatedImageDecoder.Factory()
                            } else {
                                GifDecoder.Factory()
                            },
                        )
                        repeatCount(Int.MAX_VALUE)
                    }
                }
                .build()
        }
    }
    if (model != null) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    }
}
