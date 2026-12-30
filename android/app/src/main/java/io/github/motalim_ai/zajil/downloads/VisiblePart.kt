package io.github.motalim_ai.zajil.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * The visible partial file (1.6): from the first second a download is
 * running, its file sits in the final folder (Download/Nazzilha/<type>/)
 * at its full size with a «.part» suffix, and the completed ranges are
 * mirrored into it as they land, beside a small «.nazzilha.json» note
 * holding the resume state. Android does not let an app write the public
 * Download folder by path, so the engine still writes in the app folder
 * and this mirrors the finished ranges out through MediaStore; the
 * mirrored bytes and the state note are what a reinstall recovers from.
 * The «.part» suffix keeps galleries and players from opening an
 * unfinished file as if it were complete; it is removed on completion.
 */
object VisiblePart {
    const val PART_SUFFIX = ".part"
    const val NOTE_SUFFIX = ".nazzilha.json"

    /** Where a download's visible file belongs: relative path under Download. */
    fun relativePath(context: Context, prefs: Prefs, fileName: String, folder: String?): String {
        val type = if (prefs.folderPerType) {
            Publisher.folderName(context, SaveCategory.of(fileName))
        } else {
            null
        }
        return listOfNotNull(Environment.DIRECTORY_DOWNLOADS, "Nazzilha", type, folder)
            .joinToString("/")
    }

    /**
     * Creates (or reuses) the visible «.part» file for [fileName] at
     * [total] bytes; returns its URI, or null where MediaStore refuses
     * (older Android, a chosen save folder): the download itself never
     * depends on this succeeding.
     */
    fun create(context: Context, prefs: Prefs, fileName: String, folder: String?, total: Long?): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || prefs.saveTree != null) return null
        val name = fileName + PART_SUFFIX
        val rel = relativePath(context, prefs, fileName, folder)
        find(context, rel, name)?.let { existing ->
            preallocate(context, existing, total)
            return existing
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, rel)
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        val uri = runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return null
        preallocate(context, uri, total)
        return uri
    }

    /** Sizes the visible file to the full download, sparse where the fs allows. */
    fun preallocate(context: Context, uri: Uri, total: Long?) {
        val size = total?.takeIf { it > 0 } ?: return
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                java.io.FileOutputStream(fd.fileDescriptor).channel.use { channel ->
                    if (channel.size() < size) channel.truncate(size)
                }
            }
        }
    }

    /**
     * Copies the completed ranges of the staging [partFile] (per its
     * engine [stateFile]'s segments) into the visible file. Only ranges
     * the state counts as done are copied, so the visible file never
     * claims bytes the engine has not synced. Returns bytes mirrored.
     */
    fun mirror(context: Context, uri: Uri, partFile: File, stateFile: File?): Long {
        if (!partFile.isFile) return 0
        val ranges = rangesOf(stateFile, partFile)
        if (ranges.isEmpty()) return 0
        var copied = 0L
        runCatching {
            RandomAccessFile(partFile, "r").use { source ->
                context.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                    java.io.FileOutputStream(fd.fileDescriptor).channel.use { out ->
                        for ((start, done) in ranges) {
                            if (done <= 0) continue
                            source.channel.transferTo(start, done, out.position(start))
                            copied += done
                        }
                    }
                }
            }
        }
        return copied
    }

    /** Done ranges from the engine state JSON; whole file when no state. */
    fun rangesOf(stateFile: File?, partFile: File): List<Pair<Long, Long>> {
        val text = stateFile?.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
            ?: return listOf(0L to partFile.length())
        return runCatching {
            val segments = JSONObject(text).getJSONArray("segments")
            (0 until segments.length()).map { i ->
                val s = segments.getJSONObject(i)
                s.getLong("start") to s.getLong("done")
            }
        }.getOrDefault(listOf(0L to partFile.length()))
    }

    /**
     * Writes/updates the resume note beside the visible file: the
     * download's own record plus the engine state text, so a reinstall
     * can rebuild the staging files and resume from the mirrored bytes.
     * The note may hold the source link; it lives in the user's own
     * Download folder, like the file itself.
     */
    fun writeNote(
        context: Context,
        prefs: Prefs,
        fileName: String,
        folder: String?,
        note: JSONObject,
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || prefs.saveTree != null) return null
        val name = fileName + NOTE_SUFFIX
        val rel = relativePath(context, prefs, fileName, folder)
        val uri = find(context, rel, name) ?: run {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, rel)
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            runCatching {
                context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
        } ?: return null
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(note.toString().toByteArray())
            }
        }
        return uri
    }

    fun delete(context: Context, uri: String?) {
        val parsed = uri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
        runCatching { context.contentResolver.delete(parsed, null, null) }
    }

    /** An existing entry of ours by folder and name, so restarts reuse it. */
    private fun find(context: Context, rel: String, name: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} = ?"
        return runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                arrayOf("$rel/", name),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(0).toString(),
                    )
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    /** One entry found in Download/Nazzilha by the recovery scan (1.6). */
    data class Found(
        val uri: Uri,
        val name: String,
        val size: Long,
        val relativePath: String,
    )

    /** Everything under Download/Nazzilha, for recovery after a reinstall. */
    fun scan(context: Context): List<Found> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val found = mutableListOf<Found>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                arrayOf("${Environment.DIRECTORY_DOWNLOADS}/Nazzilha%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    found += Found(
                        uri = Uri.withAppendedPath(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            cursor.getLong(0).toString(),
                        ),
                        name = cursor.getString(1) ?: continue,
                        size = cursor.getLong(2),
                        relativePath = cursor.getString(3) ?: "",
                    )
                }
            }
        }
        return found
    }

    fun readText(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()

    /** Copies a visible file back into staging (recovery). */
    fun copyTo(context: Context, uri: Uri, target: File): Boolean = runCatching {
        target.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return false
        true
    }.getOrDefault(false)
}

