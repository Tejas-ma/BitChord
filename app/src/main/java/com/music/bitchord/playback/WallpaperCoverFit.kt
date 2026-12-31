package com.music.bitchord.playback

/**
 * How a video or still cover is laid on the wallpaper surface.
 *
 * The wallpaper always center-crops to fill the whole screen. Fitted art,
 * blurred fill and feathered edges were removed: they left bars or soft edges
 * on tall screens instead of an edge-to-edge cover.
 */
internal object WallpaperCoverFit {

    const val TILT_ZOOM = 1.10f

    data class UvRect(val u0: Float, val v0: Float, val u1: Float, val v1: Float)

    /** Center-crop UVs that fill the view while keeping the picture's aspect ratio. */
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
}
