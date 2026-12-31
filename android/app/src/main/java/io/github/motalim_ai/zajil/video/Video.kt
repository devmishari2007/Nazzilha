package io.github.motalim_ai.zajil.video

import org.json.JSONObject

/** One format of a video, as yt-dlp found it (only the fields Zajil uses). */
data class Format(
    val id: String,
    val ext: String,
    val vcodec: String?,
    val acodec: String?,
    val height: Int?,
    val fps: Double?,
    val tbr: Double?,
    val size: Long?,
    val language: String?,
    val languagePreference: Int?,
    val note: String?,
    val url: String,
    val userAgent: String?,
    val hasDrm: Boolean,
    /** An HLS playlist: yt-dlp downloads it itself (A6). */
    val hls: Boolean = false,
    /** A DASH stream (a picture or a sound in pieces): yt-dlp downloads it itself, the app joins it. */
    val dash: Boolean = false,
    /**
     * The cookies its address needs, which yt-dlp got while reading the
     * page (TikTok's): in memory only, sent to that address only.
     */
    val cookieHeader: String? = null,
    /** The Referer its address needs (TikTok's image CDN refuses without it). */
    val referer: String? = null,
) {
    val hasVideo get() = vcodec != null && vcodec != "none"
    val hasAudio get() = acodec != null && acodec != "none"

    /**
     * One file with the picture and the sound (X's, Facebook's, TikTok's
     * MP4): codecs both said, or neither (the site did not say). Played as
     * it is, nothing to join.
     */
    val isWhole get() = !hasDrm && ((hasVideo && hasAudio) || (vcodec == null && acodec == null))

    /** A picture the site says has no sound (codec said or not), as one file. */
    val isSilentPicture get() = !hasDrm && !hls && acodec == "none" && vcodec != "none"

    /**
     * How much its sound is the video's own, as on the desktop
     * (`zajil-core` video.rs, `sound_rank`): yt-dlp marks the original
     * «original» and ranks it higher; a dubbed one lower.
     */
    val soundRank: Int
        get() {
            val note = note.orEmpty().lowercase()
            val marked = when {
                "original" in note -> 10
                "dubbed" in note -> -10
                else -> 0
            }
            return marked + (languagePreference ?: 0)
        }
}

/** A subtitle track of a video (0.5.0): one direct SRT/VTT address. */
data class Subtitle(
    val lang: String,
    /** Automatic captions, not ones the channel wrote. */
    val auto: Boolean,
    val ext: String,
    val url: String,
    val name: String? = null,
)

