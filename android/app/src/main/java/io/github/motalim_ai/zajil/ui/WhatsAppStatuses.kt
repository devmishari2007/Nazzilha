package io.github.motalim_ai.zajil.ui

/**
 * Where WhatsApp keeps the statuses it has shown, and how to find them
 * from whatever folder the user granted (1.7).
 *
 * The user grants one folder once — ideally `Android/media` — and never
 * hunts for `.Statuses` themselves: from the granted path we work out
 * which known status folders can live under it, for the official app
 * (`com.whatsapp`) and WhatsApp Business (`com.whatsapp.w4b`), plus the
 * old pre-Android-11 places (`WhatsApp/Media/.Statuses`) when the grant
 * actually reaches them. Pure path logic, no Android types, so the
 * discovery rules are unit-tested; the sheet walks the granted tree
 * through SAF and reads nothing outside it.
 */

/** Which WhatsApp a status folder belongs to. */
internal enum class WaVariant { Official, Business, Other }

/**
 * One place to look: [segments] are the folder names to descend from the
 * granted root (empty when the granted folder is the status folder
 * itself), and [variant] is whose statuses live there.
 */
internal data class WaCandidate(val variant: WaVariant, val segments: List<String>)

/** The status folders WhatsApp is known to use, relative to the storage root. */
internal val WA_KNOWN_PATHS: List<Pair<WaVariant, List<String>>> = listOf(
    WaVariant.Official to listOf("Android", "media", "com.whatsapp", "WhatsApp", "Media", ".Statuses"),
    // The business app's inner folder is «WhatsApp Business» on most
    // phones; a few builds keep plain «WhatsApp» there, so both are tried
    // and the package name decides the label either way.
    WaVariant.Business to listOf("Android", "media", "com.whatsapp.w4b", "WhatsApp Business", "Media", ".Statuses"),
    WaVariant.Business to listOf("Android", "media", "com.whatsapp.w4b", "WhatsApp", "Media", ".Statuses"),
    WaVariant.Official to listOf("WhatsApp", "Media", ".Statuses"),
    WaVariant.Business to listOf("WhatsApp Business", "Media", ".Statuses"),
)

/** The folder above every copy; a grant here can reach them all. */
internal const val WA_MEDIA_PATH = "Android/media"

/**
 * Where the picker opens for [variant]'s own consent: that copy's
 * folder under media, so the user grants the folder in front of them
 * instead of hunting for it. Each copy is approved separately (1.7);
 * granting one never shows the other's statuses.
 */
internal fun waInitialPath(variant: WaVariant, sdkInt: Int = 30): String =
    if (waLegacyLayout(sdkInt)) {
        // Android 10 and below: WhatsApp kept its media at the storage
        // root, before scoped storage moved it under Android/media.
        if (variant == WaVariant.Business) "WhatsApp Business" else "WhatsApp"
    } else if (variant == WaVariant.Business) {
        "Android/media/com.whatsapp.w4b"
    } else {
        "Android/media/com.whatsapp"
    }

/** Android 10 (API 29) and below keep WhatsApp media at the root. */
internal fun waLegacyLayout(sdkInt: Int): Boolean = sdkInt <= 29

/**
 * The status path to name to the user for [variant] on this Android:
 * the legacy root path on Android 10 and below, the Android/media one
 * from 11 up. Shown in the grant guidance so the folder in front of
 * them matches the words.
 */
internal fun waShownPath(variant: WaVariant, sdkInt: Int): String = when {
    waLegacyLayout(sdkInt) && variant == WaVariant.Business -> "WhatsApp Business/Media/.Statuses"
    waLegacyLayout(sdkInt) -> "WhatsApp/Media/.Statuses"
    variant == WaVariant.Business -> "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses"
    else -> "Android/media/com.whatsapp/WhatsApp/Media/.Statuses"
}

/**
 * The status folders of [variant] alone reachable from [granted]: a
 * grant wider than the copy (media itself, say) still yields only that
 * copy's statuses, never the other copy's mixed in. The one exception
 * is an unlabelled `.Statuses` grant from before the copies were
 * separated, which belongs to whichever card the user opens it under.
 */
internal fun waCandidatesFor(granted: List<String>, variant: WaVariant): List<WaCandidate> =
    waCandidates(granted).filter { it.variant == variant || it.variant == WaVariant.Other }

private fun List<String>.endsWithPath(other: List<String>): Boolean =
    other.size <= size && takeLast(other.size).zip(other).all { (a, b) -> a.equals(b, ignoreCase = true) }

/**
 * Whose folder [granted] already is inside, when its path says so:
 * a grant under `com.whatsapp.w4b` or «WhatsApp Business» is the
 * business copy's, under `com.whatsapp` or a «WhatsApp» folder the
 * official one's. Null when the path names neither (e.g. `Android/media`
 * itself, which holds both).
 */
internal fun waVariantHint(granted: List<String>): WaVariant? {
    val lower = granted.map { it.lowercase() }
    return when {
        "com.whatsapp.w4b" in lower || "whatsapp business" in lower -> WaVariant.Business
        "com.whatsapp" in lower || "whatsapp" in lower -> WaVariant.Official
        else -> null
    }
}

