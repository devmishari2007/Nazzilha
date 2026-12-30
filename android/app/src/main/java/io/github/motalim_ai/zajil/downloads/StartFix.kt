package io.github.motalim_ai.zajil.downloads

import io.github.motalim_ai.zajil.video.VideoProblem
import java.net.URI

/**
 * Why a direct «Start» could say «not found» while the in-app browser
 * downloaded the same link fine (user report, 2026-12-24): a link found
 * in the browser carries that page's cookies and address as referrer,
 * while a pasted/shared link carried neither, so sites that check them
 * answered 404/403 or asked for sign-in. These are the decisions that
 * make the direct start behave like the browser start; kept pure so
 * they are unit-tested.
 */
object StartFix {
    /**
     * A video read that failed without cookies, where the in-app browser
     * holds cookies for the site (the user signed in there): read it once
     * more with them, as the browser route would have.
     */
    fun retryWithBrowserCookies(hadCookies: Boolean, browserCookies: String?, problem: VideoProblem): Boolean =
        !hadCookies && !browserCookies.isNullOrBlank() &&
            (problem.signIn || problem == VideoProblem.Gone || problem == VideoProblem.Unreadable ||
                problem == VideoProblem.NoVideoInPost)

    /** The site's own origin as referrer, when no page address is known. */
    fun originReferrer(url: String): String? = runCatching {
        val uri = URI(url)
        if (uri.scheme == null || uri.host == null) null else "${uri.scheme}://${uri.host}/"
    }.getOrNull()

    /**
     * A state file whose part file is gone (deleted, or the folder was
     * cleaned): resuming it can only fail «not found», so the download
     * starts clean instead. A complete final file is never stale.
     */
    fun staleState(stateExists: Boolean, partExists: Boolean, finalExists: Boolean, done: Long): Boolean =
        stateExists && !partExists && !finalExists && done > 0

    /** Where a site's cookies may live, best first: the page, its www, its root. */
    fun cookieUrls(url: String): List<String> {
        val uri = runCatching { URI(url) }.getOrNull() ?: return listOf(url)
        val host = uri.host?.lowercase() ?: return listOf(url)
        val root = host.removePrefix("www.")
        return listOf(url, "https://www.$root/", "https://$root/", "https://m.$root/").distinct()
    }

    /** Several Cookie headers as one, first value of each name winning. Never logged. */
    fun mergeCookies(headers: List<String?>): String? {
        val seen = LinkedHashMap<String, String>()
        for (header in headers) {
            for (part in header.orEmpty().split(';')) {
                val name = part.substringBefore('=').trim()
                val value = part.substringAfter('=', "").trim()
                if (name.isNotEmpty() && value.isNotEmpty() && name !in seen) seen[name] = value
            }
        }
        return seen.entries.joinToString("; ") { "${it.key}=${it.value}" }.takeIf { it.isNotEmpty() }
    }

    /** A signed-in session among [cookies]: any of [names] with a value. */
    fun hasSession(cookies: String?, names: List<String>): Boolean {
        val present = cookies.orEmpty().split(';').map { it.substringBefore('=').trim() }.toSet()
        return names.any { it in present }
    }
}
