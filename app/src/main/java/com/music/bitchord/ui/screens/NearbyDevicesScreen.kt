package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.connect.handoff.AndroidHandoff
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.ui.components.PillTextField
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.settings.RowDivider
import com.music.bitchord.ui.screens.settings.SettingsGroup
import com.music.bitchord.ui.screens.settings.SettingsPageTitle
import com.music.bitchord.ui.screens.settings.SettingsRow

/** Stage 3: the single Settings row for Nearby Devices. */
@Composable
internal fun NearbyDevicesRow(onClick: () -> Unit) {
    val enabled by AndroidHandoff.enabled.collectAsStateWithLifecycle()
    val name by AndroidHandoff.nameFlow.collectAsStateWithLifecycle()
    val nearby by AndroidHandoff.nearby.collectAsStateWithLifecycle()
    SettingsRow(
        icon = SfIcons.Wifi,
        title = stringResource(R.string.nearby_devices),
        subtitle = when {
            !enabled -> stringResource(R.string.nearby_off)
            nearby.isNotEmpty() -> stringResource(R.string.nearby_subtitle_nearby, nearby.size)
            else -> stringResource(R.string.nearby_subtitle)
        },
        onClick = onClick,
    )
}

@Composable
fun NearbyDevicesScreen(contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val enabled by AndroidHandoff.enabled.collectAsStateWithLifecycle()
    val name by AndroidHandoff.nameFlow.collectAsStateWithLifecycle()
    val nearby by AndroidHandoff.nearby.collectAsStateWithLifecycle()
    val paired by AndroidHandoff.paired.collectAsStateWithLifecycle()
    val incoming by AndroidHandoff.incoming.collectAsStateWithLifecycle()
    val codePrompt by AndroidHandoff.codePrompt.collectAsStateWithLifecycle()
    val busy by AndroidHandoff.busy.collectAsStateWithLifecycle()
    val message by AndroidHandoff.message.collectAsStateWithLifecycle()
    val continuedFrom by AndroidHandoff.continuedFrom.collectAsStateWithLifecycle()
    val autoContinue by com.music.bitchord.data.settings.AppSettings.autoContinuePlayback.collectAsStateWithLifecycle()
    var editingName by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(R.string.nearby_devices))

        SettingsGroup {
            SettingsRow(
                icon = SfIcons.Wifi,
                title = stringResource(R.string.nearby_visible),
                subtitle = if (enabled) stringResource(R.string.nearby_this_device) + ": $name" else stringResource(R.string.nearby_off),
                trailing = { IosSwitch(checked = enabled, onCheckedChange = AndroidHandoff::setEnabled) },
                onClick = { AndroidHandoff.setEnabled(!enabled) },
            )
            RowDivider()
            SettingsRow(
                icon = SfIcons.Wifi,
                title = stringResource(R.string.nearby_auto_continue),
                subtitle = stringResource(R.string.nearby_auto_continue_subtitle),
                trailing = {
                    IosSwitch(
                        checked = autoContinue,
                        onCheckedChange = com.music.bitchord.data.settings.AppSettings::setAutoContinuePlayback,
                    )
                },
                onClick = {
                    com.music.bitchord.data.settings.AppSettings.setAutoContinuePlayback(!autoContinue)
                },
            )
            RowDivider()
            val editing = editingName
            if (editing == null) {
                SettingsRow(
                    icon = SfIcons.Phone,
                    title = stringResource(R.string.nearby_this_device),
                    value = name,
                    onClick = { editingName = name },
                )
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    PillTextField(
                        value = editing,
                        onValueChange = { editingName = it.take(60) },
                        placeholder = stringResource(R.string.nearby_this_device),
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { editingName = null }) { Text(stringResource(R.string.nearby_cancel)) }
                        TextButton(onClick = {
                            AndroidHandoff.rename(editing.takeIf { it.isNotBlank() })
                            editingName = null
                        }) { Text(stringResource(R.string.save)) }
                    }
                }
            }
        }

        if (incoming != null) {
            SettingsGroup {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.nearby_pairing_code),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = incoming!!.code,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.nearby_pair_wants, incoming!!.from),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (continuedFrom != null) {
            SettingsGroup {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.nearby_continued_from, continuedFrom!!.name),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = AndroidHandoff::undoAutoContinue) {
                        Text(stringResource(R.string.nearby_undo))
                    }
                }
            }
        }

        if (busy != null || message != null) {
            SettingsGroup {
                if (busy != null) {
                    Text(
                        text = busy!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                if (message != null) {
                    if (busy != null) RowDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = AndroidHandoff::dismissMessage) { Text(stringResource(R.string.nearby_ok)) }
                    }
                }
            }
        }

        SettingsGroup(header = stringResource(R.string.nearby_nearby)) {
            if (nearby.isEmpty()) {
                SettingsRow(
                    icon = SfIcons.Wifi,
                    title = stringResource(R.string.nearby_no_nearby),
                    subtitle = if (enabled) stringResource(R.string.nearby_on_network) else stringResource(R.string.nearby_off),
                )
            } else {
                nearby.forEachIndexed { index, device ->
                    if (index > 0) RowDivider()
                    val trusted = paired.any { it.id == device.id || it.name == device.name }
                    SettingsRow(
                        icon = SfIcons.Phone,
                        title = device.name,
                        subtitle = if (trusted) stringResource(R.string.nearby_trusted) else stringResource(R.string.nearby_on_network),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(start = 56.dp, end = 8.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { AndroidHandoff.bringHere(device) }, enabled = busy == null) {
                            Text(stringResource(R.string.nearby_bring_here))
                        }
                        TextButton(onClick = { AndroidHandoff.playThere(device) }, enabled = busy == null) {
                            Text(stringResource(R.string.nearby_play_there))
                        }
                    }
                }
            }
        }

        SettingsGroup(header = stringResource(R.string.nearby_paired_devices)) {
            if (paired.isEmpty()) {
                SettingsRow(
                    icon = SfIcons.Phone,
                    title = stringResource(R.string.nearby_no_paired),
                )
            } else {
                paired.forEachIndexed { index, device ->
                    if (index > 0) RowDivider()
                    SettingsRow(
                        icon = SfIcons.Phone,
                        title = device.name,
                        subtitle = stringResource(R.string.nearby_trusted),
                        trailing = {
                            TextButton(onClick = { AndroidHandoff.forget(device.id) }) {
                                Text(stringResource(R.string.nearby_forget))
                            }
                        },
                    )
                }
            }
        }
    }

    val asking = codePrompt
    if (asking != null) {
        var code by remember(asking) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = AndroidHandoff::cancelCode,
            title = { Text(stringResource(R.string.nearby_pair_with, asking)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.nearby_pair_type, asking))
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { AndroidHandoff.submitCode(code) },
                    enabled = code.length == 6,
                ) { Text(stringResource(R.string.nearby_pair)) }
            },
            dismissButton = {
                TextButton(onClick = AndroidHandoff::cancelCode) { Text(stringResource(R.string.nearby_cancel)) }
            },
        )
    }
}
