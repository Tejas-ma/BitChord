package com.music.bitchord.desktop

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.data.blend.BlendContributor
import com.music.bitchord.data.blend.BlendPlaylist
import com.music.bitchord.data.blend.BlendTrack
import java.awt.Color as AwtColor
import java.awt.FileDialog
import java.awt.Font
import java.awt.Frame
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * One saved Blend on the desktop.
 *
 * As on the phone, the page is the saved value: the songs, cover and match are
 * still here after a restart and after the other device is gone. "Send my code
 * back" is the one action that needs a live code, so it returns to the hub with
 * a fresh one rather than inventing a second pairing flow.
 */
@Composable
fun DesktopBlendDetailScreen(
    id: String,
    onBack: () -> Unit,
    onSendCodeBack: () -> Unit,
    onPlay: (List<BlendTrack>, Boolean) -> Unit,
) {
    val repository = DesktopBlend.repository
    val blends by repository.blends.collectAsState()
    val blend = blends.firstOrNull { it.id == id }
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove this Blend?") },
            text = { Text("It leaves this computer. The other device keeps theirs until they remove it too.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        repository.remove(id)
                        onBack()
                    },
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }

    if (blend == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("This Blend is no longer saved.", color = DesktopSecondary)
        }
        return
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 1240.dp),
            contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Spacer(Modifier.weight(1f))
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
                                    note = runCatching { shareBlendCard(blend) }
                                        .fold({ "Saved to $it" }, { "Could not save the picture" })
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Pick a cover") },
                                leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    val picked = pickBlendCover(id)
                                    if (picked != null) repository.setCover(id, picked) else note = null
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
            }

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
                        color = DesktopAccent,
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        DesktopBlendCover(
                            blend,
                            Modifier.width(220.dp).height(220.dp).clip(RoundedCornerShape(28.dp)),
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
                        color = DesktopSecondary,
                    )
                    note?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = DesktopSecondary)
                    }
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
                    OutlinedButton(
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

            items(blend.tracks, key = { "blend-track:${it.videoId}" }) { track ->
                DesktopBlendTrackRow(track, blend.peerName)
            }
        }
    }
}

@Composable
private fun DesktopBlendTrackRow(track: BlendTrack, peerName: String) {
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
                    .background(DesktopSurface),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(track.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = DesktopSecondary,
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
            color = DesktopSecondary,
            modifier = Modifier
                .clip(CircleShape)
                .background(DesktopSurface)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/** Picks an image and copies it into the app's data folder, so a cache purge cannot erase it. */
private fun pickBlendCover(id: String): String? {
    val dialog = FileDialog(null as Frame?, "Pick a Blend cover", FileDialog.LOAD).apply {
        setFilenameFilter { _, name ->
            listOf(".png", ".jpg", ".jpeg", ".webp").any { name.endsWith(it, true) }
        }
        isVisible = true
    }
    val directory = dialog.directory ?: return null
    val name = dialog.file ?: return null
    val source = File(directory, name)
    val folder = File(DesktopDirectories.data.toFile(), "blend-covers").apply { mkdirs() }
    val extension = source.extension.ifBlank { "png" }
    val target = File(folder, "$id.$extension")
    return runCatching {
        source.copyTo(target, overwrite = true)
        target.absolutePath
    }.getOrNull()
}

/**
 * Draws the same summary card the phone shares, as a PNG in the app data folder.
 *
 * Java2D rather than a captured composition: the page is a lazy list, and a
 * fixed card made from the saved value is both simpler and repeatable. The file
 * is opened with the desktop's own image viewer, which is the closest thing a
 * desktop has to a share sheet for a picture.
 */
private fun shareBlendCard(blend: BlendPlaylist): String {
    val width = 1080
    val height = 1350
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val seed = (blend.localPeerId + blend.peerId).hashCode()
        val first = AwtColor.getHSBColor(((seed ushr 3) and 0xFF) / 255f, 0.55f, 0.72f)
        val second = AwtColor.getHSBColor(((seed ushr 11) and 0xFF) / 255f, 0.55f, 0.42f)
        graphics.paint = GradientPaint(0f, 0f, first, width.toFloat(), height.toFloat(), second)
        graphics.fillRect(0, 0, width, height)

        graphics.color = AwtColor.WHITE
        graphics.font = Font(Font.SANS_SERIF, Font.BOLD, 40)
        graphics.drawString("BLEND", 90, 150)
        graphics.font = Font(Font.SANS_SERIF, Font.BOLD, 78)
        graphics.drawString(blend.localName, 90, 320)
        graphics.drawString(blend.peerName, 90, 410)
        graphics.color = AwtColor(255, 255, 255, 190)
        graphics.font = Font(Font.SANS_SERIF, Font.PLAIN, 52)
        graphics.drawString("${blend.tasteMatchPercent}% taste match", 90, 505)

        graphics.color = AwtColor(255, 255, 255, 38)
        graphics.fillRoundRect(90, 590, width - 180, height - 800, 48, 48)
        graphics.color = AwtColor.WHITE
        graphics.font = Font(Font.SANS_SERIF, Font.BOLD, 40)
        graphics.drawString("Shared genres", 140, 670)
        graphics.color = AwtColor(255, 255, 255, 190)
        graphics.font = Font(Font.SANS_SERIF, Font.PLAIN, 38)
        var line = 745
        blend.sharedGenres.take(5).forEach { genre ->
            graphics.drawString("${genre.title}  ${genre.percent}%", 140, line)
            line += 58
        }
        if (blend.sharedGenres.isEmpty()) graphics.drawString("Not enough genres yet", 140, line)
        graphics.drawString(
            "${blend.tracks.size} songs · ${if (blend.isMutualSync) "on both devices" else "waiting for a code back"}",
            140,
            height - 210,
        )
    } finally {
        graphics.dispose()
    }

    val folder = File(DesktopDirectories.data.toFile(), "blend-cards").apply { mkdirs() }
    val file = File(folder, "blend-${blend.id}.png")
    ImageIO.write(image, "png", file)
    runCatching {
        if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().open(file)
    }
    return file.absolutePath
}
