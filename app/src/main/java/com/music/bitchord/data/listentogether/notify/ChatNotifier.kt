/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.listentogether.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.music.bitchord.MainActivity
import com.music.bitchord.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Posts one party chat notification and cancels it when the tracker says so.
 * A tap opens the launcher activity with [EXTRA_OPEN_CHAT_PARTY], which the app
 * must read itself (see the wiring guide).
 */
class ChatNotifier(context: Context) {

    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)
    private var job: Job? = null
    private var postedCode: String? = null
    private var display = ChatNotificationDisplay()

    /** Starts posting for [tracker]. The display settings are read once here. */
    fun observe(tracker: ChatUnreadTracker, scope: CoroutineScope) {
        val prefs = ChatNotificationPrefs(appContext)
        display = ChatNotificationDisplay(showText = prefs.showText)
        tracker.setEnabled(prefs.enabled)
        tracker.setShowText(prefs.showText)
        ensureChannel()
        job?.cancel()
        job = scope.launch { tracker.notification.collect { state -> post(state) } }
    }

    /** True when the system lets this app post notifications at all. */
    fun notificationsAllowed(): Boolean =
        runCatching { manager.areNotificationsEnabled() }.getOrDefault(false)

    fun cancelAll() {
        runCatching {
            postedCode?.let { manager.cancel(idFor(it)) }
            postedCode = null
        }
    }

    private fun post(state: ChatNotificationState?) {
        val code = state?.partyCode
        if (code == null || !notificationsAllowed()) {
            cancelAll()
            return
        }
        postedCode?.let { if (it != code) manager.cancel(idFor(it)) }
        val content = ChatNotificationPresenter.content(state, display)
        val id = idFor(code)
        runCatching {
            ensureChannel()
            manager.notify(id, buildNotification(content, state.unreadCount, id))
            postedCode = code
        }
    }

    private fun buildNotification(content: ChatNotificationContent, unreadCount: Int, id: Int): Notification {
        val now = System.currentTimeMillis()
        val person = Person.Builder().setName(content.title).build()
        val style = NotificationCompat.MessagingStyle(person).setConversationTitle(content.title)
        content.lines.forEachIndexed { index, line ->
            style.addMessage(line, now - (content.lines.size - 1 - index), person)
        }
        return NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(content.title)
            .setContentText(content.countText)
            .setStyle(style)
            .setNumber(unreadCount)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(content, id))
            .setContentIntent(openIntent(content.tapTargetPartyCode, id))
            .build()
    }

    /** The lock screen gets one line: never a name and never a text. */
    private fun publicVersion(content: ChatNotificationContent, id: Int): Notification =
        NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(content.title)
            .setContentText(content.lockScreenText)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent(content.tapTargetPartyCode, id))
            .build()

    private fun openIntent(partyCode: String, id: Int): PendingIntent = PendingIntent.getActivity(
        appContext,
        id,
        Intent(appContext, MainActivity::class.java)
            .setAction(ACTION_OPEN_CHAT)
            .putExtra(EXTRA_OPEN_CHAT_PARTY, partyCode),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel() {
        runCatching {
            val system = appContext.getSystemService(NotificationManager::class.java) ?: return
            system.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    ChatNotificationTexts.CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = ChatNotificationTexts.CHANNEL_DESCRIPTION
                    setShowBadge(true)
                },
            )
        }
    }

    private fun idFor(partyCode: String): Int = BASE_ID + (partyCode.hashCode() and 0x7FFF)

    companion object {
        /** The channel this notifier owns. */
        const val CHANNEL_ID: String = "listen_chat"

        /** The extra that names the party a tapped chat notification is about. */
        const val EXTRA_OPEN_CHAT_PARTY: String = "open_chat_party"

        private const val ACTION_OPEN_CHAT = "com.music.bitchord.action.OPEN_CHAT"

        /** Above the download and upload ids, so the three never meet. */
        private const val BASE_ID = 0x9180
    }
}
