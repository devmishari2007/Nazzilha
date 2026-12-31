package io.github.motalim_ai.zajil.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.FileNames
import io.github.motalim_ai.zajil.downloads.Publisher
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.Vault
import io.github.motalim_ai.zajil.downloads.ViewerKind
import io.github.motalim_ai.zajil.downloads.Viewers
import io.github.motalim_ai.zajil.engine.segmentParts
import io.github.motalim_ai.zajil.video.Social
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «معلومات وخيارات» (1.7): tapping a finished file in the downloads, the
 * activity or the videos section opens this sheet — everything about the
 * file and everything that can be done with it — instead of dropping
 * straight into the player. The player is entered from its «فتح
 * بالمشغّل» button (or an explicit play button on the card/row), so
 * moving a file to the vault, trimming, renaming or deleting never
 * means fighting the viewer first. The same sheet serves pictures and
 * audio, for one consistent tap everywhere. Its rows reuse the 1.5
 * details screen's facts and wording; the vault and the trim/9:16 sheet
 * are the real ones, not placeholders.
 */

/** What the file itself says: length and frame size, when it has them. */
private data class FileMeta(val durationMs: Long = 0, val width: Int = 0, val height: Int = 0)

@Composable
fun FileInfoSheet(download: Download, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val center = context.downloads
    val c = Z.colors
    val units = sizeUnits()
    val scope = rememberCoroutineScope()
    // The live record, so a rename shows at once; the passed one is the
    // fallback for the moment after a delete/vault dismisses the sheet.
    val list by center.list.collectAsStateWithLifecycle()
    val prefs by center.prefs.prefs.collectAsStateWithLifecycle()
    val current = list.firstOrNull { it.id == download.id } ?: download
    val kind = Viewers.of(current.name)
    val isVideo = kind == ViewerKind.Video
    // Opened mid-download (1.8.3): the sheet is the live information
    // page, not the finished file's options — nothing here may open,
    // move or delete a file that does not exist yet.
    val live = current.status != Status.Done
    val speeds by center.speeds.rates.collectAsStateWithLifecycle()
    val queues by center.settings.queues.collectAsStateWithLifecycle()
    var parts by remember { mutableStateOf<List<Float>>(emptyList()) }
    val stateFile = current.video?.streams?.firstOrNull { !it.finished }?.stateFile ?: current.stateFile
    LaunchedEffect(current.status, stateFile) {
        parts = emptyList()
        while (current.status == Status.Running && stateFile != null) {
            parts = withContext(Dispatchers.IO) { runCatching { segmentParts(stateFile) }.getOrDefault(emptyList()) }
            delay(1000)
        }
    }

    var note by remember { mutableStateOf<String?>(null) }
    var noteBad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var videoTools by remember { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }

    val meta by produceState(FileMeta(), current.id, current.uri) {
        value = withContext(Dispatchers.IO) { probeMeta(context, current) }
    }
    val picture by produceState<Bitmap?>(null, current.id, current.uri, current.thumbnail) {
        value = withContext(Dispatchers.IO) {
            runCatching { largeThumb(context, current) }.getOrNull()
        }
    }
    // The real folder/size from the saved file when Android will say;
    // otherwise the save place the details screen shows.
    val saved by produceState<Pair<String?, Long?>>(null to null, current.uri) {
        value = withContext(Dispatchers.IO) { savedPlace(context, current) }
    }

    val source = (current.page ?: current.url).takeIf { it.startsWith("http") }
    val folder = saved.first ?: listOfNotNull(
        prefs.saveTree?.let(Publisher::shownTree) ?: "Download/Nazzilha",
        current.folder,
    ).joinToString("/")
    val size = saved.second?.takeIf { it > 0 } ?: (current.total ?: current.done)

    fun say(text: String, bad: Boolean = false) {
        note = text
        noteBad = bad
    }

    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.info_title)) {
        SheetTitle(stringResource(R.string.info_title), Modifier.padding(bottom = 12.dp)) {
            SheetClose(onDismiss)
        }
        Column(
            Modifier.heightIn(max = 660.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // A big picture of the file itself; a kind icon when it has none.
            Box(
                Modifier.fillMaxWidth().height(if (live) 120.dp else 190.dp)
                    .clip(RoundedCornerShape(20.dp)).background(c.sunken),
                contentAlignment = Alignment.Center,
            ) {
                val shown = picture
                if (shown != null) {
                    Image(
                        shown.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    ZIcon(Kind.of(current).icon, c.accent, 54.dp)
                }
                if (meta.durationMs > 0) {
                    ZText(
                        hubDuration(meta.durationMs),
                        Modifier.align(Alignment.BottomStart).padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(androidx.compose.ui.graphics.Color(0xB3000000))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        size = 12.5.sp, weight = FontWeight.SemiBold,
                        color = androidx.compose.ui.graphics.Color.White, maxLines = 1,
                    )
                }
            }
            ZText(FileNames.display(current.name), size = 17.sp, weight = FontWeight.Bold, maxLines = 3)

            if (live) {
                LiveDownloadInfo(current, speeds[current.id] ?: 0, parts, prefs.connections)
                if (source != null) {
                    QuietButton(
                        stringResource(R.string.info_copy_source),
                        onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("link", source))
                            Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(), height = 52.dp, icon = LineIcon.Link,
                    )
                }
            } else {

            // Opening is the one prominent way in. The sheet closes
            // first (1.9.0): it used to stay over the playing video,
            // so the user had to close it by hand to see the player.
            // Back from the player lands on the list, not a stuck sheet.
            MainButton(
                stringResource(
                    when (kind) {
                        ViewerKind.Video -> R.string.info_open_player
                        ViewerKind.Audio -> R.string.info_open_audio
                        ViewerKind.Image -> R.string.info_open_image
                        else -> R.string.open
                    },
                ),
                onClick = { onDismiss(); openFile(context, current) },
                modifier = Modifier.fillMaxWidth(),
                icon = if (isVideo || kind == ViewerKind.Audio) LineIcon.PlayFill else LineIcon.File,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton(
                    stringResource(R.string.viewer_open_other),
                    onClick = { onDismiss(); openInOtherApp(context, current) },
                    modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.Globe,
                )
                QuietButton(
                    stringResource(R.string.share_file),
                    onClick = { shareFile(context, current) },
                    modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.Share,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton(
                    stringResource(R.string.vault_move),
                    onClick = {
                        if (busy) return@QuietButton
                        if (!Vault.isUnlocked()) {
                            say(context.getString(R.string.vault_open_first), bad = true)
                            showVault = true
                            return@QuietButton
                        }
                        busy = true
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) { Vault.moveIn(context, current) }
                            busy = false
                            if (moved) {
                                center.setVaulted(current.id, true)
                                Toast.makeText(context, R.string.info_vault_moved, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                say(context.getString(R.string.info_vault_failed), bad = true)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.Lock,
                )
                if (isVideo) {
                    QuietButton(
                        stringResource(R.string.info_trim),
                        onClick = { videoTools = true },
                        modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.Video,
                    )
                } else {
                    QuietButton(
                        stringResource(R.string.rename_file),
                        onClick = { renaming = true },
                        modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.File,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isVideo) {
                    QuietButton(
                        stringResource(R.string.rename_file),
                        onClick = { renaming = true },
                        modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.File,
                    )
                }
                if (source != null) {
                    QuietButton(
                        stringResource(R.string.info_copy_source),
                        onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("link", source))
                            Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f), height = 52.dp, icon = LineIcon.Link,
                    )
                }
            }
            QuietButton(
                stringResource(R.string.delete),
                onClick = { if (!busy) confirmDelete = true },
                modifier = Modifier.fillMaxWidth(), height = 52.dp,
                color = c.red, icon = LineIcon.Close,
            )
            }
            note?.let {
                Note(
                    it,
                    if (noteBad) c.redBg else c.greenBg,
                    if (noteBad) c.red else c.green,
                    LineIcon.Info,
                )
            }

            ZCard {
                InfoLine(LineIcon.File, stringResource(R.string.size_label), Units.size(size, units))
                if (meta.durationMs > 0) {
                    RowLine()
                    InfoLine(
                        LineIcon.Clock, stringResource(R.string.info_duration),
                        hubDuration(meta.durationMs),
                    )
                }
                RowLine()
                InfoLine(
                    LineIcon.Video, stringResource(R.string.detail_quality),
                    current.video?.choice ?: current.plan?.height?.let { "${it}p" } ?: kindChip(current),
                )
                if (meta.width > 0 && meta.height > 0) {
                    RowLine()
                    InfoLine(
                        LineIcon.Image, stringResource(R.string.info_resolution),
                        "${meta.width}×${meta.height}",
                    )
                }
                if (source != null) {
                    RowLine()
                    InfoLine(
                        LineIcon.Globe, stringResource(R.string.detail_platform),
                        Social.platformOf(source)?.title ?: hostOf(source),
                    )
                    RowLine()
                    InfoLine(LineIcon.Link, stringResource(R.string.source), hostOf(source))
                }
                RowLine()
                InfoLine(LineIcon.Folder, stringResource(R.string.save_place), folder)
                if (live) {
                    RowLine()
                    val queue = queues.firstOrNull { it.id == current.queue }
                    InfoLine(
                        LineIcon.Queues, stringResource(R.string.queue_label),
                        if (queue != null) queueName(queue) else "—",
                    )
                }
                current.addedAt?.let { added ->
                    RowLine()
                    InfoLine(
                        LineIcon.Clock, stringResource(R.string.time_added_label),
                        Times.clock(context, added),
                    )
                }
                current.finishedAt?.let { finished ->
                    RowLine()
                    InfoLine(
                        LineIcon.Check, stringResource(R.string.time_finished_label),
                        Times.clock(context, finished),
                    )
                }
            }
        }
    }

    if (videoTools) VideoToolsSheet(current, onDismiss = { videoTools = false })
    if (showVault) VaultScreen(onClose = { showVault = false })
    if (renaming) {
        var newName by remember(current.id) { mutableStateOf(current.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { ZText(stringResource(R.string.rename_file), size = 17.sp, weight = FontWeight.Bold) },
            text = {
                ZField(newName, { newName = it }, stringResource(R.string.file_name), Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = false
                    val clean = newName.trim().substringAfterLast('/').substringAfterLast('\\')
                    if (clean.isEmpty() || clean == current.name) return@TextButton
                    scope.launch {
                        val done = withContext(Dispatchers.IO) { renameSaved(context, current, clean) }
                        if (done) {
                            center.renamed(current.id, clean)
                            say(context.getString(R.string.info_renamed))
                        } else {
                            say(context.getString(R.string.info_rename_failed), bad = true)
                        }
                    }
                }) { ZText(stringResource(R.string.save_name)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = false }) { ZText(stringResource(R.string.cancel_sheet)) }
            },
            containerColor = c.surface,
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { ZText(stringResource(R.string.info_delete_title), size = 17.sp, weight = FontWeight.Bold) },
            text = { ZText(stringResource(R.string.info_delete_body, current.name), size = 14.sp, color = c.muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (busy) return@TextButton
                    busy = true
                    scope.launch {
                        val gone = withContext(Dispatchers.IO) { deleteSaved(context, current) }
                        busy = false
                        if (gone) {
                            center.remove(current.id)
                            Toast.makeText(context, R.string.info_deleted, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } else {
                            say(context.getString(R.string.info_delete_failed), bad = true)
                        }
                    }
                }) { ZText(stringResource(R.string.delete), color = c.red, weight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { ZText(stringResource(R.string.cancel_sheet)) }
            },
            containerColor = c.surface,
        )
    }
}

/** One fact row of the sheet, in the details screen's shape. */
@Composable
private fun InfoLine(icon: LineIcon, label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconCircle(icon, Z.colors.sunken, Z.colors.softInk, size = 36.dp)
        ZText(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium, maxLines = 1)
        ZText(
            value, Modifier.widthIn(max = 210.dp), size = 14.sp, color = Z.colors.muted,
            maxLines = 2, style = TextStyle(textDirection = TextDirection.Content),
        )
    }
}

/** Length and frame size from the file itself; zeros when it will not say. */
private fun probeMeta(context: Context, download: Download): FileMeta {
    val uri = download.uri?.toUri() ?: return FileMeta()
    return when (Viewers.of(download.name)) {
        ViewerKind.Video, ViewerKind.Audio -> {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0
                var width = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                var height = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) {
                    val swap = width; width = height; height = swap
                }
                FileMeta(duration, width, height)
            } catch (_: Exception) {
                FileMeta()
            } finally {
                runCatching { retriever.release() }
            }
        }
        ViewerKind.Image -> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
            }
            FileMeta(0, bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0))
        }
        else -> FileMeta()
    }
}

