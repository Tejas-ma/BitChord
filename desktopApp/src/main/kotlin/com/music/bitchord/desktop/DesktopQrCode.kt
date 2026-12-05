package com.music.bitchord.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A cached, theme-independent invite QR for a nearby phone to scan.
 *
 * Square modules on a pure-white card with a generous quiet zone, drawn at
 * whole pixels per module and scaled with nearest-neighbour: a phone's camera
 * reads this through a window, at an angle, or off a monitor's pixel grid, and
 * every rounded or interpolated edge costs it margin.
 */
@Composable
internal fun DesktopQrCode(content: String, size: Dp = 104.dp, quietZone: Dp = 9.dp) {
    val density = LocalDensity.current
    val sidePx = with(density) { (size - quietZone * 2).roundToPx() }
    val image by produceState<ImageBitmap?>(null, content, sidePx) {
        value = withContext(Dispatchers.Default) { renderDesktopQr(content, sidePx, density) }
    }
    Box(
        Modifier.size(size)
            .clip(RoundedCornerShape(12.dp))
            // Always white, even before (or without) a matrix: the quiet zone has to
            // be genuinely empty and light for a camera to find the code at all.
            .background(Color.White)
            .padding(quietZone),
        contentAlignment = Alignment.Center,
    ) {
        image?.let {
            // The bitmap is an exact whole-pixel module grid. Drawing it at its own
            // pixel size, rather than stretching it to the box, keeps every module
            // edge on a pixel boundary; nearest-neighbour only ever scales it up.
            Image(
                it,
                contentDescription = "Blend pairing QR code",
                filterQuality = FilterQuality.None,
                modifier = Modifier.size(with(density) { it.width.toDp() }),
            )
        }
    }
}

private fun renderDesktopQr(content: String, sidePx: Int, density: Density): ImageBitmap? {
    if (content.isBlank() || sidePx <= 0) return null
    // M tolerates a photographed screen; if a payload is still too dense at M,
    // L fits more bytes and is better than an empty square.
    val matrix = sequenceOf(ErrorCorrectionLevel.M, ErrorCorrectionLevel.L).firstNotNullOfOrNull { level ->
        runCatching {
            QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                256,
                256,
                mapOf(
                    EncodeHintType.ERROR_CORRECTION to level,
                    EncodeHintType.MARGIN to 0,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                ),
            )
        }.getOrNull()
    } ?: return null
    val modules = matrix.width
    if (modules <= 0) return null
    // Whole pixels per module, and a bitmap of exactly that grid, so no module
    // edge lands mid-pixel.
    val modulePx = (sidePx / modules).coerceAtLeast(1)
    val pixels = modulePx * modules
    val image = ImageBitmap(pixels, pixels)
    CanvasDrawScope().draw(
        density,
        LayoutDirection.Ltr,
        Canvas(image),
        Size(pixels.toFloat(), pixels.toFloat()),
    ) {
        // The light modules are painted too, so the bitmap is an opaque white card
        // rather than transparent modules over whatever the caller happens to draw.
        drawRect(Color.White, Offset.Zero, Size(pixels.toFloat(), pixels.toFloat()))
        for (y in 0 until modules) for (x in 0 until modules) {
            if (matrix.get(x, y)) {
                drawRect(
                    color = Color.Black,
                    topLeft = Offset((x * modulePx).toFloat(), (y * modulePx).toFloat()),
                    size = Size(modulePx.toFloat(), modulePx.toFloat()),
                )
            }
        }
    }
    return image
}
