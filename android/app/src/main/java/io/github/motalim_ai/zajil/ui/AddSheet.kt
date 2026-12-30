package io.github.motalim_ai.zajil.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads.FilePages
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.BrowserLink
import io.github.motalim_ai.zajil.downloads.FileNames
import io.github.motalim_ai.zajil.downloads.Links
import io.github.motalim_ai.zajil.downloads.LocalNetwork
import io.github.motalim_ai.zajil.downloads.Publisher
import io.github.motalim_ai.zajil.downloads.Queue
import io.github.motalim_ai.zajil.downloads.SaveCategory
import io.github.motalim_ai.zajil.engine.EngineException
import io.github.motalim_ai.zajil.engine.LinkInfo
import io.github.motalim_ai.zajil.video.VideoPages
import kotlinx.coroutines.delay

/** Where a link came from. */
enum class Source {
    Shared,

    /** Found on the clipboard when Zajil opened: the user did not hand it over. */
    Clipboard,

    Typed,

    /** The Quick Settings tile: the user asked for the copied link. */
    Tile,

    /** Found in Zajil's browser (A6): asked about with that page's cookies and address. */
    Browser,
}

/**
 * A link to ask about: shared by another app, found on the clipboard when
 * Zajil opened or asked for with the Quick Settings tile, or typed after
 * «New link» ([url] null until then). Nothing
 * downloads until the user taps «Start»; a shared text with no link has a
 * null [url] and says so.
 */
data class Offer(val url: String?, val source: Source, val link: BrowserLink? = null)

/** What the sheet knows of the file before it is downloaded. */
private sealed interface Found {
    data object Nothing : Found
    data object Looking : Found
    data class Info(val info: LinkInfo) : Found
    data class Failed(val message: Int) : Found
}

/**
 * The new download sheet (D5): the link, the file's name, which the user
 * may change, its size and kind, whether it resumes, where it goes and
 * when it starts. A shared or typed link is asked about at once (only the
 * first answer's headers); a link from the clipboard, which the user did
 * not hand over, is not, until they start it.
 */
