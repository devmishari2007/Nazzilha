package io.github.motalim_ai.zajil.downloads

import io.github.motalim_ai.zajil.video.ClipRange
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A real clip download (1.8.2): only the chosen part's bytes come down.
 *
 * yt-dlp's `--download-sections` needs FFmpeg, which the app does not
 * carry (verified in the bundled yt-dlp: a section goes to FFmpegFD), so
 * for a plain MP4/M4A file the app does it itself: it reads the file's
 * index (`moov`, by HTTP range), works out which samples fall inside the
 * clip, downloads just that byte span, and writes a new MP4 around those
 * samples (sample tables rebuilt, no re-encoding, same quality). The
 * start lands on the nearest keyframe at or before it, as the local cut
 * did. Fragmented MP4 (`moof`), WebM and HLS/DASH have no such index to
 * range over: those are refused here and the sheet asks the user first
 * (cancel, or the whole file then a local cut) — never a silent full
 * download under a clip's name.
 */
object Mp4Clip {

    /** This source cannot be clip-downloaded; [message] says why, for the log. */
    class Unsupported(message: String) : Exception(message)

    fun supportedExt(ext: String): Boolean = ext.lowercase() in setOf("mp4", "m4a", "mov", "m4v")

    data class Sample(
        val offset: Long,
        val size: Int,
        val dts: Long,
        val cts: Long,
        val duration: Long,
        val sync: Boolean,
        val description: Int,
    )

    class Track(
        val handler: String,
        val timescale: Long,
        val samples: List<Sample>,
    ) {
        val isVideo get() = handler == "vide"
    }

    class Movie(val ftyp: ByteArray, val moov: ByteArray, val tracks: List<Track>)

    /** The samples kept per track and the one byte span that holds them all. */
    class Plan(
        val kept: List<List<Sample>>,
        val spanStart: Long,
        val spanEnd: Long, // exclusive
    ) {
        val spanBytes: Long get() = spanEnd - spanStart
        val sampleBytes: Long get() = kept.sumOf { track -> track.sumOf { it.size.toLong() } }
    }

    // ---- reading the index -------------------------------------------------

    private class Box(val type: String, val start: Int, val size: Int, val header: Int) {
        val contentStart get() = start + header
        val end get() = start + size
    }

