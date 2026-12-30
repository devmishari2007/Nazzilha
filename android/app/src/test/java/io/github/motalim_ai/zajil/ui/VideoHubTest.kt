package io.github.motalim_ai.zajil.ui

import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.video.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHubTest {
    private fun download(
        url: String,
        name: String? = null,
        page: String? = null,
    ) = Download(
        id = 1,
        url = url,
        status = Status.Done,
        shownName = name,
        page = page,
    )

    @Test
    fun shortNeedsARealShortDuration() {
        val video = download("https://example.com/a.mp4", "a.mp4")
        assertTrue(videoHubInCategory(VideoHubCategory.Short, video, 90_000))
        assertTrue(videoHubInCategory(VideoHubCategory.Short, video, SHORT_VIDEO_MS))
        assertFalse(videoHubInCategory(VideoHubCategory.Short, video, SHORT_VIDEO_MS + 1))
        // Unknown duration is never invented as short.
        assertFalse(videoHubInCategory(VideoHubCategory.Short, video, null))
        val song = download("https://example.com/a.mp3", "a.mp3")
        assertFalse(videoHubInCategory(VideoHubCategory.Short, song, 90_000))
        assertTrue(videoHubInCategory(VideoHubCategory.Music, song, null))
    }

    @Test
    fun socialAndStoriesComeFromTheRealLink() {
        val reel = download("https://www.instagram.com/reel/abc/", "reel.mp4")
        assertEquals(Platform.Instagram, videoHubPlatform(reel))
        assertTrue(videoHubInCategory(VideoHubCategory.Social, reel, null))
        assertFalse(videoHubInCategory(VideoHubCategory.Stories, reel, null))

        val story = download("https://www.instagram.com/stories/someone/123/", "s.mp4")
        assertTrue(videoHubInCategory(VideoHubCategory.Stories, story, null))

        val plain = download("https://example.com/movie.mp4", "movie.mp4")
        assertFalse(videoHubInCategory(VideoHubCategory.Social, plain, null))
        assertTrue(videoHubInCategory(VideoHubCategory.All, plain, null))
    }

    @Test
    fun queryAndDurationFormat() {
        val video = download("https://example.com/a.mp4", "الحلقة 12.mp4")
        assertTrue(videoHubMatchesQuery(video, "الحلقة"))
        assertFalse(videoHubMatchesQuery(video, "فيلم"))
        assertTrue(videoHubMatchesQuery(video, "  "))
        assertEquals("2:58", hubDuration(178_000))
        assertEquals("1:02:09", hubDuration(3_729_000))
    }
}

class PlayerLogicTest {
    @Test
    fun playerClocks() {
        assertEquals("00:00", playerTime(0))
        assertEquals("12:34", playerTime(754_000))
        assertEquals("1:02:09", playerTime(3_729_000))
        // Reference clocks are padded and never negative (1.8.2).
        assertEquals("00:05", playerTime(5_000))
        assertEquals("00:12", playerTime(12_000))
        assertEquals("00:00", playerTime(-5))
    }

    @Test
    fun displaySizeFitFillCrop() {
        // Portrait phone, landscape video.
        assertEquals(360f to 202.5f, videoDisplaySize(360f, 800f, 16f / 9f, 0))
        assertEquals(360f to 800f, videoDisplaySize(360f, 800f, 16f / 9f, 1))
        val crop = videoDisplaySize(360f, 800f, 16f / 9f, 2)
        assertEquals(800f, crop.second, 0.01f)
        assertTrue(crop.first > 360f)
        // Landscape phone, portrait video: fit keeps the whole picture.
        val fit = videoDisplaySize(800f, 360f, 9f / 16f, 0)
        assertEquals(360f, fit.second, 0.01f)
        assertTrue(fit.first < 800f)
    }

    @Test
    fun speedLabels() {
        assertEquals("1×", speedLabel(1f))
        assertEquals("1.5×", speedLabel(1.5f))
        assertEquals("0.75×", speedLabel(0.75f))
        assertEquals("3×", speedLabel(3f))
    }
}

class PlayerLogic181Test {
    @org.junit.Test
    fun repeatCycleAndMigration() {
        org.junit.Assert.assertEquals(1, nextRepeatMode(0))
        org.junit.Assert.assertEquals(0, nextRepeatMode(4))
        org.junit.Assert.assertEquals(2, migrateRepeatMode(1))
        org.junit.Assert.assertEquals(1, migrateRepeatMode(2))
        org.junit.Assert.assertEquals(4, migrateRepeatMode(3))
        org.junit.Assert.assertEquals(0, migrateRepeatMode(9))
    }