@Composable
fun AddSheet(offer: Offer, onStart: (url: String, name: String?, start: StartWhen, queue: Long) -> Unit, onDismiss: () -> Unit, onOpenSite: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    if (offer.url == null && offer.source != Source.Typed) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.no_link_title)) },
            text = { Text(stringResource(R.string.no_link_text)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
            containerColor = Z.colors.surface,
        )
        return
    }
    val c = Z.colors
    val prefs by context.downloads.prefs.prefs.collectAsStateWithLifecycle()
    val queues by context.downloads.settings.queues.collectAsStateWithLifecycle()
    var link by remember { mutableStateOf(offer.url.orEmpty()) }
    // The link inside whatever was pasted/shared (1.8.3): text around it,
    // spaces or a missing scheme no longer leave every button dead.
    val url = remember(link) { extractLink(link) }
    var tried by remember { mutableStateOf(false) }
    val video = url != null && VideoPages.isVideoPage(url)
    val filePage = url?.let { FilePages.kindOf(it) }
    var found by remember { mutableStateOf<Found>(Found.Nothing) }
    var name by remember { mutableStateOf("") }
    var nameEdited by remember { mutableStateOf(false) }
    var queue by remember { mutableLongStateOf(Queue.MAIN) }
    var remoteZip by remember { mutableStateOf(false) }

    LaunchedEffect(url) {
        found = Found.Nothing
        if (!nameEdited) name = url?.let(::nameFromLink).orEmpty()
        if (url == null || video || filePage != null) return@LaunchedEffect
        // The clipboard was not handed over: nothing goes to its server yet
        // (the tile is the user asking for it).
        if (offer.source == Source.Clipboard) return@LaunchedEffect
        // Android lets Zajil on the local network only with the permission,
        // asked when the download starts.
        if (LocalNetwork.isLocal(url) && !LocalNetwork.isGranted(context)) return@LaunchedEffect
        if (offer.source == Source.Typed) delay(400)
        found = Found.Looking
        found = context.downloads.probe(url, offer.link).fold(
            onSuccess = { Found.Info(it) },
            onFailure = { e -> Found.Failed(if (e is EngineException.Probe) problemText(e.problem) else R.string.problem_other) },
        )
        val info = (found as? Found.Info)?.info
        if (info != null && !nameEdited) name = FileNames.withType(info.name, info.contentType)
    }

    val title = stringResource(R.string.new_download)
    // The name the user saw is the name the file gets: the server cannot
    // change it after this OK.
    val chosen = { name.trim().takeIf { it.isNotEmpty() && (nameEdited || found is Found.Info) } }
    // Every button answers (1.8.3): a bad link says so and the sheet
    // stays; a good one starts and the confirmation toast is the
    // activity's, once the download really exists.
    val badLink = {
        tried = true
        Toast.makeText(
            context,
            if (link.isBlank()) "الصق رابط التحميل أولًا" else "هذا ما يبدو رابطًا صحيحًا — الصق رابطًا يبدأ بـ http أو https",
            Toast.LENGTH_LONG,
        ).show()
    }
    val go = { start: StartWhen ->
        val target = url
        if (target == null) badLink() else onStart(target, chosen(), start, queue)
    }
    ZSheet(onDismiss = onDismiss, label = title) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SheetTitle(title) {
                when (offer.source) {
                    Source.Clipboard, Source.Tile -> Pill(stringResource(R.string.source_clipboard), c.sel, c.blue, icon = LineIcon.Clipboard, height = 32.dp, radius = 16.dp, size = 13.sp, weight = FontWeight.Medium)
                    Source.Shared -> Pill(stringResource(R.string.source_shared), c.sel, c.blue, icon = LineIcon.Share, height = 32.dp, radius = 16.dp, size = 13.sp, weight = FontWeight.Medium)
                    Source.Browser -> Pill(stringResource(R.string.source_browser), c.sel, c.blue, icon = LineIcon.Globe, height = 32.dp, radius = 16.dp, size = 13.sp, weight = FontWeight.Medium)
                    Source.Typed -> {}
                }
                SheetClose(onDismiss)
            }

            RiseIn(0) {
                LinkField(link, onLink = {
                    link = it
                    tried = false
                })
            }
            // What was understood of the field, said plainly (1.8.3):
            // the link found inside shared text, or why nothing starts.
            if (url != null && url != link.trim()) {
                Note("وجدنا الرابط داخل النص: ${url.toUri().host.orEmpty()}", c.greenBg, c.green, LineIcon.Check)
            } else if (url == null && link.isNotBlank() && (tried || offer.source != Source.Typed)) {
                Note(
                    "هذا ما يبدو رابط تحميل صحيحًا. الصق رابطًا كاملًا يبدأ بـ http أو https، أو نصًا فيه رابط.",
                    c.redBg, c.red, LineIcon.Info,
                )
            }
            // A copied/shared link says where it is from, and can be opened
            // in the browser instead of downloaded (1.5, the user's word).
            if (url != null && offer.source != Source.Typed) {
                val platform = io.github.motalim_ai.zajil.video.Social.platformOf(url)
                ZText(
                    if (platform != null) stringResource(R.string.social_detected, platform.title)
                    else stringResource(R.string.from_host, url.toUri().host.orEmpty()),
                    size = 13.sp, color = c.muted,
                )
            }

            if (url != null && video) {
                FileBox(Kind.Video, stringResource(R.string.video_link), null, editable = false, onName = {}) {
                    ZText(stringResource(R.string.video_link_hint, url.toUri().host.orEmpty()), size = 12.5.sp, color = c.faint)
                }
            } else if (url != null) {
                FileBox(Kind.ofName(name), stringResource(R.string.file_name), name, editable = true, onName = {
                    name = it
                    nameEdited = true
                }) {
                    ZText(
                        if (filePage != null) {
                            stringResource(
                                R.string.file_page_hint,
                                stringResource(if (filePage == FilePages.Kind.MediaFire) R.string.file_page_mediafire else R.string.file_page_mega),
                            )
                        } else {
                            infoLine(found, name, url)
                        },
                        size = 12.5.sp, color = c.faint, maxLines = 2,
                    )
                }
                RiseIn(1) { Chips(found, prefs.connections) }
                RiseIn(2) { SavedIn(name) }
                if (queues.size > 1) RiseIn(3) { QueuePick(queues, queue) { queue = it } }
            }

            val inQueue = queues.firstOrNull { it.id == queue } ?: queues.first()
            // Never silently disabled (1.8.3): a tap on a bad link
            // explains itself above instead of doing nothing, and
            // «لاحقًا» no longer closes the sheet on a bad link.
            if (video) {
                MainButton(
                    stringResource(R.string.choose_quality),
                    onClick = { go(StartWhen.Now) },
                    modifier = Modifier.fillMaxWidth(),
                    icon = LineIcon.Download,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton(
                        stringResource(R.string.start_download),
                        onClick = { go(StartWhen.Now) },
                        modifier = Modifier.weight(1.2f),
                        icon = LineIcon.Download,
                    )
                    QuietButton(
                        stringResource(R.string.add_to_queue, queueName(inQueue)),
                        onClick = { go(StartWhen.Queue) },
                        modifier = Modifier.weight(1f),
                        icon = LineIcon.Queue,
                    )
                }
                ZText(
                    stringResource(R.string.later),
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { go(StartWhen.Later) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    size = 14.5.sp,
                    weight = FontWeight.SemiBold,
                    color = c.muted,
                )
            }
            if (url != null && url.substringBefore('?').endsWith(".zip", ignoreCase = true)) {
                QuietButton(
                    "تصفح الأرشيف عن بعد",
                    onClick = { remoteZip = true },
                    modifier = Modifier.fillMaxWidth(),
                    icon = LineIcon.Folder,
                )
            }
            if (url != null && onOpenSite != null) {
                QuietButton(
                    stringResource(R.string.open_site),
                    onClick = { onOpenSite(url) },
                    modifier = Modifier.fillMaxWidth(),
                    icon = LineIcon.Globe,
                )
            }
        }
    }
    if (remoteZip && url != null) {
        RemoteZipSheet(url, (found as? Found.Info)?.info?.size?.toLong(), onDismiss = { remoteZip = false })
    }
}

