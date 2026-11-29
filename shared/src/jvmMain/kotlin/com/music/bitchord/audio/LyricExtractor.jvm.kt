package com.music.bitchord.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The desktop's lyric stage: a local speech-to-text tool, if the machine has
 * one.
 *
 * Windows, macOS and Linux all get the same treatment, because the backends are
 * ordinary command-line programs found on `PATH` rather than OS APIs that only
 * exist on one platform. Three are recognised:
 *
 *  - `BITCHORD_STT_COMMAND`, a command template with `{audio}` replaced by the
 *    captured WAV's path — the escape hatch for any other tool (vosk,
 *    pocketsphinx, a script around a hosted model).
 *  - `whisper-cli` (whisper.cpp), with its model named by `BITCHORD_STT_MODEL`.
 *  - `whisper` (OpenAI's CLI), which writes a `.txt` beside the audio.
 *
 * With none of them the extractor reports itself unavailable and the cascade
 * stops after the melody stage — the sheet says sung words need a backend,
 * rather than pretending to listen. The capture is written to a temporary WAV
 * and transcribed from the file, so no microphone is opened a second time and
 * the PCM line is already closed before this runs.
 */
actual fun lyricExtractor(): LyricExtractor = DesktopLyricExtractor

private object DesktopLyricExtractor : LyricExtractor {

    private val backend: SpeechBackend? by lazy { SpeechBackend.detect() }

    override val isAvailable: Boolean get() = backend != null

    override val unavailableReason: String?
        get() = if (backend != null) {
            null
        } else {
            "Sung words need a local speech-to-text tool on this computer " +
                "(whisper-cli, whisper, or BITCHORD_STT_COMMAND)."
        }

    override suspend fun listen(
        recording: PcmRecording?,
        timeoutMs: Int,
        onPartial: (String) -> Unit,
    ): String? {
        val selected = backend ?: return null
        if (recording == null || recording.samples.isEmpty()) return null
        return withContext(Dispatchers.IO) { selected.transcribe(recording, timeoutMs) }
    }
}

/** One local speech-to-text program, with the command that runs it. */
private sealed interface SpeechBackend {

    /** Transcribes [recording], or null when the tool produced nothing usable. */
    fun transcribe(recording: PcmRecording, timeoutMs: Int): String?

    companion object {
        fun detect(): SpeechBackend? {
            System.getenv("BITCHORD_STT_COMMAND")?.takeIf { it.isNotBlank() }?.let {
                return TemplateBackend(it)
            }
            val model = System.getenv("BITCHORD_STT_MODEL")?.takeIf { it.isNotBlank() }
            if (model != null && onPath("whisper-cli") != null) {
                return WhisperCppBackend(model)
            }
            if (onPath("whisper") != null) return WhisperCliBackend
            return null
        }
    }
}

/** `BITCHORD_STT_COMMAND` with `{audio}` replaced by the WAV's path. */
private class TemplateBackend(private val template: String) : SpeechBackend {

    override fun transcribe(recording: PcmRecording, timeoutMs: Int): String? =
        withTemporaryAudio(recording) { wav ->
            val command = template.replace("{audio}", wav.absolutePath)
            val shell = if (System.getProperty("os.name").orEmpty().startsWith("Windows", true)) {
                listOf("cmd.exe", "/c", command)
            } else {
                listOf("sh", "-c", command)
            }
            run(shell, timeoutMs)?.let(::cleanSpeech)
        }
}

/** whisper.cpp's `whisper-cli`, with a model the user already downloaded. */
private class WhisperCppBackend(private val model: String) : SpeechBackend {

    override fun transcribe(recording: PcmRecording, timeoutMs: Int): String? =
        withTemporaryAudio(recording) { wav ->
            run(
                listOf("whisper-cli", "-m", model, "-f", wav.absolutePath, "-nt", "-l", "auto"),
                timeoutMs,
            )?.let(::cleanSpeech)
        }
}

/** OpenAI's `whisper` CLI, whose transcript is a text file beside the audio. */
private object WhisperCliBackend : SpeechBackend {

    override fun transcribe(recording: PcmRecording, timeoutMs: Int): String? =
        withTemporaryAudio(recording) { wav ->
            val outputDir = wav.parentFile
            run(
                listOf(
                    "whisper",
                    wav.absolutePath,
                    "--model", "tiny",
                    "--output_format", "txt",
                    "--output_dir", outputDir.absolutePath,
                    "--task", "transcribe",
                ),
                timeoutMs,
            )
            val transcript = File(outputDir, wav.nameWithoutExtension + ".txt")
            runCatching { transcript.takeIf(File::isFile)?.readText() }.getOrNull()?.let(::cleanSpeech)
        }
}

/** Writes [recording] to a temporary WAV and hands its file to [block]. */
private inline fun withTemporaryAudio(recording: PcmRecording, block: (File) -> String?): String? {
    val directory = File(System.getProperty("java.io.tmpdir") ?: ".", "bitchord-stt-${System.nanoTime()}")
    if (!directory.mkdirs() && !directory.isDirectory) return null
    return try {
        val wav = File(directory, "sung.wav")
        writeWav(wav, recording)
        block(wav)
    } catch (unavailable: Exception) {
        null
    } finally {
        runCatching { directory.deleteRecursively() }
    }
}

/**
 * [recording] as a mono 16-bit WAV at 16 kHz — what every one of these tools
 * takes, and what Whisper's models are trained on.
 */
private fun writeWav(file: File, recording: PcmRecording) {
    val samples = recording.resampledTo(SAMPLE_RATE).samples
    val dataBytes = samples.size * 2
    DataOutputStream(BufferedOutputStream(file.outputStream())).use { out ->
        fun int(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }

        fun short(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }

        out.writeBytes("RIFF")
        int(36 + dataBytes)
        out.writeBytes("WAVEfmt ")
        int(16)
        short(1) // PCM
        short(1) // mono
        int(SAMPLE_RATE)
        int(SAMPLE_RATE * 2)
        short(2) // block align
        short(16)
        out.writeBytes("data")
        int(dataBytes)
        for (sample in samples) short(sample.toInt())
    }
}

/**
 * Runs [command] with a hard deadline and returns its combined output.
 *
 * The reader is its own daemon thread so a talkative tool cannot fill the pipe
 * and deadlock while the timeout waits on the process. A tool that overruns is
 * killed rather than left running behind the sheet.
 */
private fun run(command: List<String>, timeoutMs: Int): String? {
    val process = runCatching { ProcessBuilder(command).redirectErrorStream(true).start() }.getOrNull()
        ?: return null
    val output = StringBuilder()
    val reader = Thread {
        runCatching {
            process.inputStream.bufferedReader().forEachLine { line ->
                synchronized(output) { output.appendLine(line) }
            }
        }
    }.apply {
        isDaemon = true
        start()
    }
    val finished = runCatching {
        process.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
    }.getOrDefault(false)
    if (!finished) {
        runCatching { process.destroyForcibly() }
        return null
    }
    reader.join(1_000)
    if (process.exitValue() != 0) return null
    return synchronized(output) { output.toString() }
}

/**
 * A tool's output reduced to the words it heard.
 *
 * whisper.cpp and OpenAI's CLI both print progress and timing lines around the
 * transcript; a line that starts with a bracket, a timestamp or a log prefix is
 * not something anybody sang, and neither is a line that is only punctuation.
 */
private fun cleanSpeech(output: String): String? {
    val lines = output.lines()
        .map(String::trim)
        .filter { it.isNotEmpty() }
        .filterNot { line ->
            line.startsWith("[") ||
                line.startsWith("(") ||
                line.startsWith("whisper_") ||
                line.startsWith("ggml_") ||
                line.startsWith("main:") ||
                line.startsWith("system_info") ||
                line.startsWith("load_") ||
                line.all { !it.isLetterOrDigit() }
        }
    val text = lines.joinToString(" ").trim()
    return text.ifBlank { null }
}

/** Whether [program] is an executable on `PATH`. */
private fun onPath(program: String): File? {
    val path = System.getenv("PATH").orEmpty()
    val separator = File.pathSeparatorChar
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", true)
    val names = if (windows) listOf("$program.exe", "$program.cmd", "$program.bat") else listOf(program)
    for (directory in path.split(separator)) {
        if (directory.isBlank()) continue
        for (name in names) {
            val candidate = File(directory, name)
            if (candidate.isFile && candidate.canExecute()) return candidate
        }
    }
    return null
}
