package io.github.motalim_ai.zajil.downloads

import io.github.motalim_ai.zajil.video.ClipRange
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The clip-by-range logic (1.8.2) on a synthetic MP4 built here: a
 * picture track (1s samples, a keyframe every 4s, presentation offset)
 * and a sound track, chunks interleaved in one mdat. No network.
 */
class ClipDownloadTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(8 + payload.size)
        out.put(type.toByteArray(Charsets.ISO_8859_1))
        out.put(payload)
        return out.array()
    }

    private fun fullBox(type: String, version: Int, body: ByteArray): ByteArray =
        box(type, byteArrayOf(version.toByte(), 0, 0, 0) + body)

    private fun ints(vararg values: Int): ByteArray {
        val out = ByteBuffer.allocate(values.size * 4).order(ByteOrder.BIG_ENDIAN)
        values.forEach(out::putInt)
        return out.array()
    }

    private class TrackSpec(
        val handler: String,
        val timescale: Int,
        val sampleCount: Int,
        val sampleDuration: Int,
        val sampleSize: Int,
        val keyEvery: Int, // 0: every sample sync (no stss)
        val ctts: Int,
        val samplesPerChunk: Int,
    )

    /** A whole MP4: ftyp, moov (index first), mdat with interleaved chunks. */
    private fun syntheticMp4(): ByteArray {
        val video = TrackSpec("vide", 1000, 20, 1000, 100, keyEvery = 4, ctts = 40, samplesPerChunk = 2)
        val audio = TrackSpec("soun", 1000, 40, 500, 20, keyEvery = 0, ctts = 0, samplesPerChunk = 4)
        val tracks = listOf(video, audio)
        val ftyp = box("ftyp", "isom".toByteArray() + ints(512) + "isomiso2".toByteArray())

        fun trak(spec: TrackSpec, chunkOffsets: List<Int>): ByteArray {
            val mdhd = fullBox("mdhd", 0, ints(0, 0, spec.timescale, spec.sampleCount * spec.sampleDuration) + ByteArray(4))
            val hdlr = fullBox("hdlr", 0, ints(0) + spec.handler.toByteArray() + ByteArray(12))
            val stts = fullBox("stts", 0, ints(1, spec.sampleCount, spec.sampleDuration))
            val ctts = if (spec.ctts == 0) ByteArray(0)
                else fullBox("ctts", 0, ints(1, spec.sampleCount, spec.ctts))
            val stss = if (spec.keyEvery == 0) ByteArray(0) else {
                val keys = (0 until spec.sampleCount step spec.keyEvery).map { it + 1 }
                fullBox("stss", 0, ints(keys.size) + ints(*keys.toIntArray()))
            }
            val stsc = fullBox("stsc", 0, ints(1, 1, spec.samplesPerChunk, 1))
            val stsz = fullBox("stsz", 0, ints(0, spec.sampleCount) + ints(*IntArray(spec.sampleCount) { spec.sampleSize }))
            val stco = fullBox("stco", 0, ints(chunkOffsets.size) + ints(*chunkOffsets.toIntArray()))
            val stbl = box("stbl", stts + ctts + stss + stsc + stsz + stco)
            val minf = box("minf", stbl)
            val mdia = box("mdia", mdhd + hdlr + minf)
            val tkhd = fullBox("tkhd", 0, ints(0, 0, 1, 0, spec.sampleCount * spec.sampleDuration) + ByteArray(52))
            return box("trak", tkhd + mdia)
        }

        // Chunk layout is decided before the moov size is known; build the
        // moov twice (offsets are fixed-width, so its size never changes).
        fun moov(chunkOffsets: List<List<Int>>): ByteArray {
            val mvhd = fullBox("mvhd", 0, ints(0, 0, 1000, 20_000) + ByteArray(80))
            return box("moov", mvhd + tracks.mapIndexed { i, spec -> trak(spec, chunkOffsets[i]) }
                .fold(ByteArray(0)) { a, b -> a + b })
        }
        val placeholder = tracks.map { spec ->
            List(spec.sampleCount / spec.samplesPerChunk) { 0 }
        }
        val moovSize = moov(placeholder).size
        var cursor = ftyp.size + moovSize + 8 // mdat header
        val offsets = tracks.map { mutableListOf<Int>() }
        val mdatPayload = mutableListOf<ByteArray>()
        // Interleave: one video chunk, one audio chunk, repeat. Sample
        // bytes are filled with their global sample number, so a test
        // can tell exactly which samples a file holds.
        val chunkCount = tracks.maxOf { it.sampleCount / it.samplesPerChunk }
        for (chunk in 0 until chunkCount) {
            for ((t, spec) in tracks.withIndex()) {
                if (chunk >= spec.sampleCount / spec.samplesPerChunk) continue
                offsets[t] += cursor
                repeat(spec.samplesPerChunk) { s ->
                    val sample = chunk * spec.samplesPerChunk + s
                    val bytes = ByteArray(spec.sampleSize) { (sample + 1).toByte() }
                    mdatPayload += bytes
                    cursor += bytes.size
                }
            }
        }
        val mdat = box("mdat", mdatPayload.fold(ByteArray(0)) { a, b -> a + b })
        return ftyp + moov(offsets) + mdat
    }

    private fun parse(bytes: ByteArray): Mp4Clip.Movie {
        val ftypSize = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        val moovSize = ByteBuffer.wrap(bytes, ftypSize, 4).order(ByteOrder.BIG_ENDIAN).int
        return Mp4Clip.parseMovie(
            bytes.copyOfRange(0, ftypSize),
            bytes.copyOfRange(ftypSize, ftypSize + moovSize),
        )
    }

    @Test
    fun the_plan_keeps_only_the_clips_samples_from_the_keyframe() {
        val movie = parse(syntheticMp4())
        assertEquals(2, movie.tracks.size)
        assertEquals(20, movie.tracks[0].samples.size)
        assertEquals(40, movie.tracks[1].samples.size)
        // 5s..9s: picture starts at the 4s keyframe, ends before 9s.
        val plan = Mp4Clip.plan(movie, ClipRange(5_000, 9_000))
        assertEquals(5, plan.kept[0].size) // samples 4,5,6,7,8
        assertTrue(plan.kept[0].first().sync)
        assertEquals(8, plan.kept[1].size) // sound 5.0s..9.0s in 0.5s samples
        // The span is a small part of the whole file, not the whole file.
        val whole = syntheticMp4().size
        assertTrue("span ${plan.spanBytes} of $whole", plan.spanBytes < whole / 2)
        assertTrue(plan.sampleBytes <= plan.spanBytes)
    }

    @Test
    fun the_written_clip_reparses_with_rebased_times_and_its_own_bytes() {
        val bytes = syntheticMp4()
        val movie = parse(bytes)
        val plan = Mp4Clip.plan(movie, ClipRange(5_000, 9_000))
        val dir = java.nio.file.Files.createTempDirectory("clip-test").toFile()
        try {
            val span = File(dir, "span.part").apply {
                writeBytes(bytes.copyOfRange(plan.spanStart.toInt(), plan.spanEnd.toInt()))
            }
            val out = File(dir, "clip.mp4")
            Mp4Clip.write(movie, plan, span, out)
            val clipBytes = out.readBytes()
            // Far smaller than the whole: only the clip came down.
            assertTrue(clipBytes.size < bytes.size / 2)
            val reparsed = parse(clipBytes)
            assertEquals(5, reparsed.tracks[0].samples.size)
            assertEquals(8, reparsed.tracks[1].samples.size)
            // Times rebase to the clip's zero, picture/sound in step:
            // picture's first frame shows at 0 (its 40ms offset kept
            // relative), sound starts 0.96s in (5.0 - 4.04).
            val videoFirst = reparsed.tracks[0].samples.minOf { it.cts }
            val audioFirst = reparsed.tracks[1].samples.minOf { it.cts }
            assertEquals(0L, videoFirst)
            assertEquals(960L, audioFirst)
            // Chunk offsets point at the kept samples' own bytes:
            // picture sample 4 (filled with 5), sound sample 10 (11).
            val v = reparsed.tracks[0].samples.first()
            assertEquals(5, clipBytes[v.offset.toInt()].toInt())
            val a = reparsed.tracks[1].samples.first()
            assertEquals(11, clipBytes[a.offset.toInt()].toInt())
            // Every kept sample's bytes are inside the file.
            for (track in reparsed.tracks) {
                for (sample in track.samples) {
                    assertTrue(sample.offset + sample.size <= clipBytes.size)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun a_clip_at_the_start_and_sound_only_work() {
        val movie = parse(syntheticMp4())
        val plan = Mp4Clip.plan(movie, ClipRange(0, 3_000))
        assertEquals(3, plan.kept[0].size)
        assertEquals(6, plan.kept[1].size)
        assertEquals(movie.tracks[0].samples.first().offset, plan.spanStart)
    }

    @Test
    fun unsupported_sources_are_refused_not_downloaded_whole() {
        assertTrue(Mp4Clip.supportedExt("mp4"))
        assertTrue(Mp4Clip.supportedExt("m4a"))
        assertTrue(!Mp4Clip.supportedExt("webm"))
        assertTrue(!Mp4Clip.supportedExt("mkv"))
        // Fragmented MP4 (mvex) has no plain index to range over.
        val ftyp = box("ftyp", "isom".toByteArray() + ints(512))
        val moov = box("moov", box("mvex", ByteArray(0)))
        assertThrows(Mp4Clip.Unsupported::class.java) { Mp4Clip.parseMovie(ftyp, moov) }
        // A clip past the end keeps nothing and says so.
        val movie = parse(syntheticMp4())
        assertThrows(Mp4Clip.Unsupported::class.java) {
            Mp4Clip.plan(movie, ClipRange(60_000, 70_000))
        }
    }
}
