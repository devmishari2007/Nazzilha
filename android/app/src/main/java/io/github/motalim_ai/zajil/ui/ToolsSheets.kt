package io.github.motalim_ai.zajil.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads.AppPrefs
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Publisher
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.StatusSave
import io.github.motalim_ai.zajil.downloads.StatusSaveResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The WhatsApp status saver sheet, opened from Settings and the browser
 * home. The status folder is read only through the system folder picker
 * the user grants (no broad storage permission, nothing read behind
 * their back). The vault is its own full page now (VaultScreen.kt).
 */

// ---- WhatsApp statuses -------------------------------------------------

private const val TOOLS_PREFS = "tools"
private const val WA_TREE_OLD = "wa_status_tree"
private const val WA_TREE_OFFICIAL = "wa_status_tree_official"
private const val WA_TREE_BUSINESS = "wa_status_tree_business"

private data class StatusItem(
    val docId: String,
    val name: String,
    val mime: String?,
    val size: Long,
    val modified: Long,
    val uri: Uri,
    val variant: WaVariant,
) {
    val isVideo: Boolean
        // The folder's mime when it actually says image or video; a
        // generic mime (application/octet-stream, as SAF often reports)
        // says nothing, so the name decides — waIsVideo alone called
        // such a video a picture and its thumbnail never decoded (1.8.3).
        get() = when {
            mime?.startsWith("video/") == true -> true
            mime?.startsWith("image/") == true -> false
            else -> Kind.ofName(name) == Kind.Video
        }
}

/**
 * What discovery found for one copy under its own grant: its statuses,
 * whether its status folder exists at all (so the sheet can say «found
 * it, nothing saved yet» instead of a blank screen), whether the other
 * copy's folder was seen under the same grant — existence only, its
 * statuses are never listed before its own consent — and [readFailed]
 * when the grant itself can no longer be read.
 */
private data class WaDiscovery(
    val items: List<StatusItem> = emptyList(),
    val folderFound: Boolean = false,
    val otherDetected: Boolean = false,
    val readFailed: Boolean = false,
)

/**
 * «حالات واتساب» (1.7, reworked 1.8): the official app and WhatsApp
 * Business are two separate cards, each with its own consent through
 * the system picker (opened at that copy's folder under Android/media,
 * so nobody hunts for `.Statuses`), its own remembered grant, and its
 * own statuses — approving one copy never shows the other's.
 *
 * Two views, never stacked: the two cards, or one copy's statuses
 * alone filling the sheet. (1.7 put the cards, the explanations and a
 * 380dp grid in one unscrollable column, so the grid sat below the
 * screen: the count showed on the card and the statuses themselves
 * could not be reached.) Here the header and the save/share bar stay
 * put and the middle scrolls, so nothing is ever off-screen.
 *
 * [initialVariant] opens straight on that copy — the browser home's
 * «واتساب الرسمي» / «واتساب الأعمال» tiles land there; its back button
 * returns to the two cards.
 */
