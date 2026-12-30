package io.github.motalim_ai.zajil.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeDataTest {
    @Test fun mostVisitedCountsBySite() {
        val history = listOf(
            HistoryEntry("Video A", "https://www.youtube.com/watch?v=1", 3),
            HistoryEntry("News", "https://example.com/a", 2),
            HistoryEntry("Video B", "https://m.youtube.com/watch?v=2", 1),
        )
        val most = HomeData.mostVisited(history)
        assertEquals(2, most.size)
        assertEquals("Video A", most[0].title)
    }

    @Test fun mostVisitedEmpty() {
        assertEquals(emptyList<Visit>(), HomeData.mostVisited(emptyList()))
    }

    @Test fun movedClamps() {
        assertEquals(listOf("b", "a", "c"), HomeData.moved(listOf("a", "b", "c"), 0, 1))
        assertEquals(listOf("a", "b", "c"), HomeData.moved(listOf("a", "b", "c"), 0, -1))
        assertEquals(listOf("a", "c", "b"), HomeData.moved(listOf("a", "b", "c"), 2, -1))
    }

    @Test fun blockedTotalAccumulates() {
        val total = BlockedToday(day = 0).plus(ListKind.Ads, 0).plus(ListKind.Trackers, 0).plus(ListKind.Ads, 0)
        assertEquals(3L, total.total)
        assertEquals(2, total.ads)
    }
}
