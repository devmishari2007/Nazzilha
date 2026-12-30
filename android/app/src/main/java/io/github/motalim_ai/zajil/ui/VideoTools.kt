package io.github.motalim_ai.zajil.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Publisher
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Trim / convert-to-9:16 tools for a completed video (1.6).
 *
 * Two honest paths, both on-device with the platform codecs:
 * - Trim only: a remux (samples copied as they are, no re-encoding), so it
 *   is fast and keeps the quality; the start snaps to the nearest keyframe.
 * - 9:16: the video is decoded frame by frame, composed on a Canvas
 *   (fill / blurred background / black bars, optional watermark text) and
 *   re-encoded to H.264; the original audio is copied across untouched.
 *   That is roughly real-time or slower, so it suits short clips. HDR
 *   colours may look washed out, and a source the phone cannot decode
 *   (some HEVC/AV1 profiles) fails with a clear message instead of a
 *   broken file.
 *
 * The result is saved to Movies/Nazzilha through MediaStore (on Android
 * 8/9 it falls back to the downloads publisher). Work runs in
 * [VideoToolJob], so closing the sheet does not stop it.
 */

internal enum class FrameStyle { Fill, Blur, Black }

internal data class ToolOptions(
    val startMs: Long,
    val endMs: Long,
    val trimOnly: Boolean,
    val style: FrameStyle,
    val outWidth: Int,
    val watermark: String,
)

private class ToolCancelled : Exception()
private class ToolUnsupported : Exception()

/** The one running trim/conversion, if any; survives the sheet closing. */
internal object VideoToolJob {
    var running by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var downloadId by mutableStateOf<Long?>(null)
        private set

    /** String resource of the last outcome, shown when the sheet reopens. */
    var lastMessageRes by mutableIntStateOf(0)
        private set

    @Volatile
    private var cancelled = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun cancel() {
        cancelled = true
    }

    fun start(context: Context, download: Download, options: ToolOptions) {
        if (running) return
        val app = context.applicationContext
        val uri = download.uri?.toUri() ?: return
        running = true
        progress = 0f
        downloadId = download.id
        lastMessageRes = 0
        cancelled = false
        scope.launch {
            val message = try {
                val out = runTool(app, download, uri, options) { fraction ->
                    progress = fraction.coerceIn(0f, 1f)
                }
                if (out == null) R.string.tools_failed else R.string.tools_done
            } catch (_: ToolCancelled) {
                0
            } catch (_: ToolUnsupported) {
                R.string.tools_unsupported
            } catch (_: Exception) {
                R.string.tools_failed
            }
            if (message == R.string.tools_done) progress = 1f
            running = false
            lastMessageRes = message
            if (message != 0) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private suspend fun runTool(
        context: Context,
        download: Download,
        uri: Uri,
        options: ToolOptions,
        onProgress: (Float) -> Unit,
    ): Uri? {
        val startUs = options.startMs * 1000
        val endUs = options.endMs * 1000
        val check = { if (cancelled) throw ToolCancelled() }
        val extension = if (options.trimOnly) trimExtension(context, uri) else "mp4"
        val suffix = context.getString(
            if (options.trimOnly) R.string.tools_suffix_trim else R.string.tools_suffix_916,
        )
        val base = download.name.substringBeforeLast('.')
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .ifBlank { "video" }
        val displayName = "${base}_$suffix.$extension"
        val outFile = File(context.cacheDir, "tool_out_${download.id}.$extension")
        outFile.delete()
        try {
            if (options.trimOnly) {
                trimRemux(context, uri, outFile, startUs, endUs, onProgress, check)
            } else {
                convert916(context, uri, outFile, startUs, endUs, options, onProgress, check)
            }
            check()
            onProgress(0.98f)
            return publishVideo(context, outFile, displayName, extension)
        } finally {
            outFile.delete()
        }
    }
}

/** Saves [file] into Movies/Nazzilha; null when it could not be saved. */
private suspend fun publishVideo(context: Context, file: File, displayName: String, extension: String): Uri? {
    if (!file.isFile || file.length() == 0L) return null
    val mime = if (extension == "webm") "video/webm" else "video/mp4"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Nazzilha")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) }
            .getOrNull() ?: return null
        return runCatching {
            val stream = resolver.openOutputStream(uri) ?: error("no stream")
            stream.use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                null, null,
            )
            uri
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }
    // Android 8/9: the public Movies folder by path, else the downloads
    // publisher (Download/Nazzilha) so the result is never lost.
    val movies = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
        "Nazzilha",
    )
    val byPath = runCatching {
        if (!movies.isDirectory && !movies.mkdirs()) error("no folder")
        val target = generateSequence(0) { it + 1 }
            .map { n ->
                if (n == 0) File(movies, displayName)
                else File(movies, displayName.substringBeforeLast('.') + " ($n)." + extension)
            }
            .first { !it.exists() }
        file.copyTo(target)
        android.media.MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime), null)
        Uri.fromFile(target)
    }.getOrNull()
    if (byPath != null) return byPath
    val named = File(context.cacheDir, displayName)
    runCatching { file.copyTo(named, overwrite = true) }
    return Publisher.publish(context, named, context.downloads.prefs.prefs.value)?.uri
}

