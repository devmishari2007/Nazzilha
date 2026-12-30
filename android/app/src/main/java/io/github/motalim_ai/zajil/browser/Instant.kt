package io.github.motalim_ai.zajil.browser

import io.github.motalim_ai.zajil.video.VideoPages
import java.net.URI

/**
 * What the browser's floating download button does right now (1.1, the
 * user's word: the button appears the moment a page is recognised, as on
 * YouTube and Instagram, and a tap goes straight to the qualities).
 */
sealed interface InstantAction {
    /** No media and no known video site: no button. */
    data object Hidden : InstantAction

    /**
     * A known video site whose media is not captured yet: the button is
     * already there, saying it is recognising; a tap tries the page
     * itself with the extractor.
     */
    data class Recognising(val url: String) : InstantAction

    /** Exactly one downloadable thing: a tap opens its qualities directly. */
    data class Direct(val found: Found) : InstantAction

    /** Several things (or only a protected one): a tap lists them. */
    data class List(val count: Int) : InstantAction
}

object Instant {
    /** Sites known for video, recognised by host the moment a page opens. */
    private val sites = listOf(
        "youtube.com", "youtube-nocookie.com", "youtu.be",
        "instagram.com", "facebook.com", "fb.watch",
        "tiktok.com", "x.com", "twitter.com",
        "vimeo.com", "dailymotion.com", "snapchat.com",
        "twitch.tv", "reddit.com",
    )

    /** Pages of those sites with nothing to download: no button there. */
    private val quietPaths = listOf(
        "/accounts/login", "/accounts/emailsignup", "/login", "/signin",
        "/settings", "/direct", "/messages", "/notifications", "/privacy", "/terms",
    )

    fun isKnownSite(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        if (sites.none { host == it || host.endsWith(".$it") }) return false
        val path = uri.rawPath.orEmpty().lowercase()
        return quietPaths.none { path == it || path.startsWith("$it/") }
    }

    /**
     * The button's state for [url] with what the page has yielded so far.
     * [graceOver]: the page finished loading a while ago and still yielded
     * nothing, so a merely-known site stops showing the button.
     */
    fun decide(url: String, found: List<Found>, graceOver: Boolean = false): InstantAction {
        val usable = found.filterNot { it is Found.Element && it.protected }
        return when {
            usable.size == 1 -> InstantAction.Direct(usable.single())
            usable.size > 1 -> InstantAction.List(usable.size)
            found.isNotEmpty() -> InstantAction.List(0)
            // A video page is recognised from its address alone, before
            // the page itself has loaded or reported anything.
            VideoPages.isVideoPage(url) -> InstantAction.Direct(Found.SitePage(url, ""))
            isKnownSite(url) && !graceOver -> InstantAction.Recognising(url)
            else -> InstantAction.Hidden
        }
    }
}
