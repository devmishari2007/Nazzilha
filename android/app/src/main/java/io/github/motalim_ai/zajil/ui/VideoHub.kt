package io.github.motalim_ai.zajil.ui

import android.content.ClipboardManager
import android.content.Context
import android.media.MediaMetadataRetriever
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.FileNames
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.video.InstagramKind
import io.github.motalim_ai.zajil.video.Platform
import io.github.motalim_ai.zajil.video.Social
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * «قسم الفيديوهات» (1.7): a videos home in Nazzilha's own identity —
 * paste/search at the top, platform shortcuts, real categories and the
 * library of what Nazzilha itself downloaded. Nothing here is invented:
 * no ads, no games, no outside feed; a video downloaded elsewhere does
 * not appear, and these files live in their type folders under
 * Download/Nazzilha where the file manager sees them too.
 */
enum class VideoHubCategory(val label: String) {
    All("الكل"),
    Short("قصيرة"),
    Music("موسيقى"),
    Social("سوشيال"),
    Stories("ستوريات"),
}

/** A short video: three minutes or less, by its real duration. */
internal const val SHORT_VIDEO_MS = 180_000L

internal fun videoHubPlatform(download: Download): Platform? =
    Social.platformOf(download.url) ?: download.page?.let { Social.platformOf(it) }

internal fun videoHubIsStory(download: Download): Boolean {
    val links = listOfNotNull(download.url, download.page)
    return links.any { link ->
        Social.instagramKind(link) == InstagramKind.Story ||
            Social.instagramKind(link) == InstagramKind.Highlight ||
            link.lowercase().contains("/stories/")
    }
}

/** Whether [download] belongs in [category]; [durationMs] is its real length when known. */
internal fun videoHubInCategory(
    category: VideoHubCategory,
    download: Download,
    durationMs: Long?,
): Boolean = when (category) {
    VideoHubCategory.All -> true
    VideoHubCategory.Short ->
        Kind.of(download) == Kind.Video && durationMs != null && durationMs in 1..SHORT_VIDEO_MS
    VideoHubCategory.Music -> Kind.of(download) == Kind.Music
    VideoHubCategory.Social -> videoHubPlatform(download) != null
    VideoHubCategory.Stories -> videoHubIsStory(download)
}

internal fun videoHubMatchesQuery(download: Download, query: String): Boolean {
    val q = query.trim()
    return q.isEmpty() || download.name.contains(q, ignoreCase = true)
}

/** «2:58» / «1:02:09» for a card's duration badge. */
internal fun hubDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

private fun looksLikeLink(text: String): Boolean {
    val t = text.trim()
    return t.contains("://") || t.startsWith("www.", ignoreCase = true) ||
        Regex("^[\\w-]+(\\.[\\w-]+)+(/\\S*)?$").matches(t)
}

