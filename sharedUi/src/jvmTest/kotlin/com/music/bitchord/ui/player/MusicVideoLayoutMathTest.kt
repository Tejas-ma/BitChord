package com.music.bitchord.ui.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Size and fit maths for the fullscreen music video and its lyrics. */
class MusicVideoLayoutMathTest {
    private val sizes = listOf(
        360f to 640f,
        412f to 915f,
        915f to 412f,
        800f to 1280f,
        1920f to 1080f,
    )
    private val aspects = listOf(16f / 9f, 4f / 3f, 9f / 16f, 21f / 9f)

    @Test
    fun lyricSizeIsFivePercentOfShorterSideClamped() {
        assertEquals(18f, videoLyricFontSizeSp(360f), 0.001f)
        assertEquals(20.6f, videoLyricFontSizeSp(412f), 0.001f)
        assertEquals(20.6f, videoLyricFontSizeSp(412f), 0.001f) // 915x412: shorter side 412
        assertEquals(40f, videoLyricFontSizeSp(800f), 0.001f) // 1280 shorter side: 64 -> clamped
        assertEquals(40f, videoLyricFontSizeSp(1080f), 0.001f) // 1920x1080: 54 -> clamped
    }

    @Test
    fun fitKeepsAspectAndCentresInEverySizeAndShape() {
        for ((w, h) in sizes) {
            for (aspect in aspects) {
                val r = videoContentRect(w, h, aspect, fill = false)
                assertEquals(aspect, r.width / r.height, 0.001f, "aspect $aspect in ${w}x$h")
                assertTrue(r.left >= -0.01f && r.top >= -0.01f)
                assertTrue(r.right <= w + 0.01f && r.bottom <= h + 0.01f)
                assertEquals(w / 2f, (r.left + r.right) / 2f, 0.01f)
                assertEquals(h / 2f, (r.top + r.bottom) / 2f, 0.01f)
                // Touches at least one pair of container edges.
                val touchesWidth = abs(r.width - w) < 0.01f
                val touchesHeight = abs(r.height - h) < 0.01f
                assertTrue(touchesWidth || touchesHeight, "letterboxed $aspect in ${w}x$h")
            }
        }
    }

    @Test
    fun fillCoversTheScreenAndCropsFromTheCentre() {
        for ((w, h) in sizes) {
            for (aspect in aspects) {
                val r = videoContentRect(w, h, aspect, fill = true)
                assertEquals(0f, r.left, 0.001f)
                assertEquals(0f, r.top, 0.001f)
                assertEquals(w, r.right, 0.001f)
                assertEquals(h, r.bottom, 0.001f)
                assertEquals(w / 2f, (r.left + r.right) / 2f, 0.001f)
                assertEquals(h / 2f, (r.top + r.bottom) / 2f, 0.001f)
            }
        }
    }

    @Test
    fun portraitFitUsesTheBlackBarBelowForLyrics() {
        val p = videoLyricPlacement(
            screenWidth = 360f,
            screenHeight = 640f,
            videoAspect = 16f / 9f,
            fill = false,
            insetLeft = 0f,
            insetTop = 0f,
            insetRight = 0f,
            insetBottom = 0f,
            margin = 16f,
            blockHeight = 50f,
        )
        assertTrue(p.inBlackBar)
        assertEquals(180f, p.centerX, 0.01f)
        assertEquals(640f - 16f, p.bottom, 0.01f)
        assertTrue(p.maxWidth <= 360f * 0.85f + 0.01f)
        assertEquals(360f, p.video.width, 0.01f)
    }

    @Test
    fun landscapeFitPlacesTheLineInsideThePicture() {
        val p = videoLyricPlacement(
            screenWidth = 915f,
            screenHeight = 412f,
            videoAspect = 16f / 9f,
            fill = false,
            insetLeft = 0f,
            insetTop = 0f,
            insetRight = 0f,
            insetBottom = 0f,
            margin = 16f,
            blockHeight = 40f,
        )
        assertFalse(p.inBlackBar)
        assertTrue(p.bottom <= 412f - 16f + 0.01f)
        assertTrue(p.bottom <= p.video.bottom + 0.01f)
        assertEquals(457.5f, p.centerX, 0.01f)
        assertTrue(p.maxWidth <= 915f * 0.85f + 0.01f)
    }

