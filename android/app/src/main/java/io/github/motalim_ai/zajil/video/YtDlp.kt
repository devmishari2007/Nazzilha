package io.github.motalim_ai.zajil.video

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import io.github.motalim_ai.zajil.protection
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * yt-dlp inside the app (ADR-0012, section 6), through Chaquopy's Python:
 * it reads a video page and says which formats there are. One call at a
 * time; Python starts at the first.
 */
object YtDlp {
    private const val TAG = "ZajilVideo"
    private val lock = Mutex()

    // Pages read lately (0.5.1; widened 1.7): reopening the same link,
    // retrying after closing the sheet, or a playlist video previewed
    // moments ago does not pay yt-dlp's whole extraction again — on
    // YouTube that can be minutes. Fifteen minutes: format links live for
    // hours, and a relink always reads fresh. The key holds a hash of the
    // cookies, so a page read signed in is never served to a read without
    // them (or the other way round); the cookies themselves are not kept.
    private val cached = LinkedHashMap<String, Pair<Long, Page>>()
    private const val CACHE_MS = 15 * 60_000L
    private const val CACHE_PAGES = 8

    private fun cacheKey(url: String, cookies: String?, referer: String?): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest((cookies.orEmpty() + "\n" + referer.orEmpty()).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(16)
        return "$url\n$digest"
    }

    private var warmed = false

