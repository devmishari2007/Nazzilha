package io.github.motalim_ai.zajil.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.update.Https
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A download's thumbnail (1.2): the page's picture for a video, a frame of
 * the finished file, the image itself, a song's cover, an APK's icon, or
 * its kind's icon with its extension. Built once in the background into
 * the app's cache, so the list never waits on it; a download from before
 * thumbnails existed gets one from its finished file when first shown.
 *
 * 1.8.3: pictures that were downloaded (and status pictures) showed only
 * an icon. The cache was keyed by id alone, a miss was believed for a
 * day, an image fetched through a video job was sent to the frame
 * grabber, and each source got exactly one decode attempt. Now the key
 * carries the source state ([ThumbLogic.cacheKey]), a miss is believed
 * only briefly ([ThumbLogic.missTtlMs]), the landed file's kind wins
 * ([Kind.of]), and every source is tried through several decoders
 * before giving up — the system's own thumbnail, a sampled decode with
 * its EXIF turn applied, and ImageDecoder for the newer formats.
 */
@Composable
fun DownloadThumb(download: Download, tint: androidx.compose.ui.graphics.Color, color: androidx.compose.ui.graphics.Color, size: Dp = 52.dp) {
    val context = LocalContext.current
    val kind = Kind.of(download)
    // Every field that can change the picture restarts the load, so a
    // download finishing, being published or renamed in place is not
    // left showing the icon (or picture) of its earlier state.
    val picture by produceState<ImageBitmap?>(
        Thumbs.peek(download, kind)?.asImageBitmap(),
        download.id, download.status, download.uri, download.file,
        download.shownName, download.thumbnail, kind,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { Thumbs.of(context, download, kind) }.getOrNull()?.asImageBitmap()
        }
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(tint),
        contentAlignment = Alignment.Center,
    ) {
        val shown = picture
        if (shown != null) {
            Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (kind == Kind.Video) {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x26000000)), contentAlignment = Alignment.Center) {
                    ZIcon(LineIcon.PlayFill, androidx.compose.ui.graphics.Color.White, size * 0.42f)
                }
            }
        } else {
            val ext = Kind.extensionOf(download.name).uppercase().take(4)
            if (kind == Kind.Archives || kind == Kind.Documents || kind == Kind.Other) {
                // The extension itself is the clearest picture for a file.
                if (ext.isNotBlank() && ext.length <= 4) {
                    ZText(ext, size = 11.sp, weight = FontWeight.Bold, color = color, maxLines = 1)
                } else {
                    ZIcon(kind.icon, color, size * 0.5f)
                }
            } else {
                ZIcon(kind.icon, color, size * 0.5f)
            }
        }
    }
}

object Thumbs {
    private const val EDGE = 256

    // Decoded thumbnails kept in memory (1.8.2): scrolling a long list
    // no longer re-decodes the same JPEG for every row that returns.
    // Keyed by source state, not id alone, so a changed source never
    // serves its predecessor's picture (1.8.3).
    private val memory = LruCache<String, Bitmap>(96)

    private fun keyOf(download: Download, kind: Kind): String = ThumbLogic.cacheKey(
        id = download.id,
        kind = kind,
        done = download.status == Status.Done,
        uri = download.uri,
        file = download.file,
        shownName = download.shownName,
        thumbnail = download.thumbnail,
        finalSize = download.total ?: download.done.takeIf { it > 0 },
    )

    /** The picture already in memory for this exact source state, if any. */
    fun peek(download: Download, kind: Kind): Bitmap? = memory.get(keyOf(download, kind))

