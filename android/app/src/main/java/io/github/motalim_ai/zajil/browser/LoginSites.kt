package io.github.motalim_ai.zajil.browser

import java.net.URI

/**
 * Sign-in pages (1.8.6): Instagram's checkpoint («check your email»)
 * refused the user's own sign-in in the in-app browser. A sign-in flow
 * is not an ordinary page: it sets cookies across its family's domains
 * (instagram.com, facebook.com, meta.com), loads scripts from them, and
 * may open a window — third-party cookies off, tracker blocking of the
 * family's hosts, and no pop-up windows each can loop it back to the
 * code page. So on a known sign-in site the browser accepts third-party
 * cookies, lets the family's requests through unblocked, and keeps the
 * session the moment it lands. Everywhere else nothing changes.
 */
object LoginSites {
    /** Domains whose sign-in flows span the family; a host under one counts. */
    private val FAMILIES = listOf(
        // Meta: Instagram's checkpoint talks to all of these.
        "instagram.com", "facebook.com", "facebook.net", "meta.com", "threads.net", "fbcdn.net", "fbsbx.com",
        // Other sign-ins the social section opens.
        "accounts.google.com", "accounts.youtube.com", "myaccount.google.com", "youtube.com", "appleid.apple.com",
        "x.com", "twitter.com", "tiktok.com", "snapchat.com",
    )

    /** Whether [host] is a known sign-in site (or under one). */
    fun isLoginHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return FAMILIES.any { h == it || h.endsWith(".$it") }
    }

    /**
     * Whether a request to [host] from a page on [pageSite] is part of a
     * sign-in flow and must not be blocked as an ad or tracker: the page
     * is a sign-in site, or the request itself goes to one (a checkpoint
     * script on another domain of the family).
     */
    fun exempt(pageSite: String?, host: String?): Boolean =
        isLoginHost(pageSite) || isLoginHost(host)

    /** Whether [url] is an Instagram sign-in or verification page. */
    fun isInstagramCheckpoint(url: String?): Boolean {
        val uri = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
        if (!isLoginHost(uri.host) || uri.host?.lowercase()?.endsWith("instagram.com") != true) return false
        val path = uri.path?.lowercase() ?: return false
        return path.startsWith("/accounts/") || path.contains("challenge") || path.contains("checkpoint")
    }

    /** Whether [url] is a Google sign-in page, which Google refuses in an embedded WebView. */
    fun isGoogleLogin(url: String?): Boolean {
        val host = runCatching { URI(url ?: return false).host }.getOrNull()?.lowercase() ?: return false
        return host == "accounts.google.com" || host == "accounts.youtube.com"
    }

    /**
     * The WebView user agent without its «; wv» mark: some sign-in pages
     * treat a marked WebView as an untrusted embedded browser and keep
     * asking for verification. The rest of the agent is the phone's own.
     */
    fun cleanUserAgent(default: String?): String? =
        default?.replace("; wv)", ")")?.replace(" wv ", " ")
}
