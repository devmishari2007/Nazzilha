package io.github.motalim_ai.zajil.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstagramLinksTest {
    @Test
    fun every_post_shape_canonicalizes_to_one() {
        val reel = "https://www.instagram.com/reel/DhTb6EnI8nv/"
        assertEquals(reel, InstagramLinks.canonical("https://www.instagram.com/reel/DhTb6EnI8nv/?igsh=abc"))
        assertEquals(reel, InstagramLinks.canonical("https://instagram.com/reels/DhTb6EnI8nv/"))
        assertEquals(reel, InstagramLinks.canonical("https://www.instagram.com/some.user/reel/DhTb6EnI8nv/"))
        assertEquals(
            "https://www.instagram.com/p/DhTb6EnI8nv/",
            InstagramLinks.canonical("https://www.instagram.com/some.user/p/DhTb6EnI8nv/?img_index=2"),
        )
        // Not a post: unchanged.
        val story = "https://www.instagram.com/stories/some.user/123/"
        assertEquals(story, InstagramLinks.canonical(story))
        val other = "https://www.youtube.com/watch?v=x"
        assertEquals(other, InstagramLinks.canonical(other))
    }

    @Test
    fun the_other_shape_for_one_retry() {
        assertEquals(
            "https://www.instagram.com/p/DhTb6EnI8nv/",
            InstagramLinks.alternate("https://www.instagram.com/reel/DhTb6EnI8nv/"),
        )
        assertEquals(
            "https://www.instagram.com/reel/DhTb6EnI8nv/",
            InstagramLinks.alternate("https://www.instagram.com/p/DhTb6EnI8nv/"),
        )
        assertNull(InstagramLinks.alternate("https://www.instagram.com/tv/DhTb6EnI8nv/"))
        assertNull(InstagramLinks.alternate("https://example.com/reel/x/"))
    }
}
