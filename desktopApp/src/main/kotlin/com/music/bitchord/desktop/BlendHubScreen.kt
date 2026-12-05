package com.music.bitchord.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.music.bitchord.data.blend.BlendNetworkPairer
import com.music.bitchord.data.blend.BlendPlaylist
import com.music.bitchord.data.blend.BlendProfile
import com.music.bitchord.data.blend.BlendRepository
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Library → Blend on the desktop.
 *
 * The same code as the phone, in the same `BITBLEND1:` format, so a phone can
 * point its camera at this window and a desktop can open a screenshot of a
 * phone's QR. The file picker scanner is deliberate: a desktop has no camera by
 * default, and a screenshot or a photo moved over is already how a code reaches
 * a computer.
 */
@Composable
fun DesktopBlendHubScreen(
    onBack: () -> Unit,
    onOpenBlend: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val repository = DesktopBlend.repository
    val pairer = DesktopBlend.pairer
    val blends by repository.blends.collectAsState()
    val savedName by repository.displayName.collectAsState()
    val session by pairer.session.collectAsState()
    val message by pairer.message.collectAsState()
    val joining by pairer.joining.collectAsState()
    var name by remember(savedName) { mutableStateOf(savedName) }
    var profile by remember { mutableStateOf<BlendProfile?>(null) }
    var disclosure by remember { mutableStateOf(false) }
    var pasteOpen by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf<String?>(null) }

    fun pair(text: String?) {
        val code = text?.trim().orEmpty()
        if (code.isEmpty()) {
            failed = "No Blend code was found."
            return
        }
        scope.launch {
            val current = profile ?: DesktopBlend.profile()
            if (pairer.join(code, current) == null) {
                failed = "That is not a BitChord Blend code."
            }
        }
    }

    fun scanImage() {
        scope.launch {
            val text = withContext(Dispatchers.IO) { decodeQrImage() }
            if (text == null) {
                failed = "No QR code was found in that image."
            } else {
                pair(text)
            }
        }
    }

    fun copyCode(code: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(code), null)
    }

    LaunchedEffect(Unit) { profile = DesktopBlend.profile() }
    LaunchedEffect(profile, name) {
        val current = profile ?: return@LaunchedEffect
        repository.setDisplayName(name)
        pairer.start(DesktopBlend.rename(current, name))
    }
    DisposableEffect(Unit) { onDispose { pairer.stop() } }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1240.dp),
            contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 24.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        "Blend",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            item {
                Text(
                    "Two people's taste, one playlist. Pair with a phone on the same Wi-Fi, LAN or hotspot — no account needed on either side.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesktopSecondary,
                )
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(DesktopSurface.copy(alpha = 0.6f))
                        // A hairline keeps a pale card from disappearing into a pale
                        // Paper/Soft/Studio page.
                        .border(1.dp, DesktopDivider.copy(alpha = 0.8f), RoundedCornerShape(28.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val code = session?.code
                    if (code != null) {
                        // The square carries the compact address/port/token payload;
                        // the full profile code below it is what is copied and shared.
                        // A pairing code read from a monitor wants the same quiet
                        // zone and module grid a phone's does; the larger square
                        // is what makes it scannable across a desk.
                        DesktopQrCode(
                            content = session?.qrCode ?: code,
                            size = 240.dp,
                            quietZone = 14.dp,
                        )
                        Text(
                            "Point a phone's camera here, or copy the code and send it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopSecondary,
                        )
                        Text(
                            code,
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "No local address to pair over right now. The code is still shareable, and pasting still works.",
                                style = MaterialTheme.typography.bodySmall,
                                color = DesktopSecondary,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(onClick = ::scanImage, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan a code")
                        }
                        OutlinedButton(
                            onClick = {
                                session?.code?.let { code ->
                                    copyCode(code)
                                    failed = null
                                }
                            },
                            enabled = session?.code != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Send my code")
                        }
                    }
                    OutlinedButton(onClick = { pasteOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste a code")
                    }
                    if (joining) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Looking for the other device…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = DesktopAccent)
                    }
                    failed?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(48) },
                    label = { Text("Your name in Blends") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { disclosure = !disclosure }
                        .background(DesktopSurface.copy(alpha = 0.4f))
                        .border(1.dp, DesktopDivider.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (disclosure) "Hide what you share" else "What you share",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (disclosure) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                        )
                    }
                    AnimatedVisibility(visible = disclosure) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Shared with the other device:", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "• Blend name\n• Genres and percentages\n• Top 5 artists\n• Top 5 songs\n• A random peer ID",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "Never shared: listening history, timestamps or account information.",
                                style = MaterialTheme.typography.bodySmall,
                                color = DesktopSecondary,
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    "Your Blends",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (blends.isEmpty()) {
                item {
                    Text(
                        "No Blends yet. Scan or paste somebody's code to start one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesktopSecondary,
                    )
                }
            } else {
                items(blends, key = { it.id }) { blend ->
                    DesktopBlendListRow(blend, onClick = { onOpenBlend(blend.id) })
                }
            }
        }
    }

    if (pasteOpen) {
        AlertDialog(
            onDismissRequest = { pasteOpen = false },
            title = { Text("Paste a Blend code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A code starting with BITBLEND1:. Both devices must be on the same Wi-Fi, LAN or hotspot for the two-way swap.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it },
                        label = { Text("BITBLEND1:…") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pasteOpen = false
                        failed = null
                        pair(pasted)
                        pasted = ""
                    },
                ) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = { pasteOpen = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DesktopBlendListRow(blend: BlendPlaylist, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .background(DesktopSurface.copy(alpha = 0.45f))
            .border(1.dp, DesktopDivider.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DesktopBlendCover(blend, Modifier.size(68.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                blend.name(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${blend.tasteMatchPercent}% taste match · ${blend.tracks.size} songs",
                style = MaterialTheme.typography.bodySmall,
                color = DesktopSecondary,
            )
            if (!blend.isMutualSync) {
                Text("Waiting for a code back", style = MaterialTheme.typography.labelSmall, color = DesktopAccent)
            }
        }
        Text("Open", style = MaterialTheme.typography.labelLarge, color = DesktopSecondary)
    }
}

/** A Blend's picked image, or the same generated two-tone cover the phone draws. */
@Composable
fun DesktopBlendCover(blend: BlendPlaylist, modifier: Modifier = Modifier) {
    val custom = blend.customCoverUri
    if (custom != null) {
        coil3.compose.AsyncImage(
            model = File(custom).toURI().toString(),
            contentDescription = null,
            modifier = modifier,
        )
        return
    }
    val seed = (blend.localPeerId + blend.peerId).hashCode()
    val first = Color.hsv(((seed ushr 3) and 0xFF) / 255f * 360f, 0.55f, 0.72f)
    val second = Color.hsv(((seed ushr 11) and 0xFF) / 255f * 360f, 0.55f, 0.42f)
    Box(
        modifier = modifier.background(Brush.linearGradient(listOf(first, second))),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.18f)),
        )
        Text(
            "BLEND",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Reads the first QR code in a picked image. */
internal fun decodeQrImage(): String? {
    val dialog = FileDialog(null as Frame?, "Open a Blend QR image", FileDialog.LOAD).apply {
        setFilenameFilter { _, name -> name.endsWith(".png", true) || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) || name.endsWith(".webp", true) }
        isVisible = true
    }
    val directory = dialog.directory ?: return null
    val name = dialog.file ?: return null
    val image: BufferedImage = runCatching { ImageIO.read(File(directory, name)) }.getOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    image.getRGB(0, 0, width, height, pixels, 0, width)
    return runCatching {
        MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels))),
        ).text
    }.getOrNull()
}

