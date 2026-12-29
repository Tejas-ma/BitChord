package com.music.bitchord.data

/** Scale factors applied to a TextureView whose buffer already fills its bounds. */
data class CenterCropScale(val x: Float, val y: Float)

/** How a picked cover video is written to app storage. */
data class CoverVideoWritePlan(val trim: Boolean, val extension: String)

/**
 * Pure geometry and write planning for custom playlist/album cover videos.
 *
 * Kept free of Android types so the orientation rules, center-crop maths and
 * trim decision can be tested on the JVM.
 */
object CoverVideoGeometry {
    /** The displayed width and height after applying [rotation] degrees. */
    fun displayDimensions(width: Int, height: Int, rotation: Int): Pair<Int, Int> {
        val normalized = ((rotation % 360) + 360) % 360
        return if (normalized % 180 != 0) height to width else width to height
    }

    /** Displayed aspect ratio of a video, or 0 when either side is missing. */
    fun aspectRatio(width: Int, height: Int, rotation: Int): Float {
        val (w, h) = displayDimensions(width, height, rotation)
        return if (w > 0 && h > 0) w.toFloat() / h.toFloat() else 0f
    }

    /** True when the displayed video is taller than it is wide. */
    fun isPortrait(width: Int, height: Int, rotation: Int): Boolean {
        val (w, h) = displayDimensions(width, height, rotation)
        return w > 0 && h > w
    }

    /**
     * Center-crop scale for a [videoAspect] video drawn in a `viewWidth` by
     * `viewHeight` TextureView.
     *
     * A TextureView stretches its buffer to its bounds, so the content is
     * stretched until it is scaled back uniformly on one axis. Scaling one axis
     * by the aspect mismatch (and leaving the other at 1) restores the source's
     * proportions and makes the shorter side overflow, which is cropped.
     * Returns null when there is nothing sensible to scale.
     */
    fun centerCropScale(videoAspect: Float, viewWidth: Int, viewHeight: Int): CenterCropScale? {
        if (!videoAspect.isFinite() || videoAspect <= 0f || viewWidth <= 0 || viewHeight <= 0) {
            return null
        }
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        return if (videoAspect > viewAspect) {
            CenterCropScale(videoAspect / viewAspect, 1f)
        } else {
            CenterCropScale(1f, viewAspect / videoAspect)
        }
    }

    /** [centerCropScale] from the stored video dimensions and rotation metadata. */
    fun centerCropScale(
        videoWidth: Int,
        videoHeight: Int,
        rotation: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): CenterCropScale? = centerCropScale(
        aspectRatio(videoWidth, videoHeight, rotation),
        viewWidth,
        viewHeight,
    )

    /**
     * Whether a source of [durationMs] needs trimming, and the file extension
     * to store it under. Anything longer than [maxDurationMs] is trimmed to MP4;
     * anything at or below the limit is copied as it is.
     */
    fun writePlan(durationMs: Long, sourceExtension: String, maxDurationMs: Long): CoverVideoWritePlan =
        if (durationMs > maxDurationMs) {
            CoverVideoWritePlan(trim = true, extension = "mp4")
        } else {
            CoverVideoWritePlan(trim = false, extension = sourceExtension)
        }
}