/** Pure helpers, unit-tested: names and same-file checks for link refresh. */
object LinkRefresh {
    /**
     * Whether a refreshed link still leads to the same file: same size
     * when both are known (a small tolerance for servers that round),
     * and no contradictory name. Unknown size never blocks by itself;
     * the engine's own validator check is the final word.
     */
    fun sameFile(oldTotal: Long?, newTotal: Long?, oldName: String?, newName: String?): Boolean {
        if (oldTotal != null && oldTotal > 0 && newTotal != null && newTotal > 0) {
            val tolerance = maxOf(16L, oldTotal / 1000)
            if (kotlin.math.abs(oldTotal - newTotal) > tolerance) return false
        }
        return true
    }

    /** A link is stale enough to refresh before resuming (1.6). */
    fun stale(statusAt: Long?, now: Long, failed: Boolean): Boolean =
        failed || (statusAt != null && now - statusAt > 60 * 60 * 1000L)

    /**
     * Whether a manual resume refreshes the link first (1.8.3). A video
     * with bytes already on disk always does: its stream links were
     * minted when it started — a ten-hour download paused a minute ago
     * still holds ten-hour-old links, and judging by the pause time
     * alone resumed on a dead link. Refreshing keeps every byte; only
     * the address changes.
     */
    fun refreshOnResume(
        isVideo: Boolean, done: Long, statusAt: Long?, now: Long, failed: Boolean,
    ): Boolean = stale(statusAt, now, failed) || (isVideo && done > 0)

    /** Automatic re-link attempts per run before failing openly (1.8.3). */
    fun relinkAllowed(attempts: Int): Boolean = attempts < 3

    /** Backoff before re-link attempt [attempts] (0-based), capped. */
    fun relinkBackoffMs(attempts: Int): Long =
        (5_000L shl attempts.coerceIn(0, 3)).coerceAtMost(40_000L)

    /**
     * The same stream in a fresh page read (1.8.3): the same format id,
     * or — ids change between reads on some sites — the same kind of
     * stream at the same height and container with a matching size.
     * Null when nothing matches: the caller keeps the bytes and fails
     * openly instead of restarting the stream from zero.
     */
    fun sameStream(
        oldFormatId: String, oldHeight: Int?, oldExt: String?, oldSize: Long?,
        candidates: List<Triple<String, Int?, Long?>>,
        candidateExts: List<String?>,
    ): Int? {
        val byId = candidates.indexOfFirst { it.first == oldFormatId }
        if (byId >= 0) return byId
        val matches = candidates.indices.filter { i ->
            val (_, height, size) = candidates[i]
            (oldHeight == null || height == oldHeight) &&
                (oldExt == null || candidateExts.getOrNull(i) == oldExt) &&
                sameFile(oldSize, size, null, null)
        }
        return matches.singleOrNull()
    }
}

/**
 * Rebuilds an engine state file from a recovery note (1.6). The note
 * carries segments and validator but never a signed link, so the state
 * is rebuilt around the plain source link and «تحديث الرابط» fetches a
 * fresh one before resuming. The checksum is the engine's canonical
 * form (docs/STATE-FILE.md): compact JSON, keys sorted, checksum empty.
 */
object StateNote {
    fun build(
        url: String,
        contentLength: Long?,
        acceptRanges: Boolean,
        validator: JSONObject?,
        segments: org.json.JSONArray?,
        nowIso: String,
    ): String {
        val state = JSONObject().apply {
            put("format", "zajil-state")
            put("schema_version", 1)
            put("url", url)
            put("final_url", url)
            put("validator", validator ?: JSONObject().apply {
                put("etag", JSONObject.NULL)
                put("last_modified", JSONObject.NULL)
                put("date", JSONObject.NULL)
            })
            put("content_length", contentLength ?: JSONObject.NULL)
            put("accept_ranges", acceptRanges)
            put("had_credentials", false)
            put("segments", segments ?: org.json.JSONArray().put(JSONObject().apply {
                put("start", 0)
                put("end", contentLength?.minus(1) ?: JSONObject.NULL)
                put("done", 0)
            }))
            put("created_at", nowIso)
            put("updated_at", nowIso)
            put("checksum", "")
        }
        state.put("checksum", checksum(state))
        return state.toString(2)
    }

    fun checksum(state: JSONObject): String {
        val unsigned = JSONObject(state.toString()).put("checksum", "")
        val canonical = canonical(unsigned)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return "sha256:" + digest.joinToString("") { "%02x".format(it) }
    }

    /** Compact JSON with sorted keys, as serde_json writes it. */
    fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { key -> "${quote(key)}:${canonical(value.get(key))}" }
        is org.json.JSONArray -> (0 until value.length())
            .joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> quote(value)
        is Boolean, is Number -> value.toString()
        else -> quote(value.toString())
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (c in text) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    /** A link without its query/fragment: no token ever reaches the note. */
    fun stripLink(url: String?): String? =
        url?.substringBefore('?')?.substringBefore('#')?.takeIf { it.isNotBlank() }
}
