package io.github.motalim_ai.zajil.downloads

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.AtomicFile
import android.webkit.CookieManager
import io.github.motalim_ai.zajil.browser.Finds
import io.github.motalim_ai.zajil.engine.Downloads
import io.github.motalim_ai.zajil.engine.EngineException
import io.github.motalim_ai.zajil.engine.LinkInfo
import io.github.motalim_ai.zajil.engine.Listener
import io.github.motalim_ai.zajil.engine.Problem
import io.github.motalim_ai.zajil.engine.Tuning
import io.github.motalim_ai.zajil.protection
import io.github.motalim_ai.zajil.video.ClipLinks
import io.github.motalim_ai.zajil.video.ClipRange
import io.github.motalim_ai.zajil.video.ClipSubtitles
import io.github.motalim_ai.zajil.video.Container
import io.github.motalim_ai.zajil.video.Muxer
import io.github.motalim_ai.zajil.update.Https
import io.github.motalim_ai.zajil.video.Picked
import io.github.motalim_ai.zajil.video.Subtitle
import io.github.motalim_ai.zajil.video.PlaylistEntry
import io.github.motalim_ai.zajil.video.VideoChoice
import io.github.motalim_ai.zajil.video.VideoInfo
import io.github.motalim_ai.zajil.video.VideoPages
import io.github.motalim_ai.zajil.video.VideoProblem
import io.github.motalim_ai.zajil.video.VideoProblems
import io.github.motalim_ai.zajil.video.YtDlp
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app's downloads: the list the screen and the notification show, the
 * queue that decides which of them run (A2), the engine that runs them, and
 * the file that keeps the list between runs. One for the whole process
 * ([io.github.motalim_ai.zajil.ZajilApp]).
 *
 * A download is one engine download (a file), or several: a video's picture
 * and sound, joined with MediaMuxer once both are complete (A3). The engine
 * knows each by `id × STREAMS + stream`.
 */
class DownloadCenter(private val context: Context) {
    private val listFile = AtomicFile(File(context.filesDir, "downloads.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Saves the list one at a time, in order, and never on the caller's
     * thread: the engine reports from its own async threads, which must not
     * wait on the disk (AGENTS.md, section 10.6).
     */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** Runs the queue one decision at a time, off the engine's threads too. */
    private val pumper = Dispatchers.IO.limitedParallelism(1)

    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<Download>> = _list.asStateFlow()
    // No download, nor a redirect of one, goes to a harmful site (0.3.0).
    private val engine = Downloads(EngineListener()).also { it.setHostCheck(context.protection.hostCheck) }
    val settings = QueueSettings(context)
    val prefs = AppPrefs(context)

    /** Each running download's speed, for the screen. */
    val speeds = Speedometer()
    private val network = NetworkWatch(context)
    val networkState: StateFlow<NetworkState> = network.state

    /** Cancelled while running: removed once the engine has stopped. */
    private val cancelled = ConcurrentHashMap.newKeySet<Long>()

    /** Stopped because the network went: back to the queue once stopped. */
    private val requeued = ConcurrentHashMap.newKeySet<Long>()

    /**
     * Started, then stopped by the network: they wait for it with the
     * service still in the foreground, because Android would not let it
     * start again from the background when the network returns. The
     * notification says what they wait for.
     */
    private val heldForNetwork = ConcurrentHashMap.newKeySet<Long>()

    /** Stopped because Android did not let the service run: interrupted. */
    private val interrupted = ConcurrentHashMap.newKeySet<Long>()

    /** A video stream failed: why, until the download's other streams have stopped too. */
    private val failures = ConcurrentHashMap<Long, Pair<Problem, String>>()

    /** A video whose links yt-dlp is asked for again once its streams have stopped. */
    private val relink = ConcurrentHashMap.newKeySet<Long>()

    /**
     * The in-app browser's cookies for a download, as they were when the
     * user tapped (A6); and a video stream's own (yt-dlp's, by engine id).
     * In memory only: never in the list on disk.
     */
    private val linkCookies = ConcurrentHashMap<Long, String>()
    private val streamCookies = ConcurrentHashMap<Long, String>()

    /** HLS downloads yt-dlp is running, and the flag that stops each. */
    private val hlsStops = ConcurrentHashMap<Long, AtomicBoolean>()

    /** Downloads whose link is refreshed before resuming (1.6), and a manual link for one. */
    private val refreshWanted = ConcurrentHashMap.newKeySet<Long>()
    /** Automatic re-link attempts this run, per download (1.8.3). */
    private val relinkAttempts = ConcurrentHashMap<Long, Int>()
    private val manualLinks = ConcurrentHashMap<Long, String>()

    /** Last mirrored byte count per download, so mirroring stays occasional. */
    private val mirroredAt = ConcurrentHashMap<Long, Long>()

    /**
     * Where unfinished downloads live, with their state files, which may
     * hold a link's token (ADR-0012, section 4). From Android 11, the
     * app's own folder on the shared storage, which no other app can read.
     * Before 11 an app with the storage permission could read that folder:
     * there, the app's private storage (the owner's decision, 2026-11-01).
     */
    private val workDir: File
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.noBackupFilesDir, "downloads")
        } else {
            File(context.noBackupFilesDir, "downloads")
        }