/** A video page that yt-dlp read. */
data class VideoInfo(
    val id: String,
    val title: String,
    val duration: Double?,
    val live: Boolean,
    val formats: List<Format>,
    val ytDlpVersion: String,
    /** The picture the page shows for it (an https link), for the format sheet. */
    val thumbnail: String? = null,
    /** Its channel's name. */
    val channel: String? = null,
    /** Its subtitle tracks (0.5.0), manual first, Arabic and English first. */
    val subtitles: List<Subtitle> = emptyList(),
) {
    companion object {
        /** yt-dlp's answer; an [error] if it could not read the page. */
        fun parse(json: String): Result<VideoInfo> {
            val o = JSONObject(json)
            if (o.has("error")) return Result.failure(VideoError(o.getString("error")))
            val formats = o.getJSONArray("formats").let { array ->
                (0 until array.length()).map { i ->
                    val f = array.getJSONObject(i)
                    Format(
                        id = f.getString("format_id"),
                        ext = f.optString("ext"),
                        vcodec = f.str("vcodec"),
                        acodec = f.str("acodec"),
                        height = f.int("height"),
                        fps = f.dbl("fps"),
                        tbr = f.dbl("tbr"),
                        size = f.long("filesize") ?: f.long("filesize_approx"),
                        language = f.str("language"),
                        languagePreference = f.int("language_preference"),
                        note = f.str("format_note"),
                        url = f.getString("url"),
                        userAgent = f.optJSONObject("http_headers")?.str("User-Agent"),
                        hasDrm = f.optBoolean("has_drm"),
                        hls = f.optBoolean("hls"),
                        dash = f.optBoolean("dash"),
                        cookieHeader = f.str("cookie_header"),
                        referer = f.optJSONObject("http_headers")?.let { it.str("Referer") ?: it.str("referer") },
                    )
                }
            }
            val subtitles = o.optJSONArray("subtitles")?.let { array ->
                (0 until array.length()).mapNotNull { i ->
                    val s = array.optJSONObject(i) ?: return@mapNotNull null
                    val url = s.str("url") ?: return@mapNotNull null
                    val ext = s.str("ext")?.lowercase()?.takeIf { it == "srt" || it == "vtt" } ?: return@mapNotNull null
                    Subtitle(s.str("lang") ?: return@mapNotNull null, s.optBoolean("auto"), ext, url, s.str("name"))
                }
            }.orEmpty()
            return Result.success(
                VideoInfo(
                    id = o.str("id").orEmpty(),
                    title = o.str("title") ?: o.str("id").orEmpty(),
                    duration = o.dbl("duration"),
                    live = o.optBoolean("is_live") || o.str("live_status") == "is_live",
                    formats = formats,
                    ytDlpVersion = o.str("version").orEmpty(),
                    thumbnail = o.str("thumbnail")?.takeIf { it.startsWith("https://") },
                    channel = o.str("channel") ?: o.str("uploader"),
                    subtitles = subtitles,
                ),
            )
        }

        private fun JSONObject.str(key: String) = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
        private fun JSONObject.int(key: String) = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }?.toInt()
        private fun JSONObject.long(key: String) = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }?.toLong()
        private fun JSONObject.dbl(key: String) = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }
    }
}

class VideoError(message: String) : Exception(message)

/** A sound to offer: the video's own, or one dubbed into a language. */
data class Sound(val language: String?, val original: Boolean)

/**
 * The file Zajil makes: a container MediaMuxer writes (ADR-0012, section
 * 6), with no conversion of the picture or the sound.
 */
enum class Container(val ext: String, val mime: String) {
    Mp4("mp4", "video/mp4"),
    Webm("webm", "video/webm"),
    M4a("m4a", "audio/mp4"),

    /** A photo post's picture (1.8.5): one whole file, named as it is. */
    Jpg("jpg", "image/jpeg"),
    Png("png", "image/png"),
    Webp("webp", "image/webp"),
    Gif("gif", "image/gif"),
}

/**
 * What to download for a choice: the picture (none for sound only) and the
 * sound; or one whole file ([audio] null: [video] has both, or an HLS
 * playlist yt-dlp downloads).
 */
data class Picked(
    val video: Format?,
    val audio: Format?,
    val container: Container,
    /** The part wanted (1.7); since 1.8.2 only its bytes download. */
    val clip: ClipRange? = null,
    /**
     * The user agreed (1.8.2) to the whole file downloading and the cut
     * happening on the phone, because this source cannot be
     * clip-downloaded (WebM, HLS/DASH, fragmented). Never set silently.
     */
    val clipFull: Boolean = false,
) {
    /** The whole file's size: what the download itself brings, clip or not. */
    val size: Long? get() = listOfNotNull(video, audio).map { it.size }.let { sizes ->
        if (sizes.isEmpty() || sizes.any { it == null }) null else sizes.sumOf { it!! }
    }

    /** The saved clip's estimated size, by its share of [durationMs]. */
    fun clipSize(durationMs: Long?): Long? = clip?.estimateSize(size, durationMs)

    /** One file, nothing to join. */
    val whole get() = audio == null && video != null
}

/**
 * The part of a video the user wants (1.7), from [startMs] to [endMs].
 * Since 1.8.2 only the part's bytes download for a plain MP4/M4A (the
 * app ranges over the file's own index; yt-dlp's download-sections
 * would need FFmpeg, which the app does not carry). The start lands on
 * the nearest keyframe at or before it. A source that cannot be ranged
 * is put to the user first: cancel, or the whole file then a local cut.
 */
