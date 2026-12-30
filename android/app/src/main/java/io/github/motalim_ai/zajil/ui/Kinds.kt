package io.github.motalim_ai.zajil.ui

import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.video.Container

/** A file's kind, by its name's extension, as the desktop's categories group them. */
enum class Kind(val icon: LineIcon) {
    Video(LineIcon.Video),
    Music(LineIcon.Music),
    Images(LineIcon.Image),
    Documents(LineIcon.File),
    Programs(LineIcon.App),
    Archives(LineIcon.Archive),
    Other(LineIcon.File),
    ;

    companion object {
        private val byExtension: Map<String, Kind> = buildMap {
            listOf(
                "mp4", "mkv", "webm", "avi", "mov", "m4v", "3gp", "3gpp", "3g2", "flv", "wmv",
                "ts", "m2ts", "mts", "mpg", "mpeg", "ogv", "asf", "vob", "f4v", "rm", "rmvb",
            ).forEach { put(it, Video) }
            listOf(
                "mp3", "m4a", "m4p", "aac", "ogg", "oga", "opus", "flac", "wav", "wave", "wma",
                "amr", "mka", "aif", "aiff", "mid", "midi",
            ).forEach { put(it, Music) }
            listOf(
                "jpg", "jpeg", "jfif", "pjpeg", "pjp", "png", "gif", "webp", "bmp", "svg",
                "heic", "heics", "heif", "heifs", "hif", "avif", "tif", "tiff", "ico", "jxl",
            ).forEach { put(it, Images) }
            listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "epub", "csv")
                .forEach { put(it, Documents) }
            listOf("apk", "apks", "xapk", "exe", "msi", "dmg", "deb", "rpm", "appimage", "pkg").forEach { put(it, Programs) }
            listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz", "zst", "iso").forEach { put(it, Archives) }
        }

        /**
         * The extension a name really ends with: its last path part, no
         * query or fragment, and a still-downloading «.part» suffix seen
         * through («photo.jpg.part» is a picture, not a «part» file).
         */
        fun extensionOf(name: String): String {
            var base = name.substringAfterLast('/').substringAfterLast('\\')
                .substringBefore('?').substringBefore('#').trim().trimEnd('.')
            if (base.lowercase().endsWith(".part")) base = base.dropLast(".part".length)
            if (base.lowercase().endsWith(".zajil-part")) base = base.dropLast(".zajil-part".length)
            return base.substringAfterLast('.', "").lowercase()
        }

        fun ofName(name: String): Kind = byExtension[extensionOf(name)] ?: Other

        fun of(download: Download): Kind {
            // The file that actually landed wins over how it was fetched
            // (1.8.3): a picture saved from a video page (or renamed, or
            // restored from the folder) kept video != null and was sent
            // to the frame grabber, which failed and left only an icon.
            // A name with no known extension (a title, a subtitle) says
            // nothing, so the fetch's own kind decides then.
            for (candidate in listOf(download.shownName, download.file, download.chosenName)) {
                val kind = candidate?.let(::ofName) ?: Other
                if (kind != Other) return kind
            }
            return when {
                download.video?.container == Container.M4a -> Music
                download.video != null -> Video
                // A playlist's video not read yet: the sound alone, or a video.
                download.plan != null -> if (download.plan.height == null) Music else Video
                else -> ofName(download.name)
            }
        }
    }
}

/** Where a download is, as the D5 design groups it: its row's colours and its filter chip. */
enum class Stage {
    Active, Done, Waiting, Failed;

    companion object {
        fun of(status: Status): Stage = when (status) {
            Status.Running, Status.Merging, Status.Decrypting, Status.Publishing -> Active
            Status.Done -> Done
            Status.Failed -> Failed
            Status.Queued, Status.Paused, Status.Interrupted, Status.NeedsLocalNetwork -> Waiting
        }
    }
}

/** The downloads' filters: by stage (D5), then by kind when there is one of it. */
enum class Filter {
    All, Active, Done, Waiting, Failed, Playlists, Video, Music, Images, Documents, Programs, Archives, Other;

    fun matches(download: Download): Boolean = when (this) {
        All -> true
        Active -> Stage.of(download.status) == Stage.Active
        Done -> Stage.of(download.status) == Stage.Done
        Waiting -> Stage.of(download.status) == Stage.Waiting
        Failed -> Stage.of(download.status) == Stage.Failed
        // A playlist's videos go to its own folder (0.3.0).
        Playlists -> download.folder != null || download.plan != null
        Video -> Kind.of(download) == Kind.Video
        Music -> Kind.of(download) == Kind.Music
        Images -> Kind.of(download) == Kind.Images
        Documents -> Kind.of(download) == Kind.Documents
        Programs -> Kind.of(download) == Kind.Programs
        Archives -> Kind.of(download) == Kind.Archives
        Other -> Kind.of(download) == Kind.Other
    }

