package io.github.motalim_ai.zajil.ui

import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.PlaylistPlan
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.VideoJob
import io.github.motalim_ai.zajil.video.Container
import org.junit.Assert.assertEquals
import org.junit.Test

class KindTest {
    @Test
    fun kindsByExtensionInAnyCase() {
        assertEquals(Kind.Video, Kind.ofName("الحلقة 12.MP4"))
        assertEquals(Kind.Music, Kind.ofName("محاضرة.m4a"))
        assertEquals(Kind.Documents, Kind.ofName("تقرير-الربع-الثالث.pdf"))
        assertEquals(Kind.Programs, Kind.ofName("zajil-android-0.2.0.apk"))
        assertEquals(Kind.Archives, Kind.ofName("صور-الرحلة.zip"))
        assertEquals(Kind.Images, Kind.ofName("a.webp"))
    }

    @Test
    fun noExtensionIsAFile() {
        assertEquals(Kind.Other, Kind.ofName("download"))
        assertEquals(Kind.Other, Kind.ofName("archive.zip.part2"))
    }

    @Test
    fun widerImageAndMediaExtensions() {
        // The formats pictures actually arrive in (1.8.3): a jfif or
        // heif download used to be «Other» and never got a thumbnail.
        for (name in listOf("a.jfif", "a.heif", "a.heic", "a.hif", "a.tiff", "a.tif", "a.avif", "a.ico")) {
            assertEquals(name, Kind.Images, Kind.ofName(name))
        }
        assertEquals(Kind.Video, Kind.ofName("a.m2ts"))
        assertEquals(Kind.Video, Kind.ofName("a.mpg"))
        assertEquals(Kind.Video, Kind.ofName("a.ogv"))
        assertEquals(Kind.Music, Kind.ofName("a.amr"))
        assertEquals(Kind.Music, Kind.ofName("a.mka"))
    }

    @Test
    fun extensionSeesThroughPartQueryAndPath() {
        assertEquals(Kind.Images, Kind.ofName("photo.jpg.part"))
        assertEquals(Kind.Video, Kind.ofName("clip.mp4.zajil-part"))
        assertEquals(Kind.Images, Kind.ofName("photo.png?token=1"))
        assertEquals(Kind.Images, Kind.ofName("/Download/Nazzilha/Images/photo.JPEG"))
        assertEquals("jpg", Kind.extensionOf("photo.JPG.part"))
        assertEquals("", Kind.extensionOf("download"))
    }

    private fun videoJob(container: Container = Container.Mp4) = VideoJob(
        title = "عنوان الفيديو",
        container = container,
        streams = emptyList(),
        choice = "720p",
    )

    @Test
    fun landedFileKindBeatsHowItWasFetched() {
        // A picture saved through a video job is a picture: sending it
        // to the frame grabber was the missing-thumbnail bug (1.8.3).
        val picture = Download(
            id = 1, url = "https://example.com/page", status = Status.Done,
            shownName = "صورة.jpg", video = videoJob(),
        )
        assertEquals(Kind.Images, Kind.of(picture))

        val restored = Download(
            id = 2, url = "", status = Status.Done,
            file = "/Download/Nazzilha/Images/a.heif",
            plan = PlaylistPlan(title = "قائمة", height = 720, dub = null),
        )
        assertEquals(Kind.Images, Kind.of(restored))

        val sound = Download(
            id = 3, url = "https://example.com/page", status = Status.Done,
            shownName = "محاضرة.m4a", video = videoJob(),
        )
        assertEquals(Kind.Music, Kind.of(sound))
    }

    @Test
    fun fetchKindDecidesWhenTheNameSaysNothing() {
        val video = Download(
            id = 4, url = "https://example.com/watch", status = Status.Running,
            video = videoJob(),
        )
        assertEquals(Kind.Video, Kind.of(video))

        val audioOnly = Download(
            id = 5, url = "https://example.com/watch", status = Status.Running,
            video = videoJob(Container.M4a),
        )
        assertEquals(Kind.Music, Kind.of(audioOnly))

        // A subtitle beside a video keeps the video's kind (and picture).
        val subtitle = Download(
            id = 6, url = "https://example.com/watch", status = Status.Done,
            shownName = "ترجمة.srt", video = videoJob(),
        )
        assertEquals(Kind.Video, Kind.of(subtitle))

        val plannedSound = Download(
            id = 7, url = "https://example.com/list", status = Status.Queued,
            plan = PlaylistPlan(title = "حلقة", height = null, dub = null),
        )
        assertEquals(Kind.Music, Kind.of(plannedSound))
    }
}
