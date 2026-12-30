package io.github.motalim_ai.zajil.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewersTest {
    @Test
    fun files_open_in_their_viewer() {
        assertEquals(ViewerKind.Video, Viewers.of("movie.MP4"))
        assertEquals(ViewerKind.Image, Viewers.of("photo.webp"))
        assertEquals(ViewerKind.Audio, Viewers.of("song.opus"))
        assertEquals(ViewerKind.Archive, Viewers.of("pack.zip"))
        assertEquals(ViewerKind.Text, Viewers.of("notes.md"))
        assertEquals(ViewerKind.Pdf, Viewers.of("doc.pdf"))
        assertEquals(ViewerKind.Apk, Viewers.of("app.apk"))
        assertEquals(ViewerKind.Other, Viewers.of("disk.iso"))
    }

    @Test
    fun zip_entries_cannot_escape() {
        assertEquals("a/b.txt", Viewers.safeEntryPath("a/b.txt"))
        assertNull(Viewers.safeEntryPath("../evil.txt"))
        assertNull(Viewers.safeEntryPath("a/../../evil.txt"))
        assertNull(Viewers.safeEntryPath("/etc/passwd"))
        assertNull(Viewers.safeEntryPath("C:/evil.txt"))
        assertNull(Viewers.safeEntryPath(""))
    }
}

class PlayableFormatsTest {
    @org.junit.Test
    fun playableContainers() {
        listOf("a.mkv", "a.webm", "a.mov", "a.ts", "a.mp4", "a.3gp").forEach {
            org.junit.Assert.assertEquals(ViewerKind.Video, Viewers.of(it))
            org.junit.Assert.assertTrue(PlayableFormats.isPlayable(it))
        }
        listOf("a.mp3", "a.flac", "a.opus", "a.m4a", "a.wav", "a.ogg").forEach {
            org.junit.Assert.assertEquals(ViewerKind.Audio, Viewers.of(it))
            org.junit.Assert.assertTrue(PlayableFormats.isPlayable(it))
        }
        listOf("a.avi", "a.flv", "a.wmv", "a.wma").forEach {
            org.junit.Assert.assertFalse(PlayableFormats.isPlayable(it))
        }
        org.junit.Assert.assertTrue(PlayableFormats.unsupportedNote("a.avi").contains("AVI"))
    }
}