@Composable
internal fun WhatsAppStatusSheet(onDismiss: () -> Unit, initialVariant: WaVariant? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Z.colors
    val store = remember { context.getSharedPreferences(TOOLS_PREFS, Context.MODE_PRIVATE) }
    var trees by remember {
        mutableStateOf<Map<WaVariant, String?>>(run {
            var official = store.getString(WA_TREE_OFFICIAL, null)
            var business = store.getString(WA_TREE_BUSINESS, null)
            // The single grant from before the copies were separated
            // belongs to the copy its path names (the official card
            // when it names neither, e.g. media itself).
            val old = store.getString(WA_TREE_OLD, null)
            if (old != null && official == null && business == null) {
                if (waVariantHint(waGrantedSegments(old)) == WaVariant.Business) {
                    business = old
                    store.edit().putString(WA_TREE_BUSINESS, old).remove(WA_TREE_OLD).apply()
                } else {
                    official = old
                    store.edit().putString(WA_TREE_OFFICIAL, old).remove(WA_TREE_OLD).apply()
                }
            }
            mapOf(WaVariant.Official to official, WaVariant.Business to business)
        })
    }
    // Null: the two cards. A variant: that copy alone, filling the sheet.
    var opened by remember {
        mutableStateOf<WaVariant?>(initialVariant?.takeIf { it != WaVariant.Other })
    }
    var discoveries by remember { mutableStateOf<Map<WaVariant, WaDiscovery>>(emptyMap()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var saving by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var denied by remember { mutableStateOf<WaVariant?>(null) }
    var pending by remember { mutableStateOf<WaVariant?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    val saveFailed = stringResource(R.string.wa_save_failed)
    val sessionOnly = stringResource(R.string.wa_folder_session_only)
    val keptGrant = stringResource(R.string.wa_denied_kept)
    val openFailed = stringResource(R.string.wa_open_failed)
    val shareFailed = stringResource(R.string.wa_share_failed)
    val shareTitle = stringResource(R.string.wa_share_title)

    // One consent per copy, once: the picker opens at that copy's
    // folder under Android/media and the user grants the folder in
    // front of them. The read permission is kept per copy, so it is
    // never asked again unless the folder goes away. No broad storage
    // permission, nothing read outside the grant, and a wider grant
    // (media itself) still only ever shows this copy's statuses.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        val variant = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (picked == null) {
            // Backed out of the picker: say so and name the next step,
            // never leave a silent empty sheet.
            if (trees[variant] == null) denied = variant else note = keptGrant
            return@rememberLauncherForActivityResult
        }
        denied = null
        val kept = runCatching {
            context.contentResolver.takePersistableUriPermission(
                picked,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.isSuccess
        trees[variant]?.takeIf { it != picked.toString() }?.let { old ->
            // The other copy may hold the very same grant; only release
            // a permission nobody else is using.
            val otherVariant = if (variant == WaVariant.Official) WaVariant.Business else WaVariant.Official
            if (trees[otherVariant] != old) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(old),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
        }
        store.edit().putString(
            if (variant == WaVariant.Business) WA_TREE_BUSINESS else WA_TREE_OFFICIAL,
            picked.toString(),
        ).apply()
        selected = emptySet()
        note = if (kept) null else sessionOnly
        discoveries = discoveries - variant
        trees = trees + (variant to picked.toString())
        opened = variant
    }
    val chooseFolder = { variant: WaVariant ->
        pending = variant
        if (denied == variant) denied = null
        // Open the picker at this copy's folder; the user still grants
        // the folder themselves in the system picker.
        val initial = runCatching {
            DocumentsContract.buildTreeDocumentUri(
                "com.android.externalstorage.documents",
                "primary:${waInitialPath(variant, android.os.Build.VERSION.SDK_INT)}",
            )
        }.getOrNull()
        pickFolder.launch(initial)
    }

    LaunchedEffect(trees, reload) {
        for ((variant, tree) in trees) {
            if (tree == null) continue
            val found = withContext(Dispatchers.IO) {
                discoverStatuses(context, Uri.parse(tree), variant)
            }
            discoveries = discoveries + (variant to found)
            if (variant == opened) {
                selected = selected.intersect(found.items.map { it.docId }.toSet())
            }
        }
    }

    // «تشغيل» opens in Nazzilha's own player / image viewer (1.8.2),
    // never an external app: a synthetic finished download over the
    // status uri, exactly as the vault opens its files.
    fun openStatus(item: StatusItem) {
        val name = item.name.substringAfterLast('/').ifBlank { "status" }
        val named = if (name.contains('.')) name else {
            val ext = android.webkit.MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(waStatusMime(item.name, item.mime))
            if (ext != null) "$name.$ext" else name
        }
        ViewerBus.current.value = Download(
            id = -kotlin.math.abs(item.docId.hashCode().toLong()) - 7,
            url = "",
            status = Status.Done,
            uri = item.uri.toString(),
            shownName = named,
            total = item.size.takeIf { it > 0 },
            finishedAt = item.modified.takeIf { it > 0 },
        )
    }

    fun shareStatuses(items: List<StatusItem>) {
        if (items.isEmpty()) return
        val intent = if (items.size == 1) {
            val item = items.single()
            Intent(Intent.ACTION_SEND).apply {
                type = waStatusMime(item.name, item.mime)
                putExtra(Intent.EXTRA_STREAM, item.uri)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = waShareMime(items.map { waStatusMime(it.name, it.mime) })
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The clip carries the read grant for every uri in a multi-share.
        intent.clipData = ClipData.newUri(context.contentResolver, shareTitle, items.first().uri).apply {
            items.drop(1).forEach { addItem(ClipData.Item(it.uri)) }
        }
        val chooser = Intent.createChooser(intent, shareTitle)
        if (runCatching { context.startActivity(chooser) }.isFailure) note = shareFailed
    }

    fun saveStatuses(items: List<StatusItem>) {
        if (saving || items.isEmpty()) return
        saving = true
        scope.launch {
            val results = withContext(Dispatchers.IO) { items.map { saveStatus(context, it) } }
            saving = false
            val done = results.count { it == StatusSaveResult.Saved }
            val already = results.count { it == StatusSaveResult.AlreadySaved }
            note = when {
                already == items.size -> context.getString(R.string.wa_already_saved)
                done > 0 && already > 0 -> context.getString(R.string.wa_already_saved_some, done, already)
                done == items.size -> context.getString(R.string.wa_saved, done)
                done > 0 -> context.getString(R.string.wa_saved_some, done, items.size)
                else -> saveFailed
            }
            if (done + already > 0) selected = selected - items.map { it.docId }.toSet()
        }
    }

    // Back from one copy returns to the two cards, not out of the sheet.
    BackHandler(enabled = opened != null) {
        opened = null
        selected = emptySet()
    }

    val variant = opened
    val found = variant?.let { discoveries[it] }
    val items = found?.items.orEmpty()
    val chosenItems = items.filter { it.docId in selected }

    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.wa_title)) {
        // Bounded by the screen, so the scrolling middle can never push
        // the header or the action bar off it.
        val maxSheet = (LocalConfiguration.current.screenHeightDp * 0.84f).dp
        Column(Modifier.fillMaxWidth().heightIn(max = maxSheet)) {
            if (variant == null) {
                SheetTitle(stringResource(R.string.wa_title)) { SheetClose(onDismiss) }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                opened = null
                                selected = emptySet()
                            }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ZIcon(LineIcon.Back, c.accent, 20.dp)
                        ZText(
                            stringResource(R.string.wa_back_copies),
                            size = 14.sp, weight = FontWeight.SemiBold, color = c.accent, maxLines = 1,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        ZText(
                            stringResource(waVariantName(variant)),
                            size = 19.sp, weight = FontWeight.Bold, maxLines = 1,
                        )
                        if (trees[variant] != null && found != null && found.folderFound) {
                            ZText(
                                stringResource(R.string.wa_count, items.size),
                                size = 12.5.sp, color = c.muted, maxLines = 1,
                            )
                        }
                    }
                    if (trees[variant] != null) {
                        SoftButton(stringResource(R.string.tools_refresh), { reload += 1 })
                    }
                    SheetClose(onDismiss)
                }
            }

            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (variant == null) {
                    item {
                        // WhatsApp only keeps what was actually watched.
                        Note(stringResource(R.string.wa_watch_hint), c.sel, c.blue, LineIcon.Info)
                    }
                    item {
                        ZText(stringResource(R.string.wa_explain), size = 13.5.sp, color = c.muted)
                    }
                    items(listOf(WaVariant.Official, WaVariant.Business)) { copy ->
                        val other = if (copy == WaVariant.Official) WaVariant.Business else WaVariant.Official
                        WaVariantCard(
                            variant = copy,
                            granted = trees[copy] != null,
                            discovery = discoveries[copy],
                            detected = trees[copy] == null && discoveries[other]?.otherDetected == true,
                            onOpen = {
                                selected = emptySet()
                                opened = copy
                            },
                            onGrant = { chooseFolder(copy) },
                        )
                    }
                    denied?.let { copy ->
                        item {
                            Note(
                                stringResource(R.string.wa_denied, stringResource(waVariantName(copy))),
                                c.redBg, c.red, LineIcon.Info,
                            )
                        }
                    }
                    item { QuietNote(stringResource(R.string.wa_pick_copy_hint), LineIcon.Image) }
                    item { QuietNote(stringResource(R.string.wa_privacy), LineIcon.Lock) }
                } else {
                    item {
                        Note(stringResource(R.string.wa_watch_hint), c.sel, c.blue, LineIcon.Info)
                    }
                    val tree = trees[variant]
                    if (tree == null) {
                        // This copy alone, waiting for its own consent.
                        if (denied == variant) {
                            item {
                                Note(
                                    stringResource(R.string.wa_denied, stringResource(waVariantName(variant))),
                                    c.redBg, c.red, LineIcon.Info,
                                )
                            }
                        }
                        item {
                            ZText(stringResource(R.string.wa_explain), size = 13.5.sp, color = c.muted)
                        }
                        item {
                            ZText(
                                stringResource(
                                    if (waLegacyLayout(android.os.Build.VERSION.SDK_INT)) {
                                        R.string.wa_grant_steps_legacy
                                    } else {
                                        R.string.wa_grant_steps
                                    },
                                    waShownPath(variant, android.os.Build.VERSION.SDK_INT),
                                ),
                                size = 13.sp, color = c.muted,
                            )
                        }
                        item {
                            MainButton(
                                stringResource(R.string.wa_grant),
                                onClick = { chooseFolder(variant) },
                                modifier = Modifier.fillMaxWidth(),
                                icon = LineIcon.Folder,
                            )
                        }
                        item { QuietNote(stringResource(R.string.wa_privacy), LineIcon.Lock) }
                    } else {
                        item {
                            ZText(
                                Publisher.shownTree(tree),
                                size = 12.5.sp, color = c.muted, maxLines = 1,
                            )
                        }
                        when {
                            found == null -> {
                                item {
                                    ZText(stringResource(R.string.wa_searching), size = 13.5.sp, color = c.muted)
                                }
                                item { ThinBar(null) }
                            }
                            found.readFailed -> {
                                item {
                                    Note(stringResource(R.string.wa_folder_lost), c.redBg, c.red, LineIcon.Info)
                                }
                                item {
                                    MainButton(
                                        stringResource(R.string.wa_choose_folder),
                                        onClick = { chooseFolder(variant) },
                                        modifier = Modifier.fillMaxWidth(),
                                        icon = LineIcon.Folder,
                                    )
                                }
                            }
                            !found.folderFound -> {
                                item {
                                    EmptyState(
                                        LineIcon.Image,
                                        stringResource(R.string.wa_not_found),
                                        stringResource(R.string.wa_not_found_hint),
                                    )
                                }
                                item {
                                    MainButton(
                                        stringResource(R.string.wa_choose_folder),
                                        onClick = { chooseFolder(variant) },
                                        modifier = Modifier.fillMaxWidth(),
                                        icon = LineIcon.Folder,
                                    )
                                }
                            }
                            items.isEmpty() -> {
                                item {
                                    Note(
                                        stringResource(
                                            R.string.wa_found_empty,
                                            stringResource(waVariantName(variant)),
                                        ),
                                        c.sel, c.blue, LineIcon.Check,
                                    )
                                }
                                item {
                                    EmptyState(
                                        LineIcon.Image,
                                        stringResource(R.string.wa_empty),
                                        stringResource(R.string.wa_empty_hint),
                                    )
                                }
                                item {
                                    QuietButton(
                                        stringResource(R.string.tools_refresh),
                                        onClick = { reload += 1 },
                                        modifier = Modifier.fillMaxWidth(),
                                        height = 52.dp,
                                        icon = LineIcon.Reload,
                                    )
                                }
                            }
                            else -> {
                                item {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        ZText(
                                            stringResource(R.string.wa_pick_hint),
                                            Modifier.weight(1f),
                                            size = 13.sp, color = c.muted,
                                        )
                                        SoftButton(
                                            stringResource(
                                                if (selected.size == items.size) {
                                                    R.string.wa_clear_selection
                                                } else {
                                                    R.string.wa_select_all
                                                },
                                            ),
                                            {
                                                selected = if (selected.size == items.size) {
                                                    emptySet()
                                                } else {
                                                    items.map { it.docId }.toSet()
                                                }
                                            },
                                        )
                                    }
                                }
                                items(items.chunked(3)) { rowItems ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        rowItems.forEach { item ->
                                            Box(Modifier.weight(1f)) {
                                                StatusCell(
                                                    item = item,
                                                    chosen = item.docId in selected,
                                                    busy = saving,
                                                    onToggle = { selected = waToggleSelection(selected, item.docId) },
                                                    onOpen = { openStatus(item) },
                                                    onShare = { shareStatuses(listOf(item)) },
                                                    onSave = { saveStatuses(listOf(item)) },
                                                )
                                            }
                                        }
                                        repeat(3 - rowItems.size) { Box(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SoftButton(stringResource(R.string.wa_change_folder), { chooseFolder(variant) })
                            }
                        }
                        item { QuietNote(stringResource(R.string.wa_privacy), LineIcon.Lock) }
                    }
                }
            }

            note?.let {
                Box(Modifier.padding(top = 12.dp)) {
                    Note(it, c.greenBg, c.green, LineIcon.Check)
                }
            }

            // The selected handful's actions, always on screen under the
            // grid however far it is scrolled.
            if (variant != null && items.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MainButton(
                        if (saving) {
                            stringResource(R.string.wa_saving)
                        } else {
                            stringResource(R.string.wa_save_selected, selected.size)
                        },
                        onClick = { saveStatuses(chosenItems) },
                        modifier = Modifier.weight(1f),
                        enabled = selected.isNotEmpty() && !saving,
                        icon = LineIcon.Download,
                    )
                    QuietButton(
                        stringResource(R.string.wa_share_selected, selected.size),
                        onClick = { shareStatuses(chosenItems) },
                        modifier = Modifier.weight(1f),
                        height = 56.dp,
                        color = if (selected.isEmpty()) c.faint else c.ink,
                        icon = LineIcon.Share,
                    )
                }
            }
        }
    }
}

/** One copy's card: its tile, its consent state, and its way in. Tapping
 * the card opens that copy alone; granting is its own button. */
@Composable
private fun WaVariantCard(
    variant: WaVariant,
    granted: Boolean,
    discovery: WaDiscovery?,
    detected: Boolean,
    onOpen: () -> Unit,
    onGrant: () -> Unit,
) {
    val c = Z.colors
    val state = when {
        !granted && detected -> stringResource(R.string.wa_detected_waiting)
        !granted -> stringResource(R.string.wa_not_granted)
        discovery == null -> stringResource(R.string.wa_searching)
        discovery.readFailed -> stringResource(R.string.wa_folder_lost_short)
        !discovery.folderFound -> stringResource(R.string.wa_not_found_short)
        discovery.items.isEmpty() -> stringResource(R.string.wa_granted_empty)
        else -> stringResource(R.string.wa_granted_count, discovery.items.size)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.sunken)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlatformIcon(
                if (variant == WaVariant.Business) {
                    PlatformIconKind.WhatsAppBusiness
                } else {
                    PlatformIconKind.WhatsAppOfficial
                },
                size = 46.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ZText(
                    stringResource(waVariantName(variant)),
                    size = 16.sp,
                    weight = FontWeight.SemiBold,
                )
                ZText(state, size = 13.sp, color = c.muted, maxLines = 2)
            }
            if (granted && discovery != null && discovery.items.isNotEmpty()) {
                ZText(
                    "${discovery.items.size}",
                    Modifier.clip(RoundedCornerShape(10.dp)).background(c.surface)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    size = 14.sp,
                    weight = FontWeight.Bold,
                    color = c.accent,
                )
            }
            ZIcon(LineIcon.Chevron, c.muted, 20.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftButton(
                stringResource(if (granted) R.string.wa_show_statuses else R.string.wa_grant),
                if (granted) onOpen else onGrant,
            )
            if (granted) {
                SoftButton(stringResource(R.string.wa_change_folder), onGrant)
            }
        }
        if (!granted) {
            ZText(
                stringResource(
                    if (waLegacyLayout(android.os.Build.VERSION.SDK_INT)) {
                        R.string.wa_grant_steps_legacy
                    } else {
                        R.string.wa_grant_steps
                    },
                    waShownPath(variant, android.os.Build.VERSION.SDK_INT),
                ),
                size = 12.5.sp, color = c.muted,
            )
        }
    }
}

