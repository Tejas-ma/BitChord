package com.music.bitchord.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput

/**
 * How far a finger may wander inside a lower-half tap and still be a tap, as a
 * multiple of the platform's own slop.
 *
 * The list underneath starts scrolling at exactly one slop, and it consumes the
 * gesture when it does — so a tap that shifted by a hair more than that was not
 * merely ignored, it was taken by the list and became a browse. Every shortfall
 * here is a tap somebody meant and did not get.
 */
private const val TAP_SLOP_FACTOR = 2.5f

/**
 * Intercept a lower-half tap before a lyric row can seek; leave real drags to
 * the list.
 *
 * Runs on [PointerEventPass.Initial], which is what makes the disambiguation
 * possible at all: this sees each event before the list does, and while the
 * finger is still inside [TAP_SLOP_FACTOR] it *consumes* the movement, so the
 * list never reaches its own slop and never takes the gesture away. Past that
 * distance the consuming stops, the deltas flow through, and what is left is an
 * ordinary scroll that began a few pixels late.
 *
 * The dead zone that costs only exists while [enabled] — that is, only while
 * the controls are away and a tap has something to do. With them on screen this
 * detector is absent entirely and the list scrolls off its own slop as usual.
 *
 * A mouse is the exception. It has no wobble to absorb and nothing to scroll by
 * dragging, and on the desktop the click on a line *is* the way to jump to it —
 * intercepted, every click in the lower half while the controls were away did
 * nothing visible, and lines only started seeking once the scrubber had been
 * used. So a mouse click goes to the line, and only a click no row claimed
 * brings the controls back.
 */
// Made public so sharedUi and desktopUi can use it; do not use it from outside
// this module's intended scope.
@Composable
fun Modifier.revealLyricsControlsOnTap(
    enabled: Boolean,
    onReveal: () -> Unit,
): Modifier {
    val currentOnReveal = rememberUpdatedState(onReveal)
    return pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val tapSlop = viewConfiguration.touchSlop * TAP_SLOP_FACTOR
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.y < size.height / 2f) return@awaitEachGesture
            if (down.type == PointerType.Mouse) {
                var claimed = down.isConsumed
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    claimed = claimed || change.isConsumed
                    if (!change.pressed) {
                        if (!claimed) currentOnReveal.value()
                        break
                    }
                } while (true)
                return@awaitEachGesture
            }
            var dragged = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > tapSlop ||
                    event.changes.size > 1
                ) {
                    dragged = true
                } else if (change.positionChange() != Offset.Zero) {
                    // Still a tap as far as this is concerned, so hold the list
                    // still rather than let it read the wobble as the start of a
                    // scroll it would then own.
                    change.consume()
                }
                if (!change.pressed) {
                    if (!dragged) {
                        change.consume()
                        currentOnReveal.value()
                    }
                    break
                }
            } while (true)
        }
    }
}

/**
 * Toggle Spotify Canvas controls from an unhandled video tap, and seek on a
 * double tap when [onSeekDoubleTap] is given.
 *
 * A double tap is a seek, not two toggles: the single tap waits out the double
 * tap window, so the deck stays as it was. Controls drawn on top consume their
 * own taps first and keep working normally.
 */
// Made public so sharedUi and desktopUi can use it; do not use it from outside
// this module's intended scope.
@Composable
fun Modifier.toggleSpotifyCanvasControlsOnTap(
    enabled: Boolean,
    onToggle: () -> Unit,
    onSeekDoubleTap: ((backward: Boolean) -> Unit)? = null,
): Modifier {
    val currentOnToggle = rememberUpdatedState(onToggle)
    val currentOnSeek = rememberUpdatedState(onSeekDoubleTap)
    return pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectTapGestures(
            onTap = { currentOnToggle.value() },
            onDoubleTap = if (onSeekDoubleTap != null) {
                { offset -> currentOnSeek.value?.invoke(offset.x < size.width / 2f) }
            } else null,
        )
    }
}

/**
 * Double tap the left half to seek back, the right half to seek forward.
 *
 * The direction is reported rather than a target because the playhead moves
 * between recompositions: the caller reads it when the tap lands. Controls
 * drawn on top consume their own taps first, so double tapping a button never
 * seeks.
 */
// Made public so sharedUi and desktopUi can use it; do not use it from outside
// this module's intended scope.
@Composable
fun Modifier.seekOnDoubleTap(
    enabled: Boolean,
    onSeek: (backward: Boolean) -> Unit,
): Modifier {
    val currentOnSeek = rememberUpdatedState(onSeek)
    return pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectTapGestures(
            onDoubleTap = { offset ->
                currentOnSeek.value(offset.x < size.width / 2f)
            },
        )
    }
}