    companion object {
        /** The home's «النشاط» card: the stages but «failed». */
        val HOME = listOf(All, Active, Done, Waiting)
        val STAGES = listOf(All, Active, Done, Waiting, Failed)
        val KINDS = listOf(Video, Music, Images, Documents, Programs, Archives, Other)
    }
}

/**
 * The pure decisions behind thumbnails (1.8.3), kept free of Android so
 * they are unit-tested: what a cached picture is keyed by, how long a
 * failure is believed, where in a video a frame is looked for, and how
 * a sampled decode is sized. The old cache was keyed by download id
 * alone and a miss was believed for a day, so a picture that arrived
 * late (finished, published, renamed, its page picture read) kept the
 * icon — or the earlier picture — it first failed with.
 */
internal object ThumbLogic {
    /**
     * One source state's cache key. Any change that can change the
     * picture — a new uri, file, name, page picture, kind, or finishing
     * (with its final size) — is a new key, so nothing stale is served
     * and no old miss blocks the retry. Progress while downloading is
     * deliberately not in the key: it changes every tick.
     */
    fun cacheKey(
        id: Long,
        kind: Kind,
        done: Boolean,
        uri: String?,
        file: String?,
        shownName: String?,
        thumbnail: String?,
        finalSize: Long?,
    ): String {
        val raw = listOf(
            id.toString(), kind.name, if (done) "done" else "open",
            uri.orEmpty(), file.orEmpty(), shownName.orEmpty(), thumbnail.orEmpty(),
            if (done) (finalSize ?: 0).toString() else "",
        ).joinToString("\u0000")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return "$id-" + digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** A status file's key: its uri, and its size and time in case it is replaced in place. */
    fun statusKey(uri: String, size: Long, modified: Long): String = "$uri|$size|$modified"

    /**
     * How long a failed build is believed before trying again; 0 means
     * do not remember the failure at all. A failure is only ever
     * remembered briefly: the file may still be arriving, its uri may
     * not be readable yet, or the network may be down — none of those
     * is a verdict on the picture. (A kind with no picture at all and
     * no page picture needs no memory: deciding so costs nothing.)
     */
    fun missTtlMs(done: Boolean, hasLocalSource: Boolean, hasRemoteThumb: Boolean, thumbableKind: Boolean): Long = when {
        !thumbableKind && !hasRemoteThumb -> 0
        !done && !hasLocalSource && !hasRemoteThumb -> 0
        !done -> 5 * 60 * 1000L
        hasLocalSource -> 30 * 60 * 1000L
        else -> 6 * 60 * 60 * 1000L
    }

    /** Whether a remembered miss of [ageMs] still blocks a retry. */
    fun missBlocks(ageMs: Long, ttlMs: Long): Boolean = ttlMs > 0 && ageMs in 0 until ttlMs

    /** A finished file's own picture beats the page's; before that, the page's is all there is. */
    fun preferLocalFirst(done: Boolean): Boolean = done

    /**
     * Where to look for a video's frame, in microseconds, best first:
     * a tenth in (past black intros), then fixed early marks, then the
     * middle, and only last the very first frame — frame zero is black
     * or a logo often enough that it must not be the only try (it was,
     * for WhatsApp statuses). Marks past the end are dropped when the
     * duration is known.
     */
    fun frameTimesUs(durationMs: Long): List<Long> {
        // A day at most: a garbage duration must not overflow the marks.
        val duration = durationMs.coerceIn(0, 24 * 60 * 60 * 1000L)
        val marks = mutableListOf<Long>()
        if (duration > 0) marks += (duration * 100).coerceIn(0, 30_000_000)
        marks += listOf(1_000_000L, 500_000L, 2_000_000L)
        if (duration > 0) marks += duration * 500
        marks += 0L
        return marks.distinct().filter { duration <= 0 || it < duration * 1000 }
            .ifEmpty { listOf(0L) }
    }

    /** The power-of-two sample that brings both sides near [edge] (never below 1). */
    fun sampleSize(width: Int, height: Int, edge: Int): Int {
        if (width <= 0 || height <= 0 || edge <= 0) return 1
        var sample = 1
        while (width / sample > edge * 2 || height / sample > edge * 2) sample *= 2
        return sample
    }

    /**
     * The turn an EXIF orientation value asks for, as degrees clockwise
     * and whether to mirror first. Values are the EXIF standard's own
     * (1 upright, 3 upside down, 6/8 sideways, 2/4/5/7 mirrored).
     */
    fun exifTurn(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        2 -> 0 to true
        3 -> 180 to false
        4 -> 180 to true
        5 -> 90 to true
        6 -> 90 to false
        7 -> 270 to true
        8 -> 270 to false
        else -> 0 to false
    }
}
