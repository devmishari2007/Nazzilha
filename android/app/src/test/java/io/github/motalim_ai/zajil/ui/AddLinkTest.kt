package io.github.motalim_ai.zajil.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.3: the add sheet's buttons were dead on anything but a bare link. */
class AddLinkTest {
    @Test
    fun a_bare_link_is_itself() {
        assertEquals("https://example.com/files/a.zip", extractLink("https://example.com/files/a.zip"))
        assertEquals("https://example.com/files/a.zip", extractLink("  https://example.com/files/a.zip  "))
    }

    @Test
    fun the_link_inside_shared_arabic_text() {
        assertEquals(
            "https://example.com/files/a.zip?x=1",
            extractLink("شوف الملف ده: https://example.com/files/a.zip?x=1، حلو جدًا."),
        )
        assertEquals(
            "https://youtu.be/abc123",
            extractLink("حمّل ذا الفيديو https://youtu.be/abc123 بسرعة"),
        )
    }

    @Test
    fun brackets_quotes_and_sentence_punctuation_are_not_the_link() {
        assertEquals("http://example.com/a", extractLink("(http://example.com/a)"))
        assertEquals("https://example.com/b", extractLink("«https://example.com/b»"))
        assertEquals("https://example.com/c.zip", extractLink("الرابط: https://example.com/c.zip."))
    }

    @Test
    fun a_scheme_broken_by_spaces_and_invisible_marks() {
        assertEquals(
            "https://example.com/a.zip",
            extractLink("https : // example.com/a.zip"),
        )
        assertEquals(
            "https://example.com/a.zip",
            extractLink("\u200Fhttps://example.com/a.zip\u200B"),
        )
    }

    @Test
    fun a_link_without_a_scheme_gets_https() {
        assertEquals("https://www.example.com/file.zip", extractLink("www.example.com/file.zip"))
        assertEquals("https://example.com/file.zip", extractLink("حمّل من example.com/file.zip"))
        assertEquals("https://example.com", extractLink("example.com"))
        assertEquals("https://example.com/watch?v=1", extractLink("example.com/watch?v=1"))
        assertEquals("https://example.com:8443/a.zip", extractLink("example.com:8443/a.zip"))
    }

    @Test
    fun no_link_is_null_so_the_sheet_can_say_so() {
        assertNull(extractLink(""))
        assertNull(extractLink("   "))
        assertNull(extractLink("نص بلا أي رابط"))
        assertNull(extractLink("movie.mp4"))
        assertNull(extractLink("archive.zip"))
        assertNull(extractLink("ftp://example.com/file"))
        assertNull(extractLink("https://"))
    }

    @Test
    fun is_link_is_strict_about_scheme_host_and_spaces() {
        assertTrue(isLink("https://example.com/a.zip"))
        assertTrue(isLink("http://192.168.1.5:8080/a.zip"))
        assertFalse(isLink("example.com/a.zip"))
        assertFalse(isLink("https://example.com/a b.zip"))
        assertFalse(isLink("https:///a.zip"))
        assertFalse(isLink("نص https://example.com/a.zip"))
        assertFalse(isLink(""))
    }
}