/** A picture big enough for the sheet: a video frame, the image, or the cached thumb. */
private fun largeThumb(context: Context, download: Download): Bitmap? {
    val uri = download.uri?.toUri()
    val built = when (Viewers.of(download.name)) {
        ViewerKind.Video -> uri?.let {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, it)
                retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        ViewerKind.Image -> uri?.let {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(it)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 960 || bounds.outHeight / sample > 960) sample *= 2
            context.contentResolver.openInputStream(it)?.use { input ->
                BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }
        else -> null
    }
    // The page's picture / a song's cover / an APK's icon, already cached.
    return built ?: Thumbs.of(context, download, Kind.of(download))
}

/** The saved file's real folder and size, when its URI will say. */
private fun savedPlace(context: Context, download: Download): Pair<String?, Long?> {
    val uri = download.uri?.toUri() ?: return null to null
    if (uri.scheme == "file") {
        val file = File(uri.path ?: return null to null)
        return file.parent to file.length().takeIf { it > 0 }
    }
    var folder: String? = null
    var size: Long? = null
    runCatching {
        val columns = arrayOf(OpenableColumns.SIZE, MediaStore.MediaColumns.RELATIVE_PATH)
        context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                if (!cursor.isNull(0)) size = cursor.getLong(0)
                if (!cursor.isNull(1)) folder = cursor.getString(1)?.trimEnd('/')
            }
        }
    }
    if (folder == null && DocumentsContract.isDocumentUri(context, uri)) {
        // A file in the folder the user chose: its document id is its path.
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        folder = id?.substringAfter(':', "")?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }
    }
    return folder to size
}