/** The link, left to right in any language, with «لصق» and a clear button. */
@Composable
private fun LinkField(link: String, onLink: (String) -> Unit) {
    val context = LocalContext.current
    val c = Z.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp)).background(c.sunken).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZIcon(LineIcon.Link, c.muted, 22.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (link.isEmpty()) ZText(stringResource(R.string.link_hint), color = c.muted, size = 14.5.sp, style = TextStyle(textDirection = TextDirection.Ltr))
            BasicTextField(
                value = link,
                onValueChange = onLink,
                singleLine = true,
                // Links read left to right, in any language.
                textStyle = TextStyle(fontFamily = Plex, fontSize = 14.5.sp, color = c.ink, textDirection = TextDirection.Ltr),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = context.getString(R.string.link) },
            )
        }
        if (link.isNotEmpty()) {
            val clearLabel = "مسح الرابط"
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { onLink("") }
                    .semantics { contentDescription = clearLabel },
                contentAlignment = Alignment.Center,
            ) {
                ZIcon(LineIcon.Close, c.muted, 18.dp)
            }
        }
        // «لصق» always (1.8.3), not only on a typed sheet: the
        // open-time sheet is exactly where a wrong link gets replaced.
        ZText(
            stringResource(R.string.paste),
            Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) {
                val text = pasted(context)
                if (text.isNullOrBlank()) {
                    Toast.makeText(context, "الحافظة فارغة — انسخ رابطًا أولًا", Toast.LENGTH_SHORT).show()
                } else {
                    onLink(text)
                }
            }.padding(horizontal = 10.dp, vertical = 12.dp),
            size = 14.sp,
            weight = FontWeight.SemiBold,
            color = c.link,
        )
    }
}

