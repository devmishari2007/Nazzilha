package io.github.motalim_ai.zajil

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.motalim_ai.zajil.downloads.BrowserLink
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Duplicates
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.FileNames
import io.github.motalim_ai.zajil.downloads.LocalNetwork
import io.github.motalim_ai.zajil.downloads.StartFix
import io.github.motalim_ai.zajil.ui.AddSheet
import io.github.motalim_ai.zajil.ui.LineIcon
import io.github.motalim_ai.zajil.ui.MainButton
import io.github.motalim_ai.zajil.ui.QuietButton
import io.github.motalim_ai.zajil.ui.SheetTitle
import io.github.motalim_ai.zajil.ui.ZSheet
import io.github.motalim_ai.zajil.ui.ZText
import io.github.motalim_ai.zajil.ui.DownloadActions
import io.github.motalim_ai.zajil.ui.Offer
import io.github.motalim_ai.zajil.ui.StartWhen
import io.github.motalim_ai.zajil.ui.VideoSheet
import io.github.motalim_ai.zajil.ui.VideoSheetView
import io.github.motalim_ai.zajil.video.Page
import io.github.motalim_ai.zajil.video.PlaylistLinks
import io.github.motalim_ai.zajil.video.TikTokLinks
import io.github.motalim_ai.zajil.video.VideoChoice
import io.github.motalim_ai.zajil.video.VideoPages
import io.github.motalim_ai.zajil.video.VideoProblems
import io.github.motalim_ai.zajil.video.YtDlp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What both Zajil windows do with a link: the main screen, and the
 * transparent one the Quick Settings tile opens. The new-download and video
 * sheets, adding the download, and the permissions it needs.
 */
abstract class ZajilActivity : ComponentActivity(), DownloadActions {
    /** The chosen app language (1.8.4), applied before any screen or folder name. */
    override fun attachBaseContext(newBase: android.content.Context) {
        val tag = newBase.getSharedPreferences("app", android.content.Context.MODE_PRIVATE)
            .getString("app_language", "").orEmpty()
        if (tag.isEmpty()) {
            super.attachBaseContext(newBase)
            return
        }
        val config = android.content.res.Configuration(newBase.resources.configuration)
        config.setLocale(java.util.Locale.forLanguageTag(tag))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    /** Permission questions on screen: the window waits for them before it is done. */
    private var asking = 0

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asking--
        settledIfDone()
    }