@Composable
fun VideoHubScreen(
    actions: DownloadActions,
    bottomPadding: PaddingValues,
    onBrowse: (String) -> Unit,
    instagramSignedIn: Boolean = false,
) {
    val context = LocalContext.current
    val c = Z.colors
    val all by context.downloads.list.collectAsStateWithLifecycle()
    val speeds by context.downloads.speeds.rates.collectAsStateWithLifecycle()
    // Nazzilha's own videos and music only, newest first; the vault stays hidden.
    val library = remember(all) {
        all.filter { !it.vaulted && (Kind.of(it) == Kind.Video || Kind.of(it) == Kind.Music) }
            .sortedByDescending { it.finishedAt ?: it.addedAt ?: it.id }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(VideoHubCategory.All) }
    var social by rememberSaveable { mutableStateOf(false) }
    // A finished video's tap opens its information and options (1.7),
    // not the player; the play circle / «تشغيل» alone play at once.
    var info by remember { mutableStateOf<Download?>(null) }

    // Real durations, read once per finished file, for the «قصيرة» filter
    // and the cards' badges. Unknown stays unknown — never invented.
    var durations by remember { mutableStateOf<Map<Long, Long>>(emptyMap()) }
    var durationsLoading by remember { mutableStateOf(false) }
    val doneIds = library.filter { it.status == Status.Done && it.uri != null }.map { it.id }
    LaunchedEffect(doneIds) {
        val missing = library.filter {
            it.status == Status.Done && it.uri != null && it.id !in durations
        }
        if (missing.isEmpty()) return@LaunchedEffect
        durationsLoading = true
        val read = withContext(Dispatchers.IO) {
            missing.mapNotNull { download ->
                val ms = runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, download.uri!!.toUri())
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrNull()
                ms?.takeIf { it > 0 }?.let { download.id to it }
            }.toMap()
        }
        durations = durations + read
        durationsLoading = false
    }

    val searching = query.isNotBlank() && !looksLikeLink(query)
    val shown = library.filter {
        videoHubInCategory(category, it, durations[it.id]) &&
            (!searching || videoHubMatchesQuery(it, query))
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(
                Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(c.accent),
                        contentAlignment = Alignment.Center,
                    ) { ZIcon(LineIcon.Video, Color.White, 26.dp) }
                    Column(Modifier.weight(1f)) {
                        ZText("قسم الفيديوهات", size = 20.sp, weight = FontWeight.Bold)
                        ZText(
                            "هنا فيديوهات نزّلها فقط؛ ملفاتك الأخرى بمدير الملفات",
                            size = 12.5.sp, color = c.muted, maxLines = 1,
                        )
                    }
                    ZText(
                        "${library.size}",
                        Modifier.clip(RoundedCornerShape(12.dp)).background(c.sel)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        size = 15.sp, weight = FontWeight.Bold, color = c.accent,
                    )
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ZField(
                    query, { query = it },
                    "ابحث في فيديوهاتك أو الصق رابط فيديو",
                    icon = LineIcon.Search,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Go,
                    onAction = {
                        if (looksLikeLink(query)) {
                            actions.add(query.trim(), start = StartWhen.Now)
                            query = ""
                        }
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton(
                        "نزّل الرابط",
                        onClick = {
                            actions.add(query.trim(), start = StartWhen.Now)
                            query = ""
                        },
                        modifier = Modifier.weight(1f),
                        enabled = looksLikeLink(query),
                        icon = LineIcon.Download,
                    )
                    QuietButton(
                        "لصق",
                        onClick = {
                            val clip = context.getSystemService(ClipboardManager::class.java)
                                ?.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isBlank()) {
                                Toast.makeText(context, "ما في شي منسوخ", Toast.LENGTH_SHORT).show()
                            } else {
                                query = clip.trim()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        height = 56.dp,
                        icon = LineIcon.Clipboard,
                    )
                    if (looksLikeLink(query)) {
                        QuietButton(
                            "افتح الموقع",
                            onClick = {
                                val link = query.trim()
                                onBrowse(if (link.contains("://")) link else "https://$link")
                            },
                            modifier = Modifier.weight(1f),
                            height = 56.dp,
                            icon = LineIcon.Globe,
                        )
                    }
                }
                if (searching) {
                    ZText(
                        "نتائج البحث في مكتبتك: ${shown.size}",
                        size = 12.5.sp, color = c.muted,
                    )
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ZText("منصات الفيديو", size = 16.sp, weight = FontWeight.SemiBold)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PlatformShortcut("يوتيوب", PlatformIconKind.YouTube) { onBrowse(Platform.YouTube.home) }
                    PlatformShortcut("فيسبوك", PlatformIconKind.Facebook) { onBrowse(Platform.Facebook.home) }
                    PlatformShortcut("إنستغرام", PlatformIconKind.Instagram) { onBrowse(Platform.Instagram.home) }
                    PlatformShortcut("تيك توك", PlatformIconKind.TikTok) { onBrowse(Platform.TikTok.home) }
                    PlatformShortcut("إكس", PlatformIconKind.X) { onBrowse(Platform.X.home) }
                    PlatformShortcut("سوشيال ميديا", PlatformIconKind.Social) { social = true }
                    PlatformShortcut("ستوريات", PlatformIconKind.Stories) { social = true }
                }
                ZText(
                    "اختر منصة وتصفّحها داخل نزّلها، وحين يظهر فيديو يطلع زر التنزيل. الستوريات من قسم سوشيال بحسابك أنت.",
                    size = 12.5.sp, color = c.muted,
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VideoHubCategory.entries.forEach { cat ->
                        FilterChip(
                            library.count { videoHubInCategory(cat, it, durations[it.id]) },
                            cat.label,
                            on = cat == category,
                            onClick = { category = cat },
                            raised = true,
                            height = 38.dp,
                        )
                    }
                }
                if (category == VideoHubCategory.Short && durationsLoading) {
                    ZText("يقرأ مدد الفيديوهات…", size = 12.5.sp, color = c.muted)
                }
            }
        }
        if (shown.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().card(22.dp).padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconCircle(LineIcon.Video, c.sel, c.accent, 64.dp, 32.dp)
                    ZText(
                        when {
                            library.isEmpty() -> "لسا ما نزّلت فيديوهات"
                            searching -> "ما لقينا شي بهذا الاسم"
                            else -> "ما في شي بهذا التصنيف بعد"
                        },
                        size = 16.5.sp, weight = FontWeight.Bold,
                    )
                    ZText(
                        "الصق رابط فيديو فوق واختر الجودة، أو افتح منصة وتصفّحها من هنا. اللي تنزّله يظهر بهذا القسم ويُحفظ بمجلدات الأنواع في Download/Nazzilha.",
                        size = 13.5.sp, color = c.muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MainButton("افتح يوتيوب", { onBrowse(Platform.YouTube.home) }, Modifier.weight(1f))
                        QuietButton("كل المنصات", { social = true }, Modifier.weight(1f), height = 56.dp)
                    }
                }
            }
        } else {
            items(shown.chunked(2), key = { row -> row.joinToString("-") { it.id.toString() } }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { download ->
                        VideoHubCard(
                            download = download,
                            durationMs = durations[download.id],
                            speed = speeds[download.id] ?: 0,
                            actions = actions,
                            onInfo = { info = download },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item { Spacer(Modifier.height(bottomPadding.calculateBottomPadding() + 18.dp)) }
    }
    info?.let { FileInfoSheet(it, onDismiss = { info = null }) }
    if (social) {
        SocialSheet(
            onDownload = { url -> actions.add(url, start = StartWhen.Now) },
            onBrowse = onBrowse,
            onDismiss = { social = false },
            instagramSignedIn = instagramSignedIn,
        )
    }
}

/**
 * One platform shortcut: its drawn tile (1.8, replacing the text marks
 * nobody could read) at one size for all, its full name under it.
 */
@Composable
private fun PlatformShortcut(label: String, kind: PlatformIconKind, onClick: () -> Unit) {
    Column(
        Modifier.size(width = 80.dp, height = 96.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        PlatformIcon(kind, size = 56.dp)
        ZText(
            label,
            size = 12.5.sp, weight = FontWeight.Medium, maxLines = 2,
            align = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun VideoHubCard(
    download: Download,
    durationMs: Long?,
    speed: Long,
    actions: DownloadActions,
    onInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val c = Z.colors
    val units = sizeUnits()
    val done = download.status == Status.Done && download.uri != null
    val total = download.total?.takeIf { it > 0 }
    Column(
        modifier.card(20.dp)
            .clickable(role = Role.Button) {
                if (done) onInfo()
            }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(104.dp)
                .clip(RoundedCornerShape(14.dp)).background(c.sunken),
            contentAlignment = Alignment.Center,
        ) {
            DownloadThumb(download, c.sunken, c.accent, size = 168.dp)
            if (done) {
                // The explicit play circle: this alone enters the player
                // at once; the rest of the card opens the options.
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(c.accent)
                        .clickable(role = Role.Button) { ViewerBus.current.value = download },
                    contentAlignment = Alignment.Center,
                ) { ZIcon(LineIcon.PlayFill, Color.White, 24.dp) }
            }
            durationMs?.let { ms ->
                ZText(
                    hubDuration(ms),
                    Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0xB3000000))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    size = 12.sp, weight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                )
            }
            videoHubPlatform(download)?.let { platform ->
                ZText(
                    platform.title,
                    Modifier.align(Alignment.TopStart).padding(8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0xB3000000))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    size = 11.5.sp, color = Color.White, maxLines = 1,
                )
            }
        }
        ZText(
            FileNames.display(download.name),
            size = 14.sp, weight = FontWeight.SemiBold, maxLines = 2,
        )
        val sizeText = Units.size(total ?: download.done, units)
        val statusText = when (download.status) {
            Status.Done -> "جاهز للتشغيل"
            Status.Running -> total?.let {
                "ينزّل ${(download.done * 100 / it).coerceIn(0, 100)}%" +
                    if (speed > 0) " · ${Units.size(speed, units)}/ث" else ""
            } ?: "ينزّل…"
            Status.Merging -> "يُدمج الصوت والصورة"
            Status.Decrypting -> "يُفك التشفير"
            Status.Publishing -> "يُحفظ في مجلده"
            Status.Queued -> "بانتظار دوره"
            Status.Paused, Status.Interrupted -> "متوقف"
            Status.NeedsLocalNetwork -> "ينتظر إذن الشبكة"
            Status.Failed -> "توقف بخطأ"
        }
        ZText("$statusText · $sizeText", size = 12.5.sp, color = c.muted, maxLines = 1)
        if (download.status == Status.Running && total != null) {
            Box(
                Modifier.fillMaxWidth().height(5.dp)
                    .clip(RoundedCornerShape(3.dp)).background(c.sunken),
            ) {
                Box(
                    Modifier.fillMaxWidth((download.done.toFloat() / total).coerceIn(0f, 1f))
                        .height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.accent),
                )
            }
        }
        when {
            done -> SoftButton("تشغيل", { ViewerBus.current.value = download })
            download.status == Status.Paused || download.status == Status.Failed ||
                download.status == Status.Interrupted || download.status == Status.Queued ->
                SoftButton("استئناف", { actions.resume(download.id) })
            download.status == Status.Running ->
                SoftButton("إيقاف مؤقت", { actions.pause(download.id) })
            else -> SoftButton(statusText, null)
        }
    }
}
