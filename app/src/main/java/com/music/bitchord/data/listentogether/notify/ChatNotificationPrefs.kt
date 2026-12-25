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

import android.content.Context

/**
 * The two chat-notification switches.
 *
 * They live in the listen-together preferences file, which
 * `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` already
 * exclude from cloud backup and device transfer. Nothing about a message is
 * ever written here: these are switches only.
 */
class ChatNotificationPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Post chat notifications at all. Default on. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    /** Show message text in the notification. Default off. */
    var showText: Boolean
        get() = prefs.getBoolean(KEY_TEXT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TEXT, value).apply()
        }

    companion object {
        /** The file Listen Together already owns (see `ListenTogether.PREFS`). */
        const val FILE: String = "bitchord_listen_together"

        const val KEY_ENABLED: String = "chat_notifications_enabled"
        const val KEY_TEXT: String = "chat_notification_show_text"
    }
}
