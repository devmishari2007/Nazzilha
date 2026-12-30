package io.github.motalim_ai.zajil.video

import java.net.URI

/**
 * Social platforms whose public media the bundled yt-dlp actually has an
 * extractor for (checked against the pinned wheel, 1.4): no platform is
 * shown that cannot work. Threads and WhatsApp have no extractor, so
 * they are not here.
 */
enum class Platform(val title: String, val home: String, val hosts: List<String>) {
    Instagram("إنستغرام", "https://www.instagram.com/", listOf("instagram.com")),
    TikTok("تيك توك", "https://www.tiktok.com/", listOf("tiktok.com")),
    X("إكس / تويتر", "https://x.com/", listOf("x.com", "twitter.com", "t.co")),
    Snapchat("سناب شات", "https://www.snapchat.com/spotlight", listOf("snapchat.com")),
    Facebook("فيسبوك", "https://m.facebook.com/", listOf("facebook.com", "fb.watch")),
    YouTube("يوتيوب", "https://m.youtube.com/", listOf("youtube.com", "youtu.be")),
    Telegram("تيليغرام", "https://t.me/", listOf("t.me")),
    Reddit("ريديت", "https://www.reddit.com/", listOf("reddit.com")),
    Pinterest("بينترست", "https://www.pinterest.com/", listOf("pinterest.com", "pin.it")),
    Twitch("تويتش", "https://www.twitch.tv/", listOf("twitch.tv")),
    Vimeo("فيميو", "https://vimeo.com/", listOf("vimeo.com")),
}

enum class InstagramKind { Story, Highlight, Reel, Post, Profile, Other }

object Social {
    /** Which platform [url] belongs to, or null. */
    fun platformOf(url: String): Platform? {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
        return Platform.entries.firstOrNull { p -> p.hosts.any { host == it || host.endsWith(".$it") } }
    }

    /** What an Instagram link (or bare username) points at. */
    fun instagramKind(input: String): InstagramKind {
        val text = input.trim()
        if (!text.contains("://") && !text.contains("instagram.com")) {
            return if (Regex("^@?[\\w.]{1,30}$").matches(text)) InstagramKind.Profile else InstagramKind.Other
        }
        val path = runCatching { URI(if (text.contains("://")) text else "https://$text").rawPath }
            .getOrNull()?.lowercase().orEmpty()
        return when {
            path.startsWith("/stories/highlights/") -> InstagramKind.Highlight
            path.startsWith("/stories/") -> InstagramKind.Story
            Regex("^/([\\w.]+/)?(reel|reels)/").containsMatchIn(path) -> InstagramKind.Reel
            Regex("^/([\\w.]+/)?(p|tv)/").containsMatchIn(path) -> InstagramKind.Post
            Regex("^/[\\w.]+/?$").matches(path) -> InstagramKind.Profile
            else -> InstagramKind.Other
        }
    }

    /**
     * The stories page for a username, @username, profile link, story or
     * highlight link; null when the input is none of those. yt-dlp's
     * InstagramStory extractor reads it (with the browser's cookies when
     * the user signed in there); a private account stays private.
     */
    fun storyUrl(input: String): String? {
        val text = input.trim()
        return when (instagramKind(text)) {
            InstagramKind.Story, InstagramKind.Highlight ->
                if (text.contains("://")) text else "https://www.$text"
            InstagramKind.Profile -> {
                val user = if (text.contains("instagram.com")) {
                    runCatching { URI(if (text.contains("://")) text else "https://$text").rawPath }
                        .getOrNull()?.trim('/')?.substringBefore('/')
                } else {
                    text.removePrefix("@")
                }
                user?.takeIf { Regex("^[\\w.]{1,30}$").matches(it) }
                    ?.let { "https://www.instagram.com/stories/$it/" }
            }
            else -> null
        }
    }
}
