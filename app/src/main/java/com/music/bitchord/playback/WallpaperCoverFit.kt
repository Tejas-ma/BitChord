package com.music.bitchord.playback

/**
 * How a video or still cover is laid on the wallpaper surface.
 *
 * Center-crop is preferred while it keeps at least 75% of the picture (tilt
 * zoom included, since the tilted quad zooms in further). A wider mismatch is
 * shown fitted instead, with a blurred fill of the same frame behind it. In
 * neither mode is the picture ever stretched.
 */
internal object WallpaperCoverFit {

    const val MAX_CROP_LOSS = 0.25f
    const val TILT_ZOOM = 1.10f
    /** Vertical centre of the fitted art, slightly above the screen's middle. */
    const val FIT_CENTER_Y = 0.44f
    const val FEATHER = 0.12f

    data class UvRect(val u0: Float, val v0: Float, val u1: Float, val v1: Float)
    data class ArtRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** Center-crop UVs before the tilt zoom; used behind the fitted art as the full-screen fill. */
    fun fillCropUv(viewWidth: Int, viewHeight: Int, contentWidth: Int, contentHeight: Int): UvRect {
        val viewAspect = viewWidth.toFloat() / viewHeight
        val contentAspect = contentWidth.toFloat() / contentHeight
        val cropW: Float
        val cropH: Float
        if (contentAspect > viewAspect) {
            cropW = viewAspect / contentAspect
            cropH = 1f
        } else {
            cropW = 1f
            cropH = contentAspect / viewAspect
        }
        val u0 = (1f - cropW) * 0.5f
        val v0 = (1f - cropH) * 0.5f
        return UvRect(u0, v0, 1f - u0, 1f - v0)
    }

    /** Center-crop UVs with the extra tilt zoom applied. */
    fun tiltCropUv(
        viewWidth: Int,
        viewHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
        tiltZoom: Float = TILT_ZOOM,
    ): UvRect {
        val base = fillCropUv(viewWidth, viewHeight, contentWidth, contentHeight)
        val cropW = (base.u1 - base.u0) / tiltZoom
        val cropH = (base.v1 - base.v0) / tiltZoom
        val u0 = (1f - cropW) * 0.5f
        val v0 = (1f - cropH) * 0.5f
        return UvRect(u0, v0, 1f - u0, 1f - v0)
    }

    /** Fraction of the picture thrown away by center-crop plus tilt zoom. */
    fun cropLoss(
        viewWidth: Int,
        viewHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
        tiltZoom: Float = TILT_ZOOM,
    ): Float {
        val viewAspect = viewWidth.toFloat() / viewHeight
        val contentAspect = contentWidth.toFloat() / contentHeight
        val kept = if (contentAspect > viewAspect) {
            viewAspect / contentAspect
        } else {
            contentAspect / viewAspect
        }
        val visible = kept / (tiltZoom * tiltZoom)
        return (1f - visible).coerceIn(0f, 1f)
    }

    fun useCrop(viewWidth: Int, viewHeight: Int, contentWidth: Int, contentHeight: Int): Boolean =
        cropLoss(viewWidth, viewHeight, contentWidth, contentHeight) <= MAX_CROP_LOSS

    /**
     * The largest rect that fits the picture without cropping, keeping its
     * aspect ratio. On a portrait screen with square or landscape art this is
     * the full screen width; the centre is lifted slightly above the middle.
     */
    fun fitRect(viewWidth: Int, viewHeight: Int, contentWidth: Int, contentHeight: Int): ArtRect {
        val scale = minOf(
            viewWidth.toFloat() / contentWidth,
            viewHeight.toFloat() / contentHeight,
        )
        val width = contentWidth * scale
        val height = contentHeight * scale
        val left = (viewWidth - width) * 0.5f
        val centerY = viewHeight * FIT_CENTER_Y
        val top = centerY - height * 0.5f
        return ArtRect(left, top, left + width, top + height)
    }
}
