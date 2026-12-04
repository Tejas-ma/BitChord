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
            .background(Color.White)
            .padding(quietZone),
    ) {
        image?.let {
            Image(
                it,
                contentDescription = "Party invite QR code",
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun renderDesktopQr(content: String, sidePx: Int, density: Density): ImageBitmap? {
    if (content.isBlank() || sidePx <= 0) return null
    val matrix = runCatching {
        QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            256,
            256,
            mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 0,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }.getOrNull() ?: return null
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
