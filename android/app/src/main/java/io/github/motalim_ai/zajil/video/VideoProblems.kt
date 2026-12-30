package io.github.motalim_ai.zajil.video

import io.github.motalim_ai.zajil.R

/** The next practical step a problem card offers (1.4). */
enum class ProblemNext { SignIn, OpenBrowser, Retry, OtherLink }

/**
 * What a failure comes to, explained to the client (1.4): a title, one
 * «what happened» line, and the next step — never yt-dlp's raw English
 * (that stays in the copy-for-developer detail).
 */
enum class VideoProblem(
    val title: Int,
    val message: Int,
    val signIn: Boolean = false,
    val next: ProblemNext = ProblemNext.Retry,
) {
    BotCheck(R.string.problem_title_bot, R.string.problem_bot, signIn = true, next = ProblemNext.OpenBrowser),
    Live(R.string.problem_title_other, R.string.video_live, next = ProblemNext.OtherLink),
    Drm(R.string.problem_title_other, R.string.video_drm, next = ProblemNext.OtherLink),
    Private(R.string.problem_title_private, R.string.problem_private, signIn = true, next = ProblemNext.SignIn),
    SignIn(R.string.problem_title_signin, R.string.problem_signin, signIn = true, next = ProblemNext.SignIn),
    /** A sign-in site whose page yt-dlp could not read: often a post that is not public. */
    NotPublic(R.string.problem_title_private, R.string.problem_private, signIn = true, next = ProblemNext.SignIn),
    StoryGone(R.string.problem_title_story_gone, R.string.problem_story_gone, next = ProblemNext.OtherLink),
    /** Instagram answered the post with no video formats (1.8.5): a photo
     * post shared as a reel, or a reel served gated without a session. */
    NoVideoInPost(R.string.problem_title_no_video, R.string.problem_no_video, signIn = true, next = ProblemNext.SignIn),
    Gone(R.string.problem_title_gone, R.string.problem_gone, next = ProblemNext.OtherLink),
    GeoBlocked(R.string.problem_title_geo, R.string.problem_geo, next = ProblemNext.OtherLink),
    RateLimited(R.string.problem_title_rate, R.string.problem_rate, next = ProblemNext.Retry),
    Password(R.string.problem_title_password, R.string.problem_password, next = ProblemNext.OpenBrowser),
    StorageFull(R.string.problem_title_storage, R.string.problem_storage, next = ProblemNext.Retry),
    LinkExpired(R.string.problem_title_expired, R.string.problem_expired, next = ProblemNext.OpenBrowser),
    Unsupported(R.string.problem_title_unsupported, R.string.problem_unsupported, next = ProblemNext.OpenBrowser),
    NoFormats(R.string.problem_title_unsupported, R.string.video_nothing, next = ProblemNext.OpenBrowser),
    Network(R.string.problem_title_network, R.string.problem_network_explain, next = ProblemNext.Retry),
    Unreadable(R.string.problem_title_other, R.string.problem_other, next = ProblemNext.Retry),
}

object VideoProblems {
    /** The sites a user signs in to in Zajil's browser for their videos. */
    private val signInSites = Regex("(^|\\.)(facebook\\.com|fb\\.watch|instagram\\.com|x\\.com|twitter\\.com|tiktok\\.com|snapchat\\.com)$")

    /** What [error] for [url] comes to: its cause before what it caused. */
    fun of(error: String, url: String): VideoProblem {
        val lower = error.lowercase()
        val says = { phrases: List<String> -> phrases.any { it in lower } }
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()
        val story = "/stories/" in url.lowercase()
        return when {
            says(listOf("no space left", "storage full", "not enough space", "enospc")) ->
                VideoProblem.StorageFull
            ("confirm you" in lower && "bot" in lower) || "captcha" in lower ||
                "verify you are human" in lower || "please complete the verification" in lower ||
                "checkpoint" in lower -> VideoProblem.BotCheck
            says(listOf("drm protected", "drm-protected", "uses drm")) -> VideoProblem.Drm
            says(listOf("private account", "this account is private", "private video", "video is private", "account is private")) ->
                VideoProblem.Private
            says(listOf("password", "protected by a password")) -> VideoProblem.Password
            says(
                listOf(
                    "sign in to confirm", "login required", "log in", "use --cookies", "--cookies-from-browser",
                    "only available for registered users", "members-only", "join this channel", "age-restricted",
                    "please log in", "you need to log in", "login to view",
                ),
            ) -> VideoProblem.SignIn
            says(listOf("429", "too many requests", "rate limit", "rate-limit", "try again later")) ->
                VideoProblem.RateLimited
            says(listOf("not available in your country", "blocked in your country", "geo", "region blocked", "not available in your region")) ->
                VideoProblem.GeoBlocked
            says(listOf("unsupported url", "no suitable extractor")) -> VideoProblem.Unsupported
            says(listOf("requested format is not available", "no video formats found")) -> VideoProblem.NoFormats
            // The user's reel (2026-12-27): «There is no video in this post».
            // Before the sign-in-site fallback, which called it private.
            "no video in this post" in lower -> VideoProblem.NoVideoInPost
            story && says(listOf("404", "not found", "unavailable", "no longer", "expired", "empty media", "no media")) ->
                VideoProblem.StoryGone
            says(listOf("expired", "link has expired", "403")) && !signInSites.containsMatchIn(host) ->
                VideoProblem.LinkExpired
            says(listOf("video unavailable", "is not available", "has been removed", "no longer available", "http error 404", "not found", "deleted")) ->
                VideoProblem.Gone
            says(listOf("timed out", "unable to download webpage", "connection", "network is unreachable", "name resolution", "temporary failure")) ->
                VideoProblem.Network
            // Facebook's «Cannot parse data», Instagram's «empty media response»: what a
            // post that is not public gives when no one is signed in.
            signInSites.containsMatchIn(host) -> if (story) VideoProblem.StoryGone else VideoProblem.NotPublic
            else -> VideoProblem.Unreadable
        }
    }

    /** yt-dlp's words for the log: one line, without any address (its query may hold a token). */
    fun forLog(error: String): String =
        error.lineSequence().firstOrNull().orEmpty().replace(Regex("https?://\\S+"), "<url>").take(300)
}