    @org.junit.Test
    fun completionByMode() {
        org.junit.Assert.assertEquals(CompletionAction.Stop, completionAction(0, 0, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Replay, completionAction(1, 2, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Next, completionAction(2, 0, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Wrap, completionAction(2, 2, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Next, completionAction(3, 0, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Stop, completionAction(3, 2, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Random, completionAction(4, 0, 2, false))
        org.junit.Assert.assertEquals(CompletionAction.Stop, completionAction(1, 0, 2, true))
    }

    @org.junit.Test
    fun abNormalizeAndLoop() {
        org.junit.Assert.assertEquals(1000 to 5000, normalizeAb(1000, 5000, 60000))
        org.junit.Assert.assertNull(normalizeAb(5000, 1000, 60000))
        org.junit.Assert.assertNull(normalizeAb(1000, 1200, 60000))
        org.junit.Assert.assertTrue(abShouldLoop(5000, 1000, 5000, 60000))
        org.junit.Assert.assertFalse(abShouldLoop(4999, 1000, 5000, 60000))
        org.junit.Assert.assertEquals(30000, abPointFromFraction(0.5f, 60000))
        org.junit.Assert.assertEquals(60000, abPointFromFraction(2f, 60000))
    }

    @org.junit.Test
    fun handScrubAndRotationAndSafePadding() {
        org.junit.Assert.assertEquals(90000, handScrubTarget(0, 0.5f, 600000))
        org.junit.Assert.assertEquals(600000, handScrubTarget(590000, 1f, 600000))
        org.junit.Assert.assertEquals(0, handScrubTarget(1000, -1f, 60000))
        org.junit.Assert.assertTrue(rotationTargetLandscape(false))
        org.junit.Assert.assertFalse(rotationTargetLandscape(true))
        org.junit.Assert.assertEquals(listOf(12, 10, 12, 14), playerSafePadding(0, 0, 0, 0))
        org.junit.Assert.assertEquals(listOf(56, 30, 12, 42), playerSafePadding(48, 24, 0, 34))
        // Portrait video in a landscape container fills height, fit mode.
        val fit = videoDisplaySize(800f, 360f, 9f / 16f, 0)
        org.junit.Assert.assertEquals(360f, fit.second, 0.01f)
        val fill = videoDisplaySize(800f, 360f, 9f / 16f, 1)
        org.junit.Assert.assertEquals(800f to 360f, fill)
    }
}

class PlayerLogic183Test {
    @org.junit.Test
    fun levelPercentClamps() {
        org.junit.Assert.assertEquals(0, levelPercent(0f))
        org.junit.Assert.assertEquals(50, levelPercent(0.5f))
        org.junit.Assert.assertEquals(100, levelPercent(1f))
        org.junit.Assert.assertEquals(100, levelPercent(1.7f))
        org.junit.Assert.assertEquals(0, levelPercent(-0.2f))
    }

    @org.junit.Test
    fun repeatNamesAndDescriptionsExplainEveryMode() {
        org.junit.Assert.assertEquals(5, REPEAT_SHORT.size)
        org.junit.Assert.assertEquals(5, REPEAT_DESCRIPTIONS.size)
        org.junit.Assert.assertEquals(5, REPEAT_LABELS.size)
        org.junit.Assert.assertEquals(5, REPEAT_SHORT.toSet().size)
        org.junit.Assert.assertTrue(REPEAT_LABELS[1].contains("يعيد هذا الفيديو"))
        org.junit.Assert.assertTrue(REPEAT_LABELS[3].contains("التالي"))
        // Single-video list: متواصل wraps to itself, متسلسل stops,
        // عشوائي has nothing to pick and stops.
        org.junit.Assert.assertEquals(CompletionAction.Wrap, completionAction(2, 0, 0, false))
        org.junit.Assert.assertEquals(CompletionAction.Stop, completionAction(3, 0, 0, false))
        org.junit.Assert.assertEquals(CompletionAction.Stop, completionAction(4, 0, 0, false))
    }

    @org.junit.Test
    fun pipAspectClampsToSystemLimits() {
        org.junit.Assert.assertEquals(16 to 9, pipAspect(0, 0))
        org.junit.Assert.assertEquals(1920 to 1080, pipAspect(1920, 1080))
        org.junit.Assert.assertEquals(239 to 100, pipAspect(4000, 1000))
        org.junit.Assert.assertEquals(100 to 239, pipAspect(720, 2400))
    }

    @org.junit.Test
    fun orientationRequestForcesBothWays() {
        org.junit.Assert.assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            orientationRequest(0),
        )
        org.junit.Assert.assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            orientationRequest(1),
        )
        org.junit.Assert.assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
            orientationRequest(2),
        )
        org.junit.Assert.assertEquals(1, nextRotationMode(0))
        org.junit.Assert.assertEquals(2, nextRotationMode(1))
        org.junit.Assert.assertEquals(0, nextRotationMode(2))
        org.junit.Assert.assertEquals(3, ROTATION_LABELS.toSet().size)
    }
}
