package io.github.motalim_ai.zajil.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialTest {
    @Test fun platformsDetected() {
        assertEquals(Platform.Instagram, Social.platformOf("https://www.instagram.com/reel/abc/"))
        assertEquals(Platform.Snapchat, Social.platformOf("https://www.snapchat.com/spotlight/xyz"))
        assertEquals(Platform.X, Social.platformOf("https://x.com/user/status/123"))
        assertEquals(Platform.Telegram, Social.platformOf("https://t.me/channel/42"))
        assertNull(Social.platformOf("https://example.com/video"))
    }

    @Test fun instagramKinds() {
        assertEquals(InstagramKind.Story, Social.instagramKind("https://www.instagram.com/stories/user/123/"))
        assertEquals(InstagramKind.Highlight, Social.instagramKind("https://www.instagram.com/stories/highlights/456/"))
        assertEquals(InstagramKind.Reel, Social.instagramKind("https://www.instagram.com/reel/abc/"))
        assertEquals(InstagramKind.Post, Social.instagramKind("https://www.instagram.com/p/abc/"))
        assertEquals(InstagramKind.Profile, Social.instagramKind("@some.user"))
    }

    @Test fun storyUrls() {
        assertEquals("https://www.instagram.com/stories/some.user/", Social.storyUrl("@some.user"))
        assertEquals("https://www.instagram.com/stories/some.user/", Social.storyUrl("https://www.instagram.com/some.user/"))
        assertTrue(Social.storyUrl("https://www.instagram.com/stories/highlights/456/")!!.contains("highlights"))
        assertNull(Social.storyUrl("https://www.instagram.com/reel/abc/"))
        assertNull(Social.storyUrl("not a user!"))
    }

    @Test fun videoPagesCoverSocial() {
        assertTrue(VideoPages.isVideoPage("https://www.instagram.com/stories/user/"))
        assertTrue(VideoPages.isVideoPage("https://t.me/channel/42"))
        assertTrue(VideoPages.isVideoPage("https://www.snapchat.com/spotlight/xyz"))
    }

    @Test fun problemsExplained() {
        assertEquals(VideoProblem.Private, VideoProblems.of("This account is private", "https://www.instagram.com/stories/u/"))
        assertEquals(VideoProblem.StoryGone, VideoProblems.of("HTTP Error 404: Not Found", "https://www.instagram.com/stories/u/123/"))
        assertEquals(VideoProblem.Unsupported, VideoProblems.of("Unsupported URL: https://example.com/x", "https://example.com/x"))
        assertEquals(VideoProblem.RateLimited, VideoProblems.of("HTTP Error 429: Too Many Requests", "https://x.com/a/status/1"))
        assertEquals(VideoProblem.GeoBlocked, VideoProblems.of("This video is not available in your country", "https://youtube.com/watch?v=1"))
        assertEquals(VideoProblem.BotCheck, VideoProblems.of("Sign in to confirm you're not a bot", "https://youtube.com/watch?v=1"))
        assertEquals(VideoProblem.Password, VideoProblems.of("This file is protected by a password", "https://example.com/f"))
        assertEquals(VideoProblem.StorageFull, VideoProblems.of("No space left on device", "https://example.com/f"))
        assertEquals(VideoProblem.Network, VideoProblems.of("Connection timed out", "https://example.com/f"))
    }
}