    /**
     * Starts Python and imports yt-dlp — its YouTube extractor and the
     * challenge modules too — ahead of need, off the main thread. Called
     * when the app opens ([io.github.motalim_ai.zajil.ZajilApp]), so the
     * first link does not pay the imports; once only. It takes the same
     * lock a read does: a link opened in the first seconds waits for the
     * very imports it would have done itself, no more.
     */
    suspend fun warm(context: Context) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (warmed) return@withLock
                warmed = true
                val started = SystemClock.elapsedRealtime()
                runCatching {
                    python(context).getModule("zajil_video").callAttr(
                        "warm",
                        quickJs(context),
                        ToolsUpdate.ytDlpZip(context)?.path,
                        cacheDir(context),
                        JsBox.Runner(context.applicationContext),
                        context.protection.hostCheck,
                    )
                }.onSuccess {
                    Log.i(TAG, "yt-dlp warmed in ${SystemClock.elapsedRealtime() - started} ms")
                }.onFailure {
                    // A failed warm only means the first read imports as before.
                    Log.w(TAG, "yt-dlp warm failed; the first read will import")
                }
            }
        }
    }

    /** The video at [url] and its formats; a playlist is a failure here. Never logs the link. */
    suspend fun read(
        context: Context,
        url: String,
        cookies: String? = null,
        referer: String? = null,
        fresh: Boolean = false,
    ): Result<VideoInfo> = readPage(context, url, cookies, referer, fresh).mapCatching { page ->
        when (page) {
            is Page.Video -> page.info
            is Page.Playlist -> throw VideoError("a playlist, not a video")
        }
    }

    /** What [url] holds: a video and its formats, or a playlist listed (not opened). */
    suspend fun readPage(
        context: Context,
        url: String,
        cookies: String? = null,
        referer: String? = null,
        fresh: Boolean = false,
    ): Result<Page> = withContext(Dispatchers.IO) {
        val key = cacheKey(url, cookies, referer)
        if (!fresh) {
            synchronized(cached) {
                cached[key]?.takeIf { SystemClock.elapsedRealtime() - it.first < CACHE_MS }
            }?.let {
                Log.i(TAG, "the page from cache, no extraction")
                return@withContext Result.success(it.second)
            }
        }
        lock.withLock {
            // Another read of the same page may have filled the cache
            // while this one waited for the lock.
            if (!fresh) {
                synchronized(cached) {
                    cached[key]?.takeIf { SystemClock.elapsedRealtime() - it.first < CACHE_MS }
                }?.let { return@withLock Result.success(it.second) }
            }
            val started = SystemClock.elapsedRealtime()
            val python = python(context)
            val ready = SystemClock.elapsedRealtime()
            val json = python.getModule("zajil_video")
                .callAttr(
                    "formats",
                    url,
                    quickJs(context),
                    ToolsUpdate.ytDlpZip(context)?.path,
                    cacheDir(context),
                    cookies,
                    referer,
                    JsBox.Runner(context.applicationContext),
                    context.protection.hostCheck,
                )
                .toString()
            // Stage timings, never the link (1.7): Python's start, and
            // inside it the imports, the setup, and the extraction itself
            // (the network and any JavaScript challenge), so a slow read
            // can be told apart afterwards. The error detail carries the
            // same numbers for «copy error details».
            val stages = runCatching {
                org.json.JSONObject(json).optJSONObject("timings_ms")?.let { t ->
                    "import ${t.optLong("import")} ms, setup ${t.optLong("setup")} ms, " +
                        "extract ${t.optLong("extract")} ms"
                }
            }.getOrNull()
            Log.i(
                TAG,
                "Python ready in ${ready - started} ms, the page read in " +
                    "${SystemClock.elapsedRealtime() - ready} ms" +
                    (stages?.let { " ($it)" } ?: ""),
            )
            Page.parse(json).onSuccess { page ->
                synchronized(cached) {
                    cached[key] = SystemClock.elapsedRealtime() to page
                    while (cached.size > CACHE_PAGES) cached.remove(cached.keys.first())
                }
            }
        }
    }

    /** What [downloadHls] tells, and asks, while it works. Called on Python's thread. */
    interface HlsListener {
        fun progress(done: Long, total: Long)

        fun stopping(): Boolean
    }

    /** How an HLS download ended. */
    sealed interface HlsEnd {
        data class Done(val file: java.io.File) : HlsEnd

        data object Stopped : HlsEnd

        data class Failed(val detail: String) : HlsEnd
    }

    /**
     * Downloads HLS format [formatId] of [url] into [folder] with yt-dlp's
     * own fragment downloader (A6): the engine does not download HLS. Again
     * in the same folder, it continues from the fragments already there.
     * Not under the lock: reading a page may go on meanwhile.
     */
    suspend fun downloadHls(
        context: Context,
        url: String,
        formatId: String,
        folder: java.io.File,
        listener: HlsListener,
        cookies: String?,
        referer: String?,
        /** The file's name in [folder], without its extension ("stream", or DASH's "video" and "audio"). */
        name: String = "stream",
    ): HlsEnd = withContext(Dispatchers.IO) {
        folder.mkdirs()
        val json = runCatching {
            python(context).getModule("zajil_video")
                .callAttr("download_hls", url, formatId, folder.path, listener, ToolsUpdate.ytDlpZip(context)?.path, cookies, referer, name, context.protection.hostCheck)
                .toString()
        }.getOrElse { return@withContext HlsEnd.Failed(it.message.orEmpty()) }
        val o = org.json.JSONObject(json)
        when {
            o.optBoolean("stopped") -> HlsEnd.Stopped
            o.has("file") -> HlsEnd.Done(java.io.File(o.getString("file")))
            else -> HlsEnd.Failed(o.optString("error"))
        }
    }

    /** The version of the yt-dlp in use. */
    suspend fun version(context: Context): String = withContext(Dispatchers.IO) {
        lock.withLock {
            python(context).getModule("zajil_video").callAttr("version", ToolsUpdate.ytDlpZip(context)?.path).toString()
        }
    }

    @Synchronized
    private fun python(context: Context): Python {
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
        return Python.getInstance()
    }

    /** yt-dlp's cache, in the app's own cache folder (Android may empty it). */
    private fun cacheDir(context: Context): String = File(context.cacheDir, "yt-dlp").path

    /**
     * QuickJS-NG, for YouTube's JavaScript challenges: shipped in the APK
     * as a native library, so that Android unpacks it where a program may
     * run (it never runs from the app's data folder). It runs only in
     * [JsBoxService]'s isolated process; yt-dlp is told its path, never runs it.
     */
    private fun quickJs(context: Context): String =
        File(context.applicationInfo.nativeLibraryDir, "libqjs.so").path
}
