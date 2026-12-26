# Shared canvas and animated covers

BitChord can share the current canvas or animated cover with an approved
lock-screen app. The feature is **off by default**.

Enable it in **Settings → Live media cover** with **Share canvas and animated
covers**, then approve `com.example.wallpaper`. Approved packages must also hold
`com.example.permission.TRACK` and be signed with the same signing key as
BitChord (the permission uses `protectionLevel="signature"`).

## What is shared

1. A read-only `ContentProvider`, authority `${applicationId}.sharecanvas`.
   It serves the cached clip file only (`video.mp4`). Reading a file refuses any
   package that is not approved, and refuses write modes.
2. A `MediaSession` metadata extra with key
   `com.music.bitchord.SHARED_ARTWORK_URI`. It holds the content URI while
   sharing is enabled.
3. An explicit broadcast on every track change, sent from the playback service
   even when the app is in the background:
   - action: `com.example.TRACK`
   - package: `com.example.wallpaper`
   - permission: `com.example.permission.TRACK`
   - extras:
     - `"url"`: the cached clip content URI, or `""` when the track has no clip
     - `"cover"`: the public static cover image URL

BitChord prefers the canvas, then the animated cover. It downloads the clip
once with a plain request (no cookies and no app login headers) and serves that
cached copy through the provider, so the receiver needs no login headers. The
explicit `com.example.TRACK` broadcast goes out on every track change, even in
the background, and a late clip result is sent only for the track that is still
current. The cover extra is limited to public http(s) image URLs.

## Manifest for the reader app

```xml
<uses-permission android:name="com.example.permission.TRACK" />

<receiver
    android:name=".TrackReceiver"
    android:exported="true"
    android:permission="com.example.permission.TRACK">
    <intent-filter>
        <action android:name="com.example.TRACK" />
    </intent-filter>
</receiver>
```

## Sample reader

```kotlin
class TrackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.example.TRACK") return
        val videoUrl = intent.getStringExtra("url").orEmpty()
        val coverUrl = intent.getStringExtra("cover").orEmpty()

        if (videoUrl.isNotEmpty()) {
            // The provider already checks that this package is approved.
            context.contentResolver.openInputStream(Uri.parse(videoUrl))?.use { input ->
                // Play or cache the clip. It is the cached clip file.
            }
        }
        // coverUrl is a normal public image URL that needs no login headers.
    }
}
```

You can also read the player's current content URI from the session metadata
extras under the key `com.music.bitchord.SHARED_ARTWORK_URI`.