/** The desktop Library page's way in to Blend. */
@Composable
fun DesktopBlendLibraryEntry(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .background(DesktopSurface.copy(alpha = 0.45f))
            .border(1.dp, DesktopDivider.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(DesktopAccent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            DesktopBlendMark(Modifier.size(24.dp), tint = DesktopAccent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Explicit, like the phone's row: a partial-opacity surface overlay
            // can leave inherited content colour too close to the page colour.
            Text(
                "Blend",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Two people's taste, one playlist",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The same two crossing waves the phone's Library row and hub heading draw. */
@Composable
internal fun DesktopBlendMark(modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    val primary = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint
    androidx.compose.foundation.Canvas(modifier) {
        val stroke = size.minDimension * 0.12f
        val w = size.width
        val h = size.height
        fun wave(flip: Boolean, color: Color) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.06f, h * if (flip) 0.34f else 0.66f)
                cubicTo(
                    w * 0.30f, h * if (flip) 0.06f else 0.94f,
                    w * 0.70f, h * if (flip) 0.06f else 0.94f,
                    w * 0.94f, h * if (flip) 0.34f else 0.66f,
                )
            }
            drawPath(
                path,
                color,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
            )
        }
        wave(flip = false, color = primary)
        wave(flip = true, color = primary.copy(alpha = 0.55f))
    }
}
