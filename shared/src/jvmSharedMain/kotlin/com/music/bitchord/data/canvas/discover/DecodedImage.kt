package com.music.bitchord.data.canvas.discover

/**
 * A storyboard sheet, decoded by the platform into plain ARGB pixels.
 *
 * The pipeline never sees a `Bitmap` or a `BufferedImage`: Android decodes with
 * `BitmapFactory`, the desktop with `ImageIO`, and both hand the pixels here.
 * That keeps the scoring and the sheet layout arithmetic in one place and
 * testable without a display.
 */
class DecodedImage(
    val width: Int,
    val height: Int,
    /** Row-major ARGB, `width * height` entries. */
    val argb: IntArray,
) {
    /** [LumaFrame] for the tile at [col],[row] of a sheet of [tileWidth]×[tileHeight] tiles. */
    fun lumaFrame(
        timeMs: Long,
        col: Int,
        row: Int,
        tileWidth: Int,
        tileHeight: Int,
        gridWidth: Int = 16,
        gridHeight: Int = 9,
    ): LumaFrame? {
        if (width <= 0 || height <= 0 || argb.size < width * height) return null
        val x0 = col * tileWidth
        val y0 = row * tileHeight
        if (x0 < 0 || y0 < 0) return null
        val w = minOf(tileWidth, width - x0)
        val h = minOf(tileHeight, height - y0)
        if (w <= 0 || h <= 0) return null

        val gw = gridWidth.coerceAtLeast(1)
        val gh = gridHeight.coerceAtLeast(1)
        val grid = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            val sy = y0 + (gy * h) / gh
            val ey = y0 + (((gy + 1) * h) / gh).coerceIn(1, h)
            for (gx in 0 until gw) {
                val sx = x0 + (gx * w) / gw
                val ex = x0 + (((gx + 1) * w) / gw).coerceIn(1, w)
                var sum = 0f
                var count = 0
                var y = sy
                while (y < ey) {
                    var x = sx
                    while (x < ex) {
                        val pixel = argb[y * width + x]
                        val r = (pixel shr 16) and 0xFF
                        val g = (pixel shr 8) and 0xFF
                        val b = pixel and 0xFF
                        sum += (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                        count++
                        x++
                    }
                    y++
                }
                grid[gy * gw + gx] = if (count > 0) sum / count else 0f
            }
        }
        return LumaFrame(timeMs = timeMs, width = gw, height = gh, luma = grid)
    }
}

/** Turns one storyboard JPEG into pixels, or null when it cannot be decoded. */
fun interface StoryboardDecoder {
    fun decode(bytes: ByteArray): DecodedImage?
}