    @Test
    fun insetsKeepLyricsClearOfCutoutsAndNavigationBars() {
        val p = videoLyricPlacement(
            screenWidth = 915f,
            screenHeight = 412f,
            videoAspect = 16f / 9f,
            fill = true,
            insetLeft = 48f,
            insetTop = 20f,
            insetRight = 40f,
            insetBottom = 24f,
            margin = 16f,
            blockHeight = 40f,
        )
        assertFalse(p.inBlackBar)
        assertTrue(p.centerX >= 48f + 16f)
        assertTrue(p.centerX <= 915f - 40f - 16f)
        assertTrue(p.bottom <= 412f - 24f - 16f + 0.01f)
        assertTrue(p.maxWidth <= 915f * 0.85f + 0.01f)
    }

    @Test
    fun verticalVideoOnPortraitStaysInsideThePicture() {
        val p = videoLyricPlacement(
            screenWidth = 360f,
            screenHeight = 640f,
            videoAspect = 9f / 16f,
            fill = false,
            insetLeft = 0f,
            insetTop = 0f,
            insetRight = 0f,
            insetBottom = 0f,
            margin = 16f,
            blockHeight = 50f,
        )
        assertFalse(p.inBlackBar)
        assertTrue(p.bottom <= 640f - 16f + 0.01f)
        assertEquals(180f, p.centerX, 0.01f)
    }

    @Test
    fun shortLinesGetShorterFadesAndReduceAnimationIsInstant() {
        assertEquals(0 to 0, videoLyricFadeDurations(2_000L, reduceAnimation = true))
        assertEquals(180 to 250, videoLyricFadeDurations(2_000L, reduceAnimation = false))
        val (shortOut, shortIn) = videoLyricFadeDurations(400L, reduceAnimation = false)
        assertTrue(shortOut < 180 && shortIn < 250)
        assertTrue(shortOut + shortIn <= 400)
        assertEquals(0 to 0, videoLyricFadeDurations(150L, reduceAnimation = false))
    }

    @Test
    fun lyricTextShrinksToFitWidthAndTwoLines() {
        // A line 10 widths wide at 40sp; max width 300px, max height 120px.
        val fit = fitLyricFontSize(
            baseSp = 40f,
            maxWidthPx = 300f,
            maxHeightPx = 120f,
            maxLines = 2,
            minSp = 8f,
        ) { sp ->
            val total = sp * 75f // 10 widths at 40sp
            val lines = kotlin.math.ceil(total / 300f).toInt().coerceAtLeast(1)
            LyricTextMeasure(
                widthPx = minOf(total, 300f),
                heightPx = lines * sp * 1.18f,
                lineCount = lines,
            )
        }
        assertTrue(fit.fontSizeSp <= 40f)
        assertTrue(fit.widthPx <= 300f + 0.5f)
        assertTrue(fit.lines <= 2)
        assertTrue(fit.fitsTwoLines)
    }

    @Test
    fun shortLineKeepsBaseSize() {
        val fit = fitLyricFontSize(24f, 300f, 100f, 2, 8f) { sp ->
            LyricTextMeasure(widthPx = sp * 4f, heightPx = sp * 1.18f, lineCount = 1)
        }
        assertEquals(24f, fit.fontSizeSp, 0.001f)
        assertEquals(1, fit.lines)
    }

    @Test
    fun largeFontScaleShrinksMore() {
        fun measure(fontScale: Float): LyricFit = fitLyricFontSize(
            baseSp = 30f,
            maxWidthPx = 320f,
            maxHeightPx = 150f,
            maxLines = 2,
            minSp = 8f,
        ) { sp ->
            val px = sp * fontScale
            val width = px * 14f
            val lines = if (width <= 320f) 1 else 2
            LyricTextMeasure(widthPx = width, heightPx = lines * px * 1.18f, lineCount = lines)
        }
        val normal = measure(1f)
        val large = measure(1.5f)
        assertTrue(large.fontSizeSp < normal.fontSizeSp)
        assertTrue(normal.lines <= 2 && large.lines <= 2)
    }

    @Test
    fun neverReportsTwoLinesWhenMinimumSizeStillOverflows() {
        val fit = fitLyricFontSize(40f, 100f, 40f, 2, 12f) { sp ->
            LyricTextMeasure(widthPx = sp * 20f, heightPx = sp * 3.5f, lineCount = 3)
        }
        assertEquals(12f, fit.fontSizeSp, 0.001f)
        assertEquals(3, fit.lines)
        assertFalse(fit.fitsTwoLines)
    }
}