data class ClipRange(val startMs: Long, val endMs: Long) {
    init {
        require(startMs >= 0 && endMs > startMs) { "a clip ends after it starts" }
    }

    val lengthMs: Long get() = endMs - startMs

    /** «1:00–2:30», for the file's name and the download's details. */
    fun label(): String = "${clock(startMs)}–${clock(endMs)}"

    /**
     * This range inside a video of [durationMs], or null when it is (nearly)
     * the whole video or too short to be a clip: then nothing is cut.
     */
    fun clamped(durationMs: Long?): ClipRange? {
        if (durationMs == null || durationMs < MIN_VIDEO_MS) return null
        val start = startMs.coerceIn(0, durationMs)
        val end = endMs.coerceIn(0, durationMs)
        if (end - start < MIN_CLIP_MS) return null
        if (start <= EDGE_MS && end >= durationMs - EDGE_MS) return null
        return ClipRange(start, end)
    }

    /** [fullSize] scaled by the clip's share of [durationMs]; null if either is unknown. */
    fun estimateSize(fullSize: Long?, durationMs: Long?): Long? {
        if (fullSize == null || fullSize <= 0 || durationMs == null || durationMs <= 0) return null
        return (fullSize.toDouble() * lengthMs.coerceAtMost(durationMs) / durationMs).toLong()
            .coerceIn(1, fullSize)
    }

    companion object {
        /** Shorter than this, a clip is not offered. */
        const val MIN_VIDEO_MS = 10_000L
        const val MIN_CLIP_MS = 1_000L

        /** Within this of both ends counts as the whole video. */
        const val EDGE_MS = 500L

        /** «0:07», «25:14», «1:02:09». */
        fun clock(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s >= 3600) {
                "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s % 3600 / 60, s % 60)
            } else {
                "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
            }
        }
    }
}

/**
 * A clip's mark on its page link (1.7): `zajil_clip=start-end` (seconds).
 * It makes the duplicate check tell a clip from the whole video and from
 * another clip of it, while the same clip again is still a duplicate.
 * Sites ignore the unknown parameter; [unmarked] takes it off before the
 * page is read again for fresh links.
 */
object ClipLinks {
    private val mark = Regex("[?&]zajil_clip=\\d+-\\d+")

    fun marked(url: String, clip: ClipRange): String {
        val clean = unmarked(url)
        val value = "zajil_clip=${clip.startMs / 1000}-${clip.endMs / 1000}"
        val hash = clean.indexOf('#')
        val base = if (hash >= 0) clean.substring(0, hash) else clean
        val fragment = if (hash >= 0) clean.substring(hash) else ""
        return base + (if ('?' in base) "&" else "?") + value + fragment
    }

    fun unmarked(url: String): String {
        val without = mark.replace(url, "")
        // A «?&» or a trailing «?» left behind by taking the mark out.
        return without.replace("?&", "?").trimEnd('?', '&')
    }
}

/**
 * A subtitle cut to a clip (1.7): the cues that overlap it, clamped to it
 * and shifted so the clip's start is zero. SRT and VTT, as downloaded.
 * A cue that cannot be read is dropped, never kept at its old time.
 */
object ClipSubtitles {
    private val timing = Regex(
        """(\d+):(\d{2}):(\d{2})[.,](\d{1,3})\s*-->\s*(\d+):(\d{2}):(\d{2})[.,](\d{1,3})(.*)""",
    )
    private val shortTiming = Regex(
        """(\d+):(\d{2})[.,](\d{1,3})\s*-->\s*(\d+):(\d{2})[.,](\d{1,3})(.*)""",
    )