@Composable
private fun FileBox(
    kind: Kind,
    label: String,
    name: String?,
    editable: Boolean,
    onName: (String) -> Unit,
    info: @Composable () -> Unit,
) {
    val c = Z.colors
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, c.line, shape)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconCircle(kind.icon, c.sel, c.blue, size = 48.dp, iconSize = 22.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (editable && name != null) {
                BasicTextField(
                    value = name,
                    onValueChange = onName,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = Plex,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink,
                    ),
                    // Shown as one unit, as in the lists; the name typed has no marks.
                    visualTransformation = IsolatedName,
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                )
            } else {
                ZText(label, size = 15.5.sp, weight = FontWeight.SemiBold)
            }
            info()
        }
    }
}

/** [FileNames.display] for a text field: the isolates are shown, never typed. */
private object IsolatedName : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val name = text.text
        val marks = FileNames.marks(name)
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                offset + marks.filter { it.first <= offset }.sumOf { it.second.length }

            override fun transformedToOriginal(offset: Int): Int {
                var inserted = 0
                for ((index, mark) in marks) {
                    val at = index + inserted
                    if (offset <= at) break
                    val within = minOf(mark.length, offset - at)
                    inserted += within
                    if (within < mark.length) break
                }
                return (offset - inserted).coerceIn(0, name.length)
            }
        }
        return TransformedText(AnnotatedString(FileNames.display(name)), mapping)
    }
}

/** «مستند PDF، 2.4 م.ب، من example.com». */
@Composable
private fun infoLine(found: Found, name: String, url: String): String {
    val host = url.toUri().host.orEmpty()
    val kind = stringResource(kindName(Kind.ofName(name)))
    val from = stringResource(R.string.from_host, host)
    val sep = stringResource(R.string.list_sep)
    return when (found) {
        Found.Looking -> stringResource(R.string.probing)
        is Found.Failed -> listOf(stringResource(found.message), from).joinToString(sep)
        is Found.Info -> listOfNotNull(
            kind,
            found.info.size?.let { Units.size(it.toLong(), sizeUnits()) } ?: stringResource(R.string.size_unknown),
            from,
        ).joinToString(sep)
        Found.Nothing -> listOf(stringResource(R.string.size_when_started), from).joinToString(sep)
    }
}

@Composable
private fun Chips(found: Found, connections: Int) {
    val c = Z.colors
    val info = (found as? Found.Info)?.info ?: return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (info.isPage) {
            Pill(stringResource(R.string.is_a_page), c.amberBg, c.amber)
        }
        if (info.resumable) {
            Pill(stringResource(R.string.resumes), c.greenBg, c.green, icon = LineIcon.Check)
            Pill(pluralStringResource(R.plurals.connections, connections, "$connections"), c.sel, c.blue)
        } else {
            Pill(stringResource(R.string.does_not_resume), c.amberBg, c.amber)
        }
    }
}

/** «يُحفظ في»: the chosen folder or Download/Zajil, and its type's folder there. */
@Composable
private fun SavedIn(name: String) {
    val c = Z.colors
    val context = LocalContext.current
    val prefs by context.downloads.prefs.prefs.collectAsStateWithLifecycle()
    val folder = listOfNotNull(
        prefs.saveTree?.let(Publisher::shownTree) ?: "Download/Nazzilha",
        SaveCategory.of(name).takeIf { prefs.folderPerType }?.let { Publisher.folderName(context, it) },
    ).joinToString("/")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconCircle(LineIcon.Folder, c.sunken, c.softInk)
        Column(Modifier.weight(1f)) {
            ZText(stringResource(R.string.saved_in), size = 12.5.sp, color = c.faint)
            // A path reads left to right, in any language.
            ZText(folder, size = 14.5.sp, weight = FontWeight.Medium, maxLines = 1, style = TextStyle(textDirection = TextDirection.Ltr))
        }
    }
}

/**
 * «طابور التنزيل»: which queue «أضف لطابور» puts it in. Only shown with
 * more than one queue; «نزّل الآن» never waits for it.
 */
