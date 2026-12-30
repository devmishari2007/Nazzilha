package io.github.motalim_ai.zajil.downloads

import io.github.motalim_ai.zajil.video.VideoProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartFixTest {
    @Test
    fun a_direct_read_retries_with_the_browsers_cookies() {
        // «ما لقيت» / sign-in without cookies, but the user signed in in
        // the in-app browser: one retry with its cookies, as the browser
        // route would have sent them from the start.
        assertTrue(StartFix.retryWithBrowserCookies(false, "session=1", VideoProblem.SignIn))
        assertTrue(StartFix.retryWithBrowserCookies(false, "session=1", VideoProblem.Gone))
        assertTrue(StartFix.retryWithBrowserCookies(false, "session=1", VideoProblem.NotPublic))
        // Already had cookies, or the browser has none: no pointless retry.
        assertFalse(StartFix.retryWithBrowserCookies(true, "session=1", VideoProblem.SignIn))
        assertFalse(StartFix.retryWithBrowserCookies(false, null, VideoProblem.SignIn))
        assertFalse(StartFix.retryWithBrowserCookies(false, "  ", VideoProblem.Gone))
        // A live or DRM video will not change with cookies.
        assertFalse(StartFix.retryWithBrowserCookies(false, "session=1", VideoProblem.Live))
        assertFalse(StartFix.retryWithBrowserCookies(false, "session=1", VideoProblem.Drm))
    }

    @Test
    fun the_origin_stands_in_as_referrer() {
        assertEquals("https://example.com/", StartFix.originReferrer("https://example.com/a/b.mp4?x=1"))
        assertNull(StartFix.originReferrer("not a link"))
    }

    @Test
    fun a_state_file_without_its_part_starts_clean() {
        assertTrue(StartFix.staleState(stateExists = true, partExists = false, finalExists = false, done = 10))
        assertFalse(StartFix.staleState(stateExists = true, partExists = true, finalExists = false, done = 10))
        assertFalse(StartFix.staleState(stateExists = true, partExists = false, finalExists = true, done = 10))
        assertFalse(StartFix.staleState(stateExists = true, partExists = false, finalExists = false, done = 0))
        assertFalse(StartFix.staleState(stateExists = false, partExists = false, finalExists = false, done = 10))
    }

    @Test
    fun session_cookies_merge_from_every_address() {
        val urls = StartFix.cookieUrls("https://www.instagram.com/stories/some.user/")
        assertTrue("https://www.instagram.com/" in urls)
        assertTrue("https://instagram.com/" in urls)
        val merged = StartFix.mergeCookies(listOf("mid=1; sessionid=FAKE", "sessionid=OTHER; ds_user_id=9", null, ""))
        assertEquals("mid=1; sessionid=FAKE; ds_user_id=9", merged)
        assertTrue(StartFix.hasSession(merged, listOf("sessionid", "ds_user_id")))
        assertFalse(StartFix.hasSession("mid=1", listOf("sessionid")))
        assertFalse(StartFix.hasSession(null, listOf("sessionid")))
    }
}
