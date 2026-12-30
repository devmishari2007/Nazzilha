package io.github.motalim_ai.zajil.downloads

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VisiblePartTest {
    @Test
    fun rangesComeFromEngineState() {
        val dir = Files.createTempDirectory("visible").toFile()
        val part = File(dir, "a.zip.zajil-part").apply { writeBytes(ByteArray(100)) }
        val state = File(dir, "a.zip.zajil-state").apply {
            writeText(
                """{"segments":[{"start":0,"end":49,"done":50},{"start":50,"end":99,"done":10}]}""",
            )
        }
        assertEquals(listOf(0L to 50L, 50L to 10L), VisiblePart.rangesOf(state, part))
        dir.deleteRecursively()
    }

    @Test
    fun sameFileChecksSize() {
        assertTrue(LinkRefresh.sameFile(1000, 1000, "a.zip", "a.zip"))
        assertTrue(LinkRefresh.sameFile(1000, null, "a.zip", null))
        assertTrue(LinkRefresh.sameFile(null, 500, null, null))
        assertFalse(LinkRefresh.sameFile(1000, 2000, "a.zip", "b.zip"))
    }

    @Test
    fun staleAfterFailureOrAnHour() {
        val now = 10_000_000L
        assertTrue(LinkRefresh.stale(now, now, failed = true))
        assertTrue(LinkRefresh.stale(now - 3_700_000, now, failed = false))
        assertFalse(LinkRefresh.stale(now - 60_000, now, failed = false))
        assertFalse(LinkRefresh.stale(null, now, failed = false))
    }

    @Test
    fun noteStripsSignedLink() {
        assertEquals(
            "https://example.com/file.zip",
            StateNote.stripLink("https://example.com/file.zip?sig=secret#x"),
        )
    }

    @Test
    fun rebuiltStateChecksumIsCanonical() {
        val segments = JSONArray().put(
            JSONObject().put("start", 0).put("end", 99).put("done", 40),
        )
        val text = StateNote.build(
            url = "https://example.com/file.zip",
            contentLength = 100,
            acceptRanges = true,
            validator = null,
            segments = segments,
            nowIso = "2026-12-25T00:00:00Z",
        )
        val state = JSONObject(text)
        assertEquals(StateNote.checksum(state), state.getString("checksum"))
        assertTrue(state.getString("checksum").startsWith("sha256:"))
        // Canonical form: sorted keys, compact.
        assertEquals(
            """{"a":1,"b":[true,null,"x"]}""",
            StateNote.canonical(JSONObject("""{"b":[true,null,"x"],"a":1}""")),
        )
    }

    @Test
    fun remoteZipDirectoryParses() {
        // One central-directory entry, built by hand.
        val name = "dir/file.txt".toByteArray()
        val bytes = ByteArray(46 + name.size)
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0, 0x02014b50)
        buffer.putShort(10, 8)
        buffer.putInt(20, 50)
        buffer.putInt(24, 120)
        buffer.putShort(28, name.size.toShort())
        buffer.putInt(42, 0)
        name.copyInto(bytes, 46)
        val entries = RemoteZip.parseDirectory(bytes, 1)
        assertEquals(1, entries.size)
        assertEquals("dir/file.txt", entries[0].name)
        assertEquals(120L, entries[0].size)
        assertTrue(entries[0].supported)
    }
}

class LinkRefresh183Test {
    @org.junit.Test
    fun videoWithBytesAlwaysRefreshesOnResume() {
        val now = 10_000_000_000L
        // Paused a minute ago after ten hours: links are ten hours old.
        org.junit.Assert.assertTrue(
            LinkRefresh.refreshOnResume(true, 950_000_000, now - 60_000, now, false),
        )
        org.junit.Assert.assertFalse(
            LinkRefresh.refreshOnResume(true, 0, now - 60_000, now, false),
        )
        org.junit.Assert.assertFalse(
            LinkRefresh.refreshOnResume(false, 950_000_000, now - 60_000, now, false),
        )
        org.junit.Assert.assertTrue(
            LinkRefresh.refreshOnResume(false, 10, now - 60_000, now, true),
        )
    }

    @org.junit.Test
    fun relinkAttemptsAndBackoff() {
        org.junit.Assert.assertTrue(LinkRefresh.relinkAllowed(0))
        org.junit.Assert.assertTrue(LinkRefresh.relinkAllowed(2))
        org.junit.Assert.assertFalse(LinkRefresh.relinkAllowed(3))
        org.junit.Assert.assertEquals(5_000L, LinkRefresh.relinkBackoffMs(0))
        org.junit.Assert.assertEquals(10_000L, LinkRefresh.relinkBackoffMs(1))
        org.junit.Assert.assertEquals(40_000L, LinkRefresh.relinkBackoffMs(9))
    }

    @org.junit.Test
    fun sameStreamByIdThenByShape() {
        val candidates = listOf(
            Triple("137", 1080, 1_000_000L),
            Triple("140", null, 50_000L),
        )
        val exts = listOf("mp4", "m4a")
        org.junit.Assert.assertEquals(
            0, LinkRefresh.sameStream("137", null, "mp4", 1_000_000, candidates, exts),
        )
        // Id changed between reads: same container and size still matches.
        org.junit.Assert.assertEquals(
            0, LinkRefresh.sameStream("999", null, "mp4", 1_000_000, candidates, exts),
        )
        // A different size is a different file: no match, bytes are kept.
        org.junit.Assert.assertNull(
            LinkRefresh.sameStream("999", null, "mp4", 2_000_000, candidates, exts),
        )
    }
}