private fun fmtTool(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private fun probeDurationMs(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        runCatching {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
    } finally {
        runCatching { retriever.release() }
    }
}

private fun frameAt(context: Context, uri: Uri, atMs: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        runCatching {
            retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return@runCatching null
            if (frame.width > 360) {
                val scaled = Bitmap.createScaledBitmap(frame, 360, frame.height * 360 / frame.width, true)
                if (scaled !== frame) frame.recycle()
                scaled
            } else {
                frame
            }
        }.getOrNull()
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * The trim/convert sheet for a completed [download]. Link it from a menu
 * or the video viewer; closing it while work runs does not stop the work.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoToolsSheet(download: Download, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Z.colors
    val uri = remember(download.id) { download.uri?.toUri() }
    var durationMs by remember(download.id) { mutableLongStateOf(0L) }
    var loaded by remember(download.id) { mutableStateOf(false) }
    var range by remember(download.id) { mutableStateOf(0f..1f) }
    var trimOnly by remember(download.id) { mutableStateOf(false) }
    var style by remember(download.id) { mutableStateOf(FrameStyle.Blur) }
    var outWidth by remember(download.id) { mutableIntStateOf(720) }
    var watermark by remember(download.id) { mutableStateOf("") }
    var preview by remember(download.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(download.id) {
        if (uri != null) {
            durationMs = withContext(Dispatchers.IO) { probeDurationMs(context, uri) }
            range = 0f..(durationMs / 1000f).coerceAtLeast(0.6f)
        }
        loaded = true
    }
    LaunchedEffect(range.start, loaded) {
        if (loaded && uri != null) {
            delay(250)
            preview = withContext(Dispatchers.IO) {
                frameAt(context, uri, (range.start * 1000).toLong())
            }
        }
    }

    val jobRunning = VideoToolJob.running
    val jobMine = VideoToolJob.downloadId == download.id

    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.tools_title)) {
        SheetTitle(stringResource(R.string.tools_title), Modifier.padding(bottom = 12.dp)) {
            SheetClose(onDismiss)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ZText(download.name, size = 14.sp, color = c.muted, maxLines = 1)
            if (!loaded) {
                ZText("…", color = c.muted)
            } else if (uri == null || durationMs <= 0L) {
                ZText(stringResource(R.string.tools_failed), color = c.red)
            } else {
                // 9:16 preview of the frame at the range start.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.height(300.dp).aspectRatio(9f / 16f)
                            .clip(RoundedCornerShape(16.dp)).background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        preview?.let { bmp ->
                            when {
                                trimOnly -> Image(
                                    bmp.asImageBitmap(), contentDescription = null,
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                                )
                                style == FrameStyle.Fill -> Image(
                                    bmp.asImageBitmap(), contentDescription = null,
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                )
                                style == FrameStyle.Blur -> {
                                    Image(
                                        bmp.asImageBitmap(), contentDescription = null,
                                        modifier = Modifier.fillMaxSize()
                                            .then(
                                                if (Build.VERSION.SDK_INT >= 31) {
                                                    Modifier.blur(28.dp)
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        contentScale = ContentScale.Crop,
                                    )
                                    Box(Modifier.fillMaxSize().background(Color(0x33000000)))
                                    Image(
                                        bmp.asImageBitmap(), contentDescription = null,
                                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                                    )
                                }
                                else -> Image(
                                    bmp.asImageBitmap(), contentDescription = null,
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                                )
                            }
                        }
                        if (!trimOnly && watermark.isNotBlank()) {
                            ZText(
                                watermark,
                                Modifier.align(Alignment.BottomCenter)
                                    .clip(RoundedCornerShape(8.dp)).background(Color(0x66000000))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                color = Color.White, size = 14.sp, weight = FontWeight.SemiBold, maxLines = 1,
                            )
                        }
                    }
                }

                RangeSlider(
                    value = range,
                    onValueChange = { if (it.endInclusive - it.start >= 0.5f) range = it },
                    valueRange = 0f..(durationMs / 1000f).coerceAtLeast(0.6f),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ZText(
                        stringResource(R.string.tools_start) + " " + fmtTool((range.start * 1000).toLong()),
                        size = 13.5.sp, color = c.muted,
                    )
                    ZText(
                        stringResource(
                            R.string.tools_clip_length,
                            fmtTool(((range.endInclusive - range.start) * 1000).toLong()),
                        ),
                        size = 13.5.sp, weight = FontWeight.SemiBold,
                    )
                    ZText(
                        stringResource(R.string.tools_end) + " " + fmtTool((range.endInclusive * 1000).toLong()),
                        size = 13.5.sp, color = c.muted,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ZSwitch(trimOnly, { trimOnly = it })
                    Column(Modifier.weight(1f)) {
                        ZText(stringResource(R.string.tools_trim_only), size = 15.sp, weight = FontWeight.Medium)
                        ZText(stringResource(R.string.tools_trim_only_hint), size = 12.5.sp, color = c.faint)
                    }
                }

                if (!trimOnly) {
                    Segmented(
                        options = listOf(
                            FrameStyle.Fill to stringResource(R.string.tools_style_fill),
                            FrameStyle.Blur to stringResource(R.string.tools_style_blur),
                            FrameStyle.Black to stringResource(R.string.tools_style_black),
                        ),
                        chosen = style,
                        onChoose = { style = it },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ZText(stringResource(R.string.tools_quality), size = 14.sp, color = c.muted)
                        Segmented(
                            options = listOf(720 to "720×1280", 1080 to "1080×1920"),
                            chosen = outWidth,
                            onChoose = { outWidth = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    ZText(stringResource(R.string.tools_watermark), size = 13.sp, color = c.muted)
                    ZField(
                        value = watermark,
                        onValue = { watermark = it.take(60) },
                        hint = stringResource(R.string.tools_watermark_hint),
                    )
                    QuietNote(stringResource(R.string.tools_slow_note), LineIcon.Clock)
                }

                if (jobRunning && !jobMine) {
                    Note(stringResource(R.string.tools_running_other), c.sunken, c.muted, LineIcon.Clock)
                }
                if (jobRunning && jobMine) {
                    ThinBar(VideoToolJob.progress)
                    ZText(
                        stringResource(R.string.tools_progress, (VideoToolJob.progress * 100).toInt()),
                        size = 14.sp, weight = FontWeight.SemiBold,
                    )
                    QuietButton(
                        stringResource(R.string.tools_cancel),
                        onClick = { VideoToolJob.cancel() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    MainButton(
                        stringResource(R.string.tools_start_btn),
                        onClick = {
                            VideoToolJob.start(
                                context,
                                download,
                                ToolOptions(
                                    startMs = (range.start * 1000).toLong(),
                                    endMs = (range.endInclusive * 1000).toLong(),
                                    trimOnly = trimOnly,
                                    style = style,
                                    outWidth = outWidth,
                                    watermark = watermark.trim(),
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !jobRunning,
                    )
                    if (jobMine && VideoToolJob.lastMessageRes != 0) {
                        ZText(
                            stringResource(VideoToolJob.lastMessageRes),
                            size = 14.sp,
                            color = if (VideoToolJob.lastMessageRes == R.string.tools_done) c.green else c.red,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Engine: trim by remux, 9:16 by decode -> Canvas -> encode + audio copy.
// ---------------------------------------------------------------------------

private class ToolFailed : Exception()

private class Tracks(
    val video: Int,
    val audio: Int,
    val videoFormat: MediaFormat?,
    val audioFormat: MediaFormat?,
)

private fun pickTracks(extractor: MediaExtractor): Tracks {
    var video = -1
    var audio = -1
    var videoFormat: MediaFormat? = null
    var audioFormat: MediaFormat? = null
    for (i in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(i)
        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("video/") && video < 0) {
            video = i
            videoFormat = format
        } else if (mime.startsWith("audio/") && audio < 0) {
            audio = i
            audioFormat = format
        }
    }
    return Tracks(video, audio, videoFormat, audioFormat)
}

private fun mimeOf(format: MediaFormat?): String = format?.getString(MediaFormat.KEY_MIME).orEmpty()

private fun isWebm(tracks: Tracks): Boolean =
    mimeOf(tracks.videoFormat) in setOf("video/x-vnd.on2.vp8", "video/x-vnd.on2.vp9") ||
        mimeOf(tracks.audioFormat) == "audio/vorbis"

/** The container a trim of this file should land in. */
private fun trimExtension(context: Context, uri: Uri): String {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(context, uri, null)
        if (isWebm(pickTracks(extractor))) "webm" else "mp4"
    } catch (_: Exception) {
        "mp4"
    } finally {
        runCatching { extractor.release() }
    }
}

private fun maxInputSize(format: MediaFormat?, fallback: Int): Int =
    if (format != null && format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
        format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(fallback)
    } else {
        fallback
    }

/**
 * Trim by copying samples: fast, same quality, start at the nearest
 * keyframe at or before [startUs] (that is what a remux can honestly do).
 */
private fun trimRemux(
    context: Context,
    uri: Uri,
    outFile: File,
    startUs: Long,
    endUs: Long,
    onProgress: (Float) -> Unit,
    check: () -> Unit,
) {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    try {
        extractor.setDataSource(context, uri, null)
        val tracks = pickTracks(extractor)
        if (tracks.video < 0 && tracks.audio < 0) throw ToolUnsupported()
        muxer = MediaMuxer(
            outFile.path,
            if (isWebm(tracks)) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        val muxIndex = HashMap<Int, Int>()
        if (tracks.video >= 0) {
            extractor.selectTrack(tracks.video)
            muxIndex[tracks.video] = muxer.addTrack(tracks.videoFormat!!)
            val rotation = tracks.videoFormat
                .takeIf { it.containsKey(MediaFormat.KEY_ROTATION) }
                ?.getInteger(MediaFormat.KEY_ROTATION)
            if (rotation != null && rotation in setOf(0, 90, 180, 270)) {
                runCatching { muxer.setOrientationHint(rotation) }
            }
        }
        if (tracks.audio >= 0) {
            extractor.selectTrack(tracks.audio)
            muxIndex[tracks.audio] = muxer.addTrack(tracks.audioFormat!!)
        }
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        muxer.start()
        var buffer = ByteBuffer.allocate(
            maxOf(maxInputSize(tracks.videoFormat, 1 shl 20), maxInputSize(tracks.audioFormat, 1 shl 18)),
        )
        val info = MediaCodec.BufferInfo()
        val lastPts = HashMap<Int, Long>()
        var baseUs = -1L
        var written = 0
        while (true) {
            check()
            val track = extractor.sampleTrackIndex
            if (track < 0) break
            val time = extractor.sampleTime
            if (time < 0 || time > endUs) break
            if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                throw ToolUnsupported()
            }
            if (baseUs < 0) baseUs = time
            val size = extractor.sampleSize
            if (size > buffer.capacity()) buffer = ByteBuffer.allocate(size.toInt())
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read < 0) break
            info.offset = 0
            info.size = read
            var pts = (time - baseUs).coerceAtLeast(0)
            val previous = lastPts[track] ?: -1L
            if (pts <= previous) pts = previous + 1
            lastPts[track] = pts
            info.presentationTimeUs = pts
            info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                MediaCodec.BUFFER_FLAG_KEY_FRAME
            } else {
                0
            }
            muxer.writeSampleData(muxIndex.getValue(track), buffer, info)
            written++
            if (endUs > startUs) {
                onProgress(((time - startUs).toFloat() / (endUs - startUs)).coerceIn(0f, 0.97f))
            }
            if (!extractor.advance()) break
        }
        if (written == 0) throw ToolFailed()
        muxer.stop()
    } catch (e: ToolCancelled) {
        throw e
    } catch (e: ToolUnsupported) {
        throw e
    } catch (e: Exception) {
        throw ToolFailed()
    } finally {
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
    }
}

/** Audio the MP4 muxer can carry next to the re-encoded video. */
private val MUXABLE_AUDIO = setOf(
    "audio/mp4a-latm", "audio/aac", "audio/amr-wb", "audio/amr-nb",
    "audio/opus", "audio/mpeg",
)

private fun convert916(
    context: Context,
    uri: Uri,
    outFile: File,
    startUs: Long,
    endUs: Long,
    options: ToolOptions,
    onProgress: (Float) -> Unit,
    check: () -> Unit,
) {
    // Fail before the long re-encode if the audio could not be muxed in.
    val probe = MediaExtractor()
    try {
        probe.setDataSource(context, uri, null)
        val tracks = pickTracks(probe)
        if (tracks.video < 0) throw ToolUnsupported()
        if (tracks.audio >= 0 && mimeOf(tracks.audioFormat) !in MUXABLE_AUDIO) {
            throw ToolUnsupported()
        }
    } catch (e: ToolUnsupported) {
        throw e
    } catch (e: Exception) {
        throw ToolUnsupported()
    } finally {
        runCatching { probe.release() }
    }
    val outWidth = options.outWidth
    val outHeight = outWidth * 16 / 9
    val temp = File(outFile.parentFile, "tool_video_${System.nanoTime()}.mp4")
    try {
        transcodeVideo(context, uri, temp, startUs, endUs, outWidth, outHeight, options, onProgress, check)
        check()
        mergeAudio(context, uri, temp, outFile, startUs, endUs, onProgress, check)
    } finally {
        temp.delete()
    }
}

/** One sample stream being merged into a muxer, in timestamp order. */
private class SampleCursor(
    private val extractor: MediaExtractor,
    private val muxTrack: Int,
    private val shiftUs: Long,
    private val minUs: Long,
    private val maxUs: Long,
    bufferSize: Int,
) {
    private var buffer: ByteBuffer = ByteBuffer.allocate(bufferSize)
    private val info = MediaCodec.BufferInfo()
    private var lastWritten = -1L
    var ptsUs: Long = Long.MAX_VALUE
        private set

    /** Reads the next sample in range; false when the stream is done. */
    fun advance(): Boolean {
        while (true) {
            val time = extractor.sampleTime
            if (time < 0 || time > maxUs) {
                ptsUs = Long.MAX_VALUE
                return false
            }
            if (time < minUs) {
                if (!extractor.advance()) {
                    ptsUs = Long.MAX_VALUE
                    return false
                }
                continue
            }
            val size = extractor.sampleSize
            if (size > buffer.capacity()) buffer = ByteBuffer.allocate(size.toInt())
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read < 0) {
                ptsUs = Long.MAX_VALUE
                return false
            }
            var pts = (time - shiftUs).coerceAtLeast(0)
            if (pts <= lastWritten) pts = lastWritten + 1
            ptsUs = pts
            info.offset = 0
            info.size = read
            info.presentationTimeUs = pts
            info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                MediaCodec.BUFFER_FLAG_KEY_FRAME
            } else {
                0
            }
            extractor.advance()
            return true
        }
    }

    fun writeTo(muxer: MediaMuxer) {
        muxer.writeSampleData(muxTrack, buffer, info)
        lastWritten = ptsUs
    }
}

/** Joins the re-encoded video with the original audio, trimmed alike. */
private fun mergeAudio(
    context: Context,
    uri: Uri,
    tempVideo: File,
    outFile: File,
    startUs: Long,
    endUs: Long,
    onProgress: (Float) -> Unit,
    check: () -> Unit,
) {
    val audioExtractor = MediaExtractor()
    val videoExtractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    try {
        audioExtractor.setDataSource(context, uri, null)
        val audioTracks = pickTracks(audioExtractor)
        if (audioTracks.audio < 0) {
            tempVideo.copyTo(outFile, overwrite = true)
            onProgress(0.97f)
            return
        }
        videoExtractor.setDataSource(tempVideo.path)
        val videoTracks = pickTracks(videoExtractor)
        if (videoTracks.video < 0) throw ToolFailed()
        muxer = MediaMuxer(outFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        videoExtractor.selectTrack(videoTracks.video)
        val videoMux = muxer.addTrack(videoTracks.videoFormat!!)
        audioExtractor.selectTrack(audioTracks.audio)
        val audioMux = try {
            muxer.addTrack(audioTracks.audioFormat!!)
        } catch (_: Exception) {
            throw ToolUnsupported()
        }
        audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        muxer.start()
        // Audio may begin a frame before the cut; keep up to 100 ms of it
        // so the first word is not clipped.
        val video = SampleCursor(
            videoExtractor, videoMux, 0, 0, Long.MAX_VALUE,
            maxInputSize(videoTracks.videoFormat, 1 shl 20),
        )
        val audio = SampleCursor(
            audioExtractor, audioMux, startUs, startUs - 100_000, endUs,
            maxInputSize(audioTracks.audioFormat, 1 shl 18),
        )
        var hasVideo = video.advance()
        var hasAudio = audio.advance()
        while (hasVideo || hasAudio) {
            check()
            if (hasVideo && (!hasAudio || video.ptsUs <= audio.ptsUs)) {
                video.writeTo(muxer)
                hasVideo = video.advance()
            } else {
                audio.writeTo(muxer)
                if (endUs > startUs) {
                    val fraction = (audio.ptsUs.toFloat() / (endUs - startUs)).coerceIn(0f, 1f)
                    onProgress(0.90f + 0.07f * fraction)
                }
                hasAudio = audio.advance()
            }
        }
        muxer.stop()
    } catch (e: ToolCancelled) {
        throw e
    } catch (e: ToolUnsupported) {
        throw e
    } catch (e: Exception) {
        throw ToolFailed()
    } finally {
        runCatching { muxer?.release() }
        runCatching { audioExtractor.release() }
        runCatching { videoExtractor.release() }
    }
}

/**
 * Decodes the chosen range, composes each frame at [outWidth]x[outHeight]
 * and re-encodes it to H.264 in [temp]. Frames before the start are
 * decoded (the decoder needs them) but dropped, so the cut is exact.
 */
private fun transcodeVideo(
    context: Context,
    uri: Uri,
    temp: File,
    startUs: Long,
    endUs: Long,
    outWidth: Int,
    outHeight: Int,
    options: ToolOptions,
    onProgress: (Float) -> Unit,
    check: () -> Unit,
) {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    var encoder: MediaCodec? = null
    var muxer: MediaMuxer? = null
    try {
        extractor.setDataSource(context, uri, null)
        val tracks = pickTracks(extractor)
        if (tracks.video < 0) throw ToolUnsupported()
        val format = tracks.videoFormat!!
        val mime = mimeOf(format)
        val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            format.getInteger(MediaFormat.KEY_ROTATION)
        } else {
            0
        }
        extractor.selectTrack(tracks.video)
        decoder = try {
            MediaCodec.createDecoderByType(mime)
        } catch (_: Exception) {
            throw ToolUnsupported()
        }
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
        } catch (_: Exception) {
            throw ToolUnsupported()
        }
        encoder = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        } catch (_: Exception) {
            throw ToolUnsupported()
        }
        val (colorFormat, planar) = chooseColorFormat(encoder)
        val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, outWidth * outHeight * 4)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        try {
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
        } catch (_: Exception) {
            throw ToolUnsupported()
        }
        muxer = MediaMuxer(temp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val composer = FrameComposer(outWidth, outHeight, options.style, options.watermark, rotation)
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        var muxStarted = false
        var muxTrack = -1
        var frames = 0
        var lastQueuedPts = -1L
        var encoderDone = false
        val decInfo = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()

        fun drainEncoder(waitForEos: Boolean) {
            while (!encoderDone) {
                check()
                val index = encoder!!.dequeueOutputBuffer(encInfo, if (waitForEos) 10_000 else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!waitForEos) return
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxStarted) {
                            muxTrack = muxer!!.addTrack(encoder!!.outputFormat)
                            muxer!!.start()
                            muxStarted = true
                        }
                    }
                    index >= 0 -> {
                        val buffer = encoder!!.getOutputBuffer(index)
                        if (buffer != null && encInfo.size > 0 && muxStarted) {
                            buffer.position(encInfo.offset)
                            buffer.limit(encInfo.offset + encInfo.size)
                            muxer!!.writeSampleData(muxTrack, buffer, encInfo)
                        }
                        val eos = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder!!.releaseOutputBuffer(index, false)
                        if (eos) encoderDone = true
                    }
                }
            }
        }

        fun queueFrame(bitmap: Bitmap, ptsUs: Long) {
            var pts = ptsUs
            if (pts <= lastQueuedPts) pts = lastQueuedPts + 1000
            lastQueuedPts = pts
            while (true) {
                check()
                drainEncoder(false)
                val index = encoder!!.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val buffer = encoder!!.getInputBuffer(index) ?: throw ToolFailed()
                    buffer.clear()
                    if (buffer.capacity() < outWidth * outHeight * 3 / 2) throw ToolFailed()
                    composer.writeYuv(bitmap, buffer, planar)
                    encoder!!.queueInputBuffer(index, 0, outWidth * outHeight * 3 / 2, pts, 0)
                    frames++
                    return
                }
            }
        }

        fun queueEos() {
            while (true) {
                check()
                drainEncoder(false)
                val index = encoder!!.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    encoder!!.queueInputBuffer(
                        index, 0, 0, lastQueuedPts + 1000,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    )
                    return
                }
            }
        }

        var inputDone = false
        var decoderDone = false
        while (!decoderDone) {
            check()
            if (!inputDone) {
                val index = decoder!!.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val time = extractor.sampleTime
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) {
                        throw ToolUnsupported()
                    }
                    val buffer = decoder!!.getInputBuffer(index)
                    val read = if (buffer != null && time in 0..endUs) {
                        extractor.readSampleData(buffer, 0)
                    } else {
                        -1
                    }
                    if (read < 0) {
                        decoder!!.queueInputBuffer(
                            index, 0, 0, endUs,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputDone = true
                    } else {
                        decoder!!.queueInputBuffer(index, 0, read, time, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = decoder!!.dequeueOutputBuffer(decInfo, 10_000)
            if (outIndex >= 0) {
                if (decInfo.size > 0 && decInfo.presentationTimeUs in startUs..endUs) {
                    val image = try {
                        decoder!!.getOutputImage(outIndex)
                    } catch (_: Exception) {
                        throw ToolUnsupported()
                    }
                    if (image != null) {
                        val composed = composer.compose(image)
                        runCatching { image.close() }
                        queueFrame(composed, decInfo.presentationTimeUs - startUs)
                        if (endUs > startUs) {
                            val fraction =
                                ((decInfo.presentationTimeUs - startUs).toFloat() / (endUs - startUs))
                                    .coerceIn(0f, 1f)
                            onProgress(0.90f * fraction)
                        }
                    }
                }
                if (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    decoderDone = true
                }
                decoder!!.releaseOutputBuffer(outIndex, false)
            }
            drainEncoder(false)
        }
        queueEos()
        drainEncoder(true)
        if (frames == 0 || !muxStarted) throw ToolUnsupported()
        muxer!!.stop()
    } catch (e: ToolCancelled) {
        throw e
    } catch (e: ToolUnsupported) {
        throw e
    } catch (e: Exception) {
        throw ToolFailed()
    } finally {
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
    }
}

/** The encoder's YUV layout we can write: (color format, planar?). */
private fun chooseColorFormat(encoder: MediaCodec): Pair<Int, Boolean> {
    val formats = runCatching {
        encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).colorFormats
    }.getOrNull() ?: throw ToolUnsupported()
    return when {
        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar in formats ->
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar to true
        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar in formats ->
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar to false
        // Flexible is implementation-defined; semi-planar is what the
        // platform encoders take in practice.
        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible in formats ->
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible to false
        else -> throw ToolUnsupported()
    }
}

/**
 * Composes decoded frames into the 9:16 output bitmap and writes them as
 * YUV420 for the encoder. Colour conversion is BT.601 limited-range both
 * ways; an HDR or BT.709 source may shift a little, which the sheet's
 * note does not hide.
 */
private class FrameComposer(
    private val outWidth: Int,
    private val outHeight: Int,
    private val style: FrameStyle,
    private val watermark: String,
    private val rotation: Int,
) {
    private val outBitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(outBitmap)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pixels = IntArray(outWidth * outHeight)
    private val yPlane = ByteArray(outWidth * outHeight)
    private val uvPlane = ByteArray(outWidth * outHeight / 2)

    fun compose(image: Image): Bitmap {
        var source = imageToBitmap(image)
        if (rotation == 90 || rotation == 180 || rotation == 270) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated !== source) source.recycle()
            source = rotated
        }
        canvas.drawColor(android.graphics.Color.BLACK)
        when (style) {
            FrameStyle.Fill -> drawScaled(source, fill = true)
            FrameStyle.Black -> drawScaled(source, fill = false)
            FrameStyle.Blur -> {
                val small = Bitmap.createScaledBitmap(
                    source,
                    (source.width / 24).coerceAtLeast(1),
                    (source.height / 24).coerceAtLeast(1),
                    true,
                )
                drawScaled(small, fill = true)
                if (small !== source) small.recycle()
                canvas.drawColor(0x33000000)
                drawScaled(source, fill = false)
            }
        }
        if (watermark.isNotBlank()) drawWatermark()
        source.recycle()
        return outBitmap
    }

    private fun drawScaled(bitmap: Bitmap, fill: Boolean) {
        val scaleX = outWidth.toFloat() / bitmap.width
        val scaleY = outHeight.toFloat() / bitmap.height
        val scale = if (fill) maxOf(scaleX, scaleY) else minOf(scaleX, scaleY)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (outWidth - width) / 2f
        val top = (outHeight - height) / 2f
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + width, top + height), paint)
    }

    private fun drawWatermark() {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            alpha = 215
            textSize = outWidth * 0.042f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 0f, 2f, 0x99000000.toInt())
        }
        val textWidth = textPaint.measureText(watermark)
        val padX = outWidth * 0.035f
        val padY = outWidth * 0.02f
        val bottom = outHeight - outHeight * 0.035f
        val pill = RectF(
            outWidth / 2f - textWidth / 2f - padX,
            bottom - textPaint.textSize - padY * 2,
            outWidth / 2f + textWidth / 2f + padX,
            bottom,
        )
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
        canvas.drawRoundRect(pill, pill.height() / 2f, pill.height() / 2f, pillPaint)
        canvas.drawText(watermark, outWidth / 2f, bottom - padY - textPaint.textSize * 0.18f, textPaint)
    }

    /** Writes [bitmap] (the composed output) as YUV420 into [buffer]. */
    fun writeYuv(bitmap: Bitmap, buffer: ByteBuffer, planar: Boolean) {
        bitmap.getPixels(pixels, 0, outWidth, 0, 0, outWidth, outHeight)
        var yIndex = 0
        var y = 0
        while (y < outHeight) {
            var x = 0
            val row = y * outWidth
            while (x < outWidth) {
                val pixel = pixels[row + x]
                val r = pixel shr 16 and 0xFF
                val g = pixel shr 8 and 0xFF
                val b = pixel and 0xFF
                yPlane[yIndex++] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                if (y % 2 == 0 && x % 2 == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
                    if (planar) {
                        val uvIndex = (y / 2) * (outWidth / 2) + x / 2
                        uvPlane[uvIndex] = u
                        uvPlane[uvPlane.size / 2 + uvIndex] = v
                    } else {
                        val uvIndex = (y / 2) * outWidth + x
                        uvPlane[uvIndex] = u
                        uvPlane[uvIndex + 1] = v
                    }
                }
                x++
            }
            y++
        }
        buffer.put(yPlane)
        buffer.put(uvPlane)
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val planes = image.planes
        if (planes.size < 3) throw ToolUnsupported()
        val crop: Rect = image.cropRect
        val width = crop.width()
        val height = crop.height()
        if (width <= 0 || height <= 0) throw ToolUnsupported()
        val yBuffer = planes[0].buffer
        val uBuffer = planes[1].buffer
        val vBuffer = planes[2].buffer
        val yRow = planes[0].rowStride
        val yPixel = planes[0].pixelStride
        val uRow = planes[1].rowStride
        val uPixel = planes[1].pixelStride
        val vRow = planes[2].rowStride
        val vPixel = planes[2].pixelStride
        val argb = IntArray(width * height)
        var index = 0
        var row = 0
        while (row < height) {
            val srcY = crop.top + row
            var col = 0
            while (col < width) {
                val srcX = crop.left + col
                val yValue = (yBuffer.get(srcY * yRow + srcX * yPixel).toInt() and 0xFF) - 16
                val uValue = (uBuffer.get(srcY / 2 * uRow + srcX / 2 * uPixel).toInt() and 0xFF) - 128
                val vValue = (vBuffer.get(srcY / 2 * vRow + srcX / 2 * vPixel).toInt() and 0xFF) - 128
                val yScaled = 298 * maxOf(yValue, 0)
                val r = (yScaled + 409 * vValue + 128) shr 8
                val g = (yScaled - 100 * uValue - 208 * vValue + 128) shr 8
                val b = (yScaled + 516 * uValue + 128) shr 8
                argb[index++] = (0xFF shl 24) or
                    (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or
                    b.coerceIn(0, 255)
                col++
            }
            row++
        }
        return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
    }
}
