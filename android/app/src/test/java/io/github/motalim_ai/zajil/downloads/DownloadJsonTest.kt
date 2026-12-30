package io.github.motalim_ai.zajil.downloads

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadJsonTest {
    @Test
    fun a_complete_download_not_saved_stays_so_after_a_restart() {
        val unsaved = Download(id = 7, url = "https://example.com/a.zip", status = Status.Failed, file = "/data/a.zip", unsaved = true)
        val read = Download.fromJson(JSONObject(unsaved.toJson().toString()))
        assertTrue(read.unsaved)
        assertEquals(unsaved, read)
    }

    @Test
    fun times_and_thumbnail_survive_a_restart() {
        val download = Download(
            id = 9, url = "https://example.com/v.mp4", status = Status.Done,
            addedAt = 1_000, startedAt = 2_000, statusAt = 5_000, finishedAt = 5_000,
            thumbnail = "https://example.com/poster.jpg",
        )
        assertEquals(download, Download.fromJson(JSONObject(download.toJson().toString())))
    }

    @Test
    fun a_download_from_before_times_infers_its_status_time() {
        // 1.1 kept added/finished only: the status time is the finish,
        // never an invented now, and the start stays unknown.
        val old = JSONObject().put("id", 3).put("url", "https://example.com/t.mp4")
            .put("status", "Done").put("added_at", 1_000).put("finished_at", 9_000)
        val read = Download.fromJson(old)
        assertEquals(9_000L, read.statusAt)
        assertEquals(null, read.startedAt)
        assertEquals(null, read.thumbnail)
    }

    @Test
    fun a_list_from_before_the_field_reads_as_saved() {
        val old = JSONObject().put("id", 1).put("url", "https://example.com/b.zip").put("status", "Done")
        assertFalse(Download.fromJson(old).unsaved)
    }
}
