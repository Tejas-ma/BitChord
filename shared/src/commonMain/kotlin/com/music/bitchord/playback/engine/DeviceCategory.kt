package com.music.bitchord.playback.engine

/** Output-device categories used for the stable per-device key and engine state. */
enum class DeviceCategory(val keyPrefix: String, val label: String) {
    BLUETOOTH("bt", "bluetooth"),
    USB("usb", "usb"),
    WIRED("wired", "wired"),
    BUILTIN_SPEAKER("builtin_speaker", "builtin_speaker"),
    OTHER("other", "other"),
}
