/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.ui.screens

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.PartyActivity
import com.music.bitchord.data.listentogether.PartyMember
import com.music.bitchord.data.listentogether.PartyTrack
import com.music.bitchord.data.listentogether.chat.ChatAvailability
import com.music.bitchord.data.listentogether.chat.ChatContent
import com.music.bitchord.data.listentogether.chat.ChatEvent
import com.music.bitchord.data.listentogether.chat.ChatFrames
import com.music.bitchord.data.listentogether.chat.ChatInbox
import com.music.bitchord.data.listentogether.chat.ChatMessage
import com.music.bitchord.data.listentogether.chat.ChatMode
import com.music.bitchord.data.listentogether.chat.KeyStatus
import com.music.bitchord.data.listentogether.chat.SendResult
import com.music.bitchord.data.listentogether.keyshare.DistributionPolicy
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.theme.BitChordTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ChatLiveDot = Color(0xFFEF4444)
private val ChatReconnectDot = Color(0xFFF59E0B)
private val ChatDarkText = Color(0xFFF3F4F6)
private val ChatLightText = Color(0xFF111827)
private val ChatMineDark = Color(0xFF2563EB)
private val ChatMineLightFill = Color(0xFFEFF6FF)
private val ChatMineLightStroke = Color(0xFF3B82F6)
private val ChatHostDarkStops = listOf(Color(0xFFDB2777), Color(0xFF7C3AED), Color(0xFF0E7490))
private val ChatHostLightStops = listOf(Color(0xFFFBCFE8), Color(0xFFDDD6FE), Color(0xFFA5F3FC))
private val ChatAcceptedDark = Color(0xFF34D399)
private val ChatAcceptedLight = Color(0xFF047857)

/**
 * The full-screen chat window. A Dialog covers the app's bottom bar and mini
 * player, and a full-screen dialog is already the app's pattern for an overlay
 * that must not sit under the player.
 */
@Composable
internal fun ListenTogetherChatDialog(
    partyActive: Boolean,
    members: List<PartyMember>,
    maxMembers: Int,
    connection: ListenTogether.Connection,
    track: PartyTrack?,
    isPlaying: Boolean,
    selfMemberId: String?,
    unread: ChatUnreadTracker,
    activity: List<PartyActivity> = emptyList(),
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        ListenTogetherChatScreen(
            partyActive = partyActive,
            members = members,
            maxMembers = maxMembers,
            connection = connection,
            track = track,
            isPlaying = isPlaying,
            selfMemberId = selfMemberId,
            unread = unread,
            activity = activity,
            onClose = onClose,
        )
    }
}

