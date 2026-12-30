package io.github.motalim_ai.zajil.downloads

/** Which in-app viewer a finished file opens in (1.5), by extension. */
enum class ViewerKind { Video, Image, Audio, Archive, Text, Pdf, Apk, Other }

object Viewers {
    fun of(name: String): ViewerKind = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "m2ts", "mts",
        "flv", "mpg", "mpeg", "wmv", "ogv", "3gpp" -> ViewerKind.Video
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif" -> ViewerKind.Image
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "aif", "aiff",
        "wma", "mid", "midi", "mka", "oga" -> ViewerKind.Audio
        "zip", "jar" -> ViewerKind.Archive
        "txt", "md", "json", "log", "srt", "vtt", "csv", "xml" -> ViewerKind.Text
        "pdf" -> ViewerKind.Pdf
        "apk" -> ViewerKind.Apk
        else -> ViewerKind.Other
    }

    /**
     * A zip entry's safe relative path, or null when it tries to escape
     * (zip-slip): absolute, drive, or any «..» part. Never executed.
     */
    fun safeEntryPath(entry: String): String? {
        val clean = entry.replace('\\', '/').trim()
        if (clean.isEmpty() || clean.startsWith("/") || clean.contains(':')) return null
        val parts = clean.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }
}

/**
 * What the in-app Media3 player can actually open (1.8.1). Containers
 * ExoPlayer has no extractor for (AVI, FLV, WMV, WMA, AIFF, MIDI) are
 * named honestly instead of failing silently; codecs inside a supported
 * container still depend on the phone's own decoders.
 */
object PlayableFormats {
    val video = setOf("mp4", "mkv", "webm", "mov", "3gp", "3gpp", "m4v", "ts", "m2ts", "mts", "mpg", "mpeg", "ogv")
    val audio = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "mka")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isPlayable(name: String): Boolean =
        extension(name) in video || extension(name) in audio

    /** Arabic one-liner for the unsupported card, naming the format. */
    fun unsupportedNote(name: String): String =
        "صيغة ${extension(name).uppercase()} لا يشغّلها المشغّل الداخلي بعد. " +
            "الصيغ المدعومة: MP4 وMKV وWEBM وMOV وTS وMP3 وM4A وFLAC وOPUS وغيرها. " +
            "افتح الملف بتطبيق آخر أو نزّله بصيغة أخرى."
}