    /** Before Android 11: the shared folder downloads lived in before 0.4.0. */
    private val legacyWorkDir: File?
        get() = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) else null

    /**
     * Each download in a folder of its own, so that two at once from the same
     * link never make the engine rename one ("name (1)"): the only renaming
     * is the public folder's, once. One started before 0.4.0 on Android 8 to
     * 10 stays where its files are until it ends.
     */
    private fun folderOf(id: Long): File {
        legacyWorkDir?.let { File(it, id.toString()) }?.takeIf { it.isDirectory }?.let { return it }
        return File(workDir, id.toString())
    }

    init {
        // Before Android 11: what is left in the old shared folder of a download
        // no longer in the list goes, so that its number never takes a new one there.
        legacyWorkDir?.listFiles()?.let { folders ->
            val ids = _list.value.map { it.id.toString() }.toSet()
            // Its files only, one level, never following a link (AGENTS.md, section 10.1).
            folders.filter { it.name !in ids }.forEach { folder ->
                folder.listFiles()?.forEach { if (!it.isDirectory) it.delete() }
                folder.delete()
            }
        }
        // A download complete before the app stopped, not yet published or joined.
        _list.value.filter { it.status == Status.Publishing }.forEach(::publish)
        _list.value.filter { it.status == Status.Merging }.forEach(::merge)
        _list.value.filter { it.status == Status.Decrypting }.forEach(::decryptMega)
        // Recovery (1.6): what is in Download/Nazzilha but not in the list
        // (a reinstall, a cleared list) comes back, completed and partial.
        scope.launch { runCatching { importFromFolder() } }
        // The network or the rules changed: stop what may not run, start
        // what may. A network that goes for a moment (a hand-over between
        // Wi-Fi and mobile data) is given a second and a half first.
        scope.launch {
            combine(network.state, settings.queues, ::Pair).collectLatest { (state, queues) ->
                // Each queue by its own rules: «Wi-Fi only» stops only its own downloads.
                if (queues.any { !state.allows(it.rules) }) {
                    delay(1_500)
                    _list.value.filter { it.status == Status.Running && !state.allows(rulesOf(it)) }.forEach {
                        requeued += it.id
                        stopEngine(it)
                    }
                }
                pump()
            }
        }
        scope.launch {
            prefs.prefs.collect { engine.setSpeedLimit(it.speedLimit?.toULong()) }
        }
    }

    /**
     * Adds [url] to the queue, unless it is on the local network ([local])
     * and Zajil may not go there yet: then it waits for the permission.
     * [name] is the user's, instead of the server's; [later] keeps it
     * paused until the user starts it.
     */
    fun add(url: String, local: Boolean, name: String? = null, later: Boolean = false, browser: BrowserLink? = null, queue: Long = Queue.MAIN): Long {
        val blocked = local && !LocalNetwork.isGranted(context)
        // A MediaFire/Mega page is read for the file itself when it starts
        // (0.5.1); the page link is kept, the file's own replaces [url].
        val filePage = FilePages.kindOf(url)
        val megaKey = if (filePage == FilePages.Kind.Mega) {
            runCatching { FilePages.megaLink(url)?.second }.getOrNull()
        } else {
            null
        }
        return insert { id, order ->
            browser?.takeIf { it.url == url }?.cookies?.let { linkCookies[id] = it }
            Download(
                id = id,
                url = url,
                status = when {
                    blocked -> Status.NeedsLocalNetwork
                    later -> Status.Paused
                    else -> Status.Queued
                },
                local = local,
                order = order,
                queue = settings.queue(queue).id,
                chosenName = name,
                page = if (filePage != null) url else browser?.page,
                cookieSource = browser?.source ?: CookieSource.None,
                browserAgent = browser?.userAgent,
                filePage = filePage?.name,
                megaKey = megaKey,
            )
        }
    }

    /**
     * What [url] leads to (its name, size, and whether it resumes), for the
     * sheet that asks the user; only the first response's headers are read.
     */
    suspend fun probe(url: String, browser: BrowserLink? = null): Result<LinkInfo> = withContext(Dispatchers.IO) {
        try {
            val tuning = Tuning(
                name = null,
                userAgent = browser?.userAgent,
                connections = null,
                requestSize = null,
                cookies = browser?.cookies ?: runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull(),
                cookieUrl = url,
                referrer = browser?.page ?: StartFix.originReferrer(url),
            )
            Result.success(engine.probeTuned(url, tuning))
        } catch (e: EngineException) {
            Result.failure(e)
        }
    }

    /**
     * Adds a video that yt-dlp read, as the user chose it: its picture and
     * its sound, each downloaded by the engine as on the desktop.
     */
    fun addVideo(pageUrl: String, info: VideoInfo, picked: Picked, choice: String, browser: BrowserLink? = null, queue: Long = Queue.MAIN, subtitle: Subtitle? = null): Long {
        val formats = listOfNotNull(picked.video, picked.audio)
        val (hls, dash, rawStreams) = streamsOf(picked)
        // A clip shows the clip's size from the first moment (1.8.2):
        // the estimate until the index gives the exact span. Showing
        // the whole file's size was the user's «ظهر الحجم الكامل».
        val durationMs = info.duration?.let { (it * 1000).toLong() }
        val streams = if (picked.clip == null || picked.clipFull) rawStreams else rawStreams.map { stream ->
            stream.copy(total = picked.clip.estimateSize(stream.total, durationMs) ?: stream.total)
        }
        val total = if (picked.clip == null || picked.clipFull) picked.size
            else picked.clipSize(durationMs) ?: picked.size
        val id = insert { id, order ->
            browser?.takeIf { it.url == pageUrl }?.cookies?.let { linkCookies[id] = it }
            formats.forEachIndexed { i, f -> f.cookieHeader?.let { streamCookies[engineId(id, i)] = it } }
            Download(
                id = id,
                url = pageUrl,
                status = Status.Queued,
                order = order,
                queue = settings.queue(queue).id,
                total = total,
                video = VideoJob(
                    info.title, picked.container, streams, choice, hls = hls, dash = dash,
                    subtitleLang = subtitle?.lang, subtitleAuto = subtitle?.auto == true,
                    subtitleExt = subtitle?.ext, subtitleUrl = subtitle?.url,
                    clipStartMs = picked.clip?.startMs, clipEndMs = picked.clip?.endMs,
                    clipFull = picked.clipFull,
                ),
                page = browser?.page,
                cookieSource = browser?.source ?: CookieSource.None,
                browserAgent = browser?.userAgent,
                thumbnail = info.thumbnail,
            )
        }
        // The subtitle is fetched now, while its address is fresh (0.5.0);
        // its failure never fails the video.
        if (subtitle != null) fetchSubtitle(id, subtitle)
        return id
    }

    /** The chosen subtitle into the download's folder, quietly (0.5.0). */
    private fun fetchSubtitle(id: Long, subtitle: Subtitle) {
        scope.launch {
            runCatching {
                val bytes = Https.bytes(subtitle.url, 8 shl 20) ?: return@launch
                if (bytes.isEmpty()) return@launch
                val folder = folderOf(id).apply { mkdirs() }
                File(folder, "subtitle.${subtitle.ext}").writeBytes(bytes)
            }
        }
    }

    /** [picked]'s streams, as the engine or yt-dlp downloads them: (HLS, DASH, streams). */
    private fun streamsOf(picked: Picked): Triple<Boolean, Boolean, List<Stream>> {
        val hls = picked.video?.hls == true
        val formats = listOfNotNull(picked.video, picked.audio)
        val dash = !hls && formats.any { it.dash }
        val streams = formats.map {
            val name = when {
                hls -> "stream"
                dash && it == picked.video -> "video"
                dash -> "audio"
                it == picked.video -> "video.${it.ext}"
                else -> "audio.${it.ext}"
            }
            Stream(it.id, it.url, name, it.userAgent, video = it == picked.video, total = it.size, referer = it.referer)
        }
        return Triple(hls, dash, streams)
    }

    /**
     * A playlist's chosen videos join the queue at once (0.3.0, as the
     * desktop's `video_add_many`): each is read when its turn comes and
     * picked by [height] and [dub] then; saved in [folder] (the
     * playlist's). Those on the playlist's own site take the browser's
     * cookies, if it sent any. Returns their ids.
     */
    fun addPlaylist(
        page: String,
        entries: List<PlaylistEntry>,
        height: Int?,
        dub: String?,
        folder: String,
        browser: BrowserLink? = null,
        queue: Long = Queue.MAIN,
    ): List<Long> = entries.filter { it.downloadable }.map { entry ->
        insert { id, order ->
            // A carousel item (1.8.5) is its own file: no page to read
            // when its turn comes, downloaded directly under its name.
            val direct = entry.directUrl?.takeIf { entry.url == null }
            // A direct carousel file lives on the site's CDN, another
            // host: the page's cookies are still kept (in memory only;
            // the engine sends cookies only to their own origin).
            browser?.cookies?.takeIf { direct != null || Finds.sameSite(page, entry.url ?: direct!!) }?.let { linkCookies[id] = it }
            Download(
                id = id,
                url = entry.url ?: direct!!,
                chosenName = direct?.let {
                    val base = entry.title?.takeIf { t -> t.isNotBlank() } ?: "instagram"
                    if (base.substringAfterLast('.', "").lowercase() == entry.directExt) base
                    else "$base.${entry.directExt ?: "jpg"}"
                },
                status = Status.Queued,
                order = order,
                queue = settings.queue(queue).id,
                plan = if (direct == null) PlaylistPlan(entry.title.orEmpty(), height, dub) else null,
                folder = folder,
                page = browser?.page ?: page,
                cookieSource = browser?.source ?: CookieSource.None,
                browserAgent = browser?.userAgent,
                thumbnail = entry.thumbnail,
            )
        }
    }

    /**
     * A playlist's video when its turn comes: its page read now, the
     * quality and sound picked by its plan, then downloaded as any video.
     * One that cannot be read fails alone, saying why; the others go on.
     */
    private fun readPlanned(download: Download) {
        val plan = download.plan ?: return
        val id = download.id
        scope.launch {
            // Not fresh (1.7): a page read moments ago (the sheet, a preview)
            // is reused from YtDlp's short cache instead of paid for again;
            // its links are still young. A relink below always reads fresh.
            val read = YtDlp.read(context, ClipLinks.unmarked(download.url), cookiesFor(download), download.page)
            // Paused or removed while the page was read: nothing starts.
            if (find(id)?.status != Status.Running) return@launch
            val info = read.getOrElse { e ->
                val problem = VideoProblems.of(e.message.orEmpty(), download.url)
                edit(id) { it.copy(status = Status.Failed, videoProblem = problem.name, detail = null) }
                pump()
                return@launch
            }
            val picked = VideoChoice.forPlan(info, plan.height, plan.dub)
            if (picked == null || info.live) {
                val problem = if (info.live) VideoProblem.Live else VideoProblem.NoFormats
                edit(id) { it.copy(status = Status.Failed, videoProblem = problem.name, detail = null) }
                pump()
                return@launch
            }
            val (hls, dash, streams) = streamsOf(picked)
            listOfNotNull(picked.video, picked.audio).forEachIndexed { i, f -> f.cookieHeader?.let { streamCookies[engineId(id, i)] = it } }
            val choice = picked.video?.height?.takeIf { it > 0 }?.let { "${it}p" } ?: picked.container.ext
            edit(id) {
                it.copy(
                    video = VideoJob(info.title.ifBlank { plan.title }, picked.container, streams, choice, hls = hls, dash = dash),
                    total = picked.size,
                    videoProblem = null,
                    thumbnail = info.thumbnail ?: it.thumbnail,
                )
            }
            find(id)?.takeIf { it.status == Status.Running }?.let(::startStreams)
        }
    }

    /**
     * The in-app browser's cookies for [download]: as they were when the
     * user tapped, or (after a restart) the browser's own again. Private
     * mode's are gone by then.
     */
    private fun cookiesFor(download: Download, url: String = download.url): String? =
        linkCookies[download.id] ?: when (download.cookieSource) {
            // Only for the page's own site: never a cross-site link's.
            CookieSource.Browser -> download.page?.takeIf { Finds.sameSite(url, it) }
                ?.let { mergedCookies(url) }
            CookieSource.Private -> null
            // A direct start (pasted/shared) carries no cookies, while the
            // browser route does: sites then answer «not found» or ask for
            // sign-in (user report, 2026-12-24). The in-app browser's own
            // cookies for this address make the direct start behave like
            // the browser start; they go only to their own site.
            CookieSource.None -> mergedCookies(url)
        }

    /** The browser's cookies for [url]'s site from every address they may live at (1.5). */
    private fun mergedCookies(url: String): String? {
        runCatching { CookieManager.getInstance().flush() }
        return StartFix.mergeCookies(StartFix.cookieUrls(url).map { candidate ->
            runCatching { CookieManager.getInstance().getCookie(candidate) }.getOrNull()
        })
    }

    private fun insert(make: (id: Long, order: Long) -> Download): Long {
        var id = 0L
        change { list ->
            id = (list.maxOfOrNull { it.id } ?: 0) + 1
            list + make(id, (list.maxOfOrNull { it.order } ?: 0) + 1).copy(addedAt = System.currentTimeMillis(), statusAt = System.currentTimeMillis())
        }
        pump()
        return id
    }

    fun pause(id: Long) {
        heldForNetwork -= id
        val download = find(id) ?: return
        if (download.status == Status.Decrypting || download.status == Status.Merging) return
        if (download.status == Status.Queued || (download.status == Status.Running && !isRunning(download))) {
            // Not with the engine (queued, or a video asking for new links).
            edit(id) { it.copy(status = Status.Paused) }
            pump()
        } else {
            stopEngine(download)
        }
    }

    /** Back into the queue, at its old place. */
    fun resume(id: Long) {
        revive(id)
        // After a failure or a long stop the link may have expired:
        // refresh it once before resuming, instead of failing on it (1.6).
        find(id)?.let { d ->
            if (d.status != Status.Done && LinkRefresh.refreshOnResume(
                    d.video != null, d.done, d.statusAt,
                    System.currentTimeMillis(), d.status == Status.Failed,
                )) {
                refreshWanted += id
            }
        }
        enqueue(id)
        pump()
    }

    /**
     * «تحديث الرابط» (1.6): re-read the source page (or take a link the
     * user pasted), verify it is the same file, and resume from the
     * bytes already on disk. A different file is refused with a plain
     * card, never resumed into the wrong bytes.
     */
    fun refreshLink(id: Long, manualUrl: String? = null) {
        val download = find(id) ?: return
        if (download.status == Status.Done || isRunning(download)) return
        manualUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { manualLinks[id] = it }
        refreshWanted += id
        revive(id)
        if (find(id)?.status == Status.Queued) {
            scope.launch(pumper) { if (startAll(listOf(id))) planJobs() }
        } else if (enqueue(id)) {
            pump()
        }
    }

    /** Hides/shows a download with the vault (1.6); the file move is Vault's. */
    fun setVaulted(id: Long, vaulted: Boolean) = edit(id) { it.copy(vaulted = vaulted) }

    /** A file leaving the vault (1.8): point its record at the published copy. */
    fun relinkVaultOut(id: Long, published: Publisher.Published) = edit(id) {
        it.copy(uri = published.uri.toString(), shownName = published.name, vaulted = false)
    }


    /**
     * Running on the list but nothing actually running (a dead tail the
     * user paused around, or a run that ended without saying so): back to
     * paused, so resume really starts it again instead of doing nothing
     * (user report, 2026-12-23: stuck at 98%, resume did not move it).
     */
    private fun revive(id: Long) {
        val download = find(id) ?: return
        if (download.status == Status.Running && !isRunning(download)) {
            edit(id) { it.copy(status = Status.Paused) }
        }
    }

    /** Starts it now, whatever the queue's limit or schedule. */
    fun startNow(id: Long) {
        revive(id)
        relinkAttempts.remove(id)
        find(id)?.let { d ->
            if (d.video != null && d.done > 0 && d.status != Status.Done) {
                refreshWanted += id
                edit(id) { it.copy(video = it.video?.copy(refreshed = false)) }
            }
        }
        if (find(id)?.status == Status.Queued || enqueue(id)) {
            scope.launch(pumper) { if (startAll(listOf(id))) planJobs() }
        }
    }

    /** One place earlier in the queue. */
    fun moveUp(id: Long) {
        change { QueuePlan.movedUp(it, id) }
    }

    /** Resumes what was running when the app or the phone stopped. */
    fun resumeInterrupted() {
        _list.value.filter { it.status == Status.Interrupted }.forEach { enqueue(it.id) }
        pump()
    }

    fun resumeAll() {
        _list.value.filter { it.status in resumable }.forEach { enqueue(it.id) }
        pump()
    }

    /**
     * «Run the queue»: what was paused or stopped with the app goes back
     * into it, and a scheduled queue opens now instead of at its time.
     */
    fun runQueue(queue: Long) {
        settings.update(queue) { if (it.scheduled && !it.open) it.copy(open = true) else it }
        _list.value.filter { inQueue(it, queue) && (it.status == Status.Paused || it.status == Status.Interrupted) }.forEach { enqueue(it.id) }
        pump()
    }

    /** «Stop the queue»: nothing runs or waits until the user starts it again. */
    fun stopQueue(queue: Long) {
        settings.update(queue) { if (it.scheduled && it.open) it.copy(open = false) else it }
        change { list -> list.map { if (inQueue(it, queue) && it.status == Status.Queued) it.copy(status = Status.Paused) else it } }
        _list.value.filter { inQueue(it, queue) && it.status == Status.Running }.forEach(::stopEngine)
    }

    /**
     * Moves [id] to [queue], at the end of its turn there: from now on
     * that queue's rules apply (a running download stops if they forbid it).
     */
    fun moveToQueue(id: Long, queue: Long) {
        val to = settings.queue(queue).id
        change { list ->
            val last = list.filter { QueuePlan.queueOf(it, settings.queues.value) == to }.maxOfOrNull { it.order } ?: 0
            list.map { if (it.id == id && it.queue != to) it.copy(queue = to, order = last + 1) else it }
        }
        find(id)?.takeIf { it.status == Status.Running && !network.state.value.allows(rulesOf(it)) }?.let {
            requeued += it.id
            stopEngine(it)
        }
        pump()
    }

    /** «Pause all»: every queue stops, as «Stop» on each. */
    fun stopAllQueues() = settings.queues.value.forEach { stopQueue(it.id) }

    /** A new queue; its id. */
    fun createQueue(name: String): Long = settings.create(name)

    /** Deletes [queue] (never the main one): its downloads go to the main queue, as they are. */
    fun deleteQueue(queue: Long) {
        if (queue == Queue.MAIN) return
        change { list -> list.map { if (it.queue == queue) it.copy(queue = Queue.MAIN) else it } }
        settings.delete(queue)
        pump()
    }

    private fun inQueue(download: Download, queue: Long) = QueuePlan.queueOf(download, settings.queues.value) == queue

    /** [download]'s queue's rules. */
    private fun rulesOf(download: Download): QueueRules = settings.queue(QueuePlan.queueOf(download, settings.queues.value)).rules

    /** Takes the complete downloads off the list; their files stay. */
    /** The shown name after a rename (1.5); the file itself is renamed by the screen. */
    fun renamed(id: Long, name: String) = edit(id) { it.copy(shownName = name) }

    fun removeFinished() {
        change { list -> list.filterNot { it.status == Status.Done } }
    }

    /** Android's time for data transfers is up: everything stops, queue included. */
    fun pauseAll() {
        change { list -> list.map { if (it.status == Status.Queued) it.copy(status = Status.Paused) else it } }
        _list.value.filter { it.status == Status.Running }.forEach(::stopEngine)
    }

    /**
     * The service could not come to the foreground (after a restart of the
     * phone, from Android 15): what started stops as interrupted, and
     * resumes once the user opens Zajil.
     */
    fun stopWithoutService() {
        _list.value.filter { it.status == Status.Running }.forEach {
            interrupted += it.id
            stopEngine(it)
        }
    }

    /** The schedule's time has come: the queue runs until it is empty. */
    fun openSchedule(queue: Long) {
        settings.update(queue) { if (it.scheduled) it.copy(open = true) else it }
    }

    /** Stops it if it runs, then removes it with its files. */
    fun cancel(id: Long) {
        val download = find(id) ?: return
        if (isRunning(download)) {
            cancelled += id
            stopEngine(download)
        } else {
            remove(id)
        }
    }

    /** Removes it from the list; an unfinished download's files go too. */
    fun remove(id: Long) {
        val download = find(id) ?: return
        if (isRunning(download)) return
        if (download.status != Status.Done) {
            // Our own folder: deleting removes a link itself, never its target.
            download.file?.let { File("$it.zajil-part").delete() }
            download.stateFile?.let { File(it).delete() }
            download.video?.streams?.forEach { stream ->
                stream.file?.let { File(it).delete(); File("$it.zajil-part").delete() }
                stream.stateFile?.let { File(it).delete() }
            }
            download.file?.let { if (download.video != null) File(it).delete() }
            // HLS: yt-dlp's fragments and notes, in this download's own folder
            // (deleting removes a link itself, never its target).
            if (download.video?.byYtDlp == true || download.video?.clip != null) {
                folderOf(id).listFiles()?.forEach { it.delete() }
            }
        }
        deleteVisible(download)
        // Only if empty: never anything else that might be there.
        folderOf(id).delete()
        heldForNetwork -= id
        linkCookies.remove(id)
        (0 until STREAMS.toInt()).forEach { streamCookies.remove(engineId(id, it)) }
        change { list -> list.filterNot { it.id == id } }
        pump()
    }

    fun hasInterrupted() = _list.value.any { it.status == Status.Interrupted }

    /** Whether the service stays in the foreground for [list]. */
    fun keepsService(list: List<Download>): Boolean = list.any {
        it.status in working || (it.status == Status.Queued && it.id in heldForNetwork)
    }

    fun find(id: Long) = _list.value.firstOrNull { it.id == id }

    /** Why a queued download waits, for the screen. */
    fun waitOf(download: Download): Wait = QueuePlan.waitOf(rulesOf(download), network.state.value)

    /**
     * Starts what the queue allows now, then plans the jobs that wake it
     * later. [then] runs once done (a job's end).
     */
    fun pump(then: (() -> Unit)? = null) {
        scope.launch(pumper) {
            val queues = settings.queues.value
            val ids = QueuePlan.toStart(_list.value, queues, network.state.value)
            if (ids.isNotEmpty()) startAll(ids)
            // A scheduled queue that has run empty waits for its next time.
            for (queue in queues) {
                if (queue.rules.scheduled && queue.rules.open && _list.value.none { it.status in active && inQueue(it, queue.id) }) {
                    settings.update(queue.id) { it.copy(open = false) }
                }
            }
            planJobs()
            then?.invoke()
        }
    }

    /**
     * Starts [ids] with the service in the foreground; false if Android
     * would not let it come there now (the app is in the background): they
     * stay queued, and a notification lets the user start them.
     */
    private fun startAll(ids: List<Long>): Boolean {
        heldForNetwork -= ids.toSet()
        change { list -> list.map { if (it.id in ids) it.copy(status = Status.Running, problem = null, detail = null, videoProblem = null) else it } }
        if (!DownloadService.ensure(context)) {
            change { list -> list.map { if (it.id in ids) it.copy(status = Status.Queued) else it } }
            val waiting = QueuePlan.queued(_list.value).size
            val due = ids.mapNotNull(::find).any { rulesOf(it).let { r -> r.scheduled && r.open } }
            if (due) {
                Notifications.showScheduleDue(context, waiting)
            } else {
                Notifications.showStopped(context, waiting)
            }
            return false
        }
        Notifications.hideStopped(context)
        ids.mapNotNull(::find).forEach { download ->
            val video = download.video
            when {
                // Complete already: only moved to the save folder, never downloaded again.
                download.unsaved && download.file?.let { File(it).isFile } == true -> publish(download)
                video == null && download.plan != null -> readPlanned(download)
                video == null && download.filePage != null -> resolveAndStart(download)
                video == null -> startPlain(download)
                // Links that expire within minutes: new ones first, as the
                // desktop does, then the streams go on from their bytes.
                refreshWanted.remove(download.id) || video.streams.any { !it.finished && VideoPages.expiresSoon(it.url) } -> relinkAndStart(download.id)
                else -> startStreams(download)
            }
        }
        return true
    }

    /** A state file whose part file vanished: [StartFix.staleState] on disk. */
    private fun stale(file: String?, done: Long): Boolean {
        val final = file?.let(::File) ?: return false
        return StartFix.staleState(
            stateExists = true,
            partExists = File("${final.path}.zajil-part").exists(),
            finalExists = final.isFile,
            done = done,
        )
    }

    /**
     * The staging part file is gone but the visible «.part» in the final
     * folder holds the mirrored bytes (1.8.3): copy them back instead of
     * zeroing the download. True when the part file exists afterwards.
     */
    private fun restorePart(file: String?, visibleUri: String?): Boolean {
        val final = file?.let(::File) ?: return false
        val part = File("${final.path}.zajil-part")
        if (part.exists()) return true
        val uri = visibleUri?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
            ?: return false
        return VisiblePart.copyTo(context, uri, part) && part.exists()
    }

    /** One plain file with the engine, resuming from its state file. */
    private fun startPlain(download: Download) {
        if (refreshWanted.remove(download.id) && download.filePage == null) {
            refreshAndStart(download)
            return
        }
        val stateFile = download.stateFile
        val tuning = Tuning(
            name = download.chosenName,
            userAgent = download.browserAgent,
            connections = prefs.prefs.value.connections.toUInt(),
            requestSize = null,
            cookies = cookiesFor(download),
            cookieUrl = download.url,
            referrer = (download.page ?: StartFix.originReferrer(download.url)).takeIf { download.filePage == null },
        )
        if (stateFile != null && File(stateFile).exists() && stale(download.file, download.done) &&
            !restorePart(download.file, download.visibleUri)
        ) {
            // Its part file is truly gone (visible copy too).
            File(stateFile).delete()
            edit(download.id) { it.copy(stateFile = null, done = 0) }
            engine.startTuned(engineId(download.id, 0), download.url, folderOf(download.id).path, tuning)
        } else if (stateFile != null && File(stateFile).exists()) {
            engine.resumeTuned(engineId(download.id, 0), stateFile, tuning)
        } else {
            engine.startTuned(engineId(download.id, 0), download.url, folderOf(download.id).path, tuning)
        }
    }

    /**
     * A MediaFire/Mega page (0.5.1): read it for the file itself, every
     * start — direct addresses expire, so a resume asks again and hands
     * the engine the fresh address for the bytes it already has. The page
     * itself is never downloaded, so no HTML file is ever "complete".
     */
    private fun resolveAndStart(download: Download) {
        val id = download.id
        val pageUrl = download.page ?: download.url
        scope.launch {
            val resolved = runCatching { FilePages.resolve(pageUrl) }.getOrElse { e ->
                if (find(id)?.status == Status.Running) {
                    val detail = (e as? FilePages.Refused)?.reason?.name ?: e.message.orEmpty()
                    fail(id, Problem.SERVER, detail)
                }
                return@launch
            }
            if (find(id)?.status != Status.Running) return@launch
            edit(id) {
                it.copy(
                    url = resolved.directUrl,
                    chosenName = it.chosenName ?: resolved.name,
                    total = resolved.size ?: it.total,
                    megaKey = resolved.megaKey ?: it.megaKey,
                )
            }
            val now = find(id) ?: return@launch
            val stateFile = now.stateFile
            if (stateFile != null && File(stateFile).exists()) {
                val refreshed = runCatching {
                    engine.refreshLink(stateFile, resolved.directUrl)
                }.isSuccess
                if (!refreshed) {
                    // 1.8.3: never delete the bytes on a refresh failure.
                    // The old code wiped the part file here, so a 95%
                    // download restarted from zero. Keep everything and
                    // fail openly; «تحديث الرابط» can try again.
                    fail(id, Problem.SERVER, "link-mismatch")
                    return@launch
                }
            }
            find(id)?.takeIf { it.status == Status.Running }?.let(::startPlain)
        }
    }

    /** A complete Mega file decrypted on the phone, then published. */
    private fun decryptMega(download: Download) {
        val key = download.megaKey ?: run { publish(download); return }
        edit(download.id) { it.copy(status = Status.Decrypting) }
        scope.launch {
            val encrypted = download.file?.let(::File)
            val folder = folderOf(download.id)
            val name = safeName(download.chosenName ?: "mega-file", download.id)
            val output = File(folder, name)
            val ok = encrypted != null && encrypted.isFile && runCatching {
                val temp = File(folder, "$name.decrypting")
                FilePages.decrypt(encrypted, temp, key)
                if (output.exists()) output.delete()
                temp.renameTo(output)
            }.getOrDefault(false)
            if (!ok) {
                fail(download.id, Problem.OTHER, "could not decrypt the Mega file")
                return@launch
            }
            encrypted.delete()
            val size = output.length()
            edit(download.id) {
                it.copy(status = Status.Publishing, file = output.path, done = size, total = size, stateFile = null)
            }
            find(download.id)?.let(::publish)
        }
    }

    private fun startStreams(download: Download) {
        val video = download.video ?: return
        // A clip downloads only its own bytes (1.8.2), unless the user
        // agreed to the whole file for a source that cannot be ranged.
        if (video.clip != null && !video.clipFull && !video.byYtDlp) {
            if (video.streams.all { it.finished }) merge(download) else startClip(download)
            return
        }
        if (video.byYtDlp) {
            if (video.streams.all { it.finished }) merge(download) else startHls(download)
            return
        }
        video.streams.forEachIndexed { i, stream ->
            if (stream.finished) return@forEachIndexed
            // As the desktop gives a YouTube video's picture and sound. A
            // whole file of another site (A6) is small, and its server is
            // not YouTube's: 4 connections, in one piece each. (Each new
            // connection's certificate check may download its CA's
            // revocation list, 11 MB for Facebook's: ADR-0012, section 17.)
            val whole = video.streams.size == 1
            val tuning = Tuning(
                name = stream.name,
                userAgent = stream.userAgent,
                connections = if (whole) 4u else if (stream.video) 16u else 8u,
                requestSize = if (whole) null else 10uL shl 20,
                cookies = streamCookies[engineId(download.id, i)],
                cookieUrl = stream.url,
                // The format's own Referer first (TikTok/Instagram image
                // CDNs refuse without it), else the page, else the
                // download page's origin (1.9.0).
                referrer = stream.referer ?: download.page ?: StartFix.originReferrer(download.url),
            )
            val stateFile = stream.stateFile
            if (stateFile != null && File(stateFile).exists() && stale(stream.file, stream.done) &&
                !restorePart(stream.file, stream.visibleUri)
            ) {
                File(stateFile).delete()
                editStream(download.id, i) { it.copy(stateFile = null, done = 0) }
                engine.startTuned(engineId(download.id, i), stream.url, folderOf(download.id).path, tuning)
            } else if (stateFile != null && File(stateFile).exists()) {
                engine.resumeTuned(engineId(download.id, i), stateFile, tuning)
            } else {
                engine.startTuned(engineId(download.id, i), stream.url, folderOf(download.id).path, tuning)
            }
        }
        // All of them were complete already (stopped while joining).
        if (video.streams.all { it.finished }) merge(download)
    }

    /**
     * Asks yt-dlp for the video's links again (they expire after some hours,
     * and YouTube refuses an old one), gives each stopped stream its new link
     * with what it has on disk kept, and starts them again.
     */
    private fun relinkAndStart(id: Long) {
        scope.launch {
            val attempt = relinkAttempts[id] ?: 0
            if (attempt > 0) {
                kotlinx.coroutines.delay(LinkRefresh.relinkBackoffMs(attempt - 1))
                if (find(id)?.status != Status.Running) return@launch
            }
            val download = find(id) ?: return@launch
            val video = download.video ?: return@launch
            val info = YtDlp.read(context, ClipLinks.unmarked(download.url), cookiesFor(download), download.page, fresh = true).getOrElse { e ->
                // Said in the user's language, with the sign-in way out on
                // the card, never yt-dlp's raw words as a dead end.
                val problem = VideoProblems.of(e.message.orEmpty(), download.url)
                edit(id) { it.copy(status = Status.Failed, videoProblem = problem.name, detail = VideoProblems.forLog(e.message.orEmpty())) }
                pump()
                return@launch
            }
            val streams = video.streams.map { stream ->
                val matchIndex = LinkRefresh.sameStream(
                    stream.formatId, null, stream.name.substringAfterLast('.', "").ifBlank { null }, stream.total,
                    info.formats.map { Triple(it.id, it.height, it.size) },
                    info.formats.map { it.ext },
                )
                val format = matchIndex?.let { info.formats[it] }
                    ?: return@launch fail(id, Problem.SERVER, "link-mismatch")
                val stateFile = stream.stateFile
                val kept = stream
                if (!stream.finished && stateFile != null && File(stateFile).exists()) {
                    try {
                        engine.refreshLink(stateFile, format.url)
                    } catch (_: Exception) {
                        // 1.8.3: a failed refresh keeps every byte and
                        // segment. Deleting the part file here was why
                        // «تجديد» turned 95% into a restart. Fail openly
                        // with the Arabic card; the user can refresh
                        // again or re-add it themselves — only then may
                        // it start over, by their own choice.
                        return@launch fail(id, Problem.SERVER, "link-mismatch")
                    }
                }
                format.cookieHeader?.let { streamCookies[engineId(id, video.streams.indexOf(stream))] = it }
                kept.copy(url = format.url, userAgent = format.userAgent, referer = format.referer ?: kept.referer)
            }
            edit(id) { it.copy(video = video.copy(streams = streams, refreshed = true)) }
            // Paused or removed while yt-dlp was asked: nothing starts.
            find(id)?.takeIf { it.status == Status.Running }?.let(::startStreams)
        }
    }

    private fun fail(id: Long, problem: Problem, detail: String) {
        edit(id) { it.copy(status = Status.Failed, problem = problem, detail = detail.take(300)) }
        pump()
    }

    /**
     * Joins a video's complete streams into one file, cuts the clip if one
     * was chosen (1.7), then publishes it. The whole file is downloaded
     * either way (no FFmpeg to cut it before); the cut is a local remux at
     * the nearest keyframe, and the full file is deleted once the clip is
     * made. A failed cut keeps the full file and fails openly: resuming
     * cuts again from it, never downloads again, and never publishes the
     * whole video as if it were the clip.
     */
    private fun merge(download: Download) {
        val video = download.video ?: return
        edit(download.id) { it.copy(status = Status.Merging) }
        scope.launch {
            val inputs = video.streams.mapNotNull { it.file?.let(::File) }
            val folder = folderOf(download.id)
            val output = File(folder, "${safeName(video.title, download.id)}.${video.container.ext}")
            // A clip whose bytes alone came down (1.8.2) is already the
            // clip; only a whole-file download still needs its cut here.
            val clip = if (video.clipFull || video.byYtDlp) video.clip else null
            // The joined whole file, before the cut; the output itself when
            // nothing is cut.
            val joined = if (clip == null) output else File(folder, "joined-full.${video.container.ext}")
            val alreadyJoined = clip != null && joined.isFile && joined.length() > 0 &&
                inputs.any { !it.isFile }
            if (!alreadyJoined) {
                if (inputs.size == 1 && !video.hls) {
                    // One whole file (A6), or one DASH stream: nothing to join, only its name.
                    if (joined.exists()) joined.delete()
                    if (!inputs[0].renameTo(joined)) {
                        fail(download.id, Problem.OTHER, "could not name the file")
                        return@launch
                    }
                } else if (inputs.size == 1) {
                    // HLS: yt-dlp's MPEG-TS, made MP4 by MediaMuxer.
                    if (!Muxer.hasRoom(inputs, folder)) {
                        fail(download.id, Problem.NOT_ENOUGH_SPACE, "no room to make the MP4")
                        return@launch
                    }
                    try {
                        Muxer.remux(inputs[0], joined)
                    } catch (e: IOException) {
                        fail(download.id, Problem.OTHER, e.message.orEmpty())
                        return@launch
                    }
                    inputs[0].delete()
                } else {
                    if (!Muxer.hasRoom(inputs, folder)) {
                        fail(download.id, Problem.NOT_ENOUGH_SPACE, "no room to join the picture and the sound")
                        return@launch
                    }
                    try {
                        Muxer.merge(inputs, joined, video.container)
                    } catch (e: IOException) {
                        fail(download.id, Problem.OTHER, e.message.orEmpty())
                        return@launch
                    }
                    inputs.forEach(File::delete)
                }
            }
            if (clip == null) {
                val size = output.length()
                edit(download.id) {
                    if (video.hls) {
                        it.copy(status = Status.Publishing, file = output.path, done = size, total = size)
                    } else {
                        it.copy(status = Status.Publishing, file = output.path)
                    }
                }
                find(download.id)?.let(::publish)
                return@launch
            }
            try {
                trimClip(joined, output, clip, video.container)
            } catch (e: IOException) {
                output.delete()
                fail(download.id, Problem.OTHER, "clip trim failed: ${e.message.orEmpty()}")
                return@launch
            }
            joined.delete()
            val size = output.length()
            edit(download.id) { it.copy(status = Status.Publishing, file = output.path, done = size, total = size) }
            find(download.id)?.let(::publish)
        }
    }

    /**
     * [input] cut to [clip] into [output] by copying samples, as the
     * after-download trim does (ui/VideoTools.kt): same quality, no
     * conversion, starting at the nearest keyframe at or before the start.
     * The first picture and sound tracks only; sound alone stays sound.
     */
    @Throws(IOException::class)
    private fun trimClip(input: File, output: File, clip: ClipRange, container: Container) {
        val extractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            extractor.setDataSource(input.path)
            var videoTrack = -1
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i)
                    .getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoTrack < 0) videoTrack = i
                if (mime.startsWith("audio/") && audioTrack < 0) audioTrack = i
            }
            if (videoTrack < 0 && audioTrack < 0) throw IOException("no picture or sound track to cut")
            val webm = container == Container.Webm || listOf(videoTrack, audioTrack)
                .filter { it >= 0 }
                .any {
                    extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) in
                        setOf("video/x-vnd.on2.vp8", "video/x-vnd.on2.vp9", "audio/vorbis")
                }
            output.delete()
            muxer = android.media.MediaMuxer(
                output.path,
                if (webm) {
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                } else {
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                },
            )
            val muxIndex = HashMap<Int, Int>()
            var bufferSize = 1 shl 20
            for (track in listOf(videoTrack, audioTrack)) {
                if (track < 0) continue
                val format = extractor.getTrackFormat(track)
                extractor.selectTrack(track)
                muxIndex[track] = muxer.addTrack(format)
                if (format.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                if (track == videoTrack && format.containsKey(android.media.MediaFormat.KEY_ROTATION)) {
                    val rotation = format.getInteger(android.media.MediaFormat.KEY_ROTATION)
                    if (rotation in setOf(0, 90, 180, 270)) runCatching { muxer.setOrientationHint(rotation) }
                }
            }
            val startUs = clip.startMs * 1000
            val endUs = clip.endMs * 1000
            extractor.seekTo(startUs, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            var buffer = java.nio.ByteBuffer.allocate(bufferSize)
            val info = android.media.MediaCodec.BufferInfo()
            val lastPts = HashMap<Int, Long>()
            var baseUs = -1L
            var written = 0
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val time = extractor.sampleTime
                if (time < 0 || time > endUs) break
                if (extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                    throw IOException("an encrypted sample cannot be cut")
                }
                if (baseUs < 0) baseUs = time
                val size = extractor.sampleSize
                if (size > buffer.capacity()) buffer = java.nio.ByteBuffer.allocate(size.toInt())
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) break
                var pts = (time - baseUs).coerceAtLeast(0)
                val previous = lastPts[track] ?: -1L
                if (pts <= previous) pts = previous + 1
                lastPts[track] = pts
                info.set(
                    0, read, pts,
                    if (extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    },
                )
                muxer.writeSampleData(muxIndex.getValue(track), buffer, info)
                written++
                if (!extractor.advance()) break
            }
            if (written == 0) throw IOException("nothing of the clip could be read")
            muxer.stop()
        } catch (e: IllegalStateException) {
            output.delete()
            throw IOException("MediaMuxer: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            output.delete()
            throw IOException("MediaMuxer: ${e.message}", e)
        } finally {
            extractor.release()
            runCatching { muxer?.release() }
        }
    }

    /** Queued again; false if it cannot be (running, done, or no permission). */
    private fun enqueue(id: Long): Boolean {
        val download = find(id) ?: return false
        if (download.status !in resumable || isRunning(download)) return false
        if (download.local && !LocalNetwork.isGranted(context)) {
            // Revoked since, or never given: never a connection that would
            // only time out. Also in the background (after a restart).
            edit(id) { it.copy(status = Status.NeedsLocalNetwork) }
            return false
        }
        // A manual resume may ask yt-dlp for fresh links again: the
        // once-per-run guard must not outlive the run it guarded, or an
        // expired link fails every resume for ever (0.5.1).
        relinkAttempts.remove(id)
        edit(id) {
            it.copy(
                status = Status.Queued,
                problem = null,
                detail = null,
                video = it.video?.copy(refreshed = false),
            )
        }
        return true
    }

    private fun planJobs() {
        QueueJobService.plan(
            context,
            waiting = _list.value.filter { it.status == Status.Queued }.map { QueuePlan.queueOf(it, settings.queues.value) }.toSet(),
            queues = settings.queues.value,
            network = network.state.value,
            exact = prefs.prefs.value.exactSchedule,
        )
    }

    private fun publish(download: Download) {
        scope.launch {
            val file = download.file?.let(::File)
            val published = file?.let { Publisher.publish(context, it, prefs.prefs.value, download.folder) }
            if (published != null) {
                publishSubtitle(download, published.name)
                deleteVisible(download)
                folderOf(download.id).delete()
            }
            edit(download.id) {
                if (published != null) {
                    it.copy(
                        status = Status.Done,
                        unsaved = false,
                        uri = published.uri.toString(),
                        shownName = published.name,
                        finishedAt = System.currentTimeMillis(),
                    )
                } else {
                    it.copy(status = Status.Failed, problem = Problem.OTHER, stateFile = null, unsaved = true)
                }
            }
        }
    }

    /**
     * The chosen subtitle beside its video, with the video's name (0.5.0):
     * «title.srt» next to «title.mp4». Any failure is silent: the video is
     * already saved, and a subtitle must never fail it.
     */
    private suspend fun publishSubtitle(download: Download, videoName: String) {
        val video = download.video ?: return
        val ext = video.subtitleExt ?: return
        runCatching {
            var source = File(folderOf(download.id), "subtitle.$ext").takeIf { it.isFile && it.length() > 0 }
            if (source == null && video.subtitleUrl != null) {
                // Fetched late (the app was stopped): its address may have expired.
                val bytes = Https.bytes(video.subtitleUrl, 8 shl 20)
                if (bytes != null && bytes.isNotEmpty()) {
                    source = File(folderOf(download.id).apply { mkdirs() }, "subtitle.$ext").apply { writeBytes(bytes) }
                }
            }
            source ?: return
            // A clip's subtitle is cut to it and re-timed from zero (1.7),
            // here at publish so a late fetch is cut the same way.
            video.clip?.let { clip ->
                val cut = ClipSubtitles.trim(source.readText(Charsets.UTF_8), ext, clip)
                source.writeText(cut, Charsets.UTF_8)
            }
            val base = videoName.substringBeforeLast('.', videoName)
            val named = File(source.parentFile, "$base.$ext")
            if (named != source && !source.renameTo(named)) source.copyTo(named, overwrite = true)
            Publisher.publish(context, named, prefs.prefs.value, download.folder, categoryOf = videoName)
        }
    }

    private fun streamsOf(download: Download) = download.video?.streams?.size ?: 1

    private fun isRunning(download: Download) =
        hlsStops.containsKey(download.id) || (0 until streamsOf(download)).any { engine.isRunning(engineId(download.id, it)) }

    private fun stopEngine(download: Download) {
        hlsStops[download.id]?.set(true)
        (0 until streamsOf(download)).forEach { engine.pause(engineId(download.id, it)) }
    }


    /**
     * A clip download (1.8.2): each stream's index is read by range and
     * only the clip's byte span comes down, resuming from the part on
     * disk; the clip file is written around those samples and the
     * streams are then joined as usual. Progress and totals are the
     * clip's. A source that cannot be ranged fails openly with the way
     * out (re-add and agree to the whole file) — it never quietly
     * downloads everything under a clip's name, and a failed cut never
     * publishes the whole video as the clip.
     */
    private fun startClip(download: Download) {
        val video = download.video ?: return
        val clip = video.clip ?: return
        val id = download.id
        val stop = AtomicBoolean(false)
        if (hlsStops.putIfAbsent(id, stop) != null) return
        scope.launch {
            var failure: Pair<Problem, String>? = null
            var stopped = false
            for ((index, stream) in video.streams.withIndex()) {
                if (stream.finished) continue
                val folder = folderOf(id).apply { mkdirs() }
                val out = File(folder, stream.name)
                val part = File(folder, stream.name + ".clip-part")
                var attempt = 0
                while (true) {
                    try {
                        val done = ClipFetcher.fetch(
                            stream.url, stream.userAgent,
                            streamCookies[engineId(id, index)],
                            download.page, clip, part, out,
                            stopping = { stop.get() },
                        ) { doneBytes, totalBytes ->
                            _list.update { list ->
                                list.map { d ->
                                    val v = d.video
                                    if (d.id != id || v == null) d else {
                                        val streams = v.streams.mapIndexed { i, s ->
                                            if (i == index) s.copy(done = doneBytes, total = totalBytes) else s
                                        }
                                        d.copy(video = v.copy(streams = streams)).withTotals()
                                    }
                                }
                            }
                            speeds.report(id, doneBytes)
                        }
                        if (!done) stopped = true
                        break
                    } catch (e: Mp4Clip.Unsupported) {
                        failure = Problem.OTHER to
                            "ما قدرنا نقصّ المقطع قبل التحميل من هذا المصدر (${e.message}). " +
                            "احذف التحميل وأعد إضافته: بيطلع لك خيار تحميل الفيديو كاملًا ثم قصّه على هاتفك، أو اختر جودة MP4 إن وجدت."
                        break
                    } catch (e: IOException) {
                        // A dropped connection resumes from the part on
                        // disk; a few tries, then it fails openly.
                        if (stop.get() || ++attempt >= 3) {
                            if (stop.get()) stopped = true
                            else failure = Problem.SERVER to
                                "وقف تحميل المقطع: ${e.message.orEmpty()}. الاستئناف يكمل من حيث وقف."
                            break
                        }
                        delay(1_500)
                    }
                }
                if (failure != null || stopped) break
                val size = out.length()
                editStream(id, index) {
                    it.copy(file = out.path, finished = true, done = it.total ?: size, total = it.total ?: size)
                }
            }
            hlsStops.remove(id)
            when {
                cancelled.remove(id) -> remove(id)
                stopped -> edit(id) { it.copy(status = stoppedAs(id, Status.Paused)) }
                failure != null -> {
                    val offline = !network.state.value.allows(rulesOf(download))
                    val status = stoppedAs(id, if (offline) Status.Queued else Status.Failed)
                    edit(id) {
                        it.copy(
                            status = status,
                            problem = failure.first.takeIf { status == Status.Failed },
                            detail = failure.second.take(300).takeIf { status == Status.Failed },
                        )
                    }
                }
                else -> find(id)?.let(::merge)
            }
            pump()
        }
    }

    /**
     * An HLS or DASH video (A6): yt-dlp downloads its fragments in the app's
     * Python (the engine does not download them), one stream after the
     * other (DASH's picture, then its sound), reporting as the engine does.
     * Stopped, it continues later from the fragments it has.
     */
    private fun startHls(download: Download) {
        val video = download.video ?: return
        val index = video.streams.indexOfFirst { !it.finished }
        if (index < 0) {
            merge(download)
            return
        }
        val stream = video.streams[index]
        val id = download.id
        val stop = AtomicBoolean(false)
        if (hlsStops.putIfAbsent(id, stop) != null) return
        scope.launch {
            val end = YtDlp.downloadHls(
                context,
                download.url,
                stream.formatId,
                folderOf(id),
                object : YtDlp.HlsListener {
                    override fun progress(done: Long, total: Long) {
                        _list.update { list ->
                            list.map { d ->
                                val v = d.video
                                if (d.id != id || v == null) {
                                    d
                                } else {
                                    val streams = v.streams.mapIndexed { i, s ->
                                        if (i == index) s.copy(done = done, total = total.takeIf { it > 0 } ?: s.total) else s
                                    }
                                    d.copy(video = v.copy(streams = streams)).withTotals()
                                }
                            }
                        }
                        speeds.report(id, done)
                    }

                    override fun stopping() = stop.get()
                },
                cookiesFor(download),
                download.page,
                stream.name,
            )
            hlsStops.remove(id)
            when (end) {
                is YtDlp.HlsEnd.Done -> {
                    requeued.remove(id)
                    interrupted.remove(id)
                    val size = end.file.length()
                    editStream(id, index) { it.copy(file = end.file.path, finished = true, done = size, total = size) }
                    // DASH: the next stream, then the join.
                    if (cancelled.remove(id)) remove(id) else find(id)?.let(::startHls)
                }
                YtDlp.HlsEnd.Stopped ->
                    if (cancelled.remove(id)) remove(id) else edit(id) { it.copy(status = stoppedAs(id, Status.Paused)) }
                is YtDlp.HlsEnd.Failed ->
                    if (cancelled.remove(id)) {
                        remove(id)
                    } else {
                        val offline = !network.state.value.allows(rulesOf(download))
                        val status = stoppedAs(id, if (offline) Status.Queued else Status.Failed)
                        edit(id) {
                            it.copy(
                                status = status,
                                problem = Problem.SERVER.takeIf { status == Status.Failed },
                                detail = end.detail.take(300).takeIf { status == Status.Failed },
                            )
                        }
                    }
            }
            pump()
        }
    }

    /** Where a download goes once the engine has stopped it. */
    private fun stoppedAs(id: Long, otherwise: Status): Status = when {
        interrupted.remove(id) -> Status.Interrupted
        requeued.remove(id) -> Status.Queued.also { heldForNetwork += id }
        else -> otherwise.also { if (it == Status.Queued) heldForNetwork += id }
    }

    private fun editStream(id: Long, stream: Int, how: (Stream) -> Stream) {
        edit(id) { download ->
            val video = download.video ?: return@edit download
            val streams = video.streams.mapIndexed { i, s -> if (i == stream) how(s) else s }
            download.copy(video = video.copy(streams = streams)).withTotals()
        }
    }


    // ---- Visible partial file, link refresh, recovery (1.6) ----

    /** The visible file's base name for a plain download or a video stream. */
    private fun visibleName(download: Download, stream: Stream? = null): String {
        val video = download.video
        return if (video != null && stream != null) {
            val ext = stream.name.substringAfterLast('.', "mp4")
            val kind = if (stream.video) "video" else "audio"
            "${safeName(video.title, download.id)}.$kind.$ext"
        } else {
            download.file?.substringAfterLast('/') ?: download.chosenName ?: download.name
        }
    }

    /**
     * Creates the visible «.part» file in the final folder and mirrors
     * the completed ranges into it, with its resume note beside it.
     * Best-effort: a refusal never fails the download itself.
     */
    private fun syncVisible(download: Download, force: Boolean = false) {
        scope.launch {
            runCatching {
                val now = find(download.id) ?: return@launch
                if (now.status == Status.Done) return@launch
                val prefs = prefs.prefs.value
                val video = now.video
                if (video == null) {
                    val name = visibleName(now)
                    val uri = now.visibleUri?.let(android.net.Uri::parse)
                        ?: VisiblePart.create(context, prefs, name, now.folder, now.total)
                    if (uri != null) {
                        if (now.visibleUri == null) edit(now.id) { it.copy(visibleUri = uri.toString()) }
                        VisiblePart.preallocate(context, uri, now.total)
                        now.file?.let { file ->
                            VisiblePart.mirror(context, uri, File("$file.zajil-part"), now.stateFile?.let(::File))
                        }
                        val note = VisiblePart.writeNote(context, prefs, name, now.folder, noteJson(now))
                        if (note != null && now.noteUri == null) edit(now.id) { it.copy(noteUri = note.toString()) }
                    }
                } else {
                    video.streams.forEachIndexed { i, stream ->
                        if (stream.finished) return@forEachIndexed
                        val name = visibleName(now, stream)
                        val uri = stream.visibleUri?.let(android.net.Uri::parse)
                            ?: VisiblePart.create(context, prefs, name, now.folder, stream.total)
                        if (uri != null) {
                            if (stream.visibleUri == null) {
                                editStream(now.id, i) { it.copy(visibleUri = uri.toString()) }
                            }
                            VisiblePart.preallocate(context, uri, stream.total)
                            stream.file?.let { file ->
                                VisiblePart.mirror(context, uri, File("$file.zajil-part"), stream.stateFile?.let(::File))
                            }
                        }
                    }
                    // One note for the whole video, beside its picture stream.
                    val first = video.streams.firstOrNull()
                    if (first != null) {
                        val note = VisiblePart.writeNote(
                            context, prefs, visibleName(now, first), now.folder, noteJson(now),
                        )
                        if (note != null && now.noteUri == null) edit(now.id) { it.copy(noteUri = note.toString()) }
                    }
                }
            }
        }
    }

    /** The resume note: identity and segments, never a signed link. */
    private fun noteJson(download: Download): JSONObject {
        val stateText = (download.stateFile ?: download.video?.streams?.firstOrNull()?.stateFile)
            ?.let { runCatching { File(it).readText() }.getOrNull() }
        val state = stateText?.let { runCatching { JSONObject(it) }.getOrNull() }
        return JSONObject().apply {
            put("nazzilha", 1)
            put("name", visibleName(download, download.video?.streams?.firstOrNull()))
            put("url", StateNote.stripLink(download.page ?: download.url))
            put("page", StateNote.stripLink(download.page))
            put("total", download.total ?: JSONObject.NULL)
            put("done", download.done)
            put("video", download.video != null)
            put("title", download.video?.title ?: JSONObject.NULL)
            put("choice", download.video?.choice ?: JSONObject.NULL)
            put("content_length", state?.opt("content_length") ?: JSONObject.NULL)
            put("accept_ranges", state?.optBoolean("accept_ranges") ?: false)
            put("validator", state?.optJSONObject("validator") ?: JSONObject.NULL)
            put("segments", state?.optJSONArray("segments") ?: JSONObject.NULL)
        }
    }

    private fun deleteVisible(download: Download) {
        scope.launch {
            VisiblePart.delete(context, download.visibleUri)
            VisiblePart.delete(context, download.noteUri)
            download.video?.streams?.forEach { VisiblePart.delete(context, it.visibleUri) }
        }
    }

    /**
     * Refreshes a plain download's link (1.6): probe the fresh link,
     * refuse a different file plainly, hand the engine the new address
     * for the bytes it has, and start. No state yet: just start.
     */
    private fun refreshAndStart(download: Download) {
        val id = download.id
        val manual = manualLinks.remove(id)
        scope.launch {
            val target = manual ?: download.url
            val stateFile = download.stateFile
            if (stateFile == null || !File(stateFile).exists()) {
                if (manual != null) edit(id) { it.copy(url = manual) }
                find(id)?.takeIf { it.status == Status.Running }?.let(::startPlain)
                return@launch
            }
            val info = runCatching { probe(target).getOrThrow() }.getOrNull()
            if (find(id)?.status != Status.Running) return@launch
            val newTotal = info?.size?.toLong()
            if (!LinkRefresh.sameFile(download.total, newTotal, download.name, info?.name)) {
                fail(id, Problem.SERVER, "link-mismatch")
                return@launch
            }
            val refreshed = runCatching { engine.refreshLink(stateFile, target) }.isSuccess
            if (!refreshed) {
                // The engine's validator says it is not the same file.
                fail(id, Problem.SERVER, "link-mismatch")
                return@launch
            }
            if (manual != null) edit(id) { it.copy(url = manual) }
            find(id)?.takeIf { it.status == Status.Running }?.let(::startPlain)
        }
    }

    /**
     * Recovery (1.6): scans Download/Nazzilha and brings back what the
     * list does not know — completed files as done, «.part» files with
     * their note as paused downloads whose staging files are rebuilt
     * from the mirrored bytes. Nothing already listed is duplicated.
     * Returns how many came back.
     */
    suspend fun importFromFolder(): Int = withContext(Dispatchers.IO) {
        val found = VisiblePart.scan(context)
        if (found.isEmpty()) return@withContext 0
        val knownUris = _list.value.flatMap { d ->
            listOfNotNull(d.uri, d.visibleUri, d.noteUri) +
                d.video?.streams?.mapNotNull { it.visibleUri }.orEmpty()
        }.toSet()
        val knownNames = _list.value.map { it.name to (it.total ?: it.done) }.toSet()
        val notes = found.filter { it.name.endsWith(VisiblePart.NOTE_SUFFIX) }
            .associateBy { it.name.removeSuffix(VisiblePart.NOTE_SUFFIX) }
        var brought = 0
        for (entry in found) {
            if (entry.uri.toString() in knownUris) continue
            // Saved WhatsApp statuses live in their own folder and are
            // never re-imported as downloads (1.8.4).
            if (StatusSave.isStatusPath(entry.relativePath)) continue
            when {
                entry.name.endsWith(VisiblePart.NOTE_SUFFIX) -> Unit
                entry.name.endsWith(VisiblePart.PART_SUFFIX) -> {
                    val base = entry.name.removeSuffix(VisiblePart.PART_SUFFIX)
                    val noteEntry = notes[base] ?: continue
                    val note = VisiblePart.readText(context, noteEntry.uri)
                        ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
                    if ((base to note.optLong("total")) in knownNames) continue
                    val url = note.optString("url").takeIf { it.isNotBlank() } ?: continue
                    insert { id, order ->
                        val folder = folderOf(id).apply { mkdirs() }
                        val finalFile = File(folder, base)
                        val partFile = File(folder, "$base.zajil-part")
                        VisiblePart.copyTo(context, entry.uri, partFile)
                        val stateFile = File(folder, "$base.zajil-state")
                        val nowIso = java.time.Instant.now().toString()
                        stateFile.writeText(
                            StateNote.build(
                                url = url,
                                contentLength = if (note.isNull("content_length")) null else note.optLong("content_length"),
                                acceptRanges = note.optBoolean("accept_ranges"),
                                validator = note.optJSONObject("validator"),
                                segments = note.optJSONArray("segments"),
                                nowIso = nowIso,
                            ),
                        )
                        Download(
                            id = id,
                            url = url,
                            status = Status.Paused,
                            file = finalFile.path,
                            stateFile = stateFile.path,
                            done = note.optLong("done"),
                            total = if (note.isNull("total")) null else note.optLong("total"),
                            order = order,
                            page = note.optString("page").takeIf { it.isNotBlank() },
                            visibleUri = entry.uri.toString(),
                            noteUri = noteEntry.uri.toString(),
                        )
                    }
                    brought++
                }
                else -> {
                    if ((entry.name to entry.size) in knownNames) continue
                    insert { id, order ->
                        Download(
                            id = id,
                            url = "",
                            status = Status.Done,
                            done = entry.size,
                            total = entry.size,
                            uri = entry.uri.toString(),
                            shownName = entry.name,
                            order = order,
                            finishedAt = System.currentTimeMillis(),
                        )
                    }
                    brought++
                }
            }
        }
        brought
    }

    private inner class EngineListener : Listener {
        override fun started(id: Long, file: String, stateFile: String, total: ULong?, from: ULong) {
            val (owner, stream) = split(id)
            if (find(owner)?.video != null) {
                editStream(owner, stream) {
                    it.copy(file = file, stateFile = stateFile, total = total?.toLong() ?: it.total, done = from.toLong())
                }
            } else {
                edit(owner) {
                    it.copy(file = file, stateFile = stateFile, total = total?.toLong(), done = from.toLong())
                }
            }
            // The visible «.part» file appears in its folder at once (1.6).
            find(owner)?.let { syncVisible(it, force = true) }
        }

        override fun progress(id: Long, done: ULong, total: ULong?) {
            val (owner, stream) = split(id)
            // Not saved: the state files are what resuming trusts.
            _list.update { list ->
                list.map { d ->
                    when {
                        d.id != owner -> d
                        d.video == null -> d.copy(done = done.toLong(), total = total?.toLong())
                        else -> {
                            val streams = d.video.streams.mapIndexed { i, s ->
                                if (i == stream) s.copy(done = done.toLong(), total = total?.toLong() ?: s.total) else s
                            }
                            d.copy(video = d.video.copy(streams = streams)).withTotals()
                        }
                    }
                }
            }
            find(owner)?.let { d ->
                speeds.report(owner, d.done)
                val last = mirroredAt[owner] ?: 0L
                if (d.done - last > 16L shl 20) {
                    mirroredAt[owner] = d.done
                    syncVisible(d)
                }
            }
        }

        override fun finished(id: Long, file: String, bytes: ULong) {
            val (owner, stream) = split(id)
            val download = find(owner) ?: return
            if (download.video == null) {
                requeued.remove(owner)
                interrupted.remove(owner)
                if (download.megaKey != null) {
                    edit(owner) {
                        it.copy(status = Status.Decrypting, file = file, done = bytes.toLong(), total = bytes.toLong())
                    }
                    find(owner)?.let(::decryptMega)
                } else {
                    edit(owner) {
                        it.copy(status = Status.Publishing, file = file, done = bytes.toLong(), total = bytes.toLong())
                    }
                    find(owner)?.let(::publish)
                }
            } else {
                editStream(owner, stream) {
                    it.copy(file = file, finished = true, done = bytes.toLong(), total = bytes.toLong())
                }
                val now = find(owner) ?: return
                if (now.video!!.streams.all { it.finished }) {
                    requeued.remove(owner)
                    interrupted.remove(owner)
                    merge(now)
                } else if (!isRunning(now)) {
                    // The other stream had stopped: this one finishing ends the run.
                    ended(owner)
                }
            }
            pump()
        }

        override fun paused(id: Long, stateFile: String?) {
            val (owner, stream) = split(id)
            val download = find(owner) ?: return
            if (download.video == null) {
                val status = stoppedAs(owner, Status.Paused)
                edit(owner) { it.copy(status = status, stateFile = stateFile ?: it.stateFile) }
                find(owner)?.let { syncVisible(it, force = true) }
                find(owner)?.let { syncVisible(it, force = true) }
                if (cancelled.remove(owner)) remove(owner) else pump()
                return
            }
            editStream(owner, stream) { it.copy(stateFile = stateFile ?: it.stateFile) }
            if (!isRunning(download)) ended(owner)
        }

        override fun failed(id: Long, problem: Problem, detail: String, stateFile: String?) {
            val (owner, stream) = split(id)
            val download = find(owner) ?: return
            // The connection failed because the network went: it waits in
            // the queue for the network, instead of failing.
            val offline = problem == Problem.NETWORK && !network.state.value.allows(rulesOf(download))
            if (download.video == null) {
                val status = stoppedAs(owner, if (offline) Status.Queued else Status.Failed)
                edit(owner) {
                    it.copy(
                        status = status,
                        problem = problem.takeIf { status == Status.Failed },
                        detail = detail.takeIf { status == Status.Failed },
                        stateFile = stateFile ?: it.stateFile,
                    )
                }
                find(owner)?.let { syncVisible(it, force = true) }
                if (cancelled.remove(owner)) remove(owner) else pump()
                return
            }
            editStream(owner, stream) { it.copy(stateFile = stateFile ?: it.stateFile) }
            when {
                offline -> requeued += owner
                // The site refused an old link: yt-dlp gives new ones,
                // with backoff, a few times per run (1.8.3) — a long
                // download that keeps dropping re-links instead of
                // failing at 95%.
                problem == Problem.SERVER &&
                    LinkRefresh.relinkAllowed(relinkAttempts[owner] ?: 0) -> relink += owner
                else -> failures[owner] = problem to detail
            }
            // The other stream stops too; the download ends when both have.
            stopEngine(download)
            if (!isRunning(download)) ended(owner)
        }
    }

    /** All of a video's streams have stopped: what becomes of it. */
    private fun ended(id: Long) {
        if (cancelled.remove(id)) {
            failures.remove(id)
            relink.remove(id)
            remove(id)
            return
        }
        if (relink.remove(id) && failures[id] == null && id !in requeued && id !in interrupted) {
            relinkAttempts[id] = (relinkAttempts[id] ?: 0) + 1
            edit(id) { it.copy(status = Status.Running) }
            relinkAndStart(id)
            return
        }
        val failure = failures.remove(id)
        val status = stoppedAs(id, if (failure != null) Status.Failed else Status.Paused)
        edit(id) {
            it.copy(
                status = status,
                problem = failure?.first.takeIf { status == Status.Failed },
                detail = failure?.second.takeIf { status == Status.Failed },
            )
        }
        pump()
    }

    private fun edit(id: Long, how: (Download) -> Download) {
        change { list -> list.map { if (it.id == id) how(it) else it } }
    }

    private fun change(how: (List<Download>) -> List<Download>) {
        // Every status change is stamped in this one place (1.2), so the
        // row can say when it stopped, failed, or started waiting, and a
        // first start is remembered for the elapsed and total times.
        _list.update { old ->
            val before = old.associateBy { it.id }
            val now = System.currentTimeMillis()
            how(old).map { download ->
                val was = before[download.id]
                when {
                    was == null -> download.copy(statusAt = download.statusAt ?: now)
                    was.status == download.status -> download
                    else -> download.copy(
                        statusAt = now,
                        startedAt = download.startedAt
                            ?: now.takeIf { download.status == Status.Running },
                    )
                }
            }
        }
        speeds.keepOnly(_list.value.filter { it.status == Status.Running }.map { it.id }.toSet())
        scope.launch(writer) { save(_list.value) }
    }

    /** A failed save (a full disk) keeps the last good file; the next change tries again. */
    private fun save(list: List<Download>) {
        val out = try {
            listFile.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            out.write(Download.listToJson(list).toByteArray())
            listFile.finishWrite(out)
        } catch (_: IOException) {
            listFile.failWrite(out)
        }
    }

    /** What was running when the process ended is now interrupted. */
    private fun load(): List<Download> = try {
        Download.listFromJson(String(listFile.readFully())).map {
            val stamped = it.copy(statusAt = it.statusAt ?: it.finishedAt ?: it.addedAt)
            if (stamped.status == Status.Running) {
                stamped.copy(status = Status.Interrupted, statusAt = System.currentTimeMillis())
            } else {
                stamped
            }
        }
    } catch (_: FileNotFoundException) {
        emptyList()
    }

    private companion object {
        /** Engine downloads per download: a video's picture and sound, and room to spare. */
        const val STREAMS = 4L

        fun engineId(id: Long, stream: Int) = id * STREAMS + stream

        fun split(engineId: Long) = (engineId / STREAMS) to (engineId % STREAMS).toInt()

        /** A file name from a video's title: nothing a folder would refuse. */
        fun safeName(title: String, id: Long): String {
            val name = title.map { c -> if (c.isISOControl() || c in "/\\:*?\"<>|") '_' else c }
                .joinToString("").trim().trimEnd('.').take(120)
            return name.ifBlank { "video-$id" }
        }

        val resumable = setOf(Status.Interrupted, Status.Paused, Status.Failed, Status.NeedsLocalNetwork)
        val active = setOf(Status.Queued, Status.Running)

        /** The service stays for these: the engine works, or the file is being made. */
        val working = setOf(Status.Running, Status.Merging, Status.Decrypting, Status.Publishing)
    }
}

/** A video's progress is its streams' together. */
private fun Download.withTotals(): Download {
    val streams = video?.streams ?: return this
    val totals = streams.map { it.total }
    return copy(
        done = streams.sumOf { it.done },
        total = if (totals.all { it != null }) totals.sumOf { it!! } else total,
    )
}
