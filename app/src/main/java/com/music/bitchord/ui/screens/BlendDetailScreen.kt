package com.music.bitchord.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import com.music.bitchord.data.blend.AndroidBlend
import com.music.bitchord.data.blend.BlendContributor
import com.music.bitchord.data.blend.BlendPlaylist
import com.music.bitchord.data.blend.BlendTrack
import java.io.File

/**
 * One saved Blend on the phone.
 *
 * The page is built from the saved [BlendPlaylist], not from the pairing server:
 * reopening a Blend after the other phone has gone, or after an app restart, still
 * shows the same songs, the same percentages and the same custom cover. The one
 * action that needs a live server is "Send my code back", which reopens the hub
 * with a fresh code so the other device can finish a one-way Blend.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlendDetailScreen(
    id: String,
    onBack: () -> Unit,
    onSendCodeBack: () -> Unit,
    onPlay: (List<BlendTrack>, Boolean) -> Unit,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(),
) {
    val context = LocalContext.current
    val repository = AndroidBlend.repository
    val blends by repository.blends.collectAsState()
    val blend = blends.firstOrNull { it.id == id }
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        repository.setCover(id, uri.toString())
    }

    if (confirmRemove) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove this Blend?") },
            text = { Text("It leaves this phone. The other phone keeps theirs until they remove it too.") },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmRemove = false
                        repository.remove(id)
                        onBack()
                    },
                ) { Text("Remove") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmRemove = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (blend == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("This Blend is no longer saved.")
        }
        return
    }

    Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                    }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Share as a picture") },
                                leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    runCatching { shareBlendCard(context, blend) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Pick a cover") },
                                leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    pickCover.launch(arrayOf("image/*"))
                                },
                            )
                            if (blend.customCoverUri != null) {
                                DropdownMenuItem(
                                    text = { Text("Use the generated cover") },
                                    onClick = {
                                        menu = false
                                        repository.setCover(id, null)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Send my code back") },
                                leadingIcon = { Icon(Icons.Rounded.QrCode, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    onSendCodeBack()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Remove this Blend") },
                                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    confirmRemove = true
                                },
                            )
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        blend.name(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "${blend.tasteMatchPercent}% taste match",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        BlendCover(
                            blend = blend,
                            modifier = Modifier
                                .width(200.dp)
                                .height(200.dp)
                                .clip(RoundedCornerShape(26.dp)),
                        )
                    }
                    Text(
                        "Shared genres: " + blend.sharedGenres
                            .joinToString(" · ") { "${it.title} ${it.percent}%" }
                            .ifBlank { "none yet" },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        blend.syncLabel(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { onPlay(blend.tracks, false) },
                        enabled = blend.tracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Play")
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = { onPlay(blend.tracks, true) },
                        enabled = blend.tracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shuffle")
                    }
                }
            }

            items(blend.tracks, key = { "track:${it.videoId}" }) { track ->
                BlendTrackRow(track = track, peerName = blend.peerName)
            }
        }
    }
}

@Composable
private fun BlendTrackRow(track: BlendTrack, peerName: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (track.artworkUrl != null) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            when (track.contributor) {
                BlendContributor.BOTH -> "Both of you"
                BlendContributor.SELF -> "You"
                BlendContributor.PEER -> peerName
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/**
 * Draws and shares the Blend summary card.
 *
 * Drawn with the platform canvas rather than captured from the composition: the
 * page is a lazy list and the card is a fixed 1080×1350 picture, so there is no
 * frame in the list to capture. It goes through the same FileProvider folder the
 * Replay poster does, so another app receives this one picture and nothing else.
 */
private fun shareBlendCard(context: android.content.Context, blend: BlendPlaylist) {
    val width = 1080
    val height = 1350
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val seed = (blend.localPeerId + blend.peerId).hashCode()
    val first = android.graphics.Color.HSVToColor(floatArrayOf(((seed ushr 3) and 0xFF) / 255f * 360f, 0.55f, 0.72f))
    val second = android.graphics.Color.HSVToColor(floatArrayOf(((seed ushr 11) and 0xFF) / 255f * 360f, 0.55f, 0.42f))
    val background = Paint().apply {
        shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), first, second, Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)

    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE }
    val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(190, 255, 255, 255)
    }
    val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.argb(38, 255, 255, 255) }

    white.textSize = 40f
    white.isFakeBoldText = true
    canvas.drawText("BLEND", 90f, 150f, white)

    white.textSize = 78f
    val names = buildList {
        add(blend.localName)
        add(blend.peerName)
    }
    var y = 320f
    names.forEach { name ->
        canvas.drawText(name, 90f, y, white)
        y += 92f
    }
    canvas.drawText("+", 90f, y - 40f, soft)

    soft.textSize = 52f
    canvas.drawText("${blend.tasteMatchPercent}% taste match", 90f, y + 40f, soft)

    canvas.drawRoundRect(RectF(90f, y + 120f, width - 90f, height - 150f), 48f, 48f, tile)
    white.textSize = 40f
    white.isFakeBoldText = true
    canvas.drawText("Shared genres", 140f, y + 210f, white)
    soft.textSize = 38f
    var line = y + 285f
    blend.sharedGenres.take(5).forEach { genre ->
        canvas.drawText("${genre.title}  ${genre.percent}%", 140f, line, soft)
        line += 58f
    }
    if (blend.sharedGenres.isEmpty()) {
        canvas.drawText("Not enough genres yet", 140f, line, soft)
    }
    canvas.drawText(
        "${blend.tracks.size} songs · ${if (blend.isMutualSync) "on both devices" else "waiting for a code back"}",
        140f,
        height - 210f,
        soft,
    )

    val folder = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(folder, "blend-${blend.id}.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri: Uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share this Blend"))
}