    private fun boxes(bytes: ByteArray, from: Int, until: Int): List<Box> {
        val found = mutableListOf<Box>()
        var at = from
        while (at + 8 <= until) {
            var size = u32(bytes, at)
            val type = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                if (at + 16 > until) break
                size = u64(bytes, at + 8)
                header = 16
            } else if (size == 0L) {
                size = (until - at).toLong()
            }
            if (size < header || at + size > until) {
                throw Unsupported("a broken $type box in the index")
            }
            found += Box(type, at, size.toInt(), header)
            at += size.toInt()
        }
        return found
    }

    private fun u32(b: ByteArray, at: Int): Long =
        ByteBuffer.wrap(b, at, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFF_FFFFL

    private fun u64(b: ByteArray, at: Int): Long =
        ByteBuffer.wrap(b, at, 8).order(ByteOrder.BIG_ENDIAN).long

    private fun u16(b: ByteArray, at: Int): Int =
        ByteBuffer.wrap(b, at, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF

    private fun i32(b: ByteArray, at: Int): Int =
        ByteBuffer.wrap(b, at, 4).order(ByteOrder.BIG_ENDIAN).int

    /** Parses [moov] (the whole box) with its [ftyp]; throws [Unsupported] if not a plain MP4. */
    fun parseMovie(ftyp: ByteArray, moov: ByteArray): Movie {
        val top = boxes(moov, 0, moov.size)
        val root = top.firstOrNull { it.type == "moov" } ?: throw Unsupported("no moov box")
        val children = boxes(moov, root.contentStart, root.end)
        if (children.any { it.type == "mvex" }) throw Unsupported("fragmented MP4 (mvex)")
        val tracks = children.filter { it.type == "trak" }.map { parseTrack(moov, it) }
        if (tracks.isEmpty() || tracks.all { it.samples.isEmpty() }) {
            throw Unsupported("no samples in the index")
        }
        return Movie(ftyp, moov, tracks)
    }

    private fun child(bytes: ByteArray, box: Box, type: String): Box? =
        boxes(bytes, box.contentStart, box.end).firstOrNull { it.type == type }

    private fun parseTrack(moov: ByteArray, trak: Box): Track {
        val mdia = child(moov, trak, "mdia") ?: throw Unsupported("a track without mdia")
        val mdhd = child(moov, mdia, "mdhd") ?: throw Unsupported("a track without mdhd")
        val version = moov[mdhd.contentStart].toInt()
        val timescale = if (version == 1) u32(moov, mdhd.contentStart + 20)
            else u32(moov, mdhd.contentStart + 12)
        if (timescale <= 0) throw Unsupported("a track with no timescale")
        val hdlr = child(moov, mdia, "hdlr")
        val handler = hdlr?.let { String(moov, it.contentStart + 8, 4, Charsets.ISO_8859_1) } ?: ""
        val minf = child(moov, mdia, "minf") ?: throw Unsupported("a track without minf")
        val stbl = child(moov, minf, "stbl") ?: throw Unsupported("a track without stbl")

        fun table(type: String): Box? = child(moov, stbl, type)

        // Durations (stts) and presentation offsets (ctts).
        val stts = table("stts") ?: throw Unsupported("a track without stts")
        val durations = mutableListOf<Long>()
        var at = stts.contentStart + 4
        repeat(u32(moov, at).toInt()) {
            val count = u32(moov, at + 4).toInt()
            val delta = u32(moov, at + 8)
            repeat(count) { durations += delta }
            at += 8
        }
        val count = durations.size
        if (count == 0) throw Unsupported("a track with no samples")
        val offsets = LongArray(count)
        table("ctts")?.let { ctts ->
            val signed = moov[ctts.contentStart].toInt() == 1
            var p = ctts.contentStart + 4
            var i = 0
            repeat(u32(moov, p).toInt()) {
                val n = u32(moov, p + 4).toInt()
                val value = if (signed) i32(moov, p + 8).toLong() else u32(moov, p + 8)
                repeat(n) { if (i < count) offsets[i++] = value }
                p += 8
            }
        }
        val sync = BooleanArray(count) { true }
        table("stss")?.let { stss ->
            sync.fill(false)
            var p = stss.contentStart + 4
            repeat(u32(moov, p).toInt()) {
                val index = u32(moov, p + 4).toInt() - 1
                if (index in 0 until count) sync[index] = true
                p += 4
            }
        }
        val stsz = table("stsz") ?: throw Unsupported("a track without stsz")
        val fixedSize = u32(moov, stsz.contentStart + 4).toInt()
        val declared = u32(moov, stsz.contentStart + 8).toInt()
        if (declared != count) throw Unsupported("sample tables disagree ($declared vs $count)")
        val sizes = IntArray(count) { i ->
            if (fixedSize > 0) fixedSize else u32(moov, stsz.contentStart + 12 + i * 4).toInt()
        }
        // Where each sample sits: chunks (stco/co64) × samples per chunk (stsc).
        val chunkOffsets = mutableListOf<Long>()
        (table("stco") ?: table("co64"))?.let { box ->
            val wide = box.type == "co64"
            var p = box.contentStart + 4
            repeat(u32(moov, p).toInt()) {
                chunkOffsets += if (wide) u64(moov, p + 4) else u32(moov, p + 4)
                p += if (wide) 8 else 4
            }
        } ?: throw Unsupported("a track without chunk offsets")
        val stsc = table("stsc") ?: throw Unsupported("a track without stsc")
        val perChunk = mutableListOf<Triple<Int, Int, Int>>() // first chunk, samples, description
        var p = stsc.contentStart + 4
        repeat(u32(moov, p).toInt()) {
            perChunk += Triple(
                u32(moov, p + 4).toInt(), u32(moov, p + 8).toInt(), u32(moov, p + 12).toInt(),
            )
            p += 12
        }
        if (perChunk.isEmpty()) throw Unsupported("a track with no chunk map")

        val samples = ArrayList<Sample>(count)
        var dts = 0L
        var index = 0
        for (chunk in chunkOffsets.indices) {
            val rule = perChunk.lastOrNull { it.first <= chunk + 1 } ?: perChunk.first()
            var offset = chunkOffsets[chunk]
            repeat(rule.second) {
                if (index >= count) return@repeat
                val size = sizes[index]
                if (size <= 0) throw Unsupported("a sample with no size")
                samples += Sample(
                    offset = offset, size = size, dts = dts,
                    cts = dts + offsets[index], duration = durations[index],
                    sync = sync[index], description = rule.third,
                )
                offset += size
                dts += durations[index]
                index++
            }
        }
        if (samples.size != count) throw Unsupported("the chunk map covers ${samples.size} of $count samples")
        return Track(handler, timescale, samples)
    }

    // ---- choosing the clip's samples ----------------------------------------

    /**
     * The samples inside [clip]: picture from the keyframe at or before
     * the start (a clip cannot begin mid-GOP without re-encoding), sound
     * and anything else overlapping the range. Presentation times decide.
     */
    fun plan(movie: Movie, clip: ClipRange): Plan {
        val kept = movie.tracks.map { track ->
            val start = clip.startMs * track.timescale / 1000
            val end = clip.endMs * track.timescale / 1000
            val samples = track.samples
            val from = if (track.isVideo) {
                val firstInside = samples.indexOfFirst { it.cts + it.duration > start }
                if (firstInside < 0) samples.size
                else {
                    var key = firstInside
                    while (key > 0 && !samples[key].sync) key--
                    if (samples[key].sync) key else firstInside
                }
            } else {
                samples.indexOfFirst { it.cts + it.duration > start }.let {
                    if (it < 0) samples.size else it
                }
            }
            val chosen = samples.drop(from).takeWhile { it.cts < end }
            if (chosen.isEmpty()) throw Unsupported("nothing of the clip is in this file")
            chosen
        }
        val spanStart = kept.minOf { track -> track.minOf { it.offset } }
        val spanEnd = kept.maxOf { track -> track.maxOf { it.offset + it.size } }
        return Plan(kept, spanStart, spanEnd)
    }

    // ---- writing the clip file ----------------------------------------------

    /**
     * Writes the clip as its own MP4: the original `ftyp`, a rebuilt
     * `moov` whose tables name only the kept samples, and their bytes
     * copied out of [span] (the downloaded byte range, starting at
     * [Plan.spanStart]). Times are rebased so the clip starts at zero,
     * keeping picture and sound in step.
     */
    fun write(movie: Movie, plan: Plan, span: File, out: File) {
        // The earliest presentation time kept, in seconds as a fraction of
        // each track's own timescale, so tracks stay in step.
        val base = plan.kept.mapIndexed { i, samples ->
            samples.minOf { it.cts }.toDouble() / movie.tracks[i].timescale
        }.min()
        var moov = rebuildMoov(movie, plan, base, mdatDataStart = 0)
        // Chunk offsets depend on the moov's size; rebuild until stable
        // (only a stco→co64 widening can change it, once).
        repeat(3) {
            val header = if (plan.sampleBytes > 0xFFFF_FFFFL - 16) 16 else 8
            val start = movie.ftyp.size + moov.size + header
            val next = rebuildMoov(movie, plan, base, mdatDataStart = start.toLong())
            if (next.size == moov.size) {
                moov = next
                return@repeat
            }
            moov = next
        }
        val tmp = File(out.path + ".tmp")
        RandomAccessFile(span, "r").use { source ->
            tmp.outputStream().buffered().use { sink ->
                sink.write(movie.ftyp)
                sink.write(moov)
                val data = plan.sampleBytes
                if (data > 0xFFFF_FFFFL - 16) {
                    sink.write(u32Bytes(1)); sink.write("mdat".toByteArray(Charsets.ISO_8859_1))
                    sink.write(u64Bytes(data + 16))
                } else {
                    sink.write(u32Bytes((data + 8).toInt()))
                    sink.write("mdat".toByteArray(Charsets.ISO_8859_1))
                }
                val buffer = ByteArray(256 * 1024)
                for (track in plan.kept) {
                    for (sample in track) {
                        source.seek(sample.offset - plan.spanStart)
                        var left = sample.size
                        while (left > 0) {
                            val read = source.read(buffer, 0, minOf(left, buffer.size))
                            if (read < 0) throw IOException("the downloaded part ended early")
                            sink.write(buffer, 0, read)
                            left -= read
                        }
                    }
                }
            }
        }
        if (out.exists()) out.delete()
        if (!tmp.renameTo(out)) {
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
    }

    private fun u32Bytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()

    private fun u64Bytes(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value).array()

    private fun boxBytes(type: String, payload: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(8 + payload.size)
        out.put(type.toByteArray(Charsets.ISO_8859_1))
        out.put(payload)
        return out.array()
    }

    /** One track's new timing: rebased dts/cts and its length in its timescale. */
    private class Timing(val dts: LongArray, val ctts: LongArray, val duration: Long)

    private fun timing(track: Track, kept: List<Sample>, baseSeconds: Double): Timing {
        val base = Math.round(baseSeconds * track.timescale)
        val firstDts = kept.minOf { it.dts }
        val dts = LongArray(kept.size) { kept[it].dts - firstDts }
        val ctts = LongArray(kept.size) { (kept[it].cts - base) - dts[it] }
        val duration = kept.maxOf { (it.cts - base) + it.duration }.coerceAtLeast(1)
        return Timing(dts, ctts, duration)
    }

    private fun rebuildMoov(movie: Movie, plan: Plan, baseSeconds: Double, mdatDataStart: Long): ByteArray {
        val timings = movie.tracks.mapIndexed { i, track -> timing(track, plan.kept[i], baseSeconds) }
        val movieTimescale = movieTimescale(movie)
        val movieDuration = timings.mapIndexed { i, t ->
            t.duration * movieTimescale / movie.tracks[i].timescale
        }.max().coerceAtLeast(1)
        // Where each track's single chunk lands inside mdat.
        var cursor = mdatDataStart
        val chunkAt = plan.kept.map { track ->
            val at = cursor
            cursor += track.sumOf { it.size.toLong() }
            at
        }
        var trackIndex = -1
        fun rebuild(bytes: ByteArray, box: Box, inTrack: Int): ByteArray {
            val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "edts")
            if (box.type !in containers) {
                return leaf(bytes, box, inTrack, movie, plan, timings, chunkAt, movieDuration, movieTimescale)
                    ?: bytes.copyOfRange(box.start, box.end)
            }
            val mine = if (box.type == "trak") ++trackIndex else inTrack
            val children = boxes(bytes, box.contentStart, box.end).toMutableList()
            val parts = mutableListOf<ByteArray>()
            var wroteCtts = false
            for (childBox in children) {
                if (childBox.type == "ctts" && mine >= 0) wroteCtts = true
                parts += rebuild(bytes, childBox, mine)
                // A track that had no ctts may need one now (its start is
                // offset from the clip's zero); it belongs after stts.
                if (box.type == "stbl" && childBox.type == "stts" && mine >= 0 &&
                    children.none { it.type == "ctts" } && timings[mine].ctts.any { it != 0L }
                ) {
                    parts += cttsBox(timings[mine].ctts)
                    wroteCtts = true
                }
            }
            val payload = parts.fold(ByteArray(0)) { acc, part -> acc + part }
            return boxBytes(box.type, payload)
        }
        val root = boxes(movie.moov, 0, movie.moov.size).first { it.type == "moov" }
        return rebuild(movie.moov, root, -1)
    }

    private fun movieTimescale(movie: Movie): Long {
        val root = boxes(movie.moov, 0, movie.moov.size).first { it.type == "moov" }
        val mvhd = child(movie.moov, root, "mvhd") ?: return 1000
        val version = movie.moov[mvhd.contentStart].toInt()
        val scale = if (version == 1) u32(movie.moov, mvhd.contentStart + 20)
            else u32(movie.moov, mvhd.contentStart + 12)
        return scale.takeIf { it > 0 } ?: 1000
    }

    /** A leaf box, replaced when it names samples or durations; null keeps it as it was. */
    private fun leaf(
        bytes: ByteArray,
        box: Box,
        trackIndex: Int,
        movie: Movie,
        plan: Plan,
        timings: List<Timing>,
        chunkAt: List<Long>,
        movieDuration: Long,
        movieTimescale: Long,
    ): ByteArray? {
        if (box.type == "mvhd") {
            val copy = bytes.copyOfRange(box.start, box.end)
            val version = copy[8].toInt()
            if (version == 1) putU64(copy, 8 + 24, movieDuration) else putU32(copy, 8 + 16, movieDuration)
            return copy
        }
        if (trackIndex < 0) return null
        val kept = plan.kept[trackIndex]
        val timing = timings[trackIndex]
        val trackDurationMovie = timing.duration * movieTimescale / movie.tracks[trackIndex].timescale
        return when (box.type) {
            "tkhd" -> {
                val copy = bytes.copyOfRange(box.start, box.end)
                val version = copy[8].toInt()
                if (version == 1) putU64(copy, 8 + 28, trackDurationMovie)
                else putU32(copy, 8 + 20, trackDurationMovie)
                copy
            }
            "mdhd" -> {
                val copy = bytes.copyOfRange(box.start, box.end)
                val version = copy[8].toInt()
                if (version == 1) putU64(copy, 8 + 24, timing.duration)
                else putU32(copy, 8 + 16, timing.duration)
                copy
            }
            "elst" -> {
                // One entry, from the clip's zero: presentation offsets
                // live in ctts now, so no edit shifts anything.
                val payload = ByteBuffer.allocate(4 + 4 + 12).order(ByteOrder.BIG_ENDIAN)
                payload.putInt(0) // version/flags
                payload.putInt(1)
                payload.putInt(trackDurationMovie.coerceAtMost(0xFFFF_FFFFL).toInt())
                payload.putInt(0) // media_time
                payload.putShort(1) // rate
                payload.putShort(0)
                boxBytes("elst", payload.array())
            }
            "stts" -> {
                val runs = mutableListOf<Pair<Int, Long>>()
                for (sample in kept) {
                    val last = runs.lastOrNull()
                    if (last != null && last.second == sample.duration) {
                        runs[runs.lastIndex] = (last.first + 1) to last.second
                    } else {
                        runs += 1 to sample.duration
                    }
                }
                val plain = ByteBuffer.allocate(8 + runs.size * 8).order(ByteOrder.BIG_ENDIAN)
                plain.putInt(0); plain.putInt(runs.size)
                for ((n, delta) in runs) {
                    plain.putInt(n); plain.putInt(delta.toInt())
                }
                boxBytes("stts", plain.array())
            }
            "ctts" -> cttsBox(timing.ctts)
            "stss" -> {
                val syncAt = kept.indices.filter { kept[it].sync }
                val payload = ByteBuffer.allocate(8 + syncAt.size * 4).order(ByteOrder.BIG_ENDIAN)
                payload.putInt(0); payload.putInt(syncAt.size)
                for (i in syncAt) payload.putInt(i + 1)
                boxBytes("stss", payload.array())
            }
            "stsc" -> {
                val payload = ByteBuffer.allocate(8 + 12).order(ByteOrder.BIG_ENDIAN)
                payload.putInt(0); payload.putInt(1)
                payload.putInt(1); payload.putInt(kept.size)
                payload.putInt(kept.first().description)
                boxBytes("stsc", payload.array())
            }
            "stsz" -> {
                val payload = ByteBuffer.allocate(12 + kept.size * 4).order(ByteOrder.BIG_ENDIAN)
                payload.putInt(0); payload.putInt(0); payload.putInt(kept.size)
                for (sample in kept) payload.putInt(sample.size)
                boxBytes("stsz", payload.array())
            }
            "stco", "co64" -> {
                val at = chunkAt[trackIndex]
                if (at <= 0xFFFF_FFFFL) {
                    val payload = ByteBuffer.allocate(8 + 4).order(ByteOrder.BIG_ENDIAN)
                    payload.putInt(0); payload.putInt(1); payload.putInt(at.toInt())
                    boxBytes("stco", payload.array())
                } else {
                    val payload = ByteBuffer.allocate(8 + 8).order(ByteOrder.BIG_ENDIAN)
                    payload.putInt(0); payload.putInt(1); payload.putLong(at)
                    boxBytes("co64", payload.array())
                }
            }
            else -> null
        }
    }

    private fun cttsBox(ctts: LongArray): ByteArray {
        val runs = mutableListOf<Pair<Int, Long>>()
        for (value in ctts) {
            val last = runs.lastOrNull()
            if (last != null && last.second == value) runs[runs.lastIndex] = (last.first + 1) to value
            else runs += 1 to value
        }
        // Version 1: signed offsets, so a rebased track never wraps.
        val payload = ByteBuffer.allocate(8 + runs.size * 8).order(ByteOrder.BIG_ENDIAN)
        payload.putInt(0x0100_0000); payload.putInt(runs.size)
        for ((n, value) in runs) {
            payload.putInt(n); payload.putInt(value.toInt())
        }
        return boxBytes("ctts", payload.array())
    }

    private fun putU32(bytes: ByteArray, at: Int, value: Long) {
        ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt())
    }

    private fun putU64(bytes: ByteArray, at: Int, value: Long) {
        ByteBuffer.wrap(bytes, at, 8).order(ByteOrder.BIG_ENDIAN).putLong(value)
    }
}

