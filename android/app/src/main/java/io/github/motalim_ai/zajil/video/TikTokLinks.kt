package io.github.motalim_ai.zajil.video

import io.github.motalim_ai.zajil.downloads.Links
import java.net.URI

/**
 * TikTok links as they arrive (1.1, user report: «روابط من التيك توك
 * مايحمل»): shared with words around them, short (vm/vt.tiktok.com),
 * or full of tracking parameters. Public videos only; nothing here
 * touches a private account or a protection.
 */
object TikTokLinks {
    private fun uri(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    fun isTikTok(url: String): Boolean {
        val host = uri(url)?.host?.lowercase() ?: return false
        return host == "tiktok.com" || host.endsWith(".tiktok.com")
    }

    /** A short share link that only redirects to the video's page. */
    fun isShort(url: String): Boolean {
        val u = uri(url) ?: return false
        val host = u.host?.lowercase() ?: return false
        return host in setOf("vm.tiktok.com", "vt.tiktok.com") &&
            u.rawPath.orEmpty().trim('/').isNotEmpty()
    }

    /**
     * The link out of shared text («شوف ذا الفيديو https://vm.tiktok.com/…»),
     * cleaned; a non-TikTok link is returned as found.
     */
    fun fromSharedText(text: String): String? = Links.first(text)?.let(::canonical)

    /**
     * A TikTok link in its clean form: www host, no tracking query or
     * fragment on a video/photo page. Short links keep their code (only
     * the redirect knows the video). Other sites pass through untouched.
     */
    fun canonical(url: String): String {
        if (!isTikTok(url)) return url
        val u = uri(url) ?: return url
        if (isShort(url)) {
            return "https://${u.host.lowercase()}${u.rawPath.orEmpty().trimEnd('/')}/"
        }
        val path = u.rawPath.orEmpty()
        val videoPage = Regex("^/@[\\w.-]+/(video|photo)/\\d+").containsMatchIn(path)
        return if (videoPage) "https://www.tiktok.com$path" else url
    }

    /** Where the in-app browser's cookies for TikTok may live, best first. */
    fun cookieUrls(url: String): List<String> =
        if (isTikTok(url)) listOf(url, "https://www.tiktok.com/", "https://m.tiktok.com/").distinct()
        else listOf(url)
}
