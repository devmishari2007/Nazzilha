package io.github.motalim_ai.zajil.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The thumbnail cache/retry decisions (1.8.3), as pure logic. */
class ThumbLogicTest {
    private fun key(
        done: Boolean = false,
        uri: String? = null,
        shownName: String? = null,
        thumbnail: String? = null,
        finalSize: Long? = null,
        kind: Kind = Kind.Images,
    ) = ThumbLogic.cacheKey(
        id = 7, kind = kind, done = done, uri = uri,
        file = "/Download/a.jpg", shownName = shownName,
        thumbnail = thumbnail, finalSize = finalSize,
    )

    @Test
    fun cacheKeyChangesWithEverySourceChange() {
        val base = key()
        assertEquals(base, key())
        // Finishing, publishing, renaming, a late page picture, or a
        // reclassification is a new key: no stale picture, no old miss.
        assertNotEquals(base, key(done = true, finalSize = 100))
        assertNotEquals(base, key(uri = "content://media/1"))
        assertNotEquals(base, key(shownName = "b.jpg"))
        assertNotEquals(base, key(thumbnail = "https://example.com/a.jpg"))
        assertNotEquals(base, key(kind = Kind.Video))
        assertNotEquals(key(done = true, finalSize = 100), key(done = true, finalSize = 200))
        assertTrue(base.startsWith("7-"))
    }

    @Test
    fun statusKeyCarriesSizeAndTime() {
        assertEquals("content://x|10|20", ThumbLogic.statusKey("content://x", 10, 20))
        assertNotEquals(
            ThumbLogic.statusKey("content://x", 10, 20),
            ThumbLogic.statusKey("content://x", 11, 20),
        )
    }

    @Test
    fun missIsBelievedOnlyBriefly() {
        // Nothing to try yet, or nothing picturable: never remembered.
        assertEquals(0, ThumbLogic.missTtlMs(done = false, hasLocalSource = false, hasRemoteThumb = false, thumbableKind = true))
        assertEquals(0, ThumbLogic.missTtlMs(done = true, hasLocalSource = true, hasRemoteThumb = false, thumbableKind = false))
        // Still arriving: minutes, not the old day.
        val open = ThumbLogic.missTtlMs(done = false, hasLocalSource = true, hasRemoteThumb = false, thumbableKind = true)
        assertTrue(open in 1..15 * 60 * 1000L)
        // Landed but unreadable (a settling uri, a revoked grant).
        val done = ThumbLogic.missTtlMs(done = true, hasLocalSource = true, hasRemoteThumb = false, thumbableKind = true)
        assertTrue(done in 1..60 * 60 * 1000L)
        // Only the network picture to fetch: longer, still not a day.
        val remote = ThumbLogic.missTtlMs(done = true, hasLocalSource = false, hasRemoteThumb = true, thumbableKind = false)
        assertTrue(remote < 24 * 60 * 60 * 1000L)
    }

    @Test
    fun missBlocksOnlyInsideItsTtl() {
        assertTrue(ThumbLogic.missBlocks(ageMs = 0, ttlMs = 1000))
        assertTrue(ThumbLogic.missBlocks(ageMs = 999, ttlMs = 1000))
        assertFalse(ThumbLogic.missBlocks(ageMs = 1000, ttlMs = 1000))
        assertFalse(ThumbLogic.missBlocks(ageMs = 0, ttlMs = 0))
        assertFalse(ThumbLogic.missBlocks(ageMs = -5, ttlMs = 1000))
    }

    @Test
    fun finishedFileBeatsThePagePicture() {
        assertTrue(ThumbLogic.preferLocalFirst(done = true))
        assertFalse(ThumbLogic.preferLocalFirst(done = false))
    }

    @Test
    fun frameMarksGoPastTheBlackStart() {
        val marks = ThumbLogic.frameTimesUs(durationMs = 30_000)
        assertEquals(3_000_000L, marks.first())
        assertEquals(0L, marks.last())
        assertTrue(marks.all { it < 30_000_000L })

        // A short status: no mark past its end, frame zero only last.
        val short = ThumbLogic.frameTimesUs(durationMs = 800)
        assertTrue(short.all { it < 800_000L })
        assertEquals(0L, short.last())
        assertTrue(short.size > 1)

        // Unknown or garbage duration still offers early marks.
        assertTrue(ThumbLogic.frameTimesUs(durationMs = 0).contains(1_000_000L))
        assertTrue(ThumbLogic.frameTimesUs(durationMs = Long.MAX_VALUE).all { it >= 0 })
    }

    @Test
    fun sampleSizeBringsBothSidesNearTheEdge() {
        assertEquals(1, ThumbLogic.sampleSize(100, 100, 256))
        assertEquals(1, ThumbLogic.sampleSize(0, 0, 256))
        assertEquals(8, ThumbLogic.sampleSize(4000, 3000, 256))
        assertEquals(16, ThumbLogic.sampleSize(8000, 100, 256))
    }

    @Test
    fun exifTurns() {
        assertEquals(0 to false, ThumbLogic.exifTurn(1))
        assertEquals(180 to false, ThumbLogic.exifTurn(3))
        assertEquals(90 to false, ThumbLogic.exifTurn(6))
        assertEquals(270 to false, ThumbLogic.exifTurn(8))
        assertEquals(0 to true, ThumbLogic.exifTurn(2))
        assertEquals(0 to false, ThumbLogic.exifTurn(0))
    }
}
