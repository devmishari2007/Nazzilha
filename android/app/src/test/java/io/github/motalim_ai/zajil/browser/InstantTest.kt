package io.github.motalim_ai.zajil.browser

import io.github.motalim_ai.zajil.video.VideoPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstantTest {
    @Test
    fun aVideoPageIsDirectFromItsAddressAlone() {
        // Nothing captured yet, page still loading: already direct.
        val action = Instant.decide("https://www.youtube.com/watch?v=abc123", emptyList())
        assertEquals(InstantAction.Direct(Found.SitePage("https://www.youtube.com/watch?v=abc123", "")), action)
        assertTrue(Instant.decide("https://www.instagram.com/reel/ABC123/", emptyList()) is InstantAction.Direct)
        assertTrue(Instant.decide("https://www.instagram.com/some.user/reel/ABC123/", emptyList()) is InstantAction.Direct)
        assertTrue(Instant.decide("https://www.tiktok.com/@user/video/1234567890", emptyList()) is InstantAction.Direct)
        assertTrue(Instant.decide("https://x.com/user/status/1234567890", emptyList()) is InstantAction.Direct)
    }

    @Test
    fun aKnownSiteIsRecognisingUntilItYieldsNothing() {
        assertTrue(Instant.decide("https://www.instagram.com/", emptyList()) is InstantAction.Recognising)
        assertTrue(Instant.decide("https://www.youtube.com/", emptyList()) is InstantAction.Recognising)
        assertTrue(Instant.decide("https://m.facebook.com/", emptyList()) is InstantAction.Recognising)
        // Loaded a while ago and still nothing: the button goes away.
        assertEquals(InstantAction.Hidden, Instant.decide("https://www.instagram.com/", emptyList(), graceOver = true))
        // But a video page never loses it to the grace period.
        assertTrue(
            Instant.decide("https://www.youtube.com/watch?v=abc123", emptyList(), graceOver = true) is InstantAction.Direct,
        )
    }

    @Test
    fun quietPagesAndUnknownSitesHaveNoButton() {
        assertEquals(InstantAction.Hidden, Instant.decide("https://www.instagram.com/accounts/login/", emptyList()))
        assertEquals(InstantAction.Hidden, Instant.decide("https://www.youtube.com/account", emptyList(), graceOver = true))
        assertEquals(InstantAction.Hidden, Instant.decide("https://example.com/article", emptyList()))
        assertFalse(Instant.isKnownSite("https://notyoutube.com/watch?v=abc"))
        assertFalse(Instant.isKnownSite("https://youtube.com.evil.example/watch?v=abc"))
        assertTrue(Instant.isKnownSite("https://music.youtube.com/"))
    }

    @Test
    fun oneFoundOpensDirectlySeveralOpenTheList() {
        val one = listOf(Found.Media("https://cdn.example.com/v.m3u8", MediaKind.Hls))
        assertEquals(InstantAction.Direct(one.single()), Instant.decide("https://example.com/page", one))
        val two = one + Found.Media("https://cdn.example.com/a.mp4", MediaKind.File)
        assertEquals(InstantAction.List(2), Instant.decide("https://example.com/page", two))
        // Only a protected video: the list, which explains it.
        val protected = listOf(Found.Element(null, 640, 360, 60, protected = true))
        assertEquals(InstantAction.List(0), Instant.decide("https://example.com/page", protected))
        // A protected one beside a real one does not block the direct tap.
        assertEquals(InstantAction.Direct(one.single()), Instant.decide("https://example.com/page", one + protected))
    }

    @Test
    fun widenedVideoPagePatterns() {
        assertTrue(VideoPages.isVideoPage("https://www.youtube.com/clip/Ugkx123"))
        assertTrue(VideoPages.isVideoPage("https://www.facebook.com/share/v/abc123/"))
        assertTrue(VideoPages.isVideoPage("https://www.tiktok.com/@user/photo/1234567890"))
        assertTrue(VideoPages.isVideoPage("https://www.twitch.tv/videos/1234567890"))
        assertTrue(VideoPages.isVideoPage("https://www.reddit.com/r/videos/comments/abc123/title/"))
        assertFalse(VideoPages.isVideoPage("https://www.instagram.com/accounts/login/"))
        assertFalse(VideoPages.isVideoPage("https://www.youtube.com/results?search_query=x"))
    }
}
