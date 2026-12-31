package io.github.motalim_ai.zajil.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.RangeSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.update.Https
import io.github.motalim_ai.zajil.video.ClipLinks
import io.github.motalim_ai.zajil.downloads.Mp4Clip
import io.github.motalim_ai.zajil.video.ClipRange
import io.github.motalim_ai.zajil.video.Picked
import io.github.motalim_ai.zajil.video.readStage
import io.github.motalim_ai.zajil.video.PlaylistEntry
import io.github.motalim_ai.zajil.video.PlaylistInfo
import io.github.motalim_ai.zajil.video.Sound
import io.github.motalim_ai.zajil.video.Subtitle
import io.github.motalim_ai.zajil.video.VideoChoice
import io.github.motalim_ai.zajil.video.ProblemNext
import io.github.motalim_ai.zajil.video.VideoInfo
import io.github.motalim_ai.zajil.video.VideoProblem
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The format sheet for a video link (A3): reading it, the choice, or why not. */
sealed interface VideoSheet {
    val url: String

    data class Reading(override val url: String) : VideoSheet

    data class Ready(override val url: String, val info: VideoInfo) : VideoSheet

    /** A video in a list ([listUrl]): this one only, or the list (0.3.0). */
    data class AskList(override val url: String, val listUrl: String) : VideoSheet

    /** A playlist or a channel's videos, listed (0.3.0). */
    data class Playlist(override val url: String, val info: PlaylistInfo) : VideoSheet

    /**
     * [message] is said to the user (never yt-dlp's own words); [signIn]:
     * signing in on the site, in Zajil's browser, may let it read.
     */
    data class Refused(override val url: String, val message: Int, val signIn: Boolean = false, val detail: String = "", val problem: VideoProblem? = null) : VideoSheet
}

/**
 * The desktop's choice of quality and sound, sized for a phone (the
 * approved design): the heights the page has, each with its size (the
 * highest up to 1080p chosen first, since a phone's screen rarely needs
 * more), «Sound only», and the video's own sound or a dubbed one by
 * language.
 */