private fun waVariantName(variant: WaVariant): Int = when (variant) {
    WaVariant.Official -> R.string.wa_official
    WaVariant.Business -> R.string.wa_business
    WaVariant.Other -> R.string.wa_other
}

/** The granted folder's path segments below its volume («Android/media»). */
private fun waGrantedSegments(tree: String): List<String> {
    val id = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(tree))
    }.getOrNull() ?: return emptyList()
    return id.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
}

/**
 * One status in the grid: its picture (a video's first frame) ticked
 * when chosen, and under it its own open / share / download, so no
 * status needs selecting first to be shared or saved.
 */
@Composable
private fun StatusCell(
    item: StatusItem,
    chosen: Boolean,
    busy: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val c = Z.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StatusThumb(item, chosen, onToggle)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusAction(
                LineIcon.PlayFill, stringResource(R.string.wa_open_status), onOpen,
                Modifier.weight(1f),
            )
            StatusAction(
                LineIcon.Share, stringResource(R.string.wa_share_status), onShare,
                Modifier.weight(1f),
            )
            StatusAction(
                LineIcon.Download, stringResource(R.string.wa_download_status),
                if (busy) null else onSave, Modifier.weight(1f),
            )
        }
    }
}

/**
 * One written action under a status (1.8.2): icon and its word —
 * «تشغيل» / «مشاركة» / «حفظ» — never a bare icon the user must guess.
 */