    fun trim(text: String, ext: String, clip: ClipRange): String {
        val vtt = ext.lowercase() == "vtt"
        val cues = mutableListOf<Triple<Long, Long, List<String>>>()
        var start: Long? = null
        var end: Long? = null
        var settings = ""
        val body = mutableListOf<String>()
        fun flush() {
            val s = start
            val e = end
            if (s != null && e != null && body.isNotEmpty()) {
                val from = maxOf(s, clip.startMs)
                val to = minOf(e, clip.endMs)
                if (to > from) {
                    val lines = listOf(
                        stamp(from - clip.startMs, vtt) + " --> " + stamp(to - clip.startMs, vtt) + settings,
                    ) + body
                    cues += Triple(from, to, lines)
                }
            }
            start = null
            end = null
            settings = ""
            body.clear()
        }
        for (line in text.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val match = timing.matchEntire(line.trim()) ?: shortTiming.matchEntire(line.trim())
            when {
                match != null -> {
                    flush()
                    val g = match.groupValues
                    if (g.size == 10) {
                        start = ms(g[1], g[2], g[3], g[4])
                        end = ms(g[5], g[6], g[7], g[8])
                        settings = g[9]
                    } else {
                        start = ms("0", g[1], g[2], g[3])
                        end = ms("0", g[4], g[5], g[6])
                        settings = g[7]
                    }
                }
                line.isBlank() -> flush()
                start != null -> body += line
                // Before the first cue: the VTT header, cue numbers, notes.
                else -> Unit
            }
        }
        flush()
        val out = StringBuilder()
        if (vtt) out.append("WEBVTT\n\n")
        cues.forEachIndexed { i, (_, _, lines) ->
            if (!vtt) out.append(i + 1).append('\n')
            lines.forEach { out.append(it).append('\n') }
            out.append('\n')
        }
        return out.toString()
    }

    private fun ms(h: String, m: String, s: String, fraction: String): Long =
        ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 +
            fraction.padEnd(3, '0').take(3).toLong()

    private fun stamp(ms: Long, vtt: Boolean): String {
        val sep = if (vtt) '.' else ','
        return "%02d:%02d:%02d%c%03d".format(
            java.util.Locale.ROOT, ms / 3_600_000, ms % 3_600_000 / 60_000, ms % 60_000 / 1000, sep, ms % 1000,
        )
    }
}

/**
 * How far a page read has got, by its elapsed seconds (1.7), for the
 * sheet's words: 0 reading, 1 slow, 2 long (a challenge, usually
 * YouTube's), 3 very long (retry is offered). The read itself is one
 * yt-dlp call; these are honest stages of waiting, not of work done.
 */
fun readStage(seconds: Long): Int = when {
    seconds < 8 -> 0
    seconds < 30 -> 1
    seconds < 60 -> 2
    else -> 3
}

/**
 * Which formats make the file the user chose: the same idea as the
 * desktop's choice of quality and sound, without FFmpeg. MediaMuxer
 * writes H.264 with AAC into MP4, and VP9 with Opus into WebM; AV1 and
 * the rest are left out, so nothing ever needs converting.
 */
object VideoChoice {
    /**
     * Whether this phone's MediaMuxer can join AV1 into MP4 (0.5.0), checked
     * at runtime ([Muxer.av1Muxable]) and set at start; AV1 qualities are
     * offered only then, never on a phone that would fail to join them.
     */
    var av1Muxable: Boolean = false

    private fun muxable(f: Format): Container? = when {
        !f.hasVideo || f.hasAudio || f.hasDrm || f.hls -> null
        f.vcodec!!.startsWith("avc1") -> Container.Mp4
        f.vcodec.startsWith("vp9") || f.vcodec.startsWith("vp09") -> Container.Webm
        av1Muxable && (f.vcodec.startsWith("av01") || f.vcodec.startsWith("av1")) -> Container.Mp4
        else -> null
    }

    private fun fits(f: Format, container: Container): Boolean = when {
        !f.hasAudio || f.hasVideo || f.hasDrm || f.hls -> false
        container == Container.Webm -> f.acodec!!.startsWith("opus")
        else -> f.acodec!!.startsWith("mp4a")
    }

