package com.music.bitchord.download

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/** The metadata field BitChord writes into a downloaded file for its video id. */
const val BITCHORD_VIDEO_ID_FIELD = "BITCHORD_VIDEO_ID"

/**
 * Reads the video id embedded in a downloaded container. Supports the three
 * containers MediaTagger writes, and never throws. The id sits at the start for
 * FLAC and near the end for MP4/WebM, so both ends of a large file are read.
 */
object EmbeddedVideoId {

    private const val REGION_BYTES = 16 * 1024 * 1024
    private const val FLAC_MAGIC = "fLaC"
    private val MATROSKA_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val DATA_ATOM = "data".toByteArray(Charsets.US_ASCII)
    private val ID_TAGNAME = byteArrayOf(0x45, 0xA3.toByte())
    private val ID_TAGSTRING = byteArrayOf(0x44, 0x87.toByte())

    internal fun fromBytes(bytes: ByteArray): String? {
        val found = when {
            bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(FLAC_MAGIC.toByteArray(Charsets.ISO_8859_1)) -> flac(bytes)
            bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(MATROSKA_MAGIC) -> matroska(bytes)
            else -> mp4(bytes)
        }
        return found?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun fromFile(context: Context, uri: Uri): String? = runCatching {
        val regions = if (uri.scheme == "file") {
            val path = uri.path ?: return@runCatching null
            val file = File(path).takeIf { it.isFile } ?: return@runCatching null
            readRegions(file)
        } else {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(REGION_BYTES) }
            listOfNotNull(bytes)
        }
        regions.firstNotNullOfOrNull { fromBytes(it) }
    }.getOrNull()

    private fun readRegions(file: File): List<ByteArray> = buildList {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val first = ByteArray(minOf(length, REGION_BYTES.toLong()).toInt())
            raf.readFully(first)
            add(first)
            if (length > first.size) {
                val tailSize = minOf(length - first.size, REGION_BYTES.toLong()).toInt()
                raf.seek(length - tailSize)
                val last = ByteArray(tailSize)
                raf.readFully(last)
                add(last)
            }
        }
    }

    private fun mp4(bytes: ByteArray): String? {
        val marker = BITCHORD_VIDEO_ID_FIELD.toByteArray(Charsets.UTF_8)
        var from = 0
        while (true) {
            val at = bytes.indexOf(marker, from, bytes.size) ?: return null
            from = at + marker.size
            val data = bytes.indexOf(DATA_ATOM, at, bytes.size) ?: return null
            val start = data - 4
            if (start < 0 || data + 12 > bytes.size) continue
            val size = readU32(bytes, start).toInt()
            if (size <= 16 || start + size > bytes.size) continue
            if (readU32(bytes, data + 4).toInt() != 1) continue
            return String(bytes, data + 12, start + size - (data + 12), Charsets.UTF_8)
        }
    }

    private fun flac(bytes: ByteArray): String? {
        var pos = 4
        while (pos + 4 <= bytes.size) {
            val flags = bytes[pos].toInt() and 0xFF
            val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            val start = pos + 4
            val end = start + length
            if (end > bytes.size) return null
            if ((flags and 0x7F) == 4) vorbisComment(bytes, start, end)?.let { return it }
            if ((flags and 0x80) != 0) return null
            pos = end
        }
        return null
    }

    private fun vorbisComment(bytes: ByteArray, start: Int, end: Int): String? {
        var pos = start
        fun u32(): Int? {
            if (pos + 4 > end) return null
            val v = (bytes[pos].toLong() and 0xFF) or
                ((bytes[pos + 1].toLong() and 0xFF) shl 8) or
                ((bytes[pos + 2].toLong() and 0xFF) shl 16) or
                ((bytes[pos + 3].toLong() and 0xFF) shl 24)
            if (v < 0 || v > Int.MAX_VALUE) return null
            pos += 4
            return v.toInt()
        }
        val vendor = u32() ?: return null
        if (pos + vendor > end) return null
        pos += vendor
        val count = u32() ?: return null
        repeat(count.coerceAtMost(4_096)) {
            val length = u32() ?: return null
            if (length < 0 || pos + length > end) return null
            val entry = String(bytes, pos, length, Charsets.UTF_8)
            pos += length
            val name = entry.substringBefore('=').uppercase()
            if (name == BITCHORD_VIDEO_ID_FIELD) return entry.substringAfter('=', "").takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun matroska(bytes: ByteArray): String? {
        val needle = BITCHORD_VIDEO_ID_FIELD.toByteArray(Charsets.US_ASCII)
        var from = 0
        while (true) {
            val at = bytes.indexOf(needle, from, bytes.size) ?: return null
            from = at + needle.size
            if (at < 3 || bytes[at - 3] != ID_TAGNAME[0] || bytes[at - 2] != ID_TAGNAME[1]) continue
            if ((bytes[at - 1].toInt() and 0x7F) != needle.size) continue
            val string = bytes.indexOf(ID_TAGSTRING, from, bytes.size) ?: continue
            val size = readVint(bytes, string + 2) ?: continue
            val valueAt = string + 2 + size.width
            if (size.value <= 0 || valueAt + size.value > bytes.size) continue
            return String(bytes, valueAt, size.value.toInt(), Charsets.UTF_8)
        }
    }

    private class Vint(val value: Long, val width: Int)

    private fun readVint(bytes: ByteArray, offset: Int): Vint? {
        if (offset >= bytes.size) return null
        val first = bytes[offset].toInt() and 0xFF
        if (first == 0) return null
        var width = 1
        var mask = 0x80
        while (first and mask == 0) {
            mask = mask shr 1
            width++
        }
        if (offset + width > bytes.size) return null
        var value = (first and mask.inv() and 0xFF).toLong()
        for (i in 1 until width) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return Vint(value, width)
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > bytes.size) return -1L
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun ByteArray.indexOf(needle: ByteArray, from: Int, end: Int): Int? {
        if (needle.isEmpty()) return from
        val max = minOf(end, size) - needle.size
        var i = from.coerceAtLeast(0)
        while (i <= max) {
            var matched = true
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
            i++
        }
        return null
    }

    private fun InputStream.readAtMost(max: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(max, 1 shl 16))
        val buffer = ByteArray(1 shl 16)
        var total = 0
        while (total < max) {
            val read = read(buffer, 0, minOf(buffer.size, max - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