@Composable
private fun StatusAction(icon: LineIcon, label: String, onClick: (() -> Unit)?, modifier: Modifier) {
    val c = Z.colors
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.sunken)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            ZIcon(icon, if (onClick != null) c.accent else c.faint, 17.dp)
            ZText(
                label, size = 11.sp, maxLines = 1,
                weight = FontWeight.SemiBold,
                color = if (onClick != null) c.ink else c.faint,
            )
        }
    }
}

/** One status's picture (a video's frame past its black start), ticked when chosen. */
@Composable
private fun StatusThumb(item: StatusItem, chosen: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val c = Z.colors
    // Keyed by uri, size and time: a status replaced in place reloads,
    // and one already decoded shows at once instead of flashing its icon.
    val picture by produceState<ImageBitmap?>(
        statusThumbCache.get(statusKeyOf(item))?.asImageBitmap(),
        item.uri, item.size, item.modified,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { statusThumb(context, item) }.getOrNull()?.asImageBitmap()
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(0.78f)
            .clip(RoundedCornerShape(14.dp))
            .background(c.sunken)
            .then(if (chosen) Modifier.border(3.dp, c.accent, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .semantics { contentDescription = item.name },
        contentAlignment = Alignment.Center,
    ) {
        val shown = picture
        if (shown != null) {
            Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            ZIcon(if (item.isVideo) LineIcon.Video else LineIcon.Image, c.muted, 28.dp)
        }
        if (item.isVideo) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) {
                ZIcon(LineIcon.PlayFill, Color.White, 14.dp)
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(if (chosen) c.accent else Color(0x66000000))
                .then(
                    if (chosen) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (chosen) ZIcon(LineIcon.Check, Color.White, 15.dp)
        }
    }
}

/** One entry of a granted folder, as SAF lists it. */
private data class DocEntry(
    val docId: String,
    val name: String,
    val mime: String?,
    val size: Long,
    val modified: Long,
    val isDir: Boolean,
)

/**
 * Finds [variant]'s statuses under its own granted [tree]: the known
 * folders for that copy alone are tried by name, so the user never
 * picks `.Statuses` themselves and the other copy's statuses are never
 * mixed in, however wide the grant. When the grant is some folder that
 * merely contains the known names — a renamed copy of media, say — its
 * first levels are scanned for those names only. The other copy is
 * recognised by its folder's existence under the same grant, and
 * nothing of it is listed before its own consent. Nothing outside the
 * grant is read, and a folder that is not there is simply absent.
 */
private fun discoverStatuses(context: Context, tree: Uri, variant: WaVariant): WaDiscovery {
    val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
        ?: return WaDiscovery(readFailed = true)
    val cache = mutableMapOf<String, List<DocEntry>?>()
    fun children(docId: String): List<DocEntry>? =
        cache.getOrPut(docId) { listChildren(context, tree, docId) }

    if (children(rootId) == null) return WaDiscovery(readFailed = true)

    // Descend [segments] by folder name from [from]; the folder's id, or
    // null when any step is missing.
    fun descend(from: String, segments: List<String>): String? {
        var at = from
        for (segment in segments) {
            val next = children(at)?.firstOrNull {
                it.isDir && it.name.equals(segment, ignoreCase = true)
            } ?: return null
            at = next.docId
        }
        return at
    }

    val granted = rootId.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
    // This copy's status folders (it can be reached by two known paths;
    // its files are merged and de-duplicated).
    val folders = mutableSetOf<String>()
    for (candidate in waCandidatesFor(granted, variant)) {
        descend(rootId, candidate.segments)?.let { folders += it }
    }
    if (folders.isEmpty()) {
        // The grant names no known path: look two levels down for the
        // known folder names alone, and try from each one found.
        val knownNames = setOf(
            "android", "media", "com.whatsapp", "com.whatsapp.w4b",
            "whatsapp", "whatsapp business", ".statuses",
        )
        var level = listOf(rootId to granted)
        repeat(2) {
            val nextLevel = mutableListOf<Pair<String, List<String>>>()
            for ((docId, path) in level) {
                for (child in children(docId).orEmpty()) {
                    if (!child.isDir || child.name.lowercase() !in knownNames) continue
                    val childPath = path + child.name
                    for (candidate in waCandidatesFor(childPath, variant)) {
                        descend(child.docId, candidate.segments)?.let { folders += it }
                    }
                    nextLevel += child.docId to childPath
                }
            }
            level = nextLevel
        }
    }

    // The other copy, recognised only: does its folder exist under this
    // grant? Its files are not listed until it is approved itself.
    val other = if (variant == WaVariant.Official) WaVariant.Business else WaVariant.Official
    val otherDetected = waCandidatesFor(granted, other)
        .filter { it.variant == other }
        .any { descend(rootId, it.segments) != null }

    if (folders.isEmpty()) return WaDiscovery(otherDetected = otherDetected)

    val seen = mutableSetOf<String>()
    val items = folders.flatMap { folderId ->
        children(folderId).orEmpty()
            .filter { !it.isDir && waIsStatusMedia(it.name, it.mime) }
            .map { entry ->
                StatusItem(
                    docId = entry.docId,
                    name = entry.name,
                    mime = entry.mime,
                    size = entry.size,
                    modified = entry.modified,
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.docId),
                    variant = variant,
                )
            }
    }.filter { seen.add(it.docId) }
        .let { waSortedStatuses(it, { item -> item.modified }, { item -> item.name }) }
        .take(300)
    return WaDiscovery(items = items, folderFound = true, otherDetected = otherDetected)
}

/** A granted folder's entries; null when it can no longer be read. */
private fun listChildren(context: Context, tree: Uri, docId: String): List<DocEntry>? {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )
    val found = mutableListOf<DocEntry>()
    val read = runCatching {
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = if (cursor.isNull(2)) null else cursor.getString(2)
                found += DocEntry(
                    docId = id,
                    name = name,
                    mime = mime,
                    size = if (cursor.isNull(3)) 0 else cursor.getLong(3),
                    modified = if (cursor.isNull(4)) 0 else cursor.getLong(4),
                    isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        } ?: return null
    }
    return if (read.isFailure) null else found
}