    /** The finished download waiting for the storage permission (Android 8 and 9) to be saved. */
    private var waitingForStorage = 0L
    private val askStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asking--
        if (granted) downloads.resume(waitingForStorage)
        waitingForStorage = 0L
        settledIfDone()
    }

    /** The download waiting for the local network permission, and when it was asked. */
    private var waitingForLocal = 0L
    private var askedLocalAt = 0L
    private val askLocal = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asking--
        val id = waitingForLocal
        waitingForLocal = 0
        if (granted) {
            downloads.resume(id)
        } else if (SystemClock.elapsedRealtime() - askedLocalAt < 500) {
            // Android answered without asking: the user said "don't ask
            // again". Only the app's settings page can change it now.
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
        // Declined: the download stays, and says it needs the permission.
        settledIfDone()
    }

    /** A link offered from a share, the clipboard or the tile, until the user answers. */
    protected val offer = mutableStateOf<Offer?>(null)

    /** A video link's format sheet, while it is open (A3). */
    protected val videoSheet = mutableStateOf<VideoSheet?>(null)

    /** The browser's page and cookies for the video the sheet is about (A6), in memory only. */
    private var videoLink: BrowserLink? = null

    /** A duplicate waiting for the user's word (1.5): proceed, rename, or skip. */
    private class PendingDuplicate(
        val existing: Download,
        val proceed: () -> Unit,
        val renamed: () -> Unit,
        val skip: (() -> Unit)? = null,
    )
    private val duplicate = mutableStateOf<PendingDuplicate?>(null)

    /** True when [url] duplicates the list and the sheet now asks; nothing added yet. */
    private fun guardDuplicate(
        url: String,
        name: String? = null,
        size: Long? = null,
        proceed: () -> Unit,
        renamed: () -> Unit,
        skip: (() -> Unit)? = null,
    ): Boolean {
        val existing = Duplicates.match(downloads.list.value, url, name, size) ?: return false
        duplicate.value = PendingDuplicate(existing, proceed, renamed, skip)
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        waitingForLocal = savedInstanceState?.getLong(WAITING_FOR_LOCAL) ?: 0
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(WAITING_FOR_LOCAL, waitingForLocal)
    }

    /** Nothing is open or asked any more: the tile's window closes then. */
    protected open fun settled() {}

    private fun settledIfDone() {
        if (asking <= 0 && offer.value == null && videoSheet.value == null) settled()
    }

    /** The sheets over the window, while one is open. */
    @Composable
    protected fun Sheets() {
        offer.value?.let { asked ->
            // A new offer is a new sheet: nothing of the last one's stays.
            key(asked) {
            AddSheet(
                asked,
                onStart = { url, name, start, queue ->
                    offer.value = null
                    // The page's cookies go only with the link they were for.
                    add(url, name, start, asked.link?.takeIf { it.url == url }, queue)
                },
                onDismiss = {
                    offer.value = null
                    settledIfDone()
                },
                onOpenSite = if (browses) {
                    { url ->
                        offer.value = null
                        openInBrowser(url)
                    }
                } else {
                    null
                },
            )
            }
        }
        videoSheet.value?.let { sheet ->
            VideoSheetView(
                sheet,
                onDownload = { url, info, picked, choice, subtitle ->
                    val proceed = {
                        videoSheet.value = null
                        downloads.addVideo(url, info, picked, choice, videoLink, subtitle = subtitle)
                        added()
                        askMissingPermissions()
                        settledIfDone()
                    }
                    val renamed = {
                        videoSheet.value = null
                        downloads.addVideo(url, info.copy(title = Duplicates.renamed(info.title)), picked, choice, videoLink, subtitle = subtitle)
                        added()
                        askMissingPermissions()
                        settledIfDone()
                    }
                    if (!guardDuplicate(url, info.title, picked.size, proceed, renamed)) proceed()
                },
                onDismiss = {
                    videoSheet.value = null
                    settledIfDone()
                },
                onBrowse = if (browses) {
                    { url ->
                        videoSheet.value = null
                        openInBrowser(url)
                    }
                } else {
                    null
                },
                // The video alone, the whole list, or a list inside the list.
                onRead = { url -> readVideo(url, videoLink, ask = false) },
                onRetry = { url -> readVideo(url, videoLink, ask = false) },
                onPlaylist = { url, info, entries, height, dub, queue ->
                    val folder = FileNames.folder(info.title).ifEmpty { getString(R.string.whole_playlist) }
                    val addEntries = { chosen: List<io.github.motalim_ai.zajil.video.PlaylistEntry> ->
                        videoSheet.value = null
                        downloads.addPlaylist(url, chosen, height, dub, folder, videoLink, queue)
                        added()
                        askMissingPermissions()
                        settledIfDone()
                    }
                    val dupEntries = entries.filter { e ->
                        e.url != null && Duplicates.match(downloads.list.value, e.url, e.title) != null
                    }
                    val firstDup = dupEntries.firstOrNull()?.url?.let { Duplicates.match(downloads.list.value, it) }
                    if (firstDup == null) {
                        addEntries(entries)
                    } else {
                        duplicate.value = PendingDuplicate(
                            firstDup,
                            proceed = { addEntries(entries) },
                            renamed = { addEntries(entries - dupEntries.toSet()) },
                            skip = { addEntries(entries - dupEntries.toSet()) },
                        )
                    }
                },
            )
        }
        duplicate.value?.let { pending ->
            val existing = pending.existing
            ZSheet(onDismiss = { duplicate.value = null; settledIfDone() }, label = stringResource(R.string.duplicate_title)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SheetTitle(stringResource(R.string.duplicate_title))
                    ZText(stringResource(R.string.duplicate_text, existing.name), color = io.github.motalim_ai.zajil.ui.Z.colors.muted)
                    if (existing.status != Status.Done && existing.status != Status.Running) {
                        MainButton(stringResource(R.string.duplicate_resume), onClick = {
                            duplicate.value = null
                            videoSheet.value = null
                            resume(existing.id)
                            settledIfDone()
                        }, modifier = Modifier.fillMaxWidth(), icon = LineIcon.PlayFill)
                    } else if (existing.status == Status.Done) {
                        MainButton(stringResource(R.string.duplicate_open), onClick = {
                            duplicate.value = null
                            videoSheet.value = null
                            io.github.motalim_ai.zajil.ui.openFile(this@ZajilActivity, existing)
                            settledIfDone()
                        }, modifier = Modifier.fillMaxWidth(), icon = LineIcon.PlayFill)
                    }
                    QuietButton(stringResource(R.string.duplicate_replace), onClick = {
                        duplicate.value = null
                        downloads.cancel(existing.id)
                        pending.proceed()
                    }, modifier = Modifier.fillMaxWidth(), icon = LineIcon.Reload)
                    QuietButton(
                        stringResource(if (pending.skip != null) R.string.duplicate_skip else R.string.duplicate_rename),
                        onClick = {
                            duplicate.value = null
                            pending.renamed()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        icon = LineIcon.File,
                    )
                    QuietButton(stringResource(R.string.cancel_sheet), onClick = {
                        duplicate.value = null
                        settledIfDone()
                    }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    /** Whether this window has Zajil's browser, to sign in on a site there. */
    protected open val browses: Boolean = false

    /** Opens [url] in Zajil's browser, where the user can sign in on its site. */
    protected open fun openInBrowser(url: String) {}

    /** The in-app browser's cookies for [url]'s site (private profile included). */
    protected open fun siteCookies(url: String): String? =
        StartFix.mergeCookies(StartFix.cookieUrls(url).map { candidate ->
            runCatching { CookieManager.getInstance().getCookie(candidate) }.getOrNull()
        })

    /** A download was added: the tile's window says so. */
    protected open fun added() {}

    override fun add(url: String, name: String?, start: StartWhen, browser: BrowserLink?, queue: Long) {
        if (VideoPages.isVideoPage(url)) {
            // Visible confirmation (1.8.3): the sheet closes, so the
            // user must see that the tap did something.
            Toast.makeText(this, "جارٍ قراءة الفيديو لاختيار الجودة…", Toast.LENGTH_SHORT).show()
            readVideo(url, browser)
            return
        }
        val proceed = { addDirect(url, name, start, browser, queue) }
        val renamed = { addDirect(url, Duplicates.renamed(name ?: Duplicates.nameOf(url) ?: "download"), start, browser, queue) }
        if (guardDuplicate(url, name ?: Duplicates.nameOf(url), null, proceed, renamed)) return
        proceed()
    }

    private fun addDirect(url: String, name: String?, start: StartWhen, browser: BrowserLink?, queue: Long) {
        lifecycleScope.launch {
            val local = LocalNetwork.isLocal(url)
            val id = downloads.add(url, local, name, later = start == StartWhen.Later, browser = browser, queue = queue)
            added()
            // Said only once the download really exists (1.8.3), so a
            // duplicate question never follows a false «بدأ».
            Toast.makeText(
                this@ZajilActivity,
                when (start) {
                    StartWhen.Now -> "بدأ التحميل"
                    StartWhen.Queue -> "أُضيف إلى الطابور"
                    StartWhen.Later -> "حُفظ لاحقًا — تلقاه في التحميلات"
                },
                Toast.LENGTH_SHORT,
            ).show()
            when {
                local && !LocalNetwork.isGranted(this@ZajilActivity) -> if (start != StartWhen.Later) askLocalNetwork(id)
                else -> {
                    if (start == StartWhen.Now) downloads.startNow(id)
                    if (start != StartWhen.Later) askMissingPermissions()
                }
            }
            settledIfDone()
        }
    }

    /**
     * A video page: yt-dlp reads it on the phone, and the sheet offers its
     * qualities and sounds. Nothing downloads until the user chooses.
     */
    protected fun readVideo(rawUrl: String, browser: BrowserLink? = null, pageTitle: String? = null, ask: Boolean = true) {
        // TikTok links arrive short or full of tracking (1.1): clean first.
        // Instagram post links likewise (1.8.5): one canonical shape.
        val url = io.github.motalim_ai.zajil.video.InstagramLinks.canonical(TikTokLinks.canonical(rawUrl))
        videoLink = browser
        // A video in a list: the user says which first (0.3.0).
        val list = PlaylistLinks.listOf(url)
        if (ask && list != null) {
            videoSheet.value = VideoSheet.AskList(url, list)
            return
        }
        // A harmful site: yt-dlp does not read it either.
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()
        if (host != null && protection.harm(host, io.github.motalim_ai.zajil.browser.Finds.site(host)) != null) {
            videoSheet.value = VideoSheet.Refused(url, R.string.video_harmful)
            return
        }
        videoSheet.value = VideoSheet.Reading(url)
        lifecycleScope.launch {
            // A short TikTok link only redirects: follow it to the video's
            // own page first (with the browser's cookies), so the extractor
            // and the cookie retry work on the real address.
            val target = if (TikTokLinks.isShort(url)) resolveShortLink(url) else url
            if (videoSheet.value?.url != url) return@launch
            if (target != url) videoSheet.value = VideoSheet.Reading(target)
            // The page's cookies only for the link they were taken for.
            val given = browser?.takeIf { it.url == url || it.url == target }?.cookies
            // The session from the first read (1.5): a story the user signed
            // in for in the browser must not fail first and retry later.
            val firstCookies = given ?: siteCookies(target)
            var page = YtDlp.readPage(this@ZajilActivity, target, firstCookies, browser?.page ?: StartFix.originReferrer(target))
            // A direct start carries no cookies, while the browser route
            // does: «not found» / sign-in then, although the same link
            // works from the browser (user report, 2026-12-24). If the
            // in-app browser holds cookies for this site (the user signed
            // in there), read once more with them, fresh.
            val failure = page.exceptionOrNull()
            if (failure != null) {
                val browserCookies = siteCookies(target)
                val problem = io.github.motalim_ai.zajil.video.VideoProblems.of(failure.message.orEmpty(), target)
                if (StartFix.retryWithBrowserCookies(!firstCookies.isNullOrBlank() && browserCookies == firstCookies, browserCookies, problem)) {
                    page = YtDlp.readPage(this@ZajilActivity, target, browserCookies, browser?.page ?: StartFix.originReferrer(target), fresh = true)
                }
            }
            // «No video in this post» (1.8.5): the same post under its
            // other shape (/reel/ <-> /p/) once, with the session, fresh.
            val stillFailing = page.exceptionOrNull()
            if (stillFailing != null &&
                io.github.motalim_ai.zajil.video.VideoProblems.of(stillFailing.message.orEmpty(), target) ==
                io.github.motalim_ai.zajil.video.VideoProblem.NoVideoInPost
            ) {
                io.github.motalim_ai.zajil.video.InstagramLinks.alternate(target)?.let { other ->
                    val retried = YtDlp.readPage(
                        this@ZajilActivity, other, siteCookies(other),
                        browser?.page ?: StartFix.originReferrer(other), fresh = true,
                    )
                    if (retried.isSuccess) page = retried
                }
            }
            if (videoSheet.value?.url != target) return@launch
            (page.getOrNull() as? Page.Playlist)?.let {
                videoSheet.value = VideoSheet.Playlist(target, it.info)
                return@launch
            }
            val read = page.map { (it as Page.Video).info }
            videoSheet.value = read.map { info ->
                // A playlist found in the browser has only its file's name
                // («master»): the page's title says what it is.
                val bare = target.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
                if (pageTitle.isNullOrBlank() || (info.title.isNotBlank() && info.title != bare)) info else info.copy(title = pageTitle)
            }.fold(
                onSuccess = { info ->
                    when {
                        info.live -> VideoSheet.Refused(target, R.string.video_live, problem = io.github.motalim_ai.zajil.video.VideoProblem.Live)
                        VideoChoice.sounds(info).isEmpty() && info.formats.any { it.hasDrm } ->
                            VideoSheet.Refused(target, R.string.video_drm, problem = io.github.motalim_ai.zajil.video.VideoProblem.Drm)
                        VideoChoice.sounds(info).isEmpty() -> VideoSheet.Refused(target, R.string.video_nothing, problem = io.github.motalim_ai.zajil.video.VideoProblem.NoFormats)
                        else -> VideoSheet.Ready(target, info)
                    }
                },
                onFailure = { e ->
                    val detail = e.message.orEmpty()
                    // yt-dlp's own words go to the log only, without any address.
                    Log.w("ZajilVideo", VideoProblems.forLog(detail))
                    val problem = VideoProblems.of(detail, target)
                    VideoSheet.Refused(target, problem.message, problem.signIn, VideoProblems.forLog(detail), problem)
                },
            )
        }
    }

    /**
     * Follows a short link's redirects (TikTok's vm/vt) to the video's own
     * page, sending the in-app browser's cookies for the site. Any failure
     * returns the short link itself: the extractor still gets its chance,
     * and its failure is reported as before.
     */
    private suspend fun resolveShortLink(url: String): String = withContext(Dispatchers.IO) {
        runCatching {
            var current = url
            repeat(5) {
                val connection = (java.net.URL(current).openConnection() as java.net.HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                    TikTokLinks.cookieUrls(current).firstNotNullOfOrNull { candidate ->
                        runCatching { CookieManager.getInstance().getCookie(candidate) }.getOrNull()?.takeIf { it.isNotBlank() }
                    }?.let { setRequestProperty("Cookie", it) }
                }
                try {
                    val code = connection.responseCode
                    val location = connection.getHeaderField("Location")
                    if (code !in 300..399 || location.isNullOrBlank()) {
                        return@runCatching TikTokLinks.canonical(current)
                    }
                    current = java.net.URL(java.net.URL(current), location).toString()
                    if (VideoPages.isVideoPage(current) && !TikTokLinks.isShort(current)) {
                        return@runCatching TikTokLinks.canonical(current)
                    }
                } finally {
                    connection.disconnect()
                }
            }
            TikTokLinks.canonical(current)
        }.getOrDefault(url)
    }

    override fun pause(id: Long) = downloads.pause(id)

    /** «Resume» or «Allow»: the local network permission first, if needed. */
    override fun resume(id: Long) {
        val download = downloads.find(id) ?: return
        val storage = Manifest.permission.WRITE_EXTERNAL_STORAGE
        when {
            // Complete but not saved: the storage permission first, then it is moved.
            download.unsaved && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(this, storage) != PackageManager.PERMISSION_GRANTED -> {
                waitingForStorage = id
                asking++
                askStorage.launch(storage)
            }
            download.local && !LocalNetwork.isGranted(this) -> askLocalNetwork(id)
            else -> downloads.resume(id)
        }
    }

    override fun startNow(id: Long) = downloads.startNow(id)

    override fun moveUp(id: Long) = downloads.moveUp(id)

    override fun remove(id: Long) = downloads.cancel(id)

    private fun askLocalNetwork(id: Long) {
        waitingForLocal = id
        askedLocalAt = SystemClock.elapsedRealtime()
        asking++
        askLocal.launch(LocalNetwork.PERMISSION)
    }

    /**
     * Notifications (Android 13 and later) for the progress, and on Android
     * 8 and 9 the storage permission for the public Download folder.
     */
    protected fun askMissingPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) {
            asking++
            askPermissions.launch(wanted.toTypedArray())
        }
    }

    private companion object {
        const val WAITING_FOR_LOCAL = "waiting_for_local"
    }
}
