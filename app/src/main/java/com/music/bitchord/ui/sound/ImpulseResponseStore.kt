package com.music.bitchord.ui.sound

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Validates a user-picked WAV impulse response and copies it into an
 * app-private directory. The backend reports the same format support: RIFF/WAVE,
 * PCM 8/16/24/32-bit or IEEE float 32/64-bit, mono or stereo, at most 2 seconds.
 *
 * Pure file/stream logic: no Android types, so copy and validation are unit
 * testable with a temporary directory.
 */
class ImpulseResponseStore(private val directory: File) {

    fun import(open: () -> InputStream?, displayName: String): IrImportOutcome {
        val input = runCatching { open() }.getOrNull() ?: return IrImportOutcome.Error(IrImportError.IO)
        return input.use { importStream(it, displayName) }
    }

    fun importStream(input: InputStream, displayName: String): IrImportOutcome {
        val bytes = try {
            readCapped(input)
        } catch (e: Exception) {
            return IrImportOutcome.Error(IrImportError.IO)
        }
        if (bytes == null) return IrImportOutcome.Error(IrImportError.TOO_LONG)
        val duration = validateWav(bytes) ?: return IrImportOutcome.Error(IrImportError.UNSUPPORTED_FORMAT)
        if (duration > MAX_DURATION_SECONDS + DURATION_EPSILON) {
            return IrImportOutcome.Error(IrImportError.TOO_LONG)
        }
        val safeName = safeFileName(displayName)
        val target = File(directory, safeName)
        val written = runCatching {
            directory.mkdirs()
            target.writeBytes(bytes)
        }.isSuccess
        if (!written) {
            runCatching { target.delete() }
            return IrImportOutcome.Error(IrImportError.IO)
        }
        return IrImportOutcome.Success(
            path = target.absolutePath,
            info = SoundIrInfo(fileName = safeName, durationSeconds = duration.toFloat()),
        )
    }

    /** Header read for a previously imported path; null when missing or unreadable. */
    fun infoFor(path: String): SoundIrInfo? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        val bytes = runCatching { readCapped(file.inputStream()) }.getOrNull() ?: return null
        val duration = validateWav(bytes) ?: return null
        return SoundIrInfo(fileName = file.name, durationSeconds = duration.toFloat())
    }

    /** Removes a stored impulse response. Only files inside [directory] are touched. */
    fun delete(path: String): Boolean {
        if (path.isBlank()) return false
        return runCatching {
            val file = File(path).canonicalFile
            val root = directory.canonicalFile
            if (file.parentFile == root && file.isFile) file.delete() else false
        }.getOrDefault(false)
    }

    /** Returns the duration in seconds, or null when the WAV is not supported. */
    internal fun validateWav(bytes: ByteArray): Double? {
        if (bytes.size < 12) return null
        if (ascii(bytes, 0, 4) != "RIFF" || ascii(bytes, 8, 4) != "WAVE") return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        var audioFormat = 0
        var channels = 0
        var sampleRate = 0L
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0L
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val id = ascii(bytes, offset, 4)
            val size = buffer.getInt(offset + 4).toLong() and 0xFFFF_FFFFL
            val body = offset + 8
            if (body > bytes.size) break
            when (id) {
                "fmt " -> {
                    if (size < 16 || body + 16 > bytes.size) return null
                    audioFormat = buffer.getShort(body).toInt() and 0xFFFF
                    channels = buffer.getShort(body + 2).toInt() and 0xFFFF
                    sampleRate = buffer.getInt(body + 4).toLong() and 0xFFFF_FFFFL
                    bitsPerSample = buffer.getShort(body + 14).toInt() and 0xFFFF
                    if (audioFormat == FORMAT_EXTENSIBLE && size >= 40 && body + 26 <= bytes.size) {
                        val subFormat = buffer.getShort(body + 24).toInt() and 0xFFFF
                        if (subFormat == FORMAT_PCM || subFormat == FORMAT_IEEE_FLOAT) {
                            audioFormat = subFormat
                        }
                    }
                }
                "data" -> {
                    dataOffset = body
                    val available = (bytes.size - body).toLong().coerceAtLeast(0L)
                    dataSize = if (size == 0L) available else min(size, available)
                }
            }
            val next = body.toLong() + size + (size and 1L)
            if (next > Int.MAX_VALUE || next <= offset) break
            offset = next.toInt()
        }

        if (audioFormat == 0 || channels !in 1..2 || sampleRate <= 0L || dataOffset < 0) return null
        val bytesPerSample = when {
            audioFormat == FORMAT_PCM && bitsPerSample in setOf(8, 16, 24, 32) -> bitsPerSample / 8
            audioFormat == FORMAT_IEEE_FLOAT && bitsPerSample in setOf(32, 64) -> bitsPerSample / 8
            else -> return null
        }
        val frameBytes = sampleRate * channels * bytesPerSample
        if (frameBytes <= 0L) return null
        return dataSize.toDouble() / frameBytes.toDouble()
    }

    /** Reads the input up to [MAX_FILE_BYTES]; null means the file exceeded the cap. */
    private fun readCapped(input: InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            total += read
            if (total > MAX_FILE_BYTES) return null
            out.write(chunk, 0, read)
        }
        return out.toByteArray()
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || offset + length > bytes.size) return ""
        return String(bytes, offset, length, Charsets.US_ASCII)
    }

    private fun safeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = buildString {
            for (ch in base) {
                when {
                    ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' -> append(ch)
                    ch == ' ' -> append('_')
                }
            }
        }.trim('.')
        val nonEmpty = cleaned.ifEmpty { "impulse_response.wav" }
        return if (nonEmpty.endsWith(".wav", ignoreCase = true)) nonEmpty else "$nonEmpty.wav"
    }

    companion object {
        const val MAX_DURATION_SECONDS = 2.0
        private const val DURATION_EPSILON = 0.002
        private const val MAX_FILE_BYTES = 16 * 1024 * 1024
        private const val FORMAT_PCM = 1
        private const val FORMAT_IEEE_FLOAT = 3
        private const val FORMAT_EXTENSIBLE = 0xFFFE
    }
}