/**
 * Copies one status into its own «حالات واتساب» folder (1.8.4) — never
 * a type folder, so it never joins the downloads list — and never
 * twice: the same content already saved says so instead of copying.
 */
private suspend fun saveStatus(context: Context, item: StatusItem): StatusSaveResult {
    val stagingDir = File(context.cacheDir, "wa-status").apply { mkdirs() }
    var name = item.name.substringAfterLast('/').substringAfterLast('\\').trim()
        .ifEmpty { "status" }
    if (!name.contains('.')) {
        MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mime.orEmpty())
            ?.let { name = "$name.$it" }
    }
    val staging = File(stagingDir, name)
    val copied = runCatching {
        val input = context.contentResolver.openInputStream(item.uri) ?: return@runCatching false
        input.use { from -> staging.outputStream().use { to -> from.copyTo(to) } }
        staging.length() > 0
    }.getOrDefault(false)
    if (!copied) {
        staging.delete()
        return StatusSaveResult.Failed
    }
    val hash = StatusSave.sha256(staging)
    if (hash != null && StatusSave.alreadySaved(context, hash)) {
        staging.delete()
        return StatusSaveResult.AlreadySaved
    }
    val published = runCatching {
        Publisher.publish(
            context,
            staging,
            // Its own folder, not a type folder (1.8.4).
            AppPrefs(context).prefs.value.copy(folderPerType = false),
            folder = when (AppPrefs(context).prefs.value.appLanguage) {
                "en" -> "WhatsApp Statuses"
                "ar" -> "حالات واتساب"
                else -> context.getString(R.string.wa_saved_folder)
            },
        )
    }.getOrNull()
    if (published == null) {
        staging.delete()
        return StatusSaveResult.Failed
    }
    if (hash != null) StatusSave.remember(context, hash)
    return StatusSaveResult.Saved
}

