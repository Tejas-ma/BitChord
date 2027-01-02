package com.music.bitchord.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Stage 2 settings for Nearby Devices on the desktop. */
@Composable
internal fun DesktopNearbySettings() {
    val enabled by DesktopHandoff.enabled.collectAsState()
    val name by DesktopHandoff.nameFlow.collectAsState()
    val nearby by DesktopHandoff.nearby.collectAsState()
    val paired by DesktopHandoff.paired.collectAsState()
    val incoming by DesktopHandoff.incoming.collectAsState()
    val prompt by DesktopHandoff.codePrompt.collectAsState()
    val busy by DesktopHandoff.busy.collectAsState()
    val message by DesktopHandoff.message.collectAsState()
    val autoContinue by DesktopHandoff.autoContinue.collectAsState()
    val continuedFrom by DesktopHandoff.continuedFrom.collectAsState()

    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Nearby Devices", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (enabled) "This computer is $name" else "Off",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = DesktopHandoff::setEnabled)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Continue playback automatically", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    "When BitChord opens, pick up a paired device that is already playing",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = autoContinue, onCheckedChange = DesktopHandoff::setAutoContinue)
        }
        continuedFrom?.let { device ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Continued from ${device.name}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = DesktopHandoff::undoAutoContinue) { Text("Undo") }
            }
        }
        incoming?.let { code ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("Pairing code", style = MaterialTheme.typography.labelMedium)
                Text(
                    code.code,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${code.from} wants to pair. Type this code there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        prompt?.let { who ->
            var code by remember(who) { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Type the code shown on $who", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    modifier = Modifier.width(110.dp),
                )
                TextButton(onClick = { DesktopHandoff.submitCode(code) }, enabled = code.length == 6) { Text("Pair") }
                TextButton(onClick = DesktopHandoff::cancelCode) { Text("Cancel") }
            }
        }
        busy?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        message?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = DesktopHandoff::dismissMessage) { Text("OK") }
            }
        }
        if (nearby.isNotEmpty()) {
            Text("Nearby", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            nearby.forEach { device ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(device.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { DesktopHandoff.bringHere(device) }, enabled = busy == null) { Text("Bring here") }
                    Button(onClick = { DesktopHandoff.playThere(device) }, enabled = busy == null) { Text("Play there") }
                }
            }
        }
        if (paired.isNotEmpty()) {
            Text("Paired devices", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            paired.forEach { device ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(device.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { DesktopHandoff.forget(device.id) }) { Text("Forget") }
                }
            }
        }
    }
}