@Composable
private fun QueuePick(queues: List<Queue>, queue: Long, onPick: (Long) -> Unit) {
    val c = Z.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ZText(stringResource(R.string.when_starts), size = 13.5.sp, weight = FontWeight.SemiBold, color = c.muted)
        Segmented(queues.map { it.id to queueName(it) }, queue, onChoose = onPick)
    }
}

/** An http(s) link with a host: the only kind the engine downloads. Pure, so it is unit-tested. */
fun isLink(text: String): Boolean {
    if (text.isEmpty() || text.any(Char::isWhitespace)) return false
    val scheme = text.substringBefore("://", "")
    if (!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) return false
    return hostOfLink(text) != null
}

/** The host of an http(s) link, or null: no port, no user, never empty or a bare dot. */
private fun hostOfLink(url: String): String? {
    val rest = url.substringAfter("://", "")
    if (rest.isEmpty()) return null
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = authority.substringAfterLast('@').substringBefore(':')
        .removePrefix("[").removeSuffix("]")
    return host.takeIf { it.isNotEmpty() && it != "." && !it.startsWith('.') && !it.endsWith('.') }
}

/** Sentence punctuation that is never the link's end. */
private const val LINK_TRAILING = ".,;:!?،؛؟)]}'\"»›"

/** Extensions that make «name.ext» a file name, not a site, when no scheme was pasted. */
private val FILE_EXTENSIONS = setOf(
    "zip", "rar", "7z", "tar", "gz", "mp4", "mkv", "webm", "mov", "mp3", "m4a", "aac",
    "ogg", "flac", "wav", "pdf", "apk", "exe", "dmg", "iso", "jpg", "jpeg", "png",
    "gif", "webp", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "srt",
)

/**
 * The download link inside whatever the user pasted or another app
 * shared (1.8.3), or null when there is none: Arabic text around it,
 * brackets and quotes, a scheme broken by spaces («https : //…»),
 * invisible marks copied with it, or no scheme at all
 * («www.example.com/file.zip», «example.com/file.zip»). A bare file
 * name («movie.mp4») is not a site and stays null, so the sheet can
 * say the link is wrong instead of silently refusing every button.
 */
fun extractLink(text: String): String? {
    // Invisible direction/zero-width marks ride along on copied links.
    val cleaned = text.filterNot { it in '​'..'‏' || it == '﻿' }
        .replace(Regex("""(?i)\b(https?)\s*:\s*/\s*/\s*"""), "$1://")
    Links.first(cleaned)?.takeIf(::isLink)?.let { return it }
    // No scheme: a dotted host, with www, a port or a path — or a plain
    // domain whose ending is not a file extension.
    val bare = Regex(
        """(?i)(?<![\w@.-])((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,})(?![a-z0-9])(?::(\d{1,5}))?((?:/[^\s<>"'«»]*)?(?:\?[^\s<>"'«»]*)?)?""",
    )
    for (match in bare.findAll(cleaned)) {
        // «ftp://example.com/…» is another scheme's link, not a bare host.
        if (cleaned.substring(0, match.range.first).endsWith("://")) continue
        val host = match.groupValues[1].lowercase()
        val port = match.groupValues[2]
        val path = match.groupValues[3].trimEnd { it in LINK_TRAILING }
        val tld = host.substringAfterLast('.')
        val looksLikeSite = host.startsWith("www.") || port.isNotEmpty() ||
            path.length > 1 || tld !in FILE_EXTENSIONS
        if (!looksLikeSite) continue
        val candidate = "https://" + host +
            (if (port.isNotEmpty()) ":$port" else "") + path
        if (isLink(candidate)) return candidate
    }
    return null
}

/** The link's last path part, before the engine is asked: never its query (AGENTS.md, section 10.3). */
private fun nameFromLink(url: String): String =
    url.toUri().lastPathSegment?.takeIf { it.isNotBlank() } ?: url.toUri().host.orEmpty()

/** The clipboard's text, read only when the user taps «Paste». */
private fun pasted(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java)
        ?.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
        ?.trim()