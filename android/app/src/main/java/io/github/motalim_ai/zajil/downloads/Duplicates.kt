package io.github.motalim_ai.zajil.downloads

import java.net.URI
import java.net.URLDecoder

/**
 * «موجود مسبقًا» (1.5): the same link, or the same name and size, already
 * in the list must not download again in silence. Pure matching, tested.
 */
object Duplicates {
    private val tracking = setOf(
        "igsh", "igshid", "fbclid", "gclid", "si", "feature", "ref", "ref_src",
        "s", "t", "mc_cid", "mc_eid", "_branch_match_id",
    )

    /** [url] with tracking noise gone: host, path, and the parameters that matter. */
    fun canonical(url: String): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return url.trim().lowercase()
        val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
        if (host.isEmpty()) return url.trim().lowercase()
        val path = uri.rawPath.orEmpty().trimEnd('/').ifEmpty { "/" }
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .filter { (k, _) -> k.lowercase() !in tracking && !k.lowercase().startsWith("utm_") }
            .sortedBy { it.first }
            .joinToString("&") { "${it.first}=${it.second}" }
        return host + path + if (query.isEmpty()) "" else "?$query"
    }

    /** The existing download [url]/[name]/[size] duplicates, if any. */
    fun match(list: List<Download>, url: String, name: String? = null, size: Long? = null): Download? {
        val wanted = canonical(url)
        list.firstOrNull { d ->
            canonical(d.url) == wanted || d.page?.let { canonical(it) == wanted } == true ||
                d.filePage?.let { canonical(it) == wanted } == true
        }?.let { return it }
        val cleanName = name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (size == null || size <= 0) return null
        return list.firstOrNull { d ->
            d.name.trim().lowercase() == cleanName && (d.total ?: 0) == size
        }
    }

    /** [name] as a fresh copy's: «file (2).mp4», never overwriting by name. */
    fun renamed(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) + " (2)" + name.substring(dot) else "$name (2)"
    }

    /** A name from a link's last part, decoded, for matching before a probe. */
    fun nameOf(url: String): String? = runCatching {
        URI(url).rawPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?.let { URLDecoder.decode(it, "UTF-8") }
    }.getOrNull()
}