    /** The cached thumbnail, building it now (call off the main thread). */
    fun of(context: Context, download: Download, kind: Kind): Bitmap? {
        val key = keyOf(download, kind)
        memory.get(key)?.let { return it }
        val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
        val cached = File(dir, "$key.jpg")
        if (cached.isFile && cached.length() > 0) {
            BitmapFactory.decodeFile(cached.path)?.let {
                memory.put(key, it)
                return it
            }
            // A torn cache file must not poison this key for good.
            runCatching { cached.delete() }
        }
        // A miss is remembered only as long as it can still be true:
        // briefly while the file arrives or its uri settles, never a
        // day, and a changed source is a new key with no miss at all.
        val miss = File(dir, "$key.none")
        val ttl = ThumbLogic.missTtlMs(
            done = download.status == Status.Done,
            hasLocalSource = download.uri != null ||
                download.file?.let { File(it).isFile } == true,
            hasRemoteThumb = download.thumbnail?.startsWith("https://") == true,
            thumbableKind = kind in setOf(Kind.Video, Kind.Music, Kind.Images, Kind.Programs),
        )
        if (miss.isFile && ThumbLogic.missBlocks(System.currentTimeMillis() - miss.lastModified(), ttl)) {
            return null
        }
        val built = build(context, download, kind)?.let { scaled(it, EDGE) }
        if (built == null) {
            if (ttl > 0) runCatching { miss.writeText("") } else runCatching { miss.delete() }
            return null
        }
        runCatching {
            FileOutputStream(cached).use { built.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            miss.delete()
            // This download's earlier states leave no litter behind.
            dir.listFiles()?.forEach { other ->
                val stale = other.name.startsWith("${download.id}-") ||
                    other.name == "${download.id}.jpg" || other.name == "${download.id}.none"
                if (stale && other != cached) other.delete()
            }
        }
        memory.put(key, built)
        return built
    }

    private fun build(context: Context, download: Download, kind: Kind): Bitmap? {
        val local = download.file?.let(::File)?.takeIf { it.isFile && it.length() > 0 }
        val uri = download.uri?.let { runCatching { it.toUri() }.getOrNull() }
        fun fromFile(): Bitmap? = when (kind) {
            Kind.Video, Kind.Music -> frameOrCover(context, local, uri, kind, EDGE)
            Kind.Images -> imageThumb(context, local, uri, EDGE)
            Kind.Programs -> apkIcon(context, local, uri)
            else -> null
        }
        fun fromPage(): Bitmap? = download.thumbnail
            ?.takeIf { it.startsWith("https://") }
            ?.let { link ->
                runCatching { Https.bytes(link, 2 shl 20) }.getOrNull()
                    ?.let { decodeSampledBytes(it, EDGE) }
            }
        // A finished file's own picture first (it is the real thing, and
        // needs no network); before it lands, the page's picture first.
        return if (ThumbLogic.preferLocalFirst(download.status == Status.Done)) {
            fromFile() ?: fromPage()
        } else {
            fromPage() ?: fromFile()
        }
    }

    /**
     * The image itself, sampled down so a huge photo stays cheap, with
     * its EXIF turn applied. Each source is tried in turn — the landed
     * file, then its uri — and each through the decoders that can read
     * it: the system's thumbnail for a uri, a sampled BitmapFactory
     * decode, then ImageDecoder (HEIF/AVIF/animated formats the older
     * decoder refuses). Shared with the WhatsApp status grid.
     */
    internal fun imageThumb(context: Context, local: File?, uri: Uri?, edge: Int): Bitmap? {
        if (local != null) {
            sampledFile(local, edge)?.let { return turned(it, exifOrientation(local, null, context)) }
            imageDecoder(context, local, null, edge)?.let { return it }
        }
        if (uri != null) {
            systemThumb(context, uri, edge)?.let { return it }
            sampledUri(context, uri, edge)?.let { return turned(it, exifOrientation(null, uri, context)) }
            imageDecoder(context, null, uri, edge)?.let { return it }
        }
        return null
    }

    /** The system's own thumbnail for a uri (API 29+): MediaStore and SAF providers both answer it. */
    internal fun systemThumb(context: Context, uri: Uri, edge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            context.contentResolver.loadThumbnail(uri, Size(edge, edge), null)
        }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }
    }

    private fun sampledFile(file: File, edge: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ThumbLogic.sampleSize(bounds.outWidth, bounds.outHeight, edge)
        }
        BitmapFactory.decodeFile(file.path, options)
    }.getOrNull()

    private fun sampledUri(context: Context, uri: Uri, edge: Int): Bitmap? {
        // One descriptor, rewound between the bounds pass and the decode:
        // a SAF stream cannot always be opened twice, and the old code
        // gave up when the second open came back empty.
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, bounds)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = ThumbLogic.sampleSize(bounds.outWidth, bounds.outHeight, edge)
                }
                val channel = java.io.FileInputStream(fd.fileDescriptor).channel
                if (channel.position() != 0L) channel.position(0)
                BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
            }
        }.getOrNull()?.let { return it }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            } ?: return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = ThumbLogic.sampleSize(bounds.outWidth, bounds.outHeight, edge)
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }.getOrNull()
    }

    private fun decodeSampledBytes(bytes: ByteArray, edge: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ThumbLogic.sampleSize(bounds.outWidth, bounds.outHeight, edge)
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }.getOrNull()

    /** ImageDecoder (API 28+): the formats BitmapFactory refuses, sized at decode time. */
    private fun imageDecoder(context: Context, local: File?, uri: Uri?, edge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        return runCatching {
            val source = when {
                local != null -> ImageDecoder.createSource(local)
                uri != null -> ImageDecoder.createSource(context.contentResolver, uri)
                else -> return null
            }
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val sample = ThumbLogic.sampleSize(info.size.width, info.size.height, edge)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
    }

    private fun exifOrientation(local: File?, uri: Uri?, context: Context): Int = runCatching {
        val exif = when {
            local != null -> ExifInterface(local.path)
            uri != null -> context.contentResolver.openInputStream(uri)
                ?.use { ExifInterface(it) } ?: return 1
            else -> return 1
        }
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(1)

    /** [bitmap] turned the way its EXIF orientation asks; itself when upright. */
    private fun turned(bitmap: Bitmap, orientation: Int): Bitmap {
        val (degrees, mirror) = ThumbLogic.exifTurn(orientation)
        if (degrees == 0 && !mirror) return bitmap
        return runCatching {
            val matrix = Matrix().apply {
                if (mirror) postScale(-1f, 1f)
                if (degrees != 0) postRotate(degrees.toFloat())
            }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    /**
     * A video frame past its black start, or a song's embedded cover.
     * Both sources are tried (a stale local file no longer hides a good
     * uri, or the reverse), the system's thumbnail answers first for a
     * uri, and several marks are tried before frame zero. Shared with
     * the WhatsApp status grid, whose videos only ever got frame zero.
     */
    internal fun frameOrCover(
        context: Context,
        local: File?,
        uri: Uri?,
        kind: Kind,
        edge: Int,
    ): Bitmap? {
        if (kind == Kind.Video && uri != null) {
            systemThumb(context, uri, edge)?.let { return it }
        }
        val sources: List<() -> Bitmap?> = listOfNotNull(
            local?.let { file -> { retrieve({ it.setDataSource(file.path) }, kind, edge) } },
            uri?.let { opened -> { retrieve({ it.setDataSource(context, opened) }, kind, edge) } },
        )
        for (source in sources) {
            runCatching { source() }.getOrNull()?.let { return it }
        }
        // A song with no embedded cover may still have the system's.
        if (kind == Kind.Music && uri != null) return systemThumb(context, uri, edge)
        return null
    }

    private fun retrieve(
        open: (MediaMetadataRetriever) -> Unit,
        kind: Kind,
        edge: Int,
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            open(retriever)
            retriever.embeddedPicture
                ?.let { decodeSampledBytes(it, edge) }
                ?: if (kind == Kind.Video) {
                    val durationMs = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0
                    // The scaled frame's size, aspect kept: asking for a
                    // square would stretch a portrait status sideways.
                    val videoW = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                    val videoH = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                    val rotation = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                    val (srcW, srcH) = if (rotation == 90 || rotation == 270) {
                        videoH to videoW
                    } else {
                        videoW to videoH
                    }
                    val longest = maxOf(srcW, srcH)
                    val dstW = if (longest > edge) (srcW * edge / longest).coerceAtLeast(1) else srcW
                    val dstH = if (longest > edge) (srcH * edge / longest).coerceAtLeast(1) else srcH
                    var frame: Bitmap? = null
                    for (atUs in ThumbLogic.frameTimesUs(durationMs)) {
                        // The exact frame first; the nearest keyframe
                        // (often the black one) only as its fallback.
                        frame = frameAt(retriever, atUs, MediaMetadataRetriever.OPTION_CLOSEST, dstW, dstH)
                            ?: frameAt(retriever, atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, dstW, dstH)
                        if (frame != null) break
                    }
                    frame
                } else {
                    null
                }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun frameAt(
        retriever: MediaMetadataRetriever,
        atUs: Long,
        option: Int,
        dstW: Int,
        dstH: Int,
    ): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 27 && dstW > 0 && dstH > 0) {
            retriever.getScaledFrameAtTime(atUs, option, dstW, dstH)
        } else {
            retriever.getFrameAtTime(atUs, option)
        }
    }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }

    /** An APK's own icon, from the file itself; nothing is installed. */
    private fun apkIcon(context: Context, local: File?, uri: Uri?): Bitmap? {
        if (local != null) apkIconAt(context, local.path)?.let { return it }
        if (uri == null) return null
        // The archive reader needs a path: the open descriptor's, kept
        // open while it reads — closing it first (the old code) left a
        // dangling /proc path and no icon for uri-only APKs.
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                apkIconAt(context, "/proc/self/fd/${fd.fd}")
            }
        }.getOrNull()
    }

    private fun apkIconAt(context: Context, path: String): Bitmap? {
        val info = runCatching {
            context.packageManager.getPackageArchiveInfo(path, 0)
        }.getOrNull() ?: return null
        val appInfo = info.applicationInfo ?: return null
        appInfo.sourceDir = path
        appInfo.publicSourceDir = path
        val icon = runCatching { appInfo.loadIcon(context.packageManager) }.getOrNull() ?: return null
        if (icon is BitmapDrawable) return icon.bitmap
        val bitmap = Bitmap.createBitmap(EDGE, EDGE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        icon.setBounds(0, 0, EDGE, EDGE)
        icon.draw(canvas)
        return bitmap
    }

    internal fun scaled(bitmap: Bitmap, edge: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= edge) return bitmap
        val scale = edge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }
}