/**
 * HTTP range access to one stream's file, with the headers its address
 * needs. A server that will not range (answers 200 to a range request)
 * is [Mp4Clip.Unsupported]: downloading the whole file to find the clip
 * is exactly what this must not do quietly.
 */
class RangeFetcher(
    private val url: String,
    private val userAgent: String?,
    private val cookies: String?,
    private val referrer: String?,
) {
    private fun open(start: Long, endInclusive: Long): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Range", "bytes=$start-$endInclusive")
        userAgent?.let { connection.setRequestProperty("User-Agent", it) }
        cookies?.let { connection.setRequestProperty("Cookie", it) }
        referrer?.let { connection.setRequestProperty("Referer", it) }
        return connection
    }

    private fun ranged(connection: HttpURLConnection): HttpURLConnection {
        val code = connection.responseCode
        if (code == HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw Mp4Clip.Unsupported("the server does not honour range requests")
        }
        if (code != 206) {
            connection.disconnect()
            throw IOException("HTTP $code")
        }
        return connection
    }

    /** The file's size, from a one-byte range. */
    fun size(): Long {
        val connection = ranged(open(0, 0))
        try {
            val range = connection.getHeaderField("Content-Range")
            val total = range?.substringAfterLast('/')?.toLongOrNull()
            connection.inputStream.use { it.readBytes() }
            return total?.takeIf { it > 0 } ?: throw Mp4Clip.Unsupported("the server gives no file size")
        } finally {
            connection.disconnect()
        }
    }

    /** At most [max] bytes of [start]..[endInclusive], for headers and the index. */
    fun fetch(start: Long, endInclusive: Long, max: Int): ByteArray {
        val want = endInclusive - start + 1
        if (want <= 0 || want > max) throw Mp4Clip.Unsupported("an index piece of $want bytes")
        val connection = ranged(open(start, endInclusive))
        try {
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size.toLong() != want) throw IOException("a short read (${bytes.size} of $want)")
            return bytes
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Appends [start]..[endInclusive] to [file] (which already holds the
     * span's first bytes, for a resume), reporting the file's length.
     * [stopping] is asked between chunks; true stops cleanly, keeping
     * what is on disk. Returns false when stopped.
     */
    fun downloadTo(
        start: Long,
        endInclusive: Long,
        file: File,
        stopping: () -> Boolean,
        progress: (Long) -> Unit,
    ): Boolean {
        var at = start
        while (at <= endInclusive) {
            if (stopping()) return false
            val chunkEnd = minOf(endInclusive, at + CHUNK - 1)
            val connection = ranged(open(at, chunkEnd))
            try {
                connection.inputStream.use { input ->
                    val base = file.length()
                    java.io.FileOutputStream(file, true).buffered().use { sink ->
                        val buffer = ByteArray(256 * 1024)
                        var got = 0L
                        while (true) {
                            if (stopping()) return false
                            val read = input.read(buffer)
                            if (read < 0) break
                            sink.write(buffer, 0, read)
                            got += read
                            progress(base + got)
                        }
                        if (got != chunkEnd - at + 1) {
                            throw IOException("a short chunk ($got of ${chunkEnd - at + 1})")
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            at = chunkEnd + 1
            progress(file.length())
        }
        return true
    }

    private companion object {
        const val CHUNK = 4L * 1024 * 1024
    }
}

/**
 * One stream's clip, end to end: index by range, the clip's byte span
 * down (resuming from [part]), the clip file written to [out].
 * [progress] gets (done, total) of the span — the clip's size, not the
 * whole file's. False means stopped; the part stays for a resume.
 */
object ClipFetcher {
    fun fetch(
        url: String,
        userAgent: String?,
        cookies: String?,
        referrer: String?,
        clip: ClipRange,
        part: File,
        out: File,
        stopping: () -> Boolean,
        progress: (done: Long, total: Long) -> Unit,
    ): Boolean {
        if (out.isFile && out.length() > 0) return true // written before a stop
        val fetcher = RangeFetcher(url, userAgent, cookies, referrer)
        val fileSize = fetcher.size()
        var ftyp: ByteArray? = null
        var moov: ByteArray? = null
        var at = 0L
        var guard = 0
        while (at + 8 <= fileSize && guard++ < 64) {
            if (stopping()) return false
            val head = fetcher.fetch(at, minOf(at + 15, fileSize - 1), 16)
            var size = ByteBuffer.wrap(head, 0, 4).order(ByteOrder.BIG_ENDIAN)
                .int.toLong() and 0xFFFF_FFFFL
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            if (size == 1L) {
                if (head.size < 16) throw Mp4Clip.Unsupported("a broken $type box")
                size = ByteBuffer.wrap(head, 8, 8).order(ByteOrder.BIG_ENDIAN).long
            } else if (size == 0L) {
                size = fileSize - at
            }
            if (size < 8 || at + size > fileSize) throw Mp4Clip.Unsupported("a broken $type box")
            when (type) {
                "ftyp" -> ftyp = fetcher.fetch(at, at + size - 1, 4096)
                "moof" -> throw Mp4Clip.Unsupported("fragmented MP4 (moof)")
                "moov" -> moov = fetcher.fetch(at, at + size - 1, MAX_INDEX)
            }
            if (moov != null && ftyp != null) break
            at += size
        }
        val movie = Mp4Clip.parseMovie(
            ftyp ?: throw Mp4Clip.Unsupported("not an MP4 file (no ftyp)"),
            moov ?: throw Mp4Clip.Unsupported("no index (moov) in this file"),
        )
        val plan = Mp4Clip.plan(movie, clip)
        if (plan.spanEnd > fileSize) throw Mp4Clip.Unsupported("the index points past the file")
        part.parentFile?.mkdirs()
        if (part.isFile && part.length() > plan.spanBytes) part.delete()
        val have = if (part.isFile) part.length() else 0L
        progress(have, plan.spanBytes)
        if (have < plan.spanBytes) {
            val done = fetcher.downloadTo(
                plan.spanStart + have, plan.spanEnd - 1, part, stopping,
            ) { progress(it, plan.spanBytes) }
            if (!done) return false
        }
        if (part.length() != plan.spanBytes) {
            throw IOException("the part is ${part.length()} of ${plan.spanBytes} bytes")
        }
        Mp4Clip.write(movie, plan, part, out)
        part.delete()
        progress(plan.spanBytes, plan.spanBytes)
        return true
    }

    private const val MAX_INDEX = 128 * 1024 * 1024
}
