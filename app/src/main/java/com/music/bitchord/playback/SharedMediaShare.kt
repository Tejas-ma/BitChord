package com.music.bitchord.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Shares the current canvas / animated cover with approved lock-screen apps.
 *
 * This feature is off by default. A read-only provider serves the cached video
 * file (downloaded without the app's login headers) to approved packages only.
 * The same video URL and the public cover URL go out in an explicit broadcast
 * on every track change, even when the app is in the background:
 *
 *   action  com.example.TRACK
 *   package com.example.wallpaper
 *   extras  "url" (video content URI or empty) and "cover" (still image URL)
 *
 * Both the broadcast and the provider require the signature permission
 * `com.example.permission.TRACK`, so only apps signed with the same key can use
 * them. The receiver must also be approved in settings.
 */
object SharedMediaShare {
    const val ACTION_TRACK = "com.example.TRACK"
    const val TARGET_PACKAGE = "com.example.wallpaper"
    const val PERMISSION_TRACK = "com.example.permission.TRACK"
    const val EXTRA_URL = "url"
    const val EXTRA_COVER = "cover"
    const val EXTRA_SHARED_ARTWORK_URI = "com.music.bitchord.SHARED_ARTWORK_URI"
    const val VIDEO_FILE = "video.mp4"
    const val COVER_FILE = "cover.jpg"

    private const val PREFS = "shared_artwork_share"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_APPROVED = "approved_packages"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var generation = 0

    /** The track the latest broadcast belongs to; late results for another are dropped. */
    @Volatile
    private var currentTrackId: String? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) {
            videoFile(context).delete()
        }
    }

    fun approvedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_APPROVED, emptySet())?.toSet() ?: emptySet()

    fun setApprovedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_APPROVED, packages).apply()
    }

    fun setApproved(context: Context, packageName: String, approved: Boolean) {
        val next = approvedPackages(context).toMutableSet()
        if (approved) next.add(packageName) else next.remove(packageName)
        setApprovedPackages(context, next)
    }

    fun isApproved(context: Context, packageName: String?): Boolean =
        packageName != null && (packageName == context.packageName || packageName in approvedPackages(context))

    fun authority(context: Context): String = "${context.applicationContext.packageName}.sharecanvas"

    fun contentUri(context: Context, name: String = VIDEO_FILE): Uri =
        Uri.parse("content://${authority(context)}/$name")

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, "shared_artwork").apply { mkdirs() }

    fun videoFile(context: Context): File = File(cacheDir(context), VIDEO_FILE)

    fun coverFile(context: Context): File = File(cacheDir(context), COVER_FILE)

    fun hasVideo(context: Context): Boolean =
        videoFile(context).let { it.isFile && it.length() > 0L }

    /** The content URI placed in MediaSession metadata extras while sharing is on. */
    fun currentContentUri(context: Context): Uri? =
        if (isEnabled(context)) contentUri(context, VIDEO_FILE) else null

    /** A new track: tell the approved app at once, with an empty url until a clip is ready. */
    fun onTrackChanged(context: Context, song: Song?) {
        val app = context.applicationContext
        generation++
        currentTrackId = song?.videoId
        broadcast(app, url = "", cover = publicCover(song))
    }

    /**
     * The canvas / animated cover lookup answered for [song]. Prefer the clip:
     * download it once without login headers, cache it, and send its content
     * URI. With no clip, send an empty url and the cover URL alone.
     */
    fun onClipChanged(context: Context, song: Song?, sourceUrl: String?) {
        val app = context.applicationContext
        val token = ++generation
        val trackId = song?.videoId
        val cover = publicCover(song)
        if (sourceUrl.isNullOrBlank()) {
            videoFile(app).delete()
            broadcast(app, url = "", cover = cover)
            return
        }
        scope.launch {
            val temp = File(cacheDir(app), "video.tmp")
            val ok = runCatching {
                downloadWithoutLogin(sourceUrl, temp)
            }.getOrDefault(false)
            if (token != generation || trackId != currentTrackId) {
                temp.delete()
                return@launch
            }
            val dest = videoFile(app)
            if (ok && temp.length() > 0L) {
                if (dest.exists()) dest.delete()
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
                broadcast(app, url = contentUri(app, VIDEO_FILE).toString(), cover = cover)
            } else {
                temp.delete()
                dest.delete()
                broadcast(app, url = "", cover = cover)
            }
        }
    }

    /** A cover URL that loads without app headers; local or blank covers are sent as empty. */
    private fun publicCover(song: Song?): String {
        val url = song?.thumbnailUrl?.trim().orEmpty()
        return if (url.startsWith("https://") || url.startsWith("http://")) url else ""
    }

    private fun broadcast(context: Context, url: String, cover: String) {
        val intent = Intent(ACTION_TRACK).apply {
            setPackage(TARGET_PACKAGE)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_COVER, cover)
        }
        context.sendBroadcast(intent, PERMISSION_TRACK)
    }

    /** Plain GET, no cookies and no app login headers. */
    private fun downloadWithoutLogin(source: String, out: File): Boolean {
        val connection = (URL(source).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BitChord/1.0")
        }
        return try {
            if (connection.responseCode !in 200..299) return false
            connection.inputStream.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            out.length() > 0L
        } finally {
            connection.disconnect()
        }
    }
}

/** Read-only provider for the cached shared artwork; refuses unapproved callers. */
class SharedMediaProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun checkAccess(uri: Uri): Pair<Context, File> {
        val app = context ?: throw FileNotFoundException("No context")
        if (!SharedMediaShare.isEnabled(app)) {
            throw SecurityException("Shared artwork is off")
        }
        if (!SharedMediaShare.isApproved(app, callingPackage)) {
            throw SecurityException("Caller is not approved to read shared artwork")
        }
        val file = when (uri.lastPathSegment) {
            SharedMediaShare.VIDEO_FILE -> SharedMediaShare.videoFile(app)
            SharedMediaShare.COVER_FILE -> SharedMediaShare.coverFile(app)
            else -> throw FileNotFoundException("Unknown shared artwork")
        }
        if (!file.isFile) throw FileNotFoundException("No shared artwork cached")
        return app to file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Shared artwork is read-only")
        val (_, file) = checkAccess(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = when (uri.lastPathSegment) {
        SharedMediaShare.COVER_FILE -> "image/jpeg"
        else -> "video/mp4"
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val app = context ?: return null
        if (!SharedMediaShare.isEnabled(app) || !SharedMediaShare.isApproved(app, callingPackage)) {
            return MatrixCursor(projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        }
        val file = when (uri.lastPathSegment) {
            SharedMediaShare.VIDEO_FILE -> SharedMediaShare.videoFile(app)
            SharedMediaShare.COVER_FILE -> SharedMediaShare.coverFile(app)
            else -> return MatrixCursor(projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        }
        if (!file.isFile) return MatrixCursor(projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
