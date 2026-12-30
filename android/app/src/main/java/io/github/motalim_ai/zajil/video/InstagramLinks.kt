package io.github.motalim_ai.zajil.video

import java.net.URI

/**
 * Instagram post links in their many shapes (1.8.5): /reel/, /reels/,
 * /p/, /tv/, with or without the username before them, and tracking
 * parameters after. yt-dlp's extractor accepts them all and fetches
 * /p/<id> itself, but a link copied from a share sheet can carry a
 * shape Instagram answers differently, so reads use one canonical
 * shape and, on «no video in this post», the other shape once.
 */
object InstagramLinks {
    private val post = Regex("^/(?:[\\w.]+/)?(reels?|p|tv)/([\\w-]+)/?$")

    /** The post's id and kind, or null when [url] is no Instagram post. */
    private fun parts(url: String): Pair<String, String>? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host != "instagram.com" && !host.endsWith(".instagram.com")) return null
        val match = post.matchEntire(uri.rawPath.orEmpty().lowercase()) ?: return null
        // The id keeps its case: only the path's shape was lowered.
        val id = uri.rawPath.trim('/').substringAfterLast('/')
        return match.groupValues[1] to id
    }

    /** One shape for every post link; anything else comes back unchanged. */
    fun canonical(url: String): String {
        val (kind, id) = parts(url) ?: return url
        val shape = if (kind.startsWith("reel")) "reel" else kind
        return "https://www.instagram.com/$shape/$id/"
    }

    /**
     * The other shape of the same post (/reel/ <-> /p/), for one retry
     * when the first shape answered «no video in this post» (1.8.5):
     * a photo post shared as a reel, or a reel Instagram serves gated
     * under one shape and open under the other. Null when there is no
     * other shape worth trying.
     */
    fun alternate(url: String): String? {
        val (kind, id) = parts(url) ?: return null
        return when {
            kind.startsWith("reel") -> "https://www.instagram.com/p/$id/"
            kind == "p" -> "https://www.instagram.com/reel/$id/"
            else -> null
        }
    }
}