    /**
     * Whole files (picture and sound in one), not HLS. A video with no
     * sound at all (every format says so: Instagram's silent reels) has its
     * pictures for whole files.
     */
    private fun wholes(info: VideoInfo) =
        if (silent(info)) info.formats.filter { it.isSilentPicture } else info.formats.filter { !it.hls && it.isWhole }

    private fun silent(info: VideoInfo) = info.formats.isNotEmpty() && info.formats.all { it.acodec == "none" }

    private fun playlists(info: VideoInfo) = info.formats.filter { it.hls && !it.hasDrm }

    /**
     * The heights offered, highest first: of pictures to join with a
     * sound, of whole files, and of HLS playlists. [WHOLE] is a page's one
     * whole file whose height the site does not say (Facebook's «hd»).
     */
    fun qualities(info: VideoInfo): List<Int> {
        // A photo post (Instagram, TikTok slideshow): one picture choice.
        // Its formats say vcodec/acodec «none», so the whole-file and
        // silent-picture paths below never offered them (1.9.0 fix).
        if (isImageOnly(info)) return listOf(WHOLE)
        // A picture alone counts only with a sound to join it to (Facebook
        // gives VP9 pictures with no sound beside its whole files).
        val pictures = if (hasSoundOnly(info)) info.formats.filter { muxable(it) != null } else emptyList()
        val sounds = sounds(info)
        val heights = (pictures + wholes(info) + playlists(info))
            .mapNotNull { it.height }.filter { it > 0 }.distinct().sortedDescending()
            // Only a height that downloads with one of the sounds: Instagram's
            // 1920p is VP9, which joins only with Opus, and it has AAC only
            // (owner's report, 2026-11-01: «لا توجد هذه الجودة بهذا الصوت»).
            .filter { height -> sounds.any { pick(info, height, it) != null } }
        if (heights.isNotEmpty()) return heights
        return if (wholes(info).isNotEmpty() || playlists(info).isNotEmpty()) listOf(WHOLE) else emptyList()
    }

    /**
     * The post is a picture, no video in it (1.8.6): every format is an
     * image file. Said plainly in the sheet, since a picture offered as
     * «M4A»/sound-only left the user asking where the video was. After
     * signing in, a fresh read (the cache key holds the cookies) shows
     * the video instead when the post really has one.
     */
    /** A downloadable picture format, however its codecs are said. */
    fun isImage(f: Format): Boolean =
        !f.hasDrm && !f.hls && f.ext.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")

    fun images(info: VideoInfo): List<Format> = info.formats.filter { isImage(it) }

    fun isImageOnly(info: VideoInfo): Boolean =
        images(info).isNotEmpty() && info.formats.none { it.hasVideo }

    /** «Sound only» can be offered: the page has a sound alone. */
    fun hasSoundOnly(info: VideoInfo) = info.formats.any { it.hasAudio && !it.hasVideo && !it.hasDrm && !it.hls }

    /**
     * The sounds offered: the video's own first, then the dubbed ones by
     * language. A page of whole files only has its own sound.
     */
    fun sounds(info: VideoInfo): List<Sound> {
        if (isImageOnly(info)) return listOf(Sound(null, original = true))
        val audios = info.formats.filter { it.hasAudio && !it.hasVideo && !it.hasDrm && !it.hls }
        if (audios.isEmpty()) {
            return if (wholes(info).isNotEmpty() || playlists(info).isNotEmpty()) listOf(Sound(null, original = true)) else emptyList()
        }
        val top = audios.maxOf { it.soundRank }
        return audios
            .map { Sound(it.language, original = it.soundRank == top) }
            .distinct()
            .sortedWith(compareByDescending<Sound> { it.original }.thenBy { it.language.orEmpty() })
    }

