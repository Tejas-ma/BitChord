package com.music.bitchord.data

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import com.music.bitchord.data.podcast.PodcastEpisode
import com.music.bitchord.playback.smart.AudioDecoder
import com.music.bitchord.playback.smart.LocalAudioSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import org.json.JSONObject

/**
 * On-device podcast transcription with the small English Vosk model.
 *
 * The 40 MB model is downloaded once and unpacked into the app's files dir.
 * Episode audio is decoded locally with MediaCodec and fed to Vosk at 16 kHz.
 * Nothing leaves the device.
 */
object PodcastTranscription {

    sealed interface State {
        data object Missing : State
        data class Downloading(val fraction: Float) : State
        data object Ready : State
        data object Transcribing : State
        data class Failed(val message: String?) : State
    }

    const val MODEL_BYTES = 41_205_931L
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    private const val MODEL_DIR = "vosk-model-small-en-us-0.15"
    private const val ZIP_NAME = "vosk-model-small-en-us-0.15.zip"

    private val _state = MutableStateFlow<State>(State.Missing)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var downloading = false

    fun install(context: Context) {
        appContext = context.applicationContext
        val marker = File(context.applicationContext.filesDir, "$MODEL_DIR/conf/model.conf")
        _state.value = if (marker.isFile) State.Ready else State.Missing
    }

    fun download() {
        if (downloading) return
        val context = appContext ?: return
        if (isReady(context)) {
            _state.value = State.Ready
            return
        }
        downloading = true
        _state.value = State.Downloading(0f)
        Thread({
            try {
                fetchAndUnpack(context)
                downloading = false
                _state.value = if (isReady(context)) State.Ready else State.Failed("Model unpack failed")
            } catch (e: Exception) {
                downloading = false
                _state.value = State.Failed(e.message)
            }
        }, "PodcastSpeechModelDownload").start()
    }

    private fun isReady(context: Context): Boolean =
        File(context.filesDir, "$MODEL_DIR/conf/model.conf").isFile

    private fun fetchAndUnpack(context: Context) {
        val filesDir = context.filesDir
        val zip = File(filesDir, ZIP_NAME)
        val part = File(filesDir, "$ZIP_NAME.part")
        val request = Request.Builder().url(MODEL_URL).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty model response")
            val total = body.contentLength().takeIf { it > 0 } ?: MODEL_BYTES
            var read = 0L
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var last = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (read - last > 256 * 1024) {
                            last = read
                            _state.value = State.Downloading((read.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }
        if (zip.exists()) zip.delete()
        if (!part.renameTo(zip)) throw IOException("Could not keep model download")
        unzip(zip, filesDir)
        zip.delete()
    }

    private fun unzip(zip: File, destination: File) {
        val root = destination.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val target = File(destination, entry.name).canonicalFile
                if (!target.path.startsWith(root.path + File.separator)) continue
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                input.closeEntry()
            }
        }
    }

    /** Transcribes a downloaded episode, or returns null when no model is ready. */
    suspend fun transcribe(context: Context, episode: PodcastEpisode): String? = withContext(Dispatchers.IO) {
        if (!isReady(context)) return@withContext null
        val previous = _state.value
        _state.value = State.Transcribing
        try {
            val path = PodcastStore.downloadedPath(context, episode.id)
                ?: PodcastStore.downloadFile(context, episode)
                ?: return@withContext null
            val source: MediaDataSource = LocalAudioSource.open(
                context.contentResolver,
                Uri.fromFile(File(path)),
            ) ?: return@withContext null
            val model = getModel(context) ?: return@withContext null
            val recognizer = Recognizer(model, 16_000f)
            val transcript = StringBuilder()
            try {
                val duration = episode.durationMs?.let { it / 1000.0 } ?: Double.MAX_VALUE
                source.use { dataSource ->
                    AudioDecoder.streamRegion(
                        source = dataSource,
                        startSeconds = 0.0,
                        endSeconds = duration,
                    ) { samples, _, sampleRate ->
                        val pcm = toPcm16k(samples, sampleRate)
                        if (pcm.isNotEmpty() && recognizer.acceptWaveForm(pcm, pcm.size)) {
                            appendText(transcript, recognizer.result)
                        }
                    }
                }
                appendText(transcript, recognizer.finalResult)
            } finally {
                runCatching { recognizer.close() }
            }
            transcript.toString().trim().takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            _state.value = if (previous == State.Ready || isReady(context)) State.Ready else previous
        }
    }

    @Volatile private var cachedModel: Model? = null

    private fun getModel(context: Context): Model? {
        cachedModel?.let { return it }
        val dir = File(context.filesDir, MODEL_DIR)
        if (!File(dir, "conf/model.conf").isFile) return null
        return runCatching { Model(dir.absolutePath) }.getOrNull()?.also { cachedModel = it }
    }

    private fun appendText(target: StringBuilder, json: String) {
        val text = runCatching { JSONObject(json).optString("text") }.getOrDefault("")
            .trim()
        if (text.isNotEmpty()) {
            if (target.isNotEmpty()) target.append(' ')
            target.append(text)
        }
    }

    /** Resamples mono float PCM to 16 kHz and converts it to signed 16-bit little endian. */
    private fun toPcm16k(input: FloatArray, sampleRate: Int): ShortArray {
        if (input.isEmpty() || sampleRate <= 0) return ShortArray(0)
        val step = sampleRate / 16_000.0
        val count = (input.size / step).toInt().coerceAtLeast(0)
        val out = ShortArray(count)
        var position = 0.0
        for (i in 0 until count) {
            val index = position.toInt()
            val next = (index + 1).coerceAtMost(input.lastIndex)
            val fraction = position - index
            val sample = input[index.coerceAtMost(input.lastIndex)] * (1.0 - fraction).toFloat() +
                input[next] * fraction.toFloat()
            out[i] = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            position += step
        }
        return out
    }
}
