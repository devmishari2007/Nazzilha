package io.github.motalim_ai.zajil.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TimesTest {
    @Test
    fun arabic_durations_read_as_words() {
        assertEquals("ثانية", Times.duration(400, arabic = true))
        assertEquals("45 ثانية", Times.duration(45_000, arabic = true))
        assertEquals("دقيقة", Times.duration(60_000, arabic = true))
        assertEquals("دقيقتان", Times.duration(120_000, arabic = true))
        assertEquals("3 دقائق", Times.duration(180_000, arabic = true))
        assertEquals("12 دقيقة", Times.duration(12 * 60_000L, arabic = true))
        assertEquals("ساعة", Times.duration(60 * 60_000L, arabic = true))
        assertEquals("ساعة و5 دقائق", Times.duration(65 * 60_000L, arabic = true))
        assertEquals("ساعتان", Times.duration(2 * 60 * 60_000L, arabic = true))
        assertEquals("يومان", Times.duration(2 * 24 * 60 * 60_000L, arabic = true))
    }

    @Test
    fun english_durations_read_as_words() {
        assertEquals("1 second", Times.duration(1_000, arabic = false))
        assertEquals("3 minutes", Times.duration(180_000, arabic = false))
        assertEquals("1 hour 5 minutes", Times.duration(65 * 60_000L, arabic = false))
        assertEquals("2 days", Times.duration(2 * 24 * 60 * 60_000L, arabic = false))
    }

    @Test
    fun a_negative_span_never_reads_negative() {
        assertEquals("ثانية", Times.duration(-5_000, arabic = true))
    }
}