    /**
     * The formats for [height] (null: the sound alone) and [sound]: the
     * best picture of that height that has a sound in [sound]'s language
     * to go with it in one container. Null if there is none.
     */
    fun pick(info: VideoInfo, height: Int?, sound: Sound): Picked? {
        if (isImageOnly(info)) {
            if (height == null) return null
            val image = images(info).maxWithOrNull(
                compareBy<Format> { (it.height ?: 0) }.thenBy { it.size ?: 0 },
            ) ?: return null
            return Picked(image, null, containerOf(image.ext))
        }
        val audios = info.formats.filter { it.hasAudio && !it.hasVideo && !it.hls && it.matches(sound, info) }
        if (height == null) {
            val audio = audios.filter { fits(it, Container.M4a) }.maxWithOrNull(bestSound) ?: return null
            return Picked(null, audio, Container.M4a)
        }
        val videos = info.formats.filter { it.height == height && muxable(it) != null }
            // H.264 in MP4 first: every player plays it. A direct file before
            // DASH's pieces: Zajil's engine resumes it with several connections.
            .sortedWith(compareBy<Format> { if (muxable(it) == Container.Mp4) 0 else 1 }.thenBy { if (it.dash) 1 else 0 }.thenByDescending { it.tbr ?: 0.0 })
        for (video in videos) {
            val container = muxable(video)!!
            val audio = audios.filter { fits(it, container) }.maxWithOrNull(compareBy<Format> { if (it.dash) 0 else 1 }.then(bestSound)) ?: continue
            return Picked(video, audio, container)
        }
        // A whole file of that height (or the page's best one, [WHOLE]):
        // H.264 in MP4 first, then the larger.
        if (sound.original) {
            // yt-dlp lists formats worst first: among equals, the last («hd» after «sd»).
            val whole = wholes(info).filter { if (height == WHOLE) true else it.height == height }
                .sortedWith(compareBy<Format> { if (it.ext == "mp4") 1 else 0 }.thenBy { it.height ?: 0 }.thenBy { it.size ?: 0 }.thenBy { it.tbr ?: 0.0 })
                .lastOrNull()
            if (whole != null) return Picked(whole, null, containerOf(whole.ext))
            val playlist = playlists(info).filter { if (height == WHOLE) true else it.height == height }
                .sortedWith(compareBy<Format> { it.height ?: 0 }.thenBy { it.tbr ?: 0.0 })
                .lastOrNull()
            // HLS is saved as MP4 (MediaMuxer, from its MPEG-TS).
            if (playlist != null) return Picked(playlist, null, Container.Mp4)
        }
        return null
    }

    /** The height of a page's whole file the site gives no height for. */
    const val WHOLE = 0

    /**
     * A playlist's video by its plan (0.3.0): the highest height up to
     * [height] that downloads, else the lowest above it (the nearest the
     * page has); [height] null: the sound alone, else the lowest picture.
     * The [dub]'s sound if the page has it, else the video's own.
     */
    fun forPlan(info: VideoInfo, height: Int?, dub: String?): Picked? {
        val sounds = sounds(info)
        val sound = sounds.firstOrNull { !it.original && it.language == dub } ?: sounds.firstOrNull { it.original } ?: sounds.firstOrNull()
            ?: return null
        if (height == null) pick(info, null, sound)?.let { return it }
        val heights = qualities(info)
        val order = if (height == null) {
            heights.sorted()
        } else {
            heights.filter { it <= height }.sortedDescending() + heights.filter { it > height }.sorted()
        }
        for (h in order) {
            pick(info, h, sound)?.let { return it }
            // The dub is not at this height: the video's own sound there.
            if (!sound.original) sounds.firstOrNull { it.original }?.let { own -> pick(info, h, own)?.let { return it } }
        }
        return null
    }

    private fun containerOf(ext: String) = when (ext.lowercase()) {
        "webm" -> Container.Webm
        "m4a" -> Container.M4a
        "jpg", "jpeg" -> Container.Jpg
        "png" -> Container.Png
        "webp" -> Container.Webp
        "gif" -> Container.Gif
        else -> Container.Mp4
    }

    /**
     * The plain sound before YouTube's range-compressed one («drc», quieter
     * peaks for small speakers), then the higher rate.
     */
    private val bestSound = compareBy<Format> { if ("drc" in it.id) 0 else 1 }.thenBy { it.tbr ?: 0.0 }