/** Renames the saved file itself: a document, a MediaStore row, or a plain file. */
private fun renameSaved(context: Context, download: Download, clean: String): Boolean {
    val uri = download.uri?.toUri() ?: return false
    if (uri.scheme == "file") {
        val from = File(uri.path ?: return false)
        return from.isFile && from.renameTo(File(from.parentFile, clean))
    }
    val renamed = runCatching {
        DocumentsContract.isDocumentUri(context, uri) &&
            DocumentsContract.renameDocument(context.contentResolver, uri, clean) != null
    }.getOrDefault(false)
    if (renamed) return true
    // A MediaStore row (the usual Download/Nazzilha save) renames by update.
    return runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, clean)
        }
        context.contentResolver.update(uri, values, null, null) > 0
    }.getOrDefault(false)
}

/** Deletes the saved file itself; the caller drops the list record after. */
private fun deleteSaved(context: Context, download: Download): Boolean {
    val uri = download.uri?.toUri()
    if (uri == null) {
        return download.file?.let { File(it).delete() } ?: false
    }
    if (uri.scheme == "file") return File(uri.path ?: return false).delete()
    val gone = runCatching { context.contentResolver.delete(uri, null, null) > 0 }
        .getOrDefault(false)
    if (gone) return true
    return runCatching {
        DocumentsContract.isDocumentUri(context, uri) &&
            DocumentsContract.deleteDocument(context.contentResolver, uri)
    }.getOrDefault(false)
}
