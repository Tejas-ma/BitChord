package com.music.bitchord.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.music.bitchord.data.blend.AndroidBlend
import com.music.bitchord.data.blend.BlendPlaylist
import com.music.bitchord.data.blend.BlendProfile
import com.music.bitchord.ui.components.QrCode
import java.io.File
import kotlinx.coroutines.launch

/**
 * Library → Blend on the phone.
 *
 * The code is the whole invitation: it carries this profile's genres, top five
 * artists and top five songs, plus a random peer id and every address this phone
 * is reachable at. The QR and the copy button share that one string, so a phone
 * that cannot point a camera at the screen can paste it instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlendHubScreen(
    onBack: () -> Unit,
    onOpenBlend: (String) -> Unit,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = AndroidBlend.repository
    val pairer = AndroidBlend.pairer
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
    var pendingUri by remember { mutableStateOf<Uri?>(null) }

    fun handleCode(code: String?) {
        val text = code?.trim().orEmpty()
        if (text.isEmpty()) {
            failed = "No code was found in that picture."
            return
        }
        scope.launch {
            val current = profile ?: AndroidBlend.profile()
            // join() sets the one line that explains a refusal — a code that is
            // not ours, or this device's own — so the sheet shows that rather
            // than a second, vaguer error beside it.
            pairer.join(text, current)
        }
    }

    val camera = rememberLauncherForActivityResult(BlendCameraCapture()) { captured ->
        val uri = pendingUri
        pendingUri = null
        if (!captured || uri == null) return@rememberLauncherForActivityResult
        val file = File(uri.path ?: return@rememberLauncherForActivityResult)
        scope.launch {
            val text = runCatching { decodeQr(file) }.getOrNull()
            handleCode(text)
        }
    }

    fun scan() {
        val folder = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = runCatching { File.createTempFile("blend-code-", ".jpg", folder) }.getOrNull() ?: return
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return
        pendingUri = uri
        camera.launch(uri)
    }

    fun shareCode(code: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, code)
        }
        context.startActivity(Intent.createChooser(intent, "Share your Blend code"))
    }

    LaunchedEffect(Unit) { profile = AndroidBlend.profile() }
    LaunchedEffect(profile, name) {
        val current = profile ?: return@LaunchedEffect
        repository.setDisplayName(name)
        pairer.start(current.copy(displayName = name.trim().ifEmpty { "You" }))
    }
    DisposableEffect(Unit) { onDispose { pairer.stop() } }

    Scaffold(topBar = {}) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = contentPadding.calculateTopPadding() + 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                // The page's back button is the one in the app's top bar. A
                // second arrow here read as two ways back and was in the way of
                // the heading on a phone.
                Text("Blend", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            }
            item {
                Text(
                    "Two people's taste, one playlist. Pair with a phone on the same Wi-Fi, LAN or hotspot — no account needed on the other side.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val code = session?.code
                    // A phone's code is read from a sheet held in the hand; a
                    // tablet's from a stand across the table, so it gets the
                    // larger square and never scales down to fit the column.
                    val qrSize = if (LocalConfiguration.current.screenWidthDp >= 600) 272.dp else 220.dp
                    if (code != null) {
                        QrCode(
                            // The short address/port/token payload. The full code below
                            // stays available for copying and pasting.
                            content = session?.qrCode ?: code,
                            size = qrSize,
                            // Pure black on pure white, not theme colours: a dark
                            // theme's "surface" is a grey that costs a camera
                            // contrast, and the quiet zone has to be genuinely
                            // empty for the code to be found at all.
                            foreground = Color.Black,
                            background = Color.White,
                            quietZone = 16.dp,
                            crisp = true,
                        )
                        Text(
                            "Point the other phone's camera here, or paste the code below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            code,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Box(Modifier.size(qrSize), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "No address to pair over right now. The code is still shareable, and pairing still works by pasting.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = ::scan,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan a code")
                        }
                        OutlinedButton(
                            onClick = { session?.code?.let(::shareCode) },
                            enabled = session?.code != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Send my code")
                        }
                    }
                    OutlinedButton(
                        onClick = { pasteOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste a code")
                    }
                    if (joining) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Looking for the other phone…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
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
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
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
                            Text("Shared with the other phone:", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "• Blend name\n• Genres and percentages\n• Top 5 artists\n• Top 5 songs\n• A random peer ID",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "Never shared: listening history, timestamps or account information.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Your Blends",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (blends.isEmpty()) {
                item {
                    Text(
                        "No Blends yet. Scan or paste somebody's code to start one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(blends, key = { it.id }) { blend ->
                    BlendListRow(blend = blend, onClick = { onOpenBlend(blend.id) })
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
                        "A code starting with BITBLEND1:. Both phones must be on the same Wi-Fi, LAN or hotspot for the two-way swap.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it },
                        label = { Text("BITBLEND1:…") },
                        minLines = 3,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pasteOpen = false
                        failed = null
                        handleCode(pasted)
                        pasted = ""
                    },
                ) { Text("Pair") }
            },
            dismissButton = { TextButton(onClick = { pasteOpen = false }) { Text("Cancel") } },
        )
    }
}

/** The Library page's way in to Blend, under the Replay cards. */
@Composable
fun BlendLibraryEntry(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            BlendMark(
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Bound explicitly rather than inherited: inside a partly transparent
            // surface variant the ambient content colour can land close to the
            // card behind it in dark mode, and the title is the row's whole point.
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

/**
 * Blend's own mark: two waves crossing, one solid and one lighter, the way two
 * people's listening overlaps but is not the same.
 *
 * Drawn rather than an icon font glyph so it keeps its shape at the 24dp the
 * Library row and the hub heading use, and so it reads as a mark rather than as
 * a QR scanner — this is a playlist, not a pairing utility.
 */
@Composable
fun BlendMark(
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    secondary: Color = Color.Unspecified,
) {
    val primaryColor = if (tint == Color.Unspecified) LocalContentColor.current else tint
    val secondColor = when {
        secondary != Color.Unspecified -> secondary
        tint == Color.Unspecified -> LocalContentColor.current.copy(alpha = 0.55f)
        else -> tint.copy(alpha = 0.55f)
    }
    androidx.compose.foundation.Canvas(modifier) {
        val stroke = size.minDimension * 0.12f
        val width = size.width
        val height = size.height
        fun wave(flip: Boolean, color: Color) {
            val path = Path().apply {
                moveTo(width * 0.06f, height * if (flip) 0.34f else 0.66f)
                cubicTo(
                    width * 0.30f, height * if (flip) 0.06f else 0.94f,
                    width * 0.70f, height * if (flip) 0.06f else 0.94f,
                    width * 0.94f, height * if (flip) 0.34f else 0.66f,
                )
            }
            drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        wave(flip = false, color = primaryColor)
        wave(flip = true, color = secondColor)
    }
}

/** One saved Blend, with its cover, both names and its match. */
@Composable
private fun BlendListRow(blend: BlendPlaylist, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BlendCover(
            blend = blend,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)),
        )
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
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!blend.isMutualSync) {
                Text(
                    "Waiting for a code back",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * A saved Blend's cover: the picked image, or the generated two-tone `BLEND`.
 *
 * The generated cover is deterministic from the two peer ids, so the card here,
 * the card on the other phone and the picture shared from the detail page are
 * the same image rather than three different gradients for one Blend.
 */
@Composable
fun BlendCover(blend: BlendPlaylist, modifier: Modifier = Modifier) {
    val custom = blend.customCoverUri
    if (custom != null) {
        AsyncImage(model = custom, contentDescription = null, modifier = modifier)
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
                .size(48.dp)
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

/**
 * A camera capture that actually lets the camera app write [Uri].
 *
 * `TakePicture` hands over `EXTRA_OUTPUT` without a URI grant, which on most
 * Android versions leaves the camera app unable to write the file it was given.
 * The flags are the whole difference between a working scan and a silent
 * cancellation.
 */
private class BlendCameraCapture : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: android.content.Context, input: Uri): Intent =
        Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, input)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean =
        resultCode == android.app.Activity.RESULT_OK
}

/** Reads the first QR code in a photo the camera app wrote. */
private fun decodeQr(file: File): String? {
    val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val result = runCatching {
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)))
    }.getOrNull() ?: return null
    file.delete()
    return result.text
}
