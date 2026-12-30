package io.github.motalim_ai.zajil.video

import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Duplicates
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.Stream
import io.github.motalim_ai.zajil.downloads.VideoJob
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipTest {
    @Test
    fun a_clip_inside_the_video_is_kept_and_the_whole_video_is_not_a_clip() {
        val duration = 600_000L
        assertEquals(ClipRange(60_000, 150_000), ClipRange(60_000, 150_000).clamped(duration))
        // The untouched slider: the whole video, so nothing is cut.
        assertNull(ClipRange(0, duration).clamped(duration))
        assertNull(ClipRange(200, duration - 200).clamped(duration))
        // Past the end is pulled back in; too short or unknown is no clip.
        assertEquals(ClipRange(590_000, duration), ClipRange(590_000, 900_000).clamped(duration))
        assertNull(ClipRange(60_000, 60_500).clamped(duration))
        assertNull(ClipRange(0, 60_000).clamped(null))
        assertNull(ClipRange(0, 5_000).clamped(8_000))
    }

    @Test
    fun the_estimated_size_is_the_clips_share_of_the_whole() {
        val clip = ClipRange(60_000, 150_000)
        assertEquals(15_000_000L, clip.estimateSize(100_000_000, 600_000))
        assertNull(clip.estimateSize(null, 600_000))
        assertNull(clip.estimateSize(100_000_000, null))
        assertEquals("1:00–2:30", clip.label())
        assertEquals("1:02:09", ClipRange.clock(3_729_000))
    }

    @Test
    fun an_srt_is_cut_to_the_clip_and_re_timed_from_zero() {
        val srt = """
            1
            00:00:10,000 --> 00:00:20,000
            before

            2
            00:00:55,000 --> 00:01:05,000
            overlapping the start

            3
            00:01:30,000 --> 00:01:40,000
            inside

            4
            00:02:25,000 --> 00:02:40,000
            overlapping the end

            5
            00:03:00,000 --> 00:03:10,000
            after
        """.trimIndent()
        val cut = ClipSubtitles.trim(srt, "srt", ClipRange(60_000, 150_000))
        assertEquals(
            """
            1
            00:00:00,000 --> 00:00:05,000
            overlapping the start

            2
            00:00:30,000 --> 00:00:40,000
            inside

            3
            00:01:25,000 --> 00:01:30,000
            overlapping the end

            """.trimIndent() + "\n",
            cut,
        )
    }

    @Test
    fun a_vtt_keeps_its_header_and_dot_times() {
        val vtt = """
            WEBVTT

            00:01:10.500 --> 00:01:12.000
            inside

            00:05:00.000 --> 00:05:02.000
            after
        """.trimIndent()
        val cut = ClipSubtitles.trim(vtt, "vtt", ClipRange(60_000, 150_000))
        assertTrue(cut.startsWith("WEBVTT\n\n"))
        assertTrue("00:00:10.500 --> 00:00:12.000" in cut)
        assertTrue("after" !in cut)
    }

    @Test
    fun a_clip_is_not_a_duplicate_of_the_whole_or_of_another_clip() {
        val page = "https://www.youtube.com/watch?v=abc123"
        val whole = Download(id = 1, url = page, status = Status.Done)
        val clipA = ClipLinks.marked(page, ClipRange(60_000, 150_000))
        val clipB = ClipLinks.marked(page, ClipRange(200_000, 260_000))
        // The whole video in the list does not block a clip of it, nor
        // does one clip block another; the same clip again is a duplicate.
        assertNull(Duplicates.match(listOf(whole), clipA))
        val savedClip = Download(id = 2, url = clipA, status = Status.Done)
        assertNull(Duplicates.match(listOf(savedClip), clipB))
        assertNull(Duplicates.match(listOf(savedClip), page))
        assertNotNull(Duplicates.match(listOf(savedClip), clipA))
        // The mark comes off cleanly before the page is read again.
        assertEquals(page, ClipLinks.unmarked(clipA))
        assertEquals(
            "https://example.com/v?x=1",
            ClipLinks.unmarked(ClipLinks.marked("https://example.com/v?x=1", ClipRange(0, 5_000))),
        )
        assertEquals(
            "https://example.com/v#t=3",
            ClipLinks.unmarked(ClipLinks.marked("https://example.com/v#t=3", ClipRange(0, 5_000))),
        )
    }

    @Test
    fun the_clip_survives_the_list_on_disk_and_old_lists_have_none() {
        val job = VideoJob(
            title = "title [مقطع 1:00–2:30]",
            container = Container.Mp4,
            streams = listOf(Stream("137", "https://v/137", "video.mp4", null, video = true)),
            choice = "1080p · مقطع 1:00–2:30",
            clipStartMs = 60_000,
            clipEndMs = 150_000,
        )
        val back = VideoJob.fromJson(JSONObject(job.toJson().toString()))
        assertEquals(ClipRange(60_000, 150_000), back.clip)
        // A job saved before 1.7: no clip fields, no clip.
        val old = JSONObject(job.toJson().toString()).apply {
            remove("clip_start_ms")
            remove("clip_end_ms")
        }
        assertNull(VideoJob.fromJson(old).clip)
    }

    @Test
    fun the_reading_stages_follow_the_elapsed_seconds() {
        assertEquals(0, readStage(0))
        assertEquals(0, readStage(7))
        assertEquals(1, readStage(8))
        assertEquals(1, readStage(29))
        assertEquals(2, readStage(30))
        assertEquals(2, readStage(59))
        assertEquals(3, readStage(60))
        assertEquals(3, readStage(150))
    }
}