/**
 * The status folders reachable from a grant on [granted] (its path
 * segments below the storage root; empty for the root itself).
 *
 * A known path matches when the grant is one of its ancestors — or ends
 * with a recognisable slice of it, so a grant on a copied/renamed media
 * folder, another volume, or the `.Statuses` folder itself (what 1.6
 * asked for) still finds its way. A grant that names one copy only ever
 * yields that copy. An unrelated grant yields nothing, and the sheet
 * says so instead of showing an empty screen.
 */
internal fun waCandidates(granted: List<String>): List<WaCandidate> {
    val clean = granted.map { it.trim() }.filter { it.isNotEmpty() && it != "." }
    // The status folder itself, with nothing in the path saying whose:
    // one unlabelled candidate, not the same folder twice.
    if (clean.lastOrNull()?.equals(".Statuses", ignoreCase = true) == true &&
        waVariantHint(clean) == null
    ) {
        return listOf(WaCandidate(WaVariant.Other, emptyList()))
    }
    val hint = waVariantHint(clean)
    val found = mutableListOf<WaCandidate>()
    for ((variant, path) in WA_KNOWN_PATHS) {
        if (hint != null && variant != hint) continue
        if (clean.isEmpty()) {
            found += WaCandidate(variant, path)
            continue
        }
        // The grant is the status folder, or inside it.
        if (clean.size >= path.size && clean.take(path.size).zip(path)
                .all { (a, b) -> a.equals(b, ignoreCase = true) }
        ) {
            found += WaCandidate(variant, emptyList())
            continue
        }
        // The grant ends with a slice of the known path: descend the rest.
        // A one-segment slice only counts when the segment alone is
        // unmistakable (a package name), never a generic «Media».
        var best: List<String>? = null
        for (start in path.indices) {
            for (end in start + 1 until path.size) {
                val slice = path.subList(start, end)
                val unmistakable = slice.size >= 2 || start == 0 ||
                    slice.single().lowercase() in
                    setOf("com.whatsapp", "com.whatsapp.w4b", "whatsapp", "whatsapp business")
                if (unmistakable && clean.endsWithPath(slice)) {
                    val rest = path.subList(end, path.size)
                    if (best == null || rest.size < best.size) best = rest
                }
            }
        }
        best?.let { found += WaCandidate(variant, it) }
    }
    return found.distinct().sortedBy { it.variant.ordinal }
}

/** Whether a file in a status folder is a status picture or video. */
internal fun waIsStatusMedia(name: String, mime: String?): Boolean {
    if (name.startsWith(".")) return false
    if (mime?.startsWith("image/") == true || mime?.startsWith("video/") == true) return true
    return name.substringAfterLast('.', "").lowercase() in
        WA_IMAGE_EXTENSIONS + WA_VIDEO_EXTENSIONS
}

/** The extensions WhatsApp statuses arrive with, by kind. */
internal val WA_VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "3gp", "mov")
internal val WA_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "jfif", "heif", "heic", "avif")

private fun waExtension(name: String): String =
    name.substringAfterLast('.', "").lowercase()

/** Whether a status is a video (its mime first, its name when mime is absent). */
internal fun waIsVideo(name: String, mime: String?): Boolean =
    mime?.startsWith("video/") == true ||
        (mime.isNullOrBlank() && waExtension(name) in WA_VIDEO_EXTENSIONS)

/**
 * The type to open or share a status as: the folder's own mime when it
 * gave one, else the type its extension names, else a plain media type
 * so an opener is still offered instead of nothing happening.
 */
internal fun waStatusMime(name: String, mime: String?): String {
    if (!mime.isNullOrBlank() && mime != "application/octet-stream") return mime
    return when (waExtension(name)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "jfif" -> "image/jpeg"
        "heif" -> "image/heif"
        "heic" -> "image/heic"
        "avif" -> "image/avif"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "mov" -> "video/quicktime"
        else -> if (waIsVideo(name, mime)) "video/*" else "image/*"
    }
}

/**
 * The one type a multi-share declares: all videos or all pictures keep
 * their kind; a mixed handful declares any type, so no receiver drops
 * half of it.
 */
internal fun waShareMime(types: List<String>): String = when {
    types.isEmpty() -> "*/*"
    types.all { it.startsWith("video/") } -> "video/*"
    types.all { it.startsWith("image/") } -> "image/*"
    else -> "*/*"
}

/** Newest first, name as the tie-break, so the grid order never shuffles. */
internal fun <T> waSortedStatuses(
    items: List<T>,
    modified: (T) -> Long,
    name: (T) -> String,
): List<T> = items.sortedWith(
    compareByDescending<T> { modified(it) }.thenBy { name(it).lowercase() },
)

/** [selected] with [id] ticked or unticked. */
internal fun waToggleSelection(selected: Set<String>, id: String): Set<String> =
    if (id in selected) selected - id else selected + id
