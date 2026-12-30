package io.github.motalim_ai.zajil.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DuplicatesTest {
    private fun download(id: Long, url: String, name: String? = null, total: Long? = null) =
        Download(id = id, url = url, status = Status.Done, chosenName = name, total = total)

    @Test
    fun the_same_link_with_tracking_is_a_duplicate() {
        val list = listOf(download(1, "https://www.instagram.com/reel/ABC/?igsh=xyz"))
        assertNotNull(Duplicates.match(list, "https://instagram.com/reel/ABC?utm_source=share"))
        assertNull(Duplicates.match(list, "https://instagram.com/reel/OTHER"))
    }

    @Test
    fun the_same_name_and_size_is_a_duplicate() {
        val list = listOf(download(1, "https://a.example/file.zip", name = "file.zip", total = 100))
        assertNotNull(Duplicates.match(list, "https://b.example/other", name = "file.zip", size = 100))
        assertNull(Duplicates.match(list, "https://b.example/other", name = "file.zip", size = 101))
        assertNull(Duplicates.match(list, "https://b.example/other", name = "file.zip"))
    }

    @Test
    fun a_renamed_copy_keeps_its_extension() {
        assertEquals("video (2).mp4", Duplicates.renamed("video.mp4"))
        assertEquals("archive (2)", Duplicates.renamed("archive"))
        assertEquals("instagram.com/stories/user", Duplicates.canonical("https://www.instagram.com/stories/user/?igsh=1"))
    }
}
