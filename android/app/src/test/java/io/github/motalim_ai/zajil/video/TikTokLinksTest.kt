package io.github.motalim_ai.zajil.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokLinksTest {
    @Test
    fun shortLinksAreKnown() {
        assertTrue(TikTokLinks.isShort("https://vm.tiktok.com/ZMabc123/"))
        assertTrue(TikTokLinks.isShort("https://vt.tiktok.com/ZSxyz789"))
        assertFalse(TikTokLinks.isShort("https://www.tiktok.com/@user/video/1234567890"))
        assertFalse(TikTokLinks.isShort("https://vm.tiktok.com/"))
        assertTrue(VideoPages.isVideoPage("https://vm.tiktok.com/ZMabc123/"))
    }

    @Test
    fun sharedTextYieldsTheCleanLink() {
        assertEquals(
            "https://vm.tiktok.com/ZMabc123/",
            TikTokLinks.fromSharedText("شوف ذا الفيديو https://vm.tiktok.com/ZMabc123/ رهيب"),
        )
        assertEquals(
            "https://www.tiktok.com/@user/video/1234567890",
            TikTokLinks.fromSharedText("Check out this video! https://www.tiktok.com/@user/video/1234567890?is_from_webapp=1&sender_device=pc"),
        )
        assertNull(TikTokLinks.fromSharedText("لا رابط هنا"))
    }

    @Test
    fun canonicalStripsTrackingFromVideoPagesOnly() {
        assertEquals(
            "https://www.tiktok.com/@user/video/1234567890",
            TikTokLinks.canonical("https://m.tiktok.com/@user/video/1234567890?_r=1&_t=abc#frag"),
        )
        assertEquals(
            "https://www.tiktok.com/@user/photo/1234567890",
            TikTokLinks.canonical("https://www.tiktok.com/@user/photo/1234567890?lang=ar"),
        )
        // A short link keeps its code; only the redirect knows the video.
        assertEquals("https://vm.tiktok.com/ZMabc123/", TikTokLinks.canonical("https://vm.tiktok.com/ZMabc123"))
        // Other sites pass through untouched.
        assertEquals(
            "https://www.youtube.com/watch?v=abc&t=5",
            TikTokLinks.canonical("https://www.youtube.com/watch?v=abc&t=5"),
        )
    }

    @Test
    fun cookieLookupCoversTheWwwSite() {
        val urls = TikTokLinks.cookieUrls("https://vm.tiktok.com/ZMabc123/")
        assertEquals("https://vm.tiktok.com/ZMabc123/", urls.first())
        assertTrue("https://www.tiktok.com/" in urls)
        assertEquals(listOf("https://example.com/x"), TikTokLinks.cookieUrls("https://example.com/x"))
    }

    @Test
    fun captchaIsABotCheckWithABrowserWayOut() {
        val problem = VideoProblems.of("ERROR: [TikTok] 123: Unable to extract; captcha required", "https://www.tiktok.com/@u/video/1")
        assertEquals(VideoProblem.BotCheck, problem)
        assertTrue(problem.signIn)
    }
}
