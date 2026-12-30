package io.github.motalim_ai.zajil.downloads

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/**
 * Remote ZIP (1.6): list a direct .zip link's entries and fetch one of
 * them with Range requests, without downloading the whole archive.
 * Only servers that honour Range and plain stored/deflated entries;
 * anything else fails plainly and the whole archive can be downloaded
 * as usual. Nothing extracted is ever executed.
 */
object RemoteZip {
    data class Entry(
        val name: String,
        val method: Int,
        val compressedSize: Long,
        val size: Long,
        val localOffset: Long,
    ) {
        val isDirectory get() = name.endsWith("/")
        val supported get() = method == 0 || method == 8
    }

    /** Entries of the archive at [url], or null when Range is refused. */
    fun list(url: String, totalSize: Long): List<Entry>? {
        if (totalSize < 22) return null
        val tailSize = minOf(totalSize, 65_557L)
        val tail = range(url, totalSize - tailSize, totalSize - 1) ?: return null
        val eocd = findEocd(tail) ?: return null
        val buffer = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.getShort(eocd + 10).toInt() and 0xFFFF
        val directorySize = buffer.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
        val directoryOffset = buffer.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
        if (count == 0xFFFF || directoryOffset == 0xFFFFFFFFL) return null // ZIP64: deferred
        val directory = range(url, directoryOffset, directoryOffset + directorySize - 1) ?: return null
        return parseDirectory(directory, count)
    }

    /** Parses central-directory bytes; pure, unit-tested. */
    fun parseDirectory(bytes: ByteArray, count: Int): List<Entry> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val entries = mutableListOf<Entry>()
        var at = 0
        repeat(count) {
            if (at + 46 > bytes.size) return entries
            if (buffer.getInt(at) != 0x02014b50) return entries
            val method = buffer.getShort(at + 10).toInt() and 0xFFFF
            val compressed = buffer.getInt(at + 20).toLong() and 0xFFFFFFFFL
            val size = buffer.getInt(at + 24).toLong() and 0xFFFFFFFFL
            val nameLength = buffer.getShort(at + 28).toInt() and 0xFFFF
            val extraLength = buffer.getShort(at + 30).toInt() and 0xFFFF
            val commentLength = buffer.getShort(at + 32).toInt() and 0xFFFF
            val offset = buffer.getInt(at + 42).toLong() and 0xFFFFFFFFL
            val name = String(bytes, at + 46, nameLength, Charsets.UTF_8)
            entries += Entry(name, method, compressed, size, offset)
            at += 46 + nameLength + extraLength + commentLength
        }
        return entries
    }

    private fun findEocd(tail: ByteArray): Int? {
        for (i in tail.size - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
            ) {
                return i
            }
        }
        return null
    }

    /** Fetches [entry] into [target]; false when unsupported or refused. */
    fun fetch(url: String, entry: Entry, target: File): Boolean {
        if (!entry.supported || entry.isDirectory) return false
        // Local header: 30 bytes + name + extra, then the data.
        val header = range(url, entry.localOffset, entry.localOffset + 29) ?: return false
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.getInt(0) != 0x04034b50) return false
        val nameLength = buffer.getShort(26).toInt() and 0xFFFF
        val extraLength = buffer.getShort(28).toInt() and 0xFFFF
        val dataStart = entry.localOffset + 30 + nameLength + extraLength
        val compressed = range(url, dataStart, dataStart + entry.compressedSize - 1) ?: return false
        val data = when (entry.method) {
            0 -> compressed
            8 -> inflate(compressed, entry.size) ?: return false
            else -> return false
        }
        if (data.size.toLong() != entry.size) return false
        target.parentFile?.mkdirs()
        target.writeBytes(data)
        return true
    }

    private fun inflate(bytes: ByteArray, expected: Long): ByteArray? = runCatching {
        val inflater = Inflater(true)
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (!inflater.finished()) {
            val read = inflater.inflate(chunk)
            if (read == 0) break
            out.write(chunk, 0, read)
            if (out.size() > expected) return null
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()

    private fun range(url: String, from: Long, to: Long): ByteArray? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("Range", "bytes=$from-$to")
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (connection.responseCode != 206) return null
        connection.inputStream.use { it.readBytes() }
    }.getOrNull()
}
