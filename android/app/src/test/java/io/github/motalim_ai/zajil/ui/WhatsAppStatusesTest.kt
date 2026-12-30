package io.github.motalim_ai.zajil.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppStatusesTest {
    private fun segments(path: String) = path.split('/').filter { it.isNotEmpty() }

    @Test
    fun mediaGrantFindsBothCopies() {
        val found = waCandidates(segments("Android/media"))
        // Official once, business under either inner folder name; the
        // old places are not under media and are not claimed.
        assertEquals(
            listOf(
                WaCandidate(
                    WaVariant.Official,
                    segments("com.whatsapp/WhatsApp/Media/.Statuses"),
                ),
                WaCandidate(
                    WaVariant.Business,
                    segments("com.whatsapp.w4b/WhatsApp Business/Media/.Statuses"),
                ),
                WaCandidate(
                    WaVariant.Business,
                    segments("com.whatsapp.w4b/WhatsApp/Media/.Statuses"),
                ),
            ),
            found,
        )
    }

    @Test
    fun rootGrantAlsoReachesTheOldPlaces() {
        val found = waCandidates(emptyList())
        assertTrue(found.contains(WaCandidate(WaVariant.Official, segments("WhatsApp/Media/.Statuses"))))
        assertTrue(
            found.contains(
                WaCandidate(WaVariant.Business, segments("WhatsApp Business/Media/.Statuses")),
            ),
        )
        assertTrue(found.any { it.variant == WaVariant.Official && it.segments.first() == "Android" })
        assertTrue(found.any { it.variant == WaVariant.Business && it.segments.first() == "Android" })
    }

    @Test
    fun aGrantInsideOneCopyYieldsOnlyThatCopy() {
        assertEquals(
            listOf(WaCandidate(WaVariant.Official, segments("WhatsApp/Media/.Statuses"))),
            waCandidates(segments("Android/media/com.whatsapp")),
        )
        assertEquals(
            listOf(WaCandidate(WaVariant.Business, segments("Media/.Statuses"))),
            waCandidates(segments("Android/media/com.whatsapp.w4b/WhatsApp Business")),
        )
        assertEquals(
            listOf(WaCandidate(WaVariant.Official, segments(".Statuses"))),
            waCandidates(segments("WhatsApp/Media")),
        )
        assertEquals(
            listOf(WaCandidate(WaVariant.Business, segments(".Statuses"))),
            waCandidates(segments("WhatsApp Business/Media")),
        )
    }

    @Test
    fun theOldStatusesGrantStillWorks() {
        // What 1.6 asked for: the .Statuses folder itself.
        assertEquals(
            listOf(WaCandidate(WaVariant.Official, emptyList())),
            waCandidates(segments("Android/media/com.whatsapp/WhatsApp/Media/.Statuses")),
        )
        assertEquals(
            listOf(WaCandidate(WaVariant.Business, emptyList())),
            waCandidates(
                segments("Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses"),
            ),
        )
        // No path clue whose it is: one unlabelled candidate, not two.
        assertEquals(
            listOf(WaCandidate(WaVariant.Other, emptyList())),
            waCandidates(segments("Download/.Statuses")),
        )
    }

    @Test
    fun ancestorsAndRenamedCopiesAreFound() {
        // Granting Android itself still reaches media below it.
        assertTrue(
            waCandidates(segments("Android")).contains(
                WaCandidate(
                    WaVariant.Official,
                    segments("media/com.whatsapp/WhatsApp/Media/.Statuses"),
                ),
            ),
        )
        // A copied media folder under another name/volume: the package
        // folder inside it is recognisable on its own.
        assertEquals(
            listOf(
                WaCandidate(WaVariant.Business, segments("WhatsApp Business/Media/.Statuses")),
                WaCandidate(WaVariant.Business, segments("WhatsApp/Media/.Statuses")),
            ),
            waCandidates(segments("Backup/com.whatsapp.w4b")),
        )
        // Case does not matter; folder names on some phones differ in it.
        assertTrue(waCandidates(segments("android/MEDIA")).isNotEmpty())
    }

    @Test
    fun anUnrelatedGrantFindsNothing() {
        assertTrue(waCandidates(segments("Download")).isEmpty())
        assertTrue(waCandidates(segments("Pictures/Camera")).isEmpty())
        // A generic «Media» alone names no copy; the sheet's name scan
        // is what may still find a .Statuses inside it.
        assertTrue(waCandidates(segments("SomeApp/Media")).isEmpty())
    }

    @Test
    fun variantHintReadsThePath() {
        assertEquals(WaVariant.Business, waVariantHint(segments("Android/media/com.whatsapp.w4b")))
        assertEquals(WaVariant.Official, waVariantHint(segments("WhatsApp/Media")))
        assertEquals(null, waVariantHint(segments("Android/media")))
    }

    @Test
    fun eachCopyIsApprovedAndShownSeparately() {
        // Even a grant wide enough for both copies yields only the
        // approved copy's statuses, never the other's mixed in.
        val media = segments("Android/media")
        assertEquals(
            listOf(WaCandidate(WaVariant.Official, segments("com.whatsapp/WhatsApp/Media/.Statuses"))),
            waCandidatesFor(media, WaVariant.Official),
        )
        assertTrue(waCandidatesFor(media, WaVariant.Business).all { it.variant == WaVariant.Business })
        // A grant inside one copy gives the other copy nothing.
        assertTrue(
            waCandidatesFor(segments("Android/media/com.whatsapp"), WaVariant.Business).isEmpty(),
        )
        // The picker opens at each copy's own folder.
        assertEquals("Android/media/com.whatsapp", waInitialPath(WaVariant.Official))
        assertEquals("Android/media/com.whatsapp.w4b", waInitialPath(WaVariant.Business))
    }

    @Test
    fun onlyStatusMediaCounts() {
        assertTrue(waIsStatusMedia("IMG-20261225-WA0001.jpg", "image/jpeg"))
        assertTrue(waIsStatusMedia("VID-20261225-WA0002.mp4", null))
        assertTrue(waIsStatusMedia("status", "video/mp4"))
        assertFalse(waIsStatusMedia(".nomedia", null))
        assertFalse(waIsStatusMedia("notes.txt", "text/plain"))
        assertFalse(waIsStatusMedia("voice.opus", "audio/ogg"))
    }

    @Test
    fun videoAndMimeComeFromMimeThenExtension() {
        assertTrue(waIsVideo("VID-1.MP4", null))
        assertTrue(waIsVideo("status", "video/mp4"))
        assertFalse(waIsVideo("IMG-1.jpg", null))
        // A real mime wins; a placeholder one falls back to the name.
        assertEquals("video/mp4", waStatusMime("VID-1.mp4", "video/mp4"))
        assertEquals("image/jpeg", waStatusMime("IMG-1.JPG", "application/octet-stream"))
        assertEquals("image/webp", waStatusMime("IMG-1.webp", null))
        assertEquals("video/x-matroska", waStatusMime("VID-1.mkv", ""))
        assertEquals("image/*", waStatusMime("status", null))
    }

    @Test
    fun aMultiShareKeepsItsKindUnlessMixed() {
        assertEquals("video/*", waShareMime(listOf("video/mp4", "video/webm")))
        assertEquals("image/*", waShareMime(listOf("image/jpeg")))
        assertEquals("*/*", waShareMime(listOf("image/jpeg", "video/mp4")))
        assertEquals("*/*", waShareMime(emptyList()))
    }

    @Test
    fun statusesSortNewestFirstWithAStableTieBreak() {
        val items = listOf("b.jpg" to 10L, "a.jpg" to 10L, "c.mp4" to 30L, "d.jpg" to 20L)
        assertEquals(
            listOf("c.mp4", "d.jpg", "a.jpg", "b.jpg"),
            waSortedStatuses(items, { it.second }, { it.first }).map { it.first },
        )
    }

    @Test
    fun selectionTogglesOneStatusAtATime() {
        assertEquals(setOf("a"), waToggleSelection(emptySet(), "a"))
        assertEquals(setOf("a", "b"), waToggleSelection(setOf("a"), "b"))
        assertEquals(setOf("b"), waToggleSelection(setOf("a", "b"), "a"))
    }

    @Test
    fun android10AndBelowUseTheLegacyRootPaths() {
        // Android 10 = API 29: picker and guidance name the root folders.
        assertTrue(waLegacyLayout(29))
        assertTrue(waLegacyLayout(26))
        assertFalse(waLegacyLayout(30))
        assertEquals("WhatsApp", waInitialPath(WaVariant.Official, 29))
        assertEquals("WhatsApp Business", waInitialPath(WaVariant.Business, 29))
        assertEquals("Android/media/com.whatsapp", waInitialPath(WaVariant.Official, 30))
        assertEquals("Android/media/com.whatsapp.w4b", waInitialPath(WaVariant.Business, 35))
        assertEquals("WhatsApp/Media/.Statuses", waShownPath(WaVariant.Official, 29))
        assertEquals("WhatsApp Business/Media/.Statuses", waShownPath(WaVariant.Business, 28))
        assertEquals(
            "Android/media/com.whatsapp/WhatsApp/Media/.Statuses",
            waShownPath(WaVariant.Official, 30),
        )
        // A legacy grant still resolves to that copy alone.
        assertEquals(
            listOf(WaCandidate(WaVariant.Official, segments("Media/.Statuses"))),
            waCandidatesFor(segments("WhatsApp"), WaVariant.Official),
        )
        assertEquals(
            listOf(WaCandidate(WaVariant.Business, segments("Media/.Statuses"))),
            waCandidatesFor(segments("WhatsApp Business"), WaVariant.Business),
        )
    }
}