    private fun Format.matches(sound: Sound, info: VideoInfo): Boolean {
        val top = info.formats.filter { it.hasAudio && !it.hasVideo && !it.hls }.maxOfOrNull { it.soundRank }
        return if (sound.original) soundRank == top else soundRank != top && language == sound.language
    }
}

/**
 * Links Zajil reads with yt-dlp rather than downloading the page itself:
 * the desktop's list (apps/desktop/src/lib/videoSites.ts), the big sites'
 * video pages by their own paths.
 */
object VideoPages {
    private val pages: List<Pair<Regex, Regex>> = listOf(
        // A video, a playlist, or a channel's videos (0.3.0, as the desktop's since 1.1).
        Regex("^(www\\.|m\\.|music\\.)?youtube\\.com$") to Regex("^/(watch|shorts/|live/|embed/|clip/|playlist|@[^/]+/?(videos|shorts|streams)?/?$|channel/|c/|user/)"),
        Regex("^(www\\.)?youtube-nocookie\\.com$") to Regex("^/embed/"),
        Regex("^youtu\\.be$") to Regex("^/[\\w-]+"),
        Regex("^(www\\.|mobile\\.)?(x|twitter)\\.com$") to Regex("^/([^/]+/status/|i/web/status/)\\d+"),
        Regex("^t\\.co$") to Regex("^/[\\w-]+"),
        Regex("^(www\\.)?instagram\\.com$") to Regex("^/([\\w.]+/)?(p|reel|reels|tv)/[\\w-]+"),
        // Stories and highlights (1.4): yt-dlp's InstagramStory reads them;
        // a private account needs the user's own sign-in in the browser.
        Regex("^(www\\.)?instagram\\.com$") to Regex("^/stories/[\\w.]+(/\\d+)?/?$"),
        Regex("^t\\.me$") to Regex("^/[^/]+/\\d+"),
        Regex("^(www\\.)?pinterest\\.[\\w.]+$") to Regex("^/pin/\\d+"),
        Regex("^(www\\.|m\\.|web\\.)?facebook\\.com$") to Regex("^/(.+/videos/\\d|watch|reel/\\d|share/(v|r|p)/)"),
        Regex("^fb\\.watch$") to Regex("^/[\\w-]+"),
        Regex("^(www\\.|m\\.)?tiktok\\.com$") to Regex("^/@[^/]+/(video|photo)/\\d+"),
        Regex("^(vm|vt)\\.tiktok\\.com$") to Regex("^/[\\w-]+"),
        Regex("^(www\\.)?vimeo\\.com$") to Regex("^/\\d+"),
        Regex("^(www\\.)?dailymotion\\.com$") to Regex("^/video/"),
        // Snapchat's public Spotlight videos (yt-dlp's SnapchatSpotlight), by
        // their page or a shared short link. A Story page is not one: the
        // browser finds its files (layers 2 and 3). Never a private snap.
        Regex("^(www\\.)?snapchat\\.com$") to Regex("^/(spotlight/|@[^/]+/spotlight/|t/)[\\w-]+"),
        Regex("^t\\.snapchat\\.com$") to Regex("^/[\\w-]+"),
        Regex("^(www\\.|m\\.)?twitch\\.tv$") to Regex("^/(videos/\\d+|[^/]+/clip/)"),
        Regex("^(www\\.|old\\.|new\\.)?reddit\\.com$") to Regex("^/r/[^/]+/comments/"),
    )

    fun isVideoPage(url: String): Boolean {
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.rawPath.orEmpty()
        return pages.any { (h, p) -> h.containsMatchIn(host) && p.containsMatchIn(path) }
    }

    /**
     * Whether a YouTube video server's link is about to expire, by its own
     * `expire=` (seconds since 1970): with ten minutes' margin, as on the
     * desktop, so that a resumed stream asks yt-dlp for a fresh link first.
     */
    fun expiresSoon(url: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean {
        val expire = Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return expire - nowSeconds < 10 * 60
    }
}
