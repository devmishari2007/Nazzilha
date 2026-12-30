package io.github.motalim_ai.zajil.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginSitesTest {
    @Test
    fun meta_family_hosts_are_login_sites() {
        assertTrue(LoginSites.isLoginHost("www.instagram.com"))
        assertTrue(LoginSites.isLoginHost("instagram.com"))
        assertTrue(LoginSites.isLoginHost("graph.facebook.com"))
        assertTrue(LoginSites.isLoginHost("scontent.xx.fbcdn.net"))
        assertTrue(LoginSites.isLoginHost("WWW.INSTAGRAM.COM."))
        assertFalse(LoginSites.isLoginHost("notinstagram.com"))
        assertFalse(LoginSites.isLoginHost("instagram.com.example.org"))
        assertFalse(LoginSites.isLoginHost("example.com"))
        assertFalse(LoginSites.isLoginHost(null))
        assertFalse(LoginSites.isLoginHost(""))
    }

    @Test
    fun sign_in_requests_are_exempt_from_blocking() {
        // A Facebook script on an Instagram checkpoint page.
        assertTrue(LoginSites.exempt("instagram.com", "connect.facebook.net".replace("connect.", "graph.")))
        assertTrue(LoginSites.exempt("instagram.com", "analytics.facebook.com"))
        // A login host asked from anywhere.
        assertTrue(LoginSites.exempt("example.com", "www.instagram.com"))
        // Ordinary ads elsewhere stay blocked.
        assertFalse(LoginSites.exempt("example.com", "ads.example.net"))
        assertFalse(LoginSites.exempt(null, "ads.example.net"))
    }

    @Test
    fun instagram_checkpoint_pages_are_recognised() {
        assertTrue(LoginSites.isInstagramCheckpoint("https://www.instagram.com/accounts/login/"))
        assertTrue(LoginSites.isInstagramCheckpoint("https://www.instagram.com/accounts/password/reset/"))
        assertTrue(LoginSites.isInstagramCheckpoint("https://www.instagram.com/challenge/123/"))
        assertFalse(LoginSites.isInstagramCheckpoint("https://www.instagram.com/reel/abc/"))
        assertFalse(LoginSites.isInstagramCheckpoint("https://www.facebook.com/accounts/login/"))
        assertFalse(LoginSites.isInstagramCheckpoint(null))
        assertFalse(LoginSites.isInstagramCheckpoint("not a url"))
    }

    @Test
    fun google_login_pages_are_recognised() {
        assertTrue(LoginSites.isGoogleLogin("https://accounts.google.com/signin"))
        assertTrue(LoginSites.isGoogleLogin("https://accounts.youtube.com/accounts/SetSID"))
        assertFalse(LoginSites.isGoogleLogin("https://www.youtube.com/watch?v=x"))
        assertTrue(LoginSites.isLoginHost("graph.facebook.net"))
        assertTrue(LoginSites.isLoginHost("accounts.youtube.com"))
    }

    @Test
    fun the_webview_mark_leaves_the_user_agent() {
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36",
            LoginSites.cleanUserAgent(
                "Mozilla/5.0 (Linux; Android 14; Pixel; wv) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36",
            ),
        )
        assertNull(LoginSites.cleanUserAgent(null))
    }
}