@Composable
private fun ListenTogetherChatScreen(
    partyActive: Boolean,
    members: List<PartyMember>,
    maxMembers: Int,
    connection: ListenTogether.Connection,
    track: PartyTrack?,
    isPlaying: Boolean,
    selfMemberId: String?,
    unread: ChatUnreadTracker,
    activity: List<PartyActivity>,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val messages by ListenTogether.chat.messages.collectAsStateWithLifecycle()
    val availability by ListenTogether.chat.availability.collectAsStateWithLifecycle()
    val mode by ListenTogether.chat.mode.collectAsStateWithLifecycle()
    val keyStatus by ListenTogether.chat.keyStatus.collectAsStateWithLifecycle()
    val policy by ListenTogether.chat.policy.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val currentOnClose by rememberUpdatedState(onClose)
    val isHost = remember(members, selfMemberId) {
        members.any { it.memberId == selfMemberId && it.isHost }
    }

    var input by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<ChatNotice?>(null) }
    var noticeTick by remember { mutableIntStateOf(0) }
    var keyInput by remember { mutableStateOf("") }
    var keyError by remember { mutableStateOf(false) }
    var keyAccepted by remember { mutableStateOf(false) }
    var keyAcceptedTick by remember { mutableIntStateOf(0) }
    var requests by remember { mutableStateOf(listOf<KeyRequest>()) }
    var safetyOpen by remember { mutableStateOf(false) }
    val memberIds = remember(members) { members.mapTo(HashSet()) { it.memberId } }
    LaunchedEffect(memberIds) { requests = retainKeyRequests(requests, memberIds) }

    val haptics = rememberHaptics()
    val limit = ChatFrames.MAX_CODE_POINTS
    val showNotice: (ChatNotice) -> Unit = {
        notice = it
        noticeTick++
    }
    val currentShowNotice by rememberUpdatedState(showNotice)

    LaunchedEffect(partyActive) {
        if (!partyActive) currentOnClose()
    }
    LaunchedEffect(availability, partyActive) {
        if (availability == ChatAvailability.Unavailable) {
            if (partyActive) {
                Toast.makeText(
                    context,
                    context.getString(R.string.chat_unavailable_closed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            currentOnClose()
        }
    }
    LaunchedEffect(availability) {
        when (availability) {
            ChatAvailability.PlainOnly -> ListenTogether.chat.setMode(ChatMode.Plain)
            ChatAvailability.EncryptedNeedsKey,
            ChatAvailability.EncryptedReady -> ListenTogether.chat.setMode(ChatMode.Encrypted)
            ChatAvailability.Unavailable -> Unit
        }
    }
    LaunchedEffect(messages) { unread.markSeen(messages) }
    LaunchedEffect(noticeTick) {
        if (notice != null) {
            delay(4_000)
            notice = null
        }
    }
    LaunchedEffect(keyAcceptedTick) {
        if (keyAccepted) {
            delay(2_000)
            keyAccepted = false
        }
    }
    LaunchedEffect(Unit) {
        ListenTogether.chat.events.collect { event ->
            when (event) {
                ChatEvent.KeyAccepted -> {
                    keyAccepted = true
                    keyAcceptedTick++
                    keyError = false
                    keyInput = ""
                }
                ChatEvent.KeyMissing -> currentShowNotice(ChatNotice.NeedsKey)
                is ChatEvent.Rejected -> chatEventToNotice(event)?.let { currentShowNotice(it) }
                is ChatEvent.KeyRequested -> {
                    requests = addKeyRequest(
                        requests,
                        KeyRequest(event.memberId, event.displayName),
                    )
                }
                is ChatEvent.SafetyCode -> Unit
            }
        }
    }

    val composerEnabled = availability != ChatAvailability.EncryptedNeedsKey &&
        availability != ChatAvailability.Unavailable
    val codePoints = input.codePointCount(0, input.length)
    val canSend = composerEnabled &&
        input.isNotBlank() &&
        codePoints <= limit &&
        connection == ListenTogether.Connection.LIVE
    val onSend: () -> Unit = {
        if (canSend) {
            haptics.play(Haptic.Tap)
            val result = ListenTogether.sendChat(input)
            if (result == SendResult.Sent) {
                input = ""
                notice = null
            } else {
                sendResultToNotice(result)?.let(showNotice)
            }
        }
    }
    val onUseKey: () -> Unit = {
        if (ListenTogether.chat.submitKeyText(keyInput)) {
            keyInput = ""
            keyError = false
        } else {
            keyError = true
        }
    }

    ChatScreenContent(
        messages = messages,
        activity = activity,
        focusComposerOnOpen = true,
        availability = availability,
        mode = if (availability == ChatAvailability.PlainOnly) ChatMode.Plain else mode,
        connection = connection,
        members = members,
        maxMembers = maxMembers,
        track = track,
        isPlaying = isPlaying,
        selfMemberId = selfMemberId,
        reduceAnimation = reduceAnimation,
        input = input,
        onInputChange = { input = it },
        inputLimit = limit,
        canSend = canSend,
        composerEnabled = composerEnabled,
        onSend = onSend,
        notice = notice,
        keyInput = keyInput,
        onKeyInputChange = { keyInput = it },
        keyError = keyError,
        onUseKey = onUseKey,
        keyAccepted = keyAccepted,
        onClose = { currentOnClose() },
        keyPanel = keyPanel(keyStatus, availability),
        showPaste = showPasteField(availability, keyStatus),
        requests = requests,
        onAllowKey = { memberId ->
            ListenTogether.chat.allowKey(memberId)
            requests = removeKeyRequest(requests, memberId)
        },
        onDenyKey = { memberId ->
            ListenTogether.chat.denyKey(memberId)
            requests = removeKeyRequest(requests, memberId)
        },
        isHost = isHost,
        policy = policy,
        onPolicyChange = ListenTogether.chat::setSharePolicy,
        safetyCode = ListenTogether.chat.safetyCode(),
        limitReached = ListenTogether.chat.keyVersionLimitReached,
        safetyOpen = safetyOpen,
        onSafetyOpenChange = { safetyOpen = it },
    )
}

private data class ChatDisplayRow(
    val message: ChatMessage,
    val showName: Boolean,
    val showAvatar: Boolean,
    val isHost: Boolean,
    val tintSlot: Int,
)

private sealed interface ChatDisplayItem {
    val key: String

    data class Message(val row: ChatDisplayRow) : ChatDisplayItem {
        override val key: String = "m-${row.message.localId}"
    }

    data class System(val row: ChatSystemRow, override val key: String) : ChatDisplayItem
}

@Composable
private fun ChatScreenContent(
    messages: List<ChatMessage>,
    activity: List<PartyActivity>,
    focusComposerOnOpen: Boolean,
    availability: ChatAvailability,
    mode: ChatMode,
    connection: ListenTogether.Connection,
    members: List<PartyMember>,
    maxMembers: Int,
    track: PartyTrack?,
    isPlaying: Boolean,
    selfMemberId: String?,
    reduceAnimation: Boolean,
    input: String,
    onInputChange: (String) -> Unit,
    inputLimit: Int,
    canSend: Boolean,
    composerEnabled: Boolean,
    onSend: () -> Unit,
    notice: ChatNotice?,
    keyInput: String,
    onKeyInputChange: (String) -> Unit,
    keyError: Boolean,
    onUseKey: () -> Unit,
    keyAccepted: Boolean,
    onClose: () -> Unit,
    keyPanel: KeyPanel = KeyPanel.None,
    showPaste: Boolean = false,
    requests: List<KeyRequest> = emptyList(),
    onAllowKey: (String) -> Unit = {},
    onDenyKey: (String) -> Unit = {},
    isHost: Boolean = false,
    policy: DistributionPolicy = DistributionPolicy.Auto,
    onPolicyChange: (DistributionPolicy) -> Unit = {},
    safetyCode: String? = null,
    limitReached: Boolean = false,
    safetyOpen: Boolean = false,
    onSafetyOpenChange: (Boolean) -> Unit = {},
) {
    val background = MaterialTheme.colorScheme.background
    val dark = background.luminance() < 0.5f
    val hostIds = remember(members) {
        members.filter { it.isHost }.mapTo(HashSet()) { it.memberId }
    }
    val memberById = remember(members) { members.associateBy { it.memberId } }
    val displayRows = remember(messages, activity, hostIds) {
        mergeChatFeed(messages, activity).map { item ->
            when (item) {
                is ChatFeedItem.Message -> {
                    val row = item.row
                    ChatDisplayItem.Message(
                        ChatDisplayRow(
                            message = row.message,
                            showName = row.showSenderName,
                            showAvatar = row.showAvatar,
                            isHost = !row.message.isSelf && hostIds.contains(row.message.memberId),
                            tintSlot = chatTintSlot(row.message.memberId),
                        )
                    )
                }
                is ChatFeedItem.System -> ChatDisplayItem.System(item.row, item.key)
            }
        }.asReversed()
    }
    val encryptedMode = mode == ChatMode.Encrypted
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(focusComposerOnOpen, availability) {
        if (focusComposerOnOpen &&
            availability != ChatAvailability.EncryptedNeedsKey &&
            availability != ChatAvailability.Unavailable
        ) {
            delay(180)
            composerFocus.requestFocus()
            keyboard?.show()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxHeight().widthIn(max = 640.dp).fillMaxWidth(),
        ) {
            ChatHeader(
                membersCount = members.size,
                maxMembers = maxMembers,
                encryptedMode = encryptedMode,
                connection = connection,
                onClose = onClose,
            )
            NowPlayingStrip(track = track, isPlaying = isPlaying, reduceAnimation = reduceAnimation)
            ChatFeed(
                rows = displayRows,
                totalMessages = messages.size,
                memberById = memberById,
                selfMemberId = selfMemberId,
                dark = dark,
                reduceAnimation = reduceAnimation,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp),
            ) {
                if (keyAccepted) {
                    Text(
                        text = stringResource(R.string.listen_together_key_accepted),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (dark) ChatAcceptedDark else ChatAcceptedLight,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                notice?.let { shown ->
                    Text(
                        text = stringResource(chatNoticeStringRes(shown)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                if (requests.isNotEmpty()) {
                    KeyRequestCard(
                        request = requests.first(),
                        more = requests.size - 1,
                        onAllow = { onAllowKey(requests.first().memberId) },
                        onDeny = { onDenyKey(requests.first().memberId) },
                    )
                    Spacer(Modifier.height(6.dp))
                }
                KeyStatusRow(
                    panel = keyPanel,
                    safetyCode = safetyCode,
                    isHost = isHost,
                    limitReached = limitReached,
                    onOpenSafety = { onSafetyOpenChange(true) },
                )
                if (showPaste) {
                    KeyBanner(
                        value = keyInput,
                        onValueChange = onKeyInputChange,
                        error = keyError,
                        onUseKey = onUseKey,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                ChatComposer(
                    value = input,
                    onValueChange = onInputChange,
                    enabled = composerEnabled,
                    canSend = canSend,
                    onSend = onSend,
                    limit = inputLimit,
                    dark = dark,
                    focusRequester = composerFocus,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
        if (safetyOpen) {
            KeyInfoSheet(
                safetyCode = safetyCode,
                isHost = isHost,
                policy = policy,
                onPolicyChange = onPolicyChange,
                onDismiss = { onSafetyOpenChange(false) },
            )
        }
    }
}

@Composable
private fun ChatHeader(
    membersCount: Int,
    maxMembers: Int,
    encryptedMode: Boolean,
    connection: ListenTogether.Connection,
    onClose: () -> Unit,
) {
    val live = connection == ListenTogether.Connection.LIVE
    val status = stringResource(if (live) R.string.chat_live else R.string.chat_reconnecting)
    val listening = stringResource(R.string.chat_listening, membersCount)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(
                imageVector = SfIcons.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text(
                text = stringResource(R.string.chat_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (live) ChatLiveDot else ChatReconnectDot),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "$status $listening",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "$membersCount/$maxMembers",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                if (encryptedMode) {
                    Icon(
                        imageVector = SfIcons.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(11.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = stringResource(
                        if (encryptedMode) {
                            R.string.listen_together_chat_mode_encrypted
                        } else {
                            R.string.listen_together_chat_mode_plain
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun NowPlayingStrip(
    track: PartyTrack?,
    isPlaying: Boolean,
    reduceAnimation: Boolean,
) {
    val nothingPlaying = stringResource(R.string.listen_together_nothing_playing)
    val waveformScale = if (isPlaying && !reduceAnimation) {
        val transition = rememberInfiniteTransition(label = "chat waveform")
        val scale by transition.animateFloat(
            initialValue = 0.85f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
            label = "chat waveform scale",
        )
        scale
    } else {
        1f
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (track?.thumbnailUrl != null) {
            AsyncImage(
                model = track.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SfIcons.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (track != null) "♪ ${track.title.ifBlank { nothingPlaying }}" else nothingPlaying,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track != null && track.artist.isNotBlank()) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = SfIcons.GraphicEq,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp).scale(waveformScale),
        )
    }
}

@Composable
private fun ChatFeed(
    rows: List<ChatDisplayItem>,
    totalMessages: Int,
    memberById: Map<String, PartyMember>,
    selfMemberId: String?,
    dark: Boolean,
    reduceAnimation: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val nearBottom by remember {
        derivedStateOf { isNearBottom(listState.firstVisibleItemIndex, rows.size) }
    }
    var hasNewWhileUp by remember { mutableStateOf(false) }
    var lastCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(rows.size) {
        val grew = rows.size > lastCount
        lastCount = rows.size
        if (grew && rows.isNotEmpty()) {
            if (nearBottom) {
                if (reduceAnimation) listState.scrollToItem(0) else listState.animateScrollToItem(0)
            } else {
                hasNewWhileUp = true
            }
        }
    }
    LaunchedEffect(nearBottom) {
        if (nearBottom) hasNewWhileUp = false
    }

    Box(modifier = modifier) {
        if (rows.isEmpty()) {
            Text(
                text = stringResource(R.string.chat_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxBubble = maxWidth * 0.78f
            LazyColumn(
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(rows, key = { it.key }) { item ->
                    when (item) {
                        is ChatDisplayItem.System -> ChatSystemRowItem(item.row)
                        is ChatDisplayItem.Message -> {
                            val row = item.row
                            val message = row.message
                            val sender = memberById[message.memberId]?.displayName
                                ?.takeIf { it.isNotBlank() }
                                ?: message.displayName.ifBlank { message.memberId }
                            val isMine = message.isSelf || (selfMemberId != null && message.memberId == selfMemberId)
                            ChatMessageItem(
                                row = row,
                                sender = sender,
                                avatarUrl = memberById[message.memberId]?.avatarUrl,
                                isMine = isMine,
                                dark = dark,
                                maxBubbleWidth = maxBubble,
                            )
                        }
                    }
                }
                if (totalMessages >= ChatInbox.MAX_MESSAGES) {
                    item(key = "chat-cap-hint") {
                        Text(
                            text = stringResource(R.string.listen_together_chat_cap_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        )
                    }
                }
            }
            if (hasNewWhileUp) {
                Text(
                    text = stringResource(R.string.chat_new_messages),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (dark) ChatMineDark else ChatMineLightStroke)
                        .clickable(role = Role.Button) {
                            hasNewWhileUp = false
                            scope.launch {
                                if (reduceAnimation) listState.scrollToItem(0)
                                else listState.animateScrollToItem(0)
                            }
                        }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun ChatSystemRowItem(row: ChatSystemRow) {
    val text = if (row.count > 1) "${row.text} x${row.count}" else row.text
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun ChatMessageItem(
    row: ChatDisplayRow,
    sender: String,
    avatarUrl: String?,
    isMine: Boolean,
    dark: Boolean,
    maxBubbleWidth: Dp,
) {
    val message = row.message
    val content = message.content
    val time = remember(message.atMs) { formatChatTime(message.atMs) }
    val unreadable: Boolean
    val bodyText: String
    when (content) {
        is ChatContent.Text -> {
            unreadable = false
            bodyText = content.text
        }
        is ChatContent.Unreadable -> {
            unreadable = true
            bodyText = when (content.reason) {
                ChatContent.Unreadable.Reason.NoKey ->
                    stringResource(R.string.listen_together_chat_unreadable_no_key)
                ChatContent.Unreadable.Reason.AuthFailed ->
                    stringResource(R.string.listen_together_chat_unreadable_auth_failed)
                ChatContent.Unreadable.Reason.BadFormat ->
                    stringResource(R.string.listen_together_chat_unreadable_bad_format)
            }
        }
    }
    val description = stringResource(R.string.chat_message_from, sender, bodyText, time)
    val tint = CHAT_TINTS[row.tintSlot]
    val tintBubble = Color(if (dark) tint.darkBubble else tint.lightBubble)
    val tintLabel = Color(if (dark) tint.darkLabel else tint.lightLabel)
    val otherText = if (dark) ChatDarkText else ChatLightText
    val mineText = if (dark) Color.White else ChatLightText
    val mineBg = if (dark) ChatMineDark else ChatMineLightFill
    val hostText = if (dark) Color.White else ChatLightText
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isMine) 18.dp else 6.dp,
        bottomEnd = if (isMine) 6.dp else 18.dp,
    )
    val bubbleModifier = Modifier
        .widthIn(max = maxBubbleWidth)
        .clip(shape)
        .then(
            when {
                unreadable -> Modifier.background(MaterialTheme.colorScheme.surfaceVariant, shape)
                row.isHost -> Modifier.background(
                    Brush.horizontalGradient(if (dark) ChatHostDarkStops else ChatHostLightStops),
                    shape,
                )
                isMine -> Modifier
                    .background(mineBg, shape)
                    .then(if (dark) Modifier else Modifier.border(1.dp, ChatMineLightStroke, shape))
                else -> Modifier.background(tintBubble, shape)
            }
        )
        .padding(horizontal = 12.dp, vertical = 8.dp)
    val textColor = when {
        unreadable -> MaterialTheme.colorScheme.onSurfaceVariant
        row.isHost -> hostText
        isMine -> mineText
        else -> otherText
    }
    val encrypted = content is ChatContent.Text && content.encrypted

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        horizontalArrangement = if (isMine) androidx.compose.foundation.layout.Arrangement.End else androidx.compose.foundation.layout.Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!isMine) {
            if (row.showAvatar) {
                PartyMemberAvatar(url = avatarUrl, name = sender, size = 28.dp)
            } else {
                Spacer(Modifier.size(28.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.widthIn(max = maxBubbleWidth),
            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
        ) {
            if (!isMine && row.showName) {
                Text(
                    text = sender,
                    style = MaterialTheme.typography.labelMedium,
                    color = tintLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
                )
            }
            Column(modifier = bubbleModifier) {
                SelectionContainer {
                    Text(
                        text = bodyText,
                        style = TextStyle(
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            color = textColor,
                            fontStyle = if (unreadable) FontStyle.Italic else FontStyle.Normal,
                        ),
                    )
                }
                if (encrypted || row.isHost) {
                    Row(
                        modifier = Modifier.align(Alignment.End).padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (encrypted) {
                            Icon(
                                imageVector = SfIcons.Lock,
                                contentDescription = stringResource(R.string.listen_together_chat_locked),
                                tint = textColor.copy(alpha = 0.8f),
                                modifier = Modifier.size(10.dp),
                            )
                        }
                        if (row.isHost) {
                            if (encrypted) Spacer(Modifier.width(4.dp))
                            CrownIcon(
                                tint = textColor,
                                description = stringResource(R.string.chat_host_badge),
                            )
                        }
                    }
                }
            }
            if (isMine) {
                Row(
                    modifier = Modifier.padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(3.dp))
                    Icon(
                        imageVector = SfIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CrownIcon(tint: Color, description: String) {
    Canvas(
        modifier = Modifier
            .size(12.dp)
            .semantics { contentDescription = description },
    ) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(0f, h * 0.85f)
            lineTo(0f, h * 0.22f)
            lineTo(w * 0.27f, h * 0.5f)
            lineTo(w * 0.5f, 0f)
            lineTo(w * 0.73f, h * 0.5f)
            lineTo(w, h * 0.22f)
            lineTo(w, h * 0.85f)
            close()
        }
        drawPath(path, tint)
    }
}

@Composable
private fun KeyBanner(
    value: String,
    onValueChange: (String) -> Unit,
    error: Boolean,
    onUseKey: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(14.dp),
    ) {
        Text(
            text = stringResource(R.string.listen_together_key_banner_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.listen_together_key_banner_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onUseKey() }),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(
                                width = 1.dp,
                                color = if (error) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = RoundedCornerShape(24.dp),
                            )
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = stringResource(R.string.listen_together_key_banner_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onUseKey,
                shape = RoundedCornerShape(50),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.listen_together_key_banner_action))
            }
        }
        if (error) {
            Text(
                text = stringResource(R.string.listen_together_key_banner_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
            )
        }
    }
}

/**
 * The key panel: one row for the state of the key, with the safety code when a
 * key is held. Never shows a key.
 */
@Composable
private fun KeyStatusRow(
    panel: KeyPanel,
    safetyCode: String?,
    isHost: Boolean,
    limitReached: Boolean,
    onOpenSafety: () -> Unit,
) {
    if (panel == KeyPanel.None) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
        if (panel == KeyPanel.Ready) {
            val code = formatSafetyCode(safetyCode)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = SfIcons.Lock,
                    contentDescription = null,
                    tint = if (dark) ChatAcceptedDark else ChatAcceptedLight,
                    modifier = Modifier.size(14.dp),
                )
                if (code != null) {
                    Text(
                        text = code,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .semantics { contentDescription = spellSafetyCode(code) ?: code },
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onOpenSafety, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.listen_together_key_safety_open))
                }
            }
        } else {
            val textRes = keyPanelTextRes(panel) ?: return
            // Only past three seconds: a normal wait is well under one.
            var slow by remember(panel) { mutableStateOf(false) }
            LaunchedEffect(panel) {
                slow = false
                if (panel == KeyPanel.Waiting) {
                    delay(3_000)
                    slow = true
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (panel == KeyPanel.Waiting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(textRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (slow) {
                        Text(
                            text = stringResource(R.string.listen_together_key_waiting_slow),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (panel is KeyPanel.Refused || panel == KeyPanel.LimitTooLow) {
                    TextButton(onClick = onOpenSafety, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.listen_together_key_safety_open))
                    }
                }
            }
        }
        if (limitReached) {
            Text(
                text = stringResource(R.string.listen_together_key_limit_reached),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (panel == KeyPanel.Ready && isHost && limitReached) {
            // The policy control lives in the sheet; the warning above is enough here.
        }
    }
}

/** One member asking for the key. Non-blocking, never takes focus. */
@Composable
internal fun KeyRequestCard(
    request: KeyRequest,
    more: Int,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
    ) {
        Text(
            text = stringResource(R.string.listen_together_key_ask, request.displayName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (more > 0) {
            Text(
                text = stringResource(R.string.listen_together_key_ask_more, more),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(modifier = Modifier.padding(top = 8.dp)) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDeny, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.listen_together_key_ask_deny))
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.listen_together_key_ask_allow))
            }
        }
    }
}

/** Safety code and, for the host, the policy control. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyInfoSheet(
    safetyCode: String?,
    isHost: Boolean,
    policy: DistributionPolicy,
    onPolicyChange: (DistributionPolicy) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val code = formatSafetyCode(safetyCode)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.listen_together_key_safety_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (code != null) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .semantics { contentDescription = spellSafetyCode(code) ?: code },
                )
            }
            Text(
                text = stringResource(R.string.listen_together_key_safety_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (isHost) {
                Text(
                    text = stringResource(R.string.listen_together_key_policy_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
                )
                for (choice in POLICY_CHOICES) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.RadioButton) { onPolicyChange(choice.policy) }
                            .semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = policy == choice.policy,
                            onClick = { onPolicyChange(choice.policy) },
                        )
                        Column(modifier = Modifier.padding(start = 4.dp)) {
                            Text(
                                text = stringResource(choice.labelRes),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(choice.hintRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    limit: Int,
    dark: Boolean,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val codePoints = value.codePointCount(0, value.length)
    val blue = if (dark) ChatMineDark else ChatMineLightStroke
    val shape = RoundedCornerShape(24.dp)

    Column(Modifier.fillMaxWidth()) {
        if (codePoints >= 250) {
            Text(
                text = "$codePoints/$limit",
                style = MaterialTheme.typography.labelSmall,
                color = if (codePoints > limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 2.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.dp,
                    color = if (focused && enabled) blue else MaterialTheme.colorScheme.outline,
                    shape = shape,
                )
                .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                maxLines = 4,
                textStyle = TextStyle(
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
                cursorBrush = SolidColor(if (enabled) blue else MaterialTheme.colorScheme.onSurfaceVariant),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        ) {
                            if (event.isShiftPressed) {
                                false
                            } else {
                                if (canSend) onSend()
                                true
                            }
                        } else {
                            false
                        }
                    },
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = stringResource(R.string.listen_together_chat_hint),
                                style = TextStyle(fontSize = 15.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (canSend) blue else MaterialTheme.colorScheme.surface)
                    .clickable(enabled = canSend, role = Role.Button, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = stringResource(R.string.listen_together_chat_send),
                    tint = if (canSend) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun chatNoticeStringRes(notice: ChatNotice): Int = when (notice) {
    ChatNotice.Empty -> R.string.listen_together_chat_err_empty
    ChatNotice.TooLong -> R.string.listen_together_chat_err_too_long
    // The message was not sent: the field keeps the text, and this says why.
    ChatNotice.RateLimited -> R.string.listen_together_chat_err_rate_limited_send
    ChatNotice.Invalid -> R.string.listen_together_chat_err_invalid
    ChatNotice.PlaintextRefused -> R.string.listen_together_chat_err_plaintext_refused
    ChatNotice.ChatUnavailable -> R.string.chat_unavailable_closed
    ChatNotice.EncryptionUnavailable -> R.string.listen_together_chat_err_encryption_unavailable
    ChatNotice.NeedsKey -> R.string.listen_together_chat_err_needs_key
    ChatNotice.NotConnected -> R.string.listen_together_chat_err_not_connected
    ChatNotice.UnavailableClosed -> R.string.chat_unavailable_closed
}

// ---------------------------------------------------------------- previews --

private fun previewMessage(
    localId: Long,
    memberId: String,
    name: String,
    atMs: Long,
    text: String? = null,
    self: Boolean = false,
    encrypted: Boolean = false,
    unreadable: ChatContent.Unreadable.Reason? = null,
): ChatMessage = ChatMessage(
    localId = localId,
    memberId = memberId,
    displayName = name,
    atMs = atMs,
    receivedAtMs = atMs,
    isSelf = self,
    content = when {
        unreadable != null -> ChatContent.Unreadable(unreadable)
        else -> ChatContent.Text(text.orEmpty(), encrypted = encrypted)
    },
)

private fun previewMembers(): List<PartyMember> = listOf(
    PartyMember(memberId = "m-host", displayName = "Maya", isHost = true, connected = true),
    PartyMember(memberId = "m-ana", displayName = "Ana", connected = true),
    PartyMember(memberId = "m-me", displayName = "You", connected = true),
)

private fun previewTrack(): PartyTrack = PartyTrack(
    videoId = "preview",
    title = "Midnight City",
    artist = "M83",
    durationMs = 240_000L,
)

private fun previewMessages(): List<ChatMessage> {
    val base = 1_734_600_000_000L
    return listOf(
        previewMessage(1, "m-host", "Maya", base, "Ready for the intro?"),
        previewMessage(2, "m-ana", "Ana", base + 30_000, "Yes!"),
        previewMessage(3, "m-ana", "Ana", base + 50_000, "This chorus is great.", encrypted = true),
        previewMessage(4, "m-me", "You", base + 90_000, "Turning it up."),
        previewMessage(5, "m-host", "Maya", base + 120_000, "Here we go.", encrypted = true),
        previewMessage(6, "m-ana", "Ana", base + 200_000, unreadable = ChatContent.Unreadable.Reason.NoKey),
    )
}

@Composable
private fun ChatPreview(
    dark: Boolean,
    messages: List<ChatMessage>,
    availability: ChatAvailability,
    connection: ListenTogether.Connection,
    members: List<PartyMember> = previewMembers(),
    track: PartyTrack? = previewTrack(),
    isPlaying: Boolean = true,
    keyError: Boolean = false,
    keyAccepted: Boolean = false,
    notice: ChatNotice? = null,
    input: String = "",
    keyStatus: KeyStatus = KeyStatus.Idle,
    requests: List<KeyRequest> = emptyList(),
    safetyCode: String? = null,
    isHost: Boolean = false,
    limitReached: Boolean = false,
) {
    BitChordTheme(darkTheme = dark) {
        ChatScreenContent(
            messages = messages,
            activity = emptyList(),
            focusComposerOnOpen = false,
            availability = availability,
            mode = if (availability == ChatAvailability.PlainOnly) ChatMode.Plain else ChatMode.Encrypted,
            connection = connection,
            members = members,
            maxMembers = 6,
            track = track,
            isPlaying = isPlaying,
            selfMemberId = "m-me",
            reduceAnimation = false,
            input = input,
            onInputChange = {},
            inputLimit = ChatFrames.MAX_CODE_POINTS,
            canSend = availability == ChatAvailability.EncryptedReady &&
                connection == ListenTogether.Connection.LIVE &&
                input.isNotBlank(),
            composerEnabled = availability != ChatAvailability.EncryptedNeedsKey &&
                availability != ChatAvailability.Unavailable,
            onSend = {},
            notice = notice,
            keyInput = "",
            onKeyInputChange = {},
            keyError = keyError,
            onUseKey = {},
            keyAccepted = keyAccepted,
            onClose = {},
            keyPanel = keyPanel(keyStatus, availability),
            showPaste = showPasteField(availability, keyStatus),
            requests = requests,
            isHost = isHost,
            policy = DistributionPolicy.Auto,
            safetyCode = safetyCode,
            limitReached = limitReached,
        )
    }
}

@Preview(name = "Chat key waiting dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyWaitingDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Waiting,
    )
}

@Preview(name = "Chat key waiting light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyWaitingLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Waiting,
    )
}

@Preview(name = "Chat key ready host dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyReadyHostDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Received(1),
        safetyCode = "123 456",
        isHost = true,
    )
}

@Preview(name = "Chat key ready host light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyReadyHostLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Received(1),
        safetyCode = "123 456",
        isHost = true,
    )
}

@Preview(name = "Chat key refused dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyRefusedDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Refused(com.music.bitchord.data.listentogether.chat.KeyRefuseReason.NeedsInviteLink),
    )
}

@Preview(name = "Chat key refused light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyRefusedLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Refused(com.music.bitchord.data.listentogether.chat.KeyRefuseReason.NeedsInviteLink),
    )
}

@Preview(name = "Chat key none dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyNoneDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.NoKey,
        limitReached = true,
    )
}

@Preview(name = "Chat key none light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyNoneLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.NoKey,
        limitReached = true,
    )
}

@Preview(name = "Chat key limit too low dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyLimitDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.ServerLimitTooLow,
    )
}

@Preview(name = "Chat key request light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyRequestLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Received(1),
        safetyCode = "123 456",
        isHost = true,
        requests = listOf(KeyRequest("m-1", "Maya"), KeyRequest("m-2", "Sam")),
    )
}

@Preview(name = "Chat key request dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyRequestDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(2),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        keyStatus = KeyStatus.Received(1),
        safetyCode = "123 456",
        isHost = true,
        requests = listOf(KeyRequest("m-1", "Maya"), KeyRequest("m-2", "Sam")),
    )
}

@Preview(name = "Chat messages dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 820)
@Composable
private fun ChatMessagesDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages(),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        input = "One more song",
    )
}

@Preview(name = "Chat messages light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 820)
@Composable
private fun ChatMessagesLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages(),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        input = "One more song",
    )
}

@Preview(name = "Chat host bubble dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 620)
@Composable
private fun ChatHostDarkPreview() {
    ChatPreview(
        dark = true,
        messages = listOf(
            previewMessage(1, "m-host", "Maya", 1_734_600_000_000L, "Host message", encrypted = true),
            previewMessage(2, "m-me", "You", 1_734_600_060_000L, "Reply", self = true),
        ),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
    )
}

@Preview(name = "Chat host bubble light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 620)
@Composable
private fun ChatHostLightPreview() {
    ChatPreview(
        dark = false,
        messages = listOf(
            previewMessage(1, "m-host", "Maya", 1_734_600_000_000L, "Host message", encrypted = true),
            previewMessage(2, "m-me", "You", 1_734_600_060_000L, "Reply", self = true),
        ),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
    )
}

@Preview(name = "Chat key banner dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyBannerDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyError = true,
    )
}

@Preview(name = "Chat key banner light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatKeyBannerLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(3),
        availability = ChatAvailability.EncryptedNeedsKey,
        connection = ListenTogether.Connection.LIVE,
        keyError = true,
    )
}

@Preview(name = "Chat disconnected dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatDisconnectedDarkPreview() {
    ChatPreview(
        dark = true,
        messages = previewMessages().take(4),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.CONNECTING,
        notice = ChatNotice.NotConnected,
    )
}

@Preview(name = "Chat disconnected light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatDisconnectedLightPreview() {
    ChatPreview(
        dark = false,
        messages = previewMessages().take(4),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.CONNECTING,
        notice = ChatNotice.NotConnected,
    )
}

@Preview(name = "Chat empty dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatEmptyDarkPreview() {
    ChatPreview(
        dark = true,
        messages = emptyList(),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        track = null,
        isPlaying = false,
    )
}

@Preview(name = "Chat empty light", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ChatEmptyLightPreview() {
    ChatPreview(
        dark = false,
        messages = emptyList(),
        availability = ChatAvailability.EncryptedReady,
        connection = ListenTogether.Connection.LIVE,
        track = null,
        isPlaying = false,
    )
}