// Decoded status pictures, and when each last failed (1.8.3): the grid
// used to re-decode every status on every scroll, and a picture that
// failed once — a grant not yet readable, a frame still black — was
// retried on every recomposition or never, depending on the path.
private val statusThumbCache = LruCache<String, Bitmap>(96)
private val statusThumbMisses = mutableMapOf<String, Long>()
private const val STATUS_MISS_TTL_MS = 60 * 1000L

private fun statusKeyOf(item: StatusItem): String =
    ThumbLogic.statusKey(item.uri.toString(), item.size, item.modified)

/**
 * A small picture of one status: the image itself, or a video's frame.
 * The same multi-decoder path as download thumbnails ([Thumbs]): the
 * system's thumbnail for the SAF uri, a sampled decode with its EXIF
 * turn, ImageDecoder for newer formats, and for video several frame
 * marks past the black first frame instead of frame zero alone.
 */
private fun statusThumb(context: Context, item: StatusItem): Bitmap? {
    val key = statusKeyOf(item)
    statusThumbCache.get(key)?.let { return it }
    val missedAt = synchronized(statusThumbMisses) { statusThumbMisses[key] }
    if (missedAt != null &&
        ThumbLogic.missBlocks(System.currentTimeMillis() - missedAt, STATUS_MISS_TTL_MS)
    ) {
        return null
    }
    val built = if (item.isVideo) {
        Thumbs.frameOrCover(context, null, item.uri, Kind.Video, 320)
    } else {
        Thumbs.imageThumb(context, null, item.uri, 320)
    }?.let { Thumbs.scaled(it, 320) }
    if (built == null) {
        synchronized(statusThumbMisses) {
            if (statusThumbMisses.size > 300) statusThumbMisses.clear()
            statusThumbMisses[key] = System.currentTimeMillis()
        }
        return null
    }
    synchronized(statusThumbMisses) { statusThumbMisses.remove(key) }
    statusThumbCache.put(key, built)
    return built
}
