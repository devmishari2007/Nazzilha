package io.github.motalim_ai.zajil.browser

/** Pure helpers for the browser home (1.4): most-visited and reordering. */
object HomeData {
    /** The sites visited most, from the local history only, newest title kept. */
    fun mostVisited(history: List<HistoryEntry>, limit: Int = 8): List<Visit> {
        val bySite = LinkedHashMap<String, Pair<HistoryEntry, Int>>()
        for (entry in history) {
            val host = runCatching { java.net.URI(entry.url).host }.getOrNull() ?: continue
            val site = Finds.site(host)
            val old = bySite[site]
            bySite[site] = if (old == null) entry to 1 else old.first to old.second + 1
        }
        return bySite.values.sortedByDescending { it.second }.take(limit)
            .map { Visit(it.first.title, it.first.url) }
    }

    /** [list] with the item at [index] moved by [delta] places, clamped. */
    fun <T> moved(list: List<T>, index: Int, delta: Int): List<T> {
        if (index !in list.indices) return list
        val to = (index + delta).coerceIn(list.indices)
        if (to == index) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(index))
        return out
    }
}