@Composable
fun VideoSheetView(
    sheet: VideoSheet,
    onDownload: (url: String, info: VideoInfo, picked: Picked, choice: String, subtitle: Subtitle?) -> Unit,
    onDismiss: () -> Unit,
    onBrowse: ((url: String) -> Unit)? = null,
    onRead: (url: String) -> Unit = {},
    onRetry: (url: String) -> Unit = {},
    onPlaylist: (url: String, info: PlaylistInfo, entries: List<PlaylistEntry>, height: Int?, dub: String?, queue: Long) -> Unit = { _, _, _, _, _, _ -> },
) {
    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.video_quality)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (sheet) {
                is VideoSheet.Reading -> {
                    // 1.8.3: an elegant waiting sheet — platform mark,
                    // stage and seconds, a light moving bar, and a
                    // modest cancel (not a giant button). Closing does
                    // not kill the read: its page is cached, so
                    // reopening the link within minutes is instant.
                    var seconds by remember(sheet.url) { mutableIntStateOf(0) }
                    LaunchedEffect(sheet.url) {
                        while (true) {
                            delay(1000)
                            seconds++
                        }
                    }
                    val platform = io.github.motalim_ai.zajil.video.Social.platformOf(sheet.url)
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(72.dp).clip(RoundedCornerShape(24.dp))
                                .background(Z.colors.sel),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (platform != null) {
                                PlatformIcon(platform.iconKind(), size = 52.dp)
                            } else {
                                ZIcon(LineIcon.Video, Z.colors.accent, 34.dp)
                            }
                        }
                        ZText(
                            when (readStage(seconds.toLong())) {
                                0 -> stringResource(R.string.video_reading)
                                1 -> stringResource(R.string.video_reading_slow, seconds)
                                2 -> stringResource(R.string.video_reading_long, seconds)
                                else -> "لسة يقرأ — طولت أكثر من المعتاد، غالبًا الشبكة أو تحقق الموقع."
                            },
                            size = 16.5.sp, weight = FontWeight.SemiBold,
                            align = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        ZText(
                            listOfNotNull(
                                platform?.title,
                                sheet.url.toUri().host,
                                "$seconds ث",
                            ).joinToString(" · "),
                            size = 12.5.sp, color = Z.colors.muted, maxLines = 1,
                        )
                        androidx.compose.material3.LinearProgressIndicator(
                            Modifier.fillMaxWidth(0.72f).height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = Z.colors.accent,
                            trackColor = Z.colors.sunken,
                        )
                        if (readStage(seconds.toLong()) >= 2) {
                            ZText(
                                "بعض المواقع تتحقق قبل ما تعطي الجودات، والتحقق ياخذ وقته على الهاتف — التأخير هذا طبيعي أحيانًا ومو عطل.",
                                size = 13.sp, color = Z.colors.muted,
                                align = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (readStage(seconds.toLong()) >= 3) {
                                QuietButton(
                                    stringResource(R.string.video_retry),
                                    onClick = { onRetry(sheet.url) },
                                    modifier = Modifier.widthIn(min = 132.dp),
                                )
                            }
                            QuietButton(
                                "إلغاء",
                                onClick = onDismiss,
                                modifier = Modifier.widthIn(min = 132.dp),
                            )
                        }
                    }
                }
                is VideoSheet.Refused -> {
                    // Never a dead end (2026-12-24): sign in in the
                    // in-app browser, retry the read, or copy the details.
                    val context = LocalContext.current
                    // The explained problem (1.4): title, what happened,
                    // and the next step; raw detail only for copying.
                    val problem = sheet.problem
                    if (problem != null) {
                        ZText(stringResource(problem.title), size = 19.sp, weight = FontWeight.Bold)
                        ZText(stringResource(problem.message), size = 15.sp, color = Z.colors.muted)
                        when (problem.next) {
                            ProblemNext.SignIn, ProblemNext.OpenBrowser -> if (onBrowse != null) {
                                MainButton(
                                    stringResource(if (problem.next == ProblemNext.SignIn) R.string.problem_next_signin else R.string.problem_next_open),
                                    onClick = { onBrowse(sheet.url) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            ProblemNext.Retry -> MainButton(
                                stringResource(R.string.problem_next_retry),
                                onClick = { onRetry(sheet.url) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ProblemNext.OtherLink -> {}
                        }
                    } else {
                        ZText(
                            stringResource(if (sheet.signIn) R.string.video_sign_in_card else sheet.message),
                            size = 17.sp, weight = FontWeight.SemiBold,
                        )
                        if (sheet.signIn && onBrowse != null) {
                            MainButton(stringResource(R.string.video_open_in_browser), onClick = { onBrowse(sheet.url) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (problem?.next != ProblemNext.Retry) {
                        QuietButton(stringResource(R.string.video_retry), onClick = { onRetry(sheet.url) }, modifier = Modifier.fillMaxWidth())
                    }
                    if (sheet.detail.isNotBlank()) {
                        QuietButton(stringResource(R.string.copy_error), onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("error", sheet.detail))
                            Toast.makeText(context, R.string.error_copied, Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.fillMaxWidth())
                    }
                    QuietButton(stringResource(R.string.ok), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
                is VideoSheet.Ready -> Choice(sheet, onDownload, onDismiss)
                is VideoSheet.AskList -> AskListView(onVideo = { onRead(sheet.url) }, onList = { onRead(sheet.listUrl) })
                is VideoSheet.Playlist -> PlaylistView(
                    sheet.url,
                    sheet.info,
                    onDownload = { entries, height, dub, queue -> onPlaylist(sheet.url, sheet.info, entries, height, dub, queue) },
                    onOpen = onRead,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun Choice(
    sheet: VideoSheet.Ready,
    onDownload: (url: String, info: VideoInfo, picked: Picked, choice: String, subtitle: Subtitle?) -> Unit,
    @Suppress("UNUSED_PARAMETER") onDismiss: () -> Unit,
) {
    val c = Z.colors
    val info = sheet.info
    val units = sizeUnits()
    val prefs by LocalContext.current.downloads.prefs.prefs.collectAsStateWithLifecycle()
    val heights = remember(info) { VideoChoice.qualities(info) }
    val sounds = remember(info) { VideoChoice.sounds(info) }
    val imageOnlyEarly = remember(info) { VideoChoice.isImageOnly(info) }
    val soundOnly = remember(info) { !imageOnlyEarly && VideoChoice.hasSoundOnly(info) }
    // The highest quality at or under the one chosen in Settings.
    var height by remember(info) { mutableStateOf(heights.firstOrNull { it <= prefs.videoHeight } ?: heights.lastOrNull()) }
    var sound by remember(info) { mutableStateOf(sounds.firstOrNull()) }
    // No subtitle unless the user picks one (0.5.0).
    var subtitle by remember(info) { mutableStateOf<Subtitle?>(null) }
    val picked = sound?.let { VideoChoice.pick(info, height, it) }
    // «قص المقطع» (1.7): a start/end slider over the duration. Since
    // 1.8.2 only the clip's bytes download for a plain MP4/M4A; a
    // source that cannot be ranged (WebM, HLS/DASH) is put to the user
    // before anything starts, never a silent full download.
    val durationMs = info.duration?.let { (it * 1000).toLong() }
    val canClip = !imageOnlyEarly && durationMs != null && durationMs >= ClipRange.MIN_VIDEO_MS && !info.live
    var clipOpen by remember(info) { mutableStateOf(false) }
    var clipRange by remember(info) {
        mutableStateOf(0f..((durationMs ?: 0L) / 1000f).coerceAtLeast(1f))
    }
    var confirmFullClip by remember(info) { mutableStateOf(false) }
    val clip = if (clipOpen && canClip) {
        ClipRange((clipRange.start * 1000).toLong(), (clipRange.endInclusive * 1000).toLong())
            .clamped(durationMs)
    } else {
        null
    }

    Header(sheet)

    // A picture post says so (1.8.6): the user asked where the video
    // was when a picture downloaded under a sound-only label.
    val imageOnly = remember(info) { VideoChoice.isImageOnly(info) }
    if (imageOnly) {
        ZText(
            stringResource(R.string.video_image_only),
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.sunken)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            size = 13.5.sp, color = c.amber,
        )
    }

    // «فيديو / صوت فقط»: sound only is a choice of its own when the page has it.
    if (soundOnly && heights.isNotEmpty()) {
        Segmented(
            listOf(false to stringResource(R.string.kind_video), true to stringResource(R.string.video_sound_only)),
            height == null,
            onChoose = { audio -> height = if (audio) null else heights.firstOrNull { it <= prefs.videoHeight } ?: heights.lastOrNull() },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val choices: List<Int?> = if (height == null || heights.isEmpty()) listOf(null) else heights
        choices.forEachIndexed { i, h ->
            val row = sound?.let { VideoChoice.pick(info, h, it) }
            // With a clip chosen, each quality shows the saved clip's
            // estimated size, marked as an estimate.
            val size = if (clip != null) clip.estimateSize(row?.size, durationMs) else row?.size
            val sharpest = h != null && h == heights.firstOrNull() && heights.size > 1
            RiseIn(i) {
            ChoiceRow(
                label = if (imageOnly) stringResource(R.string.video_image_label) else if (h == null) "M4A" else qualityLabel(h),
                selected = height == h,
                onClick = { height = h },
                note = when {
                    sharpest -> stringResource(R.string.quality_sharpest)
                    h != null && h == heights.lastOrNull() && heights.size > 2 -> stringResource(R.string.quality_saves_data)
                    else -> null
                },
                noteColor = if (sharpest) c.blue else c.green,
                end = size?.let { (if (clip != null) "≈ " else "") + Units.size(it, units) } ?: "",
            )
            }
        }
    }

    if (!imageOnly && sounds.isNotEmpty()) SoundRow(sounds, sound) { sound = it }

    if (height != null && info.subtitles.isNotEmpty()) SubtitleRow(info.subtitles, subtitle) { subtitle = it }

    val clipDurationMs = durationMs?.takeIf { canClip }
    if (clipDurationMs != null) {
        if (!clipOpen) {
            QuietButton("قص المقطع", onClick = { clipOpen = true }, modifier = Modifier.fillMaxWidth())
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.sunken)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ZText("قص المقطع", size = 15.sp, weight = FontWeight.SemiBold)
                    ZText(
                        clip?.let { "المقطع ${ClipRange.clock(it.lengthMs)}" } ?: "حرّك المقبضين",
                        size = 13.5.sp, color = c.muted,
                    )
                }
                RangeSlider(
                    value = clipRange,
                    onValueChange = { if (it.endInclusive - it.start >= 1f) clipRange = it },
                    valueRange = 0f..(clipDurationMs / 1000f).coerceAtLeast(1f),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ZText("من ${ClipRange.clock((clipRange.start * 1000).toLong())}", size = 13.5.sp, color = c.muted)
                    ZText(
                        clip?.let { range ->
                            picked?.copy(clip = range)?.clipSize(durationMs)
                                ?.let { "حجم المقطع تقريبًا ${Units.size(it, units)}" }
                        } ?: "",
                        size = 13.5.sp, weight = FontWeight.SemiBold,
                    )
                    ZText("إلى ${ClipRange.clock((clipRange.endInclusive * 1000).toLong())}", size = 13.5.sp, color = c.muted)
                }
                ZText(
                    if (clipRangeSupported(picked)) {
                        "بينزّل المقطع بس تقريبًا، مو الفيديو كاملًا — البداية عند أقرب إطار مفتاحي، وفيه بيانات بسيطة زيادة لقراءة فهرس الملف."
                    } else {
                        "هذا المصدر ما ينقص قبل التحميل، فعند البدء بيطلع لك خيار: إلغاء، أو تحميل الفيديو كاملًا ثم قصّه على هاتفك."
                    },
                    size = 12.5.sp, color = c.faint,
                )
                QuietButton("إلغاء القص", onClick = { clipOpen = false }, modifier = Modifier.fillMaxWidth(), height = 48.dp, color = c.accent)
            }
        }
    }

    if (picked == null) ZText(stringResource(R.string.video_no_pair), size = 12.5.sp, color = c.red)

    val label = if (imageOnly) stringResource(R.string.video_image_label) else qualityLabel(height)
    val choice = listOfNotNull(
        label,
        sound?.takeIf { sounds.size > 1 }?.let { soundLabel(it) },
        subtitle?.let { stringResource(R.string.video_subtitles) + ": " + subtitleLabel(it) },
        clip?.let { "مقطع ${it.label()}" },
    ).joinToString(" · ")
    val clipSize = clip?.let { picked?.copy(clip = it)?.clipSize(durationMs) }
    MainButton(
        when {
            clip != null && clipSize != null -> "تحميل المقطع، ≈ ${Units.size(clipSize, units)}"
            clip != null -> "تحميل المقطع ${clip.label()}"
            else -> picked?.size?.let { stringResource(R.string.download_size, Units.size(it, units)) }
                ?: stringResource(R.string.download_choice, label)
        },
        onClick = {
            picked?.let { chosen ->
                if (clip != null && !clipRangeSupported(chosen)) {
                    // Asked before anything downloads (1.8.2): this
                    // source cannot be cut before the download.
                    confirmFullClip = true
                } else if (clip == null) {
                    onDownload(sheet.url, info, chosen, choice, if (height == null) null else subtitle)
                } else {
                    // The name and the link carry the clip, so the file
                    // says what it is and the duplicate check tells it
                    // from the whole video (and from another clip).
                    val titled = info.copy(
                        title = info.title.take(90).trimEnd() + " [مقطع ${clip.label()}]",
                    )
                    onDownload(
                        ClipLinks.marked(sheet.url, clip), titled, chosen.copy(clip = clip),
                        choice, if (height == null) null else subtitle,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = picked != null,
        icon = LineIcon.Download,
    )

    if (confirmFullClip && clip != null && picked != null) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(c.sunken)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ZText("ما ينقص قبل التحميل من هذا المصدر", size = 15.sp, weight = FontWeight.SemiBold)
            ZText(
                "صيغة هذا الفيديو ما تسمح بتنزيل المقطع وحده. إما تلغي، أو ينزّل الفيديو كاملًا" +
                    (picked.size?.let { " (${Units.size(it, units)})" } ?: "") +
                    " ثم ينقص على هاتفك ويُحذف الكامل. أو اختر جودة MP4 إن وجدت في القائمة وينزّل المقطع بس.",
                size = 13.sp, color = c.muted,
            )
            MainButton(
                "حمّل كاملًا ثم قص",
                onClick = {
                    confirmFullClip = false
                    val titled = info.copy(
                        title = info.title.take(90).trimEnd() + " [مقطع ${clip.label()}]",
                    )
                    onDownload(
                        ClipLinks.marked(sheet.url, clip), titled,
                        picked.copy(clip = clip, clipFull = true),
                        choice, if (height == null) null else subtitle,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                icon = LineIcon.Download,
            )
            QuietButton(
                "إلغاء",
                onClick = { confirmFullClip = false },
                modifier = Modifier.fillMaxWidth(), height = 48.dp, color = c.accent,
            )
        }
    }
}

/** Whether this choice's files can be clip-downloaded by range (1.8.2). */
private fun clipRangeSupported(picked: io.github.motalim_ai.zajil.video.Picked?): Boolean {
    val formats = listOfNotNull(picked?.video, picked?.audio)
    return formats.isNotEmpty() && formats.all { !it.hls && !it.dash && Mp4Clip.supportedExt(it.ext) }
}

/** The thumbnail with the length on it, the title, and where it is from. */
@Composable
private fun Header(sheet: VideoSheet.Ready) {
    val info = sheet.info
    val thumbnail by produceState<ImageBitmap?>(null, info.thumbnail) {
        value = info.thumbnail?.let { link ->
            withContext(Dispatchers.IO) {
                // A picture of at most 2 MB, from the page's own image server.
                runCatching { Https.bytes(link, 2 shl 20) }.getOrNull()
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    ?.asImageBitmap()
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(width = 116.dp, height = 66.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF6543E8), Color(0xFF9B7BFF)))),
            contentAlignment = Alignment.Center,
        ) {
            thumbnail?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            ZIcon(LineIcon.PlayFill, Color.White, 24.dp)
            info.duration?.let { seconds ->
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x8C000000))
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ZText(duration(seconds), size = 11.5.sp, color = Color.White)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ZText(
                info.title,
                size = 16.sp,
                weight = FontWeight.SemiBold,
                maxLines = 2,
                // An English title reads left to right, an Arabic one right to left.
                style = TextStyle(textDirection = TextDirection.Content, lineHeight = 22.sp),
            )
            ZText(
                listOfNotNull(sheet.url.toUri().host?.removePrefix("www.")?.removePrefix("m."), info.channel).joinToString(stringResource(R.string.list_sep)),
                size = 12.5.sp,
                color = Z.colors.faint,
                maxLines = 1,
            )
        }
    }
}

/** «الصوت»: the video's own sound, or a dubbed one from a sheet (a video may have dozens). */
@Composable
private fun SoundRow(sounds: List<Sound>, chosen: Sound?, onChoose: (Sound) -> Unit) {
    val c = Z.colors
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.sunken)
            .clickable(enabled = sounds.size > 1, role = Role.DropdownList) { open = true }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconCircle(LineIcon.AudioBars, c.surface, c.accent)
        Column(Modifier.weight(1f)) {
            ZText(stringResource(R.string.video_sound), size = 12.5.sp, color = c.faint)
            ZText(chosen?.let { soundLabel(it) }.orEmpty(), size = 14.5.sp, weight = FontWeight.Medium, maxLines = 1)
        }
        if (sounds.size > 1) ZIcon(LineIcon.ChevronDown, c.chevron, 20.dp)
    }
    if (open) {
        ChoiceSheet<Sound>(
            stringResource(R.string.video_sound),
            sounds.map { it to soundLabel(it) },
            chosen = chosen,
            onChoose = onChoose,
            onDismiss = { open = false },
        )
    }
}

/** «الترجمة»: none, or a language the page has (0.5.0), saved beside the video. */
@Composable
private fun SubtitleRow(subtitles: List<Subtitle>, chosen: Subtitle?, onChoose: (Subtitle?) -> Unit) {
    val c = Z.colors
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.sunken)
            .clickable(role = Role.DropdownList) { open = true }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconCircle(LineIcon.Subtitles, c.surface, c.accent)
        Column(Modifier.weight(1f)) {
            ZText(stringResource(R.string.video_subtitles), size = 12.5.sp, color = c.faint)
            ZText(chosen?.let { subtitleLabel(it) } ?: stringResource(R.string.video_subtitles_none), size = 14.5.sp, weight = FontWeight.Medium, maxLines = 1)
        }
        ZIcon(LineIcon.ChevronDown, c.chevron, 20.dp)
    }
    if (open) {
        ChoiceSheet(
            stringResource(R.string.video_subtitles),
            listOf<Pair<Subtitle?, String>>(null to stringResource(R.string.video_subtitles_none)) +
                subtitles.map { it to subtitleLabel(it) },
            chosen = chosen,
            onChoose = onChoose,
            onDismiss = { open = false },
        )
    }
}

/** A subtitle's language in the user's language; automatic ones say so. */
@Composable
private fun subtitleLabel(subtitle: Subtitle): String {
    val language = subtitle.name?.takeIf { it.isNotBlank() }
        ?: Locale.forLanguageTag(subtitle.lang).getDisplayLanguage(Locale.getDefault()).ifBlank { subtitle.lang }
    return if (subtitle.auto) stringResource(R.string.video_subtitles_auto, language) else language
}

/** «1080p», the page's one file, or «Sound only». */
@Composable
private fun qualityLabel(height: Int?): String = when (height) {
    null -> stringResource(R.string.video_sound_only)
    VideoChoice.WHOLE -> stringResource(R.string.quality_whole)
    else -> "${height}p"
}

/** «25:14», «1:02:09». */
internal fun duration(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) {
        "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s % 3600 / 60, s % 60)
    } else {
        "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
    }
}

/** The video's own sound first, then the dubbed ones, by language name in the user's language. */
@Composable
private fun soundLabel(sound: Sound): String {
    val language = sound.language?.let { tag ->
        Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault()).ifBlank { tag }
    }
    return when {
        sound.original && language != null -> stringResource(R.string.video_sound_original_in, language)
        sound.original -> stringResource(R.string.video_sound_original)
        else -> stringResource(R.string.video_sound_dubbed, language ?: "?")
    }
}
