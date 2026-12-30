package io.github.motalim_ai.zajil.ui

import java.util.Locale

import java.util.Date

import java.text.SimpleDateFormat

import androidx.core.view.WindowInsetsControllerCompat

import androidx.core.view.WindowInsetsCompat

import androidx.compose.ui.window.DialogWindowProvider

import androidx.compose.ui.text.style.TextAlign

import androidx.compose.ui.semantics.semantics

import androidx.compose.ui.semantics.contentDescription

import androidx.compose.ui.semantics.Role

import androidx.compose.ui.platform.LocalView

import androidx.compose.ui.graphics.drawscope.Stroke

import androidx.compose.ui.graphics.Path

import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.geometry.Size

import androidx.compose.material3.SliderDefaults

import androidx.compose.material3.CircularProgressIndicator

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.layout.Spacer

import androidx.compose.foundation.layout.BoxWithConstraints

import androidx.compose.foundation.border

import androidx.compose.foundation.Canvas

import androidx.activity.compose.BackHandler

import android.view.TextureView


import android.graphics.SurfaceTexture

import android.app.Activity
import android.app.AppOpsManager
import android.provider.Settings
import android.view.WindowManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Rational
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import io.github.motalim_ai.zajil.downloads.PlayableFormats
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.ViewerKind
import io.github.motalim_ai.zajil.downloads.Viewers
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app viewers (1.5): a finished download opens here first — video,
 * image, audio, zip, text, PDF, APK — with «فتح بتطبيق آخر» always at
 * hand. Nothing inside an archive is ever executed.
 */
object ViewerBus {
    val current = mutableStateOf<Download?>(null)
}

fun openInOtherApp(context: Context, download: Download) {
    val uri = download.uri?.toUri() ?: return
    val type = context.contentResolver.getType(uri) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun ViewerHost() {
    val download = ViewerBus.current.value ?: return
    val context = LocalContext.current
    val c = Z.colors
    val isVideo = Viewers.of(download.name) == ViewerKind.Video
    if (isVideo && PlayableFormats.isPlayable(download.name)) {
        // 1.8.3: the video player is a full-screen layer inside the
        // activity, not a Dialog over it. A dialog window is not part
        // of the activity, so picture-in-picture shrank the screen
        // behind the player (or silently did nothing) and forced
        // orientation fought the dialog. Inside the activity, PiP
        // shrinks this very layer and rotation turns phone, player
        // and video together.
        val activity = context as? Activity
        val secure = download.uri?.contains("vault-open") == true
        DisposableEffect(secure) {
            // A file opened out of the vault stays out of screenshots
            // and the recents preview too (1.8).
            if (secure) {
                activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            onDispose {
                if (secure) {
                    activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .semantics { contentDescription = "مشغّل الفيديو" },
        ) {
            key(download.id) { VideoViewer(download) }
        }
        return
    }
    Dialog(
        onDismissRequest = { ViewerBus.current.value = null },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true,
            securePolicy = if (download.uri?.contains("vault-open") == true) {
                androidx.compose.ui.window.SecureFlagPolicy.SecureOn
            } else {
                androidx.compose.ui.window.SecureFlagPolicy.Inherit
            },
        ),
    ) {
        Column(Modifier.fillMaxSize().background(c.bg)) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ZText(download.name, Modifier.weight(1f), size = 16.sp, weight = FontWeight.Bold, maxLines = 1)
                SoftButton(stringResource(R.string.viewer_open_other), { openInOtherApp(context, download) })
                SoftButton(stringResource(R.string.share_file), { shareFile(context, download) })
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken)
                        .clickable { ViewerBus.current.value = null },
                    contentAlignment = Alignment.Center,
                ) { ZIcon(LineIcon.Close, c.ink, 20.dp) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val kind = Viewers.of(download.name)
                if ((kind == ViewerKind.Video || kind == ViewerKind.Audio) &&
                    !PlayableFormats.isPlayable(download.name)
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ZText(
                            PlayableFormats.unsupportedNote(download.name),
                            color = c.muted, align = TextAlign.Center,
                        )
                    }
                } else when (kind) {
                    ViewerKind.Video -> key(download.id) { VideoViewer(download) }
                    ViewerKind.Image -> ImageViewer(download)
                    ViewerKind.Audio -> AudioViewer(download)
                    ViewerKind.Archive -> ArchiveViewer(download)
                    ViewerKind.Text -> TextViewer(download)
                    ViewerKind.Pdf -> PdfViewer(download)
                    ViewerKind.Apk -> ApkViewer(download)
                    ViewerKind.Other -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ZText(stringResource(R.string.viewer_unsupported), color = c.muted)
                    }
                }
            }
        }
    }
}

private fun fmt(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}

/** Player choices that survive switching between videos (reels) in one sitting. */
private object PlayerPrefs {
    var speed = 1f
    var brightness = -1f // -1: not touched yet
    var backgroundAudio = false
    var locked = false
}

/**
 * Background audio (1.6): when the viewer closes with the switch on, the
 * sound keeps playing from a plain [ExoPlayer] held here, with a
 * notification whose button stops it. It is not a foreground service:
 * Android may kill it with the app, and the notification needs the
 * notifications permission to be seen (the sound plays either way, and
 * reopening the video takes the sound back).
 */
object BackgroundAudio {
    private const val ACTION_STOP = "io.github.motalim_ai.zajil.BG_AUDIO_STOP"
    private const val CHANNEL = "background_audio"
    private const val NOTIFICATION_ID = 7101

    private var player: ExoPlayer? = null
    private var receiver: BroadcastReceiver? = null

    /** The download whose sound is playing, for the viewer's stop button. */
    var downloadId by mutableStateOf<Long?>(null)
        private set

    fun isPlaying(id: Long): Boolean = downloadId == id && runCatching { player?.isPlaying == true }.getOrDefault(false)

    fun positionMs(): Int = runCatching { player?.currentPosition?.toInt() ?: 0 }.getOrDefault(0)

    fun start(context: Context, download: Download, positionMs: Int, speed: Float) {
        val uri = download.uri?.toUri() ?: return
        val app = context.applicationContext
        stop(app)
        val mp = ExoPlayer.Builder(app).build()
        val ok = runCatching {
            mp.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) stop(app)
                }
                override fun onPlayerError(error: PlaybackException) = stop(app)
            })
            mp.setMediaItem(MediaItem.fromUri(uri))
            mp.prepare()
            if (positionMs > 0) mp.seekTo(positionMs.toLong())
            if (speed != 1f) mp.setPlaybackSpeed(speed)
            mp.play()
        }.isSuccess
        if (!ok) {
            runCatching { mp.release() }
            return
        }
        player = mp
        downloadId = download.id
        showNotification(app, download)
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        downloadId = null
        NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID)
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
    }

    private fun showNotification(app: Context, download: Download) {
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.viewer_bg_channel), NotificationManager.IMPORTANCE_LOW),
        )
        if (receiver == null) {
            val stopper = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) = stop(c)
            }
            ContextCompat.registerReceiver(app, stopper, IntentFilter(ACTION_STOP), ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = stopper
        }
        val stopIntent = PendingIntent.getBroadcast(
            app, 1,
            Intent(ACTION_STOP).setPackage(app.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            PendingIntent.getActivity(app, 2, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_zajil)
            .setContentTitle(download.name)
            .setContentText(app.getString(R.string.viewer_bg_playing))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, app.getString(R.string.viewer_bg_stop), stopIntent)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, notification) }
    }
}

/** Saves the frame at [positionMs] as a JPEG in Pictures/Nazzilha. */
private fun saveFrameSnapshot(context: Context, download: Download, positionMs: Int): Boolean {
    val uri = download.uri?.toUri() ?: return false
    val retriever = MediaMetadataRetriever()
    val bitmap = try {
        runCatching {
            retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(positionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
        }.getOrNull()
    } finally {
        runCatching { retriever.release() }
    } ?: return false
    val name = download.name.substringBeforeLast('.') + "_" + fmt(positionMs).replace(':', '-') + ".jpg"
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nazzilha")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val out = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }
        .getOrNull() ?: return false
    return runCatching {
        val stream = resolver.openOutputStream(out) ?: error("no stream")
        stream.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(out, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        true
    }.getOrElse {
        runCatching { resolver.delete(out, null, null) }
        false
    }
}

/** «12:34» / «1:02:09» for the player's clocks. */
internal fun playerTime(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    else "%02d:%02d".format(s / 60, s % 60)
}

/**
 * The video's display size inside its container (1.7): 0 احتواء (fit,
 * whole picture), 1 ملء (stretch to the screen), 2 قصّ (cover, edges
 * cropped). Pure, so the layout maths is unit-tested.
 */
internal fun videoDisplaySize(
    containerW: Float,
    containerH: Float,
    videoRatio: Float,
    mode: Int,
): Pair<Float, Float> {
    if (containerW <= 0f || containerH <= 0f || videoRatio <= 0f) return containerW to containerH
    val containerRatio = containerW / containerH
    return when (mode) {
        1 -> containerW to containerH
        2 -> if (containerRatio > videoRatio) {
            containerW to containerW / videoRatio
        } else {
            containerH * videoRatio to containerH
        }
        else -> if (containerRatio > videoRatio) {
            containerH * videoRatio to containerH
        } else {
            containerW to containerW / videoRatio
        }
    }
}

/** «1×», «1.5×», «0.75×» — no trailing zeros. */
internal fun speedLabel(speed: Float): String {
    val text = if (speed % 1f == 0f) speed.toInt().toString()
    else "%.2f".format(Locale.ROOT, speed).trimEnd('0').trimEnd('.')
    return "$text×"
}


/**
 * Repeat modes (1.8.1), in the order the visible button cycles:
 * 0 بدون, 1 مرة واحدة, 2 متواصل (wrap the list), 3 متسلسل (next until
 * the end), 4 عشوائي. Pure, so the cycle and completion are tested.
 */
internal val REPEAT_LABELS = listOf(
    "بدون تكرار — يقف عند نهاية الفيديو",
    "مرة واحدة — يعيد هذا الفيديو",
    "متواصل — القائمة كلها تعيد من الأول",
    "متسلسل — التالي حتى آخر فيديو",
    "عشوائي — يختار أي فيديو من القائمة",
)
internal val REPEAT_SHORT = listOf("بدون", "مرة واحدة", "متواصل", "متسلسل", "عشوائي")
internal val REPEAT_DESCRIPTIONS = listOf(
    "يقف عند النهاية",
    "يعيد هذا الفيديو",
    "القائمة تعيد",
    "التالي حتى النهاية",
    "أي فيديو",
)

/** Level indicator percent, clamped (1.8.3 slim side indicator). */
internal fun levelPercent(fraction: Float): Int =
    (fraction.coerceIn(0f, 1f) * 100).roundToInt()

/**
 * PiP aspect ratio clamped to Android's allowed 2.39:1 either way
 * (1.8.3); unknown size falls back to 16:9.
 */
internal fun pipAspect(videoW: Int, videoH: Int): Pair<Int, Int> = when {
    videoW <= 0 || videoH <= 0 -> 16 to 9
    videoW.toFloat() / videoH > 2.39f -> 239 to 100
    videoH.toFloat() / videoW > 2.39f -> 100 to 239
    else -> videoW to videoH
}

/**
 * Rotation modes (1.8.3): 0 عمودي قسري, 1 أفقي قسري, 2 حر يتبع حساس
 * الهاتف. The «تدوير» button cycles them; its screen glyph and label
 * show the current one.
 */
internal val ROTATION_LABELS = listOf("تدوير: عمودي", "تدوير: أفقي", "تدوير: حر")
internal fun nextRotationMode(mode: Int): Int = (mode.coerceIn(0, 2) + 1) % 3
internal fun orientationRequest(mode: Int): Int = when (mode.coerceIn(0, 2)) {
    0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    else -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
}

internal fun nextRepeatMode(mode: Int): Int = (mode.coerceIn(0, 4) + 1) % 5

/** Old 1.7 values (0 off, 1 all, 2 one, 3 shuffle) in the new order. */
internal fun migrateRepeatMode(old: Int): Int = when (old) {
    1 -> 2; 2 -> 1; 3 -> 4; else -> 0
}

internal enum class CompletionAction { Stop, Replay, Next, Wrap, Random }

internal fun completionAction(mode: Int, index: Int, lastIndex: Int, sleepEnd: Boolean): CompletionAction =
    when {
        sleepEnd -> CompletionAction.Stop
        mode == 1 -> CompletionAction.Replay
        mode == 2 -> if (index < lastIndex) CompletionAction.Next else CompletionAction.Wrap
        mode == 4 && lastIndex > 0 -> CompletionAction.Random
        mode == 3 && index < lastIndex -> CompletionAction.Next
        else -> CompletionAction.Stop
    }

/** AB loop points, always ordered and inside the video. */
internal fun normalizeAb(a: Int?, b: Int?, duration: Int): Pair<Int, Int>? {
    if (a == null || b == null || duration <= 0) return null
    val start = a.coerceIn(0, duration)
    val end = b.coerceIn(0, duration)
    return if (end > start + 400) start to end else null
}

internal fun abShouldLoop(position: Int, a: Int?, b: Int?, duration: Int): Boolean {
    val range = normalizeAb(a, b, duration) ?: return false
    return position >= range.second
}

/** Dragging a marker on the progress bar: fraction to a clamped point. */
internal fun abPointFromFraction(fraction: Float, duration: Int): Int =
    (fraction.coerceIn(0f, 1f) * duration.coerceAtLeast(0)).toInt()

/**
 * Horizontal hand-scrub: a full-width swipe moves at most three minutes
 * (or the whole short video), so a flick never throws the position away.
 */
internal fun handScrubTarget(startMs: Int, dragFraction: Float, duration: Int): Int {
    if (duration <= 0) return 0
    val span = minOf(duration, 180_000)
    return (startMs + dragFraction * span).toInt().coerceIn(0, duration)
}

/** The rotation button's explicit target: never «unspecified» (1.8.1). */
internal fun rotationTargetLandscape(currentlyLandscape: Boolean): Boolean = !currentlyLandscape

/**
 * Safe padding for the player's bars (1.8.1): system insets (notch, nav
 * bar, cutout) plus a floor, so no button hugs an edge on wide screens.
 * Returns (start, top, end, bottom) in dp.
 */
internal fun playerSafePadding(
    insetStart: Int, insetTop: Int, insetEnd: Int, insetBottom: Int,
): List<Int> = listOf(
    maxOf(insetStart + 8, 12),
    maxOf(insetTop + 6, 10),
    maxOf(insetEnd + 8, 12),
    maxOf(insetBottom + 8, 14),
)

/** The player's own glyphs, drawn here in Nazzilha's line style (no copied assets). */
private enum class Glyph {
    Volume, Mute, Mirror, Equalizer, Pip, Camera, Expand, Repeat,
    Bookmark, Trash, Filter, Edit, Decoder, Gauge, Landscape, Prev, Next,
}

@Composable
private fun PlayerGlyph(glyph: Glyph, tint: Color, size: androidx.compose.ui.unit.Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 24f
        fun x(v: Float) = v * k
        val stroke = Stroke(width = 2f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x(x1), x(y1)), Offset(x(x2), x(y2)), strokeWidth = 2f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) =
            drawCircle(tint, radius = x(r), center = Offset(x(cx), x(cy)), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else stroke)
        fun rect(rx: Float, ry: Float, w: Float, h: Float, fill: Boolean = false) =
            drawRect(tint, topLeft = Offset(x(rx), x(ry)), size = Size(x(w), x(h)), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else stroke)
        fun path(points: List<Pair<Float, Float>>, close: Boolean = false, fill: Boolean = false) {
            val p = Path()
            points.forEachIndexed { i, (px, py) ->
                if (i == 0) p.moveTo(x(px), x(py)) else p.lineTo(x(px), x(py))
            }
            if (close) p.close()
            drawPath(p, tint, style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else stroke)
        }
        when (glyph) {
            Glyph.Volume -> {
                path(listOf(4f to 9f, 8f to 9f, 13f to 5f, 13f to 19f, 8f to 15f, 4f to 15f), close = true)
                drawArc(tint, -55f, 110f, false, Offset(x(14f), x(7f)), Size(x(7f), x(10f)), style = stroke)
                drawArc(tint, -55f, 110f, false, Offset(x(16f), x(4.5f)), Size(x(7f), x(15f)), style = stroke)
            }
            Glyph.Mute -> {
                path(listOf(4f to 9f, 8f to 9f, 13f to 5f, 13f to 19f, 8f to 15f, 4f to 15f), close = true)
                line(16f, 9f, 21f, 15f); line(21f, 9f, 16f, 15f)
            }
            Glyph.Mirror -> {
                line(12f, 3f, 12f, 7f); line(12f, 10f, 12f, 14f); line(12f, 17f, 12f, 21f)
                path(listOf(9f to 6f, 3f to 12f, 9f to 18f), close = true)
                path(listOf(15f to 6f, 21f to 12f, 15f to 18f), close = true)
            }
            Glyph.Equalizer -> {
                line(6f, 4f, 6f, 20f); line(12f, 4f, 12f, 20f); line(18f, 4f, 18f, 20f)
                circle(6f, 9f, 2.2f, fill = true); circle(12f, 15f, 2.2f, fill = true); circle(18f, 7f, 2.2f, fill = true)
            }
            Glyph.Pip -> {
                rect(3f, 5f, 18f, 14f)
                rect(12f, 12f, 7f, 5f, fill = true)
            }
            Glyph.Camera -> {
                rect(3f, 7f, 18f, 13f)
                path(listOf(8f to 7f, 10f to 4f, 14f to 4f, 16f to 7f))
                circle(12f, 13.5f, 3.5f)
            }
            Glyph.Expand -> {
                path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
                path(listOf(15f to 4f, 20f to 4f, 20f to 9f))
                path(listOf(20f to 15f, 20f to 20f, 15f to 20f))
                path(listOf(9f to 20f, 4f to 20f, 4f to 15f))
            }
            Glyph.Repeat -> {
                drawArc(tint, -30f, 300f, false, Offset(x(4f), x(4f)), Size(x(16f), x(16f)), style = stroke)
                path(listOf(20f to 3f, 20f to 8f, 15f to 8f))
            }
            Glyph.Bookmark -> path(
                listOf(6f to 3f, 18f to 3f, 18f to 21f, 12f to 16f, 6f to 21f), close = true,
            )
            Glyph.Trash -> {
                line(4f, 6f, 20f, 6f)
                path(listOf(6f to 6f, 7f to 20f, 17f to 20f, 18f to 6f))
                path(listOf(9f to 6f, 9f to 3f, 15f to 3f, 15f to 6f))
                line(10f, 10f, 10f, 16f); line(14f, 10f, 14f, 16f)
            }
            Glyph.Filter -> {
                line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 20f, 17f)
                circle(9f, 7f, 2.2f, fill = true); circle(15f, 12f, 2.2f, fill = true); circle(7f, 17f, 2.2f, fill = true)
            }
            Glyph.Edit -> {
                path(listOf(4f to 20f, 5f to 15f, 16f to 4f, 20f to 8f, 9f to 19f), close = true)
                line(13.5f, 6.5f, 17.5f, 10.5f)
            }
            Glyph.Decoder -> {
                rect(7f, 7f, 10f, 10f)
                rect(10f, 10f, 4f, 4f)
                line(9f, 7f, 9f, 3f); line(15f, 7f, 15f, 3f)
                line(9f, 21f, 9f, 17f); line(15f, 21f, 15f, 17f)
                line(7f, 9f, 3f, 9f); line(7f, 15f, 3f, 15f)
                line(21f, 9f, 17f, 9f); line(21f, 15f, 17f, 15f)
            }
            Glyph.Gauge -> {
                drawArc(tint, 180f, 180f, false, Offset(x(3f), x(5f)), Size(x(18f), x(18f)), style = stroke)
                line(12f, 14f, 16f, 9f)
                circle(12f, 14f, 1.6f, fill = true)
            }
            Glyph.Landscape -> {
                rect(2.5f, 6f, 19f, 12f)
                line(10f, 21f, 14f, 21f)
            }
            Glyph.Prev -> {
                line(6f, 5f, 6f, 19f)
                path(listOf(19f to 5f, 9f to 12f, 19f to 19f), close = true, fill = true)
            }
            Glyph.Next -> {
                line(18f, 5f, 18f, 19f)
                path(listOf(5f to 5f, 15f to 12f, 5f to 19f), close = true, fill = true)
            }
        }
    }
}

/** A round tool with its full Arabic name under it; the touch target is the whole column. */
@Composable
private fun CircleTool(
    label: String,
    active: Boolean = false,
    circle: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.width(60.dp).heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(circle).clip(CircleShape)
                .background(if (active) Color(0xFF6543E8) else Color(0x2EFFFFFF))
                .border(1.dp, if (active) Color(0xFF8A6CFF) else Color(0x33FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) { content() }
        ZText(
            label, size = 11.sp, color = Color.White, maxLines = 1,
            weight = if (active) FontWeight.Bold else FontWeight.Medium,
            align = TextAlign.Center,
        )
    }
}

/** A 48 dp round button on the player's bars. */
@Composable
private fun PlayerBarButton(
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    size: androidx.compose.ui.unit.Dp = 48.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size - 8.dp).clip(CircleShape)
                .background(if (active) Color(0xFF6543E8) else Color(0x2EFFFFFF)),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/**
 * The reference's thin progress/level bar (1.8.2): a 3dp track and a
 * small round thumb, instead of Material's thick default that filled
 * the portrait screenshot. Touch height stays comfortable.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ThinSlider(
    fraction: Float,
    onChange: (Float) -> Unit,
    onFinished: (() -> Unit)? = null,
    active: Color = Color(0xFF6543E8),
    inactive: Color = Color(0x59FFFFFF),
    modifier: Modifier = Modifier,
) {
    val value = fraction.coerceIn(0f, 1f)
    Slider(
        value = value,
        onValueChange = onChange,
        onValueChangeFinished = onFinished,
        modifier = modifier.height(36.dp),
        colors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = active,
            inactiveTrackColor = inactive,
        ),
        thumb = {
            Box(
                Modifier.size(15.dp).clip(CircleShape).background(Color.White)
                    .border(2.dp, active, CircleShape),
            )
        },
        track = {
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                    .background(inactive),
            ) {
                Box(
                    Modifier.fillMaxWidth(value).fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp)).background(active),
                )
            }
        },
    )
}

private enum class OtherPage {
    Grid, Filter, Properties, Instructions, Problem, Decoder, Repeat, Levels,
    Audio, Subtitle, Sleep, Equalizer, Ab, Speed, Aspect, Bookmark, Delete,
}

private data class SheetState(
    val page: OtherPage,
    val muted: Boolean,
    val night: Boolean,
    val mirror: Boolean,
    val bgAudio: Boolean,
    val bgOther: Boolean,
    val favorite: Boolean,
    val bookmarkMs: Int?,
    val aspect: Int,
    val repeat: Int,
    val abA: Int?,
    val abB: Int?,
    val sleepMinutes: Int,
    val sleepEnd: Boolean,
    val eqPreset: String,
    val filter: Int,
    val speed: Float,
    val brightness: Float,
    val volume: Float,
    val cuesCount: Int,
    val cuesOn: Boolean,
    val subOffsetMs: Int,
    val audioTracks: List<Int>,
    val audioSelected: Int,
    val position: Int,
    val duration: Int,
    val videoW: Int,
    val videoH: Int,
    val quality: String?,
    val snapshotOn: Boolean,
)

private data class SheetActions(
    val onPage: (OtherPage) -> Unit,
    val onClose: () -> Unit,
    val onEdit: () -> Unit,
    val onShare: () -> Unit,
    val onOpenOther: () -> Unit,
    val onSnapshot: () -> Unit,
    val onLock: () -> Unit,
    val onPip: () -> Unit,
    val onToggleBg: () -> Unit,
    val onStopBg: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onSaveBookmark: () -> Unit,
    val onGoBookmark: () -> Unit,
    val onClearBookmark: () -> Unit,
    val onDeleteFile: () -> Unit,
    val onRemoveFromList: () -> Unit,
    val onFilter: (Int) -> Unit,
    val onRepeat: (Int) -> Unit,
    val onBrightness: (Float) -> Unit,
    val onVolume: (Float) -> Unit,
    val onToggleMute: () -> Unit,
    val onToggleNight: () -> Unit,
    val onToggleMirror: () -> Unit,
    val onAudioTrack: (Int) -> Unit,
    val onPickSubtitle: () -> Unit,
    val onToggleCues: () -> Unit,
    val onSubOffset: (Int) -> Unit,
    val onSleep: (Int, Boolean) -> Unit,
    val onEq: (String) -> Unit,
    val onAb: () -> Unit,
    val onAbClear: () -> Unit,
    val onSpeed: (Float) -> Unit,
    val onAspect: (Int) -> Unit,
    val onRetry: () -> Unit,
    val onCopyDetails: () -> Unit,
    val onToggleSnapshot: () -> Unit,
)

/** Colour filters: a real tint over the picture, in Nazzilha's palette. */
private val FILTERS = listOf(
    Triple("طبيعي", Color.Transparent, 0f),
    Triple("دافئ", Color(0xFFFF8A3D), 0.16f),
    Triple("بارد", Color(0xFF3D8BFF), 0.16f),
    Triple("بنفسجي", Color(0xFF6543E8), 0.15f),
    Triple("وردي", Color(0xFFFF4D8D), 0.14f),
    Triple("سينمائي", Color(0xFF0E7C86), 0.15f),
)

/**
 * The full-screen player (1.7), rebuilt after the user's verdict on 1.6:
 * a TextureView picture (so mirror, fit/fill/crop and colour filters are
 * real), a top bar, a scrolling row of round tools with full Arabic
 * names, a progress bar with scrub preview, and the «أخرى» tool grid —
 * every button does a real thing; cast and quality-enhancement are
 * absent because they would not, and software decoding is explained
 * honestly instead of faked with a switch.
 */
@Composable
private fun VideoViewer(download: Download) {
    val context = LocalContext.current
    val activity = context as? Activity
    // The player is a Dialog (ViewerHost): its window, not the
    // activity's behind it, is what screenBrightness must reach —
    // applying only to the activity was why brightness never moved.
    val hostView = LocalView.current
    val dialogWindow = (hostView.parent as? DialogWindowProvider)?.window
    val uri = download.uri?.toUri() ?: return
    val scope = rememberCoroutineScope()
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val playerPrefs = remember { context.getSharedPreferences("player", Context.MODE_PRIVATE) }
    val units = sizeUnits()

    // The playlist: Nazzilha's completed videos, in list order.
    val playlist = remember(download.id) {
        val done = context.downloads.list.value.filter {
            it.status == Status.Done && it.uri != null && Viewers.of(it.name) == ViewerKind.Video
        }
        if (done.any { it.id == download.id }) done else listOf(download) + done
    }
    val index = playlist.indexOfFirst { it.id == download.id }.coerceAtLeast(0)
    fun goTo(i: Int) {
        playlist.getOrNull(i)?.let { if (it.id != download.id) ViewerBus.current.value = it }
    }

    val mp = remember { ExoPlayer.Builder(context).build() }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var surfaceReady by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var videoW by remember { mutableIntStateOf(0) }
    var videoH by remember { mutableIntStateOf(0) }
    var speed by remember {
        mutableFloatStateOf(
            playerPrefs.getFloat("speed", PlayerPrefs.speed).takeIf { it in 0.25f..3f } ?: 1f,
        )
    }
    var boosted by remember { mutableStateOf(false) }
    var cues by remember { mutableStateOf<List<Triple<Int, Int, String>>>(emptyList()) }
    var cuesOn by remember { mutableStateOf(true) }
    var subOffsetMs by remember { mutableIntStateOf(playerPrefs.getInt("suboff_" + download.id, 0)) }
    var controlsVisible by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(PlayerPrefs.locked) }
    var unlockShown by remember { mutableStateOf(false) }
    var indicator by remember { mutableStateOf<String?>(null) }
    var indicatorFraction by remember { mutableStateOf<Float?>(null) }
    var indicatorSide by remember { mutableIntStateOf(0) } // 0 centre, -1 start, 1 end
    var scrub by remember { mutableStateOf<Float?>(null) }
    var scrubFrame by remember { mutableStateOf<Bitmap?>(null) }
    var otherPage by remember { mutableStateOf<OtherPage?>(null) }
    var showPlaylist by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var night by remember { mutableStateOf(false) }
    var mirror by remember { mutableStateOf(false) }
    var aspect by remember { mutableIntStateOf(playerPrefs.getInt("aspect", 0).coerceIn(0, 2)) }
    var repeatMode by remember {
        mutableIntStateOf(
            playerPrefs.getInt("repeat2", -1).takeIf { it in 0..4 }
                ?: migrateRepeatMode(playerPrefs.getInt("repeat", 0)),
        )
    }
    var abBar by remember { mutableStateOf(false) }
    var toolsCollapsed by remember { mutableStateOf(false) }
    var rotationMode by remember { mutableIntStateOf(playerPrefs.getInt("rotation", 2).coerceIn(0, 2)) }
    var snapshotOn by remember { mutableStateOf(playerPrefs.getBoolean("snapshot", true)) }
    var filter by remember { mutableIntStateOf(playerPrefs.getInt("filter", 0).coerceIn(0, FILTERS.lastIndex)) }
    var abA by remember { mutableStateOf<Int?>(null) }
    var abB by remember { mutableStateOf<Int?>(null) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var sleepEnd by remember { mutableStateOf(false) }
    var bgAudio by remember { mutableStateOf(PlayerPrefs.backgroundAudio) }
    var favorite by remember { mutableStateOf(playerPrefs.getBoolean("fav_" + download.id, false)) }
    var bookmarkMs by remember {
        mutableStateOf(playerPrefs.getInt("mark_" + download.id, -1).takeIf { it >= 0 })
    }
    var eqPreset by remember { mutableStateOf("طبيعي") }
    var eq by remember { mutableStateOf<android.media.audiofx.Equalizer?>(null) }
    var audioTracks by remember { mutableStateOf<List<Int>>(emptyList()) }
    var audioSelected by remember { mutableIntStateOf(-1) }
    var inPip by remember { mutableStateOf(false) }
    var pipProblem by remember { mutableStateOf(false) }
    var brightness by remember {
        mutableFloatStateOf(
            playerPrefs.getFloat("brightness", -1f).takeIf { it > 0f }
                ?: PlayerPrefs.brightness.takeIf { it > 0f }
                ?: runCatching {
                    android.provider.Settings.System.getInt(
                        context.contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS, 128,
                    ) / 255f
                }.getOrDefault(0.5f),
        )
    }
    var volumeFraction by remember {
        mutableFloatStateOf(
            audio?.let {
                val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                it.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            } ?: 0.5f,
        )
    }

    // Reopening a video whose sound plays in the background takes it back.
    val resumeAt = remember {
        if (BackgroundAudio.isPlaying(download.id)) BackgroundAudio.positionMs()
        else playerPrefs.getInt("pos_" + download.id, 0)
    }
    var startAt by remember { mutableIntStateOf(resumeAt) }

    fun showIndicator(text: String, fraction: Float? = null, side: Int = 0) {
        indicator = text
        indicatorFraction = fraction
        indicatorSide = side
    }
    fun applySpeedValue(s: Float, persist: Boolean = true): Boolean {
        if (prepared) {
            val ok = runCatching { mp.setPlaybackSpeed(s) }.isSuccess
            if (!ok) return false
        }
        if (persist) {
            speed = s
            PlayerPrefs.speed = s
            playerPrefs.edit().putFloat("speed", s).apply()
        }
        return true
    }
    fun togglePlay() {
        if (!prepared) return
        runCatching { if (mp.isPlaying) mp.pause() else mp.play() }
        playing = runCatching { mp.isPlaying }.getOrDefault(false)
        controlsVisible = true
    }
    fun seekToMs(target: Int) {
        val clamped = target.coerceIn(0, duration.coerceAtLeast(0))
        runCatching { mp.seekTo(clamped.toLong()) }
        position = clamped
    }
    fun seekBy(deltaMs: Int, side: Int) {
        seekToMs(position + deltaMs)
        showIndicator(
            context.getString(
                if (deltaMs < 0) R.string.viewer_seek_back else R.string.viewer_seek_fwd, 10,
            ) + " · " + playerTime(position),
            side = side,
        )
    }
    fun setBrightnessValue(value: Float, announce: Boolean = false) {
        brightness = value.coerceIn(0.01f, 1f)
        PlayerPrefs.brightness = brightness
        playerPrefs.edit().putFloat("brightness", brightness).apply()
        applyBrightness(activity, dialogWindow, brightness)
        if (announce) {
            showIndicator(
                context.getString(R.string.viewer_brightness) + " ${(brightness * 100).roundToInt()}%",
                brightness, side = -1,
            )
        }
    }
    fun setVolumeValue(value: Float, announce: Boolean = false) {
        volumeFraction = value.coerceIn(0f, 1f)
        audio?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            it.setStreamVolume(AudioManager.STREAM_MUSIC, (volumeFraction * max).roundToInt(), 0)
        }
        if (volumeFraction > 0f && muted) {
            muted = false
            runCatching { mp.volume = 1f }
        }
        if (announce) {
            showIndicator(
                context.getString(R.string.viewer_volume) + " ${(volumeFraction * 100).roundToInt()}%",
                volumeFraction, side = 1,
            )
        }
    }
    fun toggleMute() {
        muted = !muted
        runCatching { mp.volume = if (muted) 0f else 1f }
        showIndicator(if (muted) "كتم الصوت" else "الصوت يعمل")
    }
    fun snapshot() {
        val at = position
        scope.launch {
            val ok = withContext(Dispatchers.IO) { saveFrameSnapshot(context, download, at) }
            Toast.makeText(
                context,
                if (ok) R.string.viewer_snapshot_done else R.string.viewer_snapshot_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    fun enterPip() {
        // 1.8.3: never silent. The old code ignored the Boolean result
        // (and the player was a Dialog, so PiP acted on the screen
        // behind it). Now the player is inside the activity; if the
        // system still refuses — PiP switched off for the app — say so
        // in Arabic with a button to the system PiP settings.
        val act = activity
        if (act == null || Build.VERSION.SDK_INT < 26) {
            pipProblem = true
            return
        }
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val allowed = runCatching {
            appOps?.checkOpNoThrow(
                AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                android.os.Process.myUid(), context.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(true)
        if (!allowed) {
            pipProblem = true
            return
        }
        val (aw, ah) = pipAspect(videoW, videoH)
        controlsVisible = false
        val entered = runCatching {
            act.enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(aw, ah))
                    .build(),
            )
        }.getOrDefault(false)
        if (!entered) {
            controlsVisible = true
            pipProblem = true
        }
    }
    fun applyEq(preset: String) {
        eqPreset = preset
        val session = runCatching { mp.audioSessionId }.getOrDefault(0)
        if (session == 0) return
        runCatching {
            val equalizer = eq ?: android.media.audiofx.Equalizer(0, session).also { eq = it }
            equalizer.enabled = preset != "طبيعي"
            if (equalizer.enabled) {
                val bands = equalizer.numberOfBands.toInt()
                for (band in 0 until bands) {
                    val level = when {
                        preset == "باس" && band < bands / 3 -> 600
                        preset == "وضوح" && band >= bands * 2 / 3 -> 500
                        preset == "صوت بشري" && band in bands / 3 until 2 * bands / 3 -> 450
                        else -> 0
                    }
                    val range = equalizer.bandLevelRange
                    equalizer.setBandLevel(
                        band.toShort(),
                        level.coerceIn(range[0].toInt(), range[1].toInt()).toShort(),
                    )
                }
            }
        }.onFailure {
            Toast.makeText(context, "المعادل غير متاح لهذا الملف", Toast.LENGTH_SHORT).show()
        }
    }
    fun refreshAudioTracks() {
        val groups = runCatching {
            mp.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        }.getOrDefault(emptyList())
        audioTracks = groups.indices.toList()
        audioSelected = groups.indexOfFirst { it.isSelected }.takeIf { it >= 0 } ?: -1
    }
    fun preparePlayer() {
        runCatching {
            mp.setMediaItem(MediaItem.fromUri(uri))
            mp.prepare()
            if (startAt > 0) {
                mp.seekTo(startAt.toLong())
                position = startAt
                if (resumeAt > 3000 && startAt == resumeAt) {
                    showIndicator("استؤنف من " + playerTime(resumeAt))
                }
            }
            if (speed != 1f) applySpeedValue(speed, persist = false)
            mp.volume = if (muted) 0f else 1f
            mp.playWhenReady = true
            mp.play()
        }.onFailure {
            prepared = false
            otherPage = OtherPage.Problem
        }
    }

    val latestRepeat by rememberUpdatedState(repeatMode)
    val latestSleepEnd by rememberUpdatedState(sleepEnd)
    val latestIndex by rememberUpdatedState(index)
    LaunchedEffect(Unit) {
        if (resumeAt > 0) BackgroundAudio.stop(context)
        if (playerPrefs.getFloat("brightness", -1f) > 0f) applyBrightness(activity, dialogWindow, brightness)
        activity?.requestedOrientation = orientationRequest(rotationMode)
        mp.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    if (!prepared) {
                        prepared = true
                        if (eqPreset != "طبيعي") applyEq(eqPreset)
                    }
                    duration = mp.duration.coerceAtLeast(0).toInt()
                    refreshAudioTracks()
                }
                if (state == Player.STATE_ENDED) {
                    playerPrefs.edit().remove("pos_" + download.id).apply()
                    when (completionAction(latestRepeat, latestIndex, playlist.lastIndex, latestSleepEnd)) {
                        CompletionAction.Replay -> {
                            runCatching { mp.seekTo(0); mp.play() }
                            playing = true
                        }
                        CompletionAction.Next -> goTo(latestIndex + 1)
                        CompletionAction.Wrap -> goTo(0)
                        CompletionAction.Random -> {
                            var next = latestIndex
                            while (next == latestIndex) next = playlist.indices.random()
                            goTo(next)
                        }
                        CompletionAction.Stop -> {
                            playing = false
                            position = duration
                            controlsVisible = true
                            if (latestSleepEnd) sleepEnd = false
                        }
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0) {
                    videoW = videoSize.width
                    videoH = videoSize.height
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                playing = false
                buffering = false
                otherPage = OtherPage.Problem
            }
        })
    }
    LaunchedEffect(surfaceReady) {
        if (surfaceReady && !prepared) preparePlayer()
    }
    LaunchedEffect(download.id) {
        cues = withContext(Dispatchers.IO) { subtitleCues(context, download) }
        var tick = 0
        while (true) {
            if (prepared) {
                runCatching {
                    position = mp.currentPosition.toInt()
                    if (duration == 0) duration = mp.duration.coerceAtLeast(0).toInt()
                    playing = mp.isPlaying
                }
                if (abShouldLoop(position, abA, abB, duration)) seekToMs(abA ?: 0)
                tick++
                if (tick % 8 == 0 && position > 3000 && duration > 0 && position < duration - 5000) {
                    playerPrefs.edit().putInt("pos_" + download.id, position).apply()
                }
            }
            inPip = Build.VERSION.SDK_INT >= 26 &&
                runCatching { activity?.isInPictureInPictureMode == true }.getOrDefault(false)
            delay(250)
        }
    }
    LaunchedEffect(indicator) {
        if (indicator != null && !boosted) {
            delay(950)
            indicator = null
            indicatorFraction = null
        }
    }
    LaunchedEffect(controlsVisible, playing, locked, otherPage, showPlaylist) {
        if (controlsVisible && playing && !locked && otherPage == null && !showPlaylist) {
            delay(4000)
            controlsVisible = false
        }
    }
    LaunchedEffect(unlockShown) {
        if (unlockShown) {
            delay(3000)
            unlockShown = false
        }
    }
    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes > 0) {
            delay(sleepMinutes * 60_000L)
            runCatching { mp.pause() }
            playing = false
            sleepMinutes = 0
            showIndicator("مؤقّت النوم: توقّف التشغيل")
        }
    }
    // Scrub preview frame, read off the main thread per second of scrub.
    val scrubBucket = scrub?.let { (it * duration / 1000).toInt() }
    LaunchedEffect(scrubBucket) {
        if (scrubBucket == null) {
            scrubFrame = null
            return@LaunchedEffect
        }
        scrubFrame = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                runCatching {
                    retriever.setDataSource(context, uri)
                    retriever.getFrameAtTime(
                        scrubBucket * 1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )
                }.getOrNull()
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    // Full screen by default: the dialog's own window hides the system
    // bars; a swipe from the edge brings them back for a moment.
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: activity?.window
        window?.let {
            val controller = WindowInsetsControllerCompat(it, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            window?.let {
                runCatching {
                    WindowInsetsControllerCompat(it, view)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    val latestPlaying by rememberUpdatedState(playing)
    val latestPosition by rememberUpdatedState(position)
    val latestBgAudio by rememberUpdatedState(bgAudio)
    val latestSpeed by rememberUpdatedState(speed)
    DisposableEffect(download.id) {
        onDispose {
            runCatching { eq?.release() }
            // Only a real close (not a playlist switch) hands the sound
            // over and gives the window its brightness/orientation back.
            if (ViewerBus.current.value == null) {
                if (latestBgAudio && latestPlaying) {
                    BackgroundAudio.start(context, download, latestPosition, latestSpeed)
                }
                PlayerPrefs.locked = false
                applyBrightness(activity, dialogWindow, -1f)
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            runCatching { mp.release() }
        }
    }

    val subtitlePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { picked ->
        if (picked != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(picked)?.bufferedReader()?.readText()
                    }.getOrNull()
                }
                if (text != null) {
                    cues = parseCues(text)
                    cuesOn = true
                    showIndicator(
                        if (cues.isEmpty()) "ما لقينا ترجمة بهذا الملف" else "الترجمة جاهزة",
                    )
                }
            }
        }
    }

    BackHandler {
        when {
            locked -> unlockShown = true
            otherPage != null -> otherPage = null
            showPlaylist -> showPlaylist = false
            showTools -> showTools = false
            else -> ViewerBus.current.value = null
        }
    }

    val quality = download.video?.choice?.substringBefore(" · ")?.takeIf { it.isNotBlank() }
        ?: videoH.takeIf { it > 0 }?.let { "${it}p" }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        val density = LocalDensity.current
        val insets = WindowInsets.safeDrawing
        val safe = playerSafePadding(
            with(density) { insets.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp().value.toInt() },
            with(density) { insets.getTop(density).toDp().value.toInt() },
            with(density) { insets.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp().value.toInt() },
            with(density) { insets.getBottom(density).toDp().value.toInt() },
        )
        val landscape = maxWidth > maxHeight
        val wide = maxWidth >= 560.dp
        val roomy = maxWidth >= 380.dp
        val ratio = if (videoW > 0 && videoH > 0) videoW.toFloat() / videoH else 16f / 9f
        val (displayW, displayH) = videoDisplaySize(
            maxWidth.value, maxHeight.value, ratio, aspect,
        )
        Box(
            Modifier.align(Alignment.Center)
                .size(displayW.dp, displayH.dp)
                .clip(RoundedCornerShape(0.dp)),
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture, w: Int, h: Int,
                            ) {
                                runCatching { textureView?.let { mp.setVideoTextureView(it) } }
                                surfaceReady = true
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture, w: Int, h: Int,
                            ) = Unit

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                surfaceReady = false
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                        textureView = this
                    }
                },
                modifier = Modifier.fillMaxSize().graphicsLayer(
                    scaleX = if (mirror) -1f else 1f,
                ),
            )
            val (_, filterColor, filterAlpha) = FILTERS[filter]
            if (filterAlpha > 0f) {
                Box(
                    Modifier.fillMaxSize().background(
                        filterColor.copy(alpha = filterAlpha),
                    ),
                )
            }
        }
        if (night) Box(Modifier.fillMaxSize().background(Color(0x73000000)))

        if (!locked) {
            var dragZone by remember { mutableIntStateOf(-1) }
            var dragAccum by remember { mutableFloatStateOf(0f) }
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                tryAwaitRelease()
                                if (boosted) {
                                    boosted = false
                                    applySpeedValue(speed, persist = false)
                                    indicator = null
                                }
                            },
                            onTap = {
                                if (boosted) {
                                    boosted = false
                                    applySpeedValue(speed, persist = false)
                                    indicator = null
                                } else {
                                    controlsVisible = !controlsVisible
                                }
                            },
                            onLongPress = {
                                val boost = if (speed >= 2f) 3f else 2f
                                if (applySpeedValue(boost, persist = false)) {
                                    boosted = true
                                    showIndicator(speedLabel(boost) + " مؤقتًا — ارفع إصبعك للعودة")
                                }
                            },
                            onDoubleTap = { offset ->
                                val third = size.width / 3f
                                when {
                                    offset.x < third -> seekBy(-10_000, side = -1)
                                    offset.x > size.width - third -> seekBy(10_000, side = 1)
                                    else -> togglePlay()
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        var axis = 0 // 0 undecided, 1 horizontal scrub, 2 vertical
                        var startPos = 0
                        var accumX = 0f
                        detectDragGestures(
                            onDragStart = { offset ->
                                val third = size.width / 3f
                                dragZone = when {
                                    offset.x < third -> 0
                                    offset.x > size.width - third -> 2
                                    else -> 1
                                }
                                dragAccum = 0f
                                accumX = 0f
                                axis = 0
                                startPos = position
                            },
                            onDragEnd = {
                                if (axis == 1) {
                                    scrub?.let { seekToMs((it * duration).toInt()) }
                                    scrub = null
                                    showIndicator(playerTime(position))
                                } else if (dragZone == 1) {
                                    if (dragAccum < -140f) goTo(index + 1)
                                    else if (dragAccum > 140f) goTo(index - 1)
                                }
                                dragZone = -1
                                axis = 0
                            },
                            onDragCancel = { dragZone = -1; axis = 0; scrub = null },
                        ) { change, dragAmount ->
                            change.consume()
                            if (axis == 0 && (kotlin.math.abs(dragAmount.x) > 2f ||
                                    kotlin.math.abs(dragAmount.y) > 2f)
                            ) {
                                axis = if (kotlin.math.abs(dragAmount.x) >=
                                    kotlin.math.abs(dragAmount.y)
                                ) 1 else 2
                            }
                            if (axis == 1) {
                                accumX += dragAmount.x
                                val target = handScrubTarget(
                                    startPos,
                                    accumX / size.width.coerceAtLeast(1),
                                    duration,
                                )
                                scrub = if (duration > 0) {
                                    target.toFloat() / duration
                                } else null
                                showIndicator(
                                    playerTime(target) + " / " + playerTime(duration),
                                )
                            } else if (axis == 2) {
                                dragAccum += dragAmount.y
                                val step = -dragAmount.y / size.height.coerceAtLeast(1) * 1.6f
                                when (dragZone) {
                                    0 -> setBrightnessValue(brightness + step, announce = true)
                                    2 -> setVolumeValue(volumeFraction + step, announce = true)
                                    1 -> {
                                        val target = when {
                                            dragAccum < -40f -> playlist.getOrNull(index + 1)
                                            dragAccum > 40f -> playlist.getOrNull(index - 1)
                                            else -> null
                                        }
                                        if (target != null) showIndicator(target.name)
                                    }
                                }
                            }
                        }
                    },
            )
        }

        if (cuesOn) {
            cues.firstOrNull { position + subOffsetMs in it.first..it.second }?.let { cue ->
                ZText(
                    cue.third,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = if (controlsVisible && !locked && !inPip) {
                            if (landscape) 176.dp else 208.dp
                        } else 28.dp)
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0xAA000000))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    color = Color.White, size = 16.sp, align = TextAlign.Center,
                )
            }
        }

        if (!prepared || buffering) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = Color(0xFF8A6CFF))
                ZText(
                    if (prepared) "يُحمّل…" else "يجهّز المشغّل…",
                    color = Color.White, size = 13.sp,
                )
            }
        }

        indicator?.let { text ->
            val fraction = indicatorFraction
            if (fraction != null) {
                // 1.8.3: slim side level indicator — a thin vertical
                // bar with a small icon and percent, no big box in
                // the middle of the video. Physical side matches the
                // gesture zone (brightness left, volume right).
                val alignment = if (indicatorSide < 0) {
                    BiasAlignment(-0.9f, 0f)
                } else {
                    BiasAlignment(0.9f, 0f)
                }
                Column(
                    Modifier.align(alignment)
                        .width(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(Color(0x8C000000))
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (indicatorSide < 0) {
                        ZIcon(LineIcon.Sun, Color.White, 18.dp)
                    } else {
                        PlayerGlyph(
                            if (fraction <= 0f) Glyph.Mute else Glyph.Volume,
                            Color.White, 18.dp,
                        )
                    }
                    Box(
                        Modifier.width(4.dp).height(84.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0x40FFFFFF)),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            Modifier.fillMaxWidth()
                                .height((84 * fraction.coerceIn(0f, 1f)).dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color(0xFF8A6CFF)),
                        )
                    }
                    ZText(
                        "${levelPercent(fraction)}%",
                        color = Color.White, size = 11.sp,
                        weight = FontWeight.Bold, maxLines = 1,
                    )
                }
            } else {
                // Plain announcements: a small pill, not a big card.
                val alignment = when (indicatorSide) {
                    -1 -> BiasAlignment(-0.82f, 0f)
                    1 -> BiasAlignment(0.82f, 0f)
                    else -> Alignment.Center
                }
                Box(
                    Modifier.align(alignment)
                        .padding(horizontal = 22.dp)
                        .widthIn(max = 300.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0x8C000000))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    ZText(
                        text, color = Color.White, size = 13.5.sp,
                        weight = FontWeight.SemiBold, maxLines = 2,
                        align = TextAlign.Center,
                    )
                }
            }
        }

        if (controlsVisible && !locked && !inPip) {
            // Top bar: back, name, playlist, CC, quality/info, share, more.
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xD9000000), Color.Transparent),
                        ),
                    )
                    .padding(start = safe[0].dp, end = safe[2].dp, top = safe[1].dp, bottom = 22.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val barBtn = if (landscape) 48.dp else 44.dp
                    PlayerBarButton("رجوع", size = barBtn, onClick = { ViewerBus.current.value = null }) {
                        ZIcon(LineIcon.Back, Color.White, 21.dp)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        ZText(
                            download.name, color = Color.White, size = 14.5.sp,
                            weight = FontWeight.SemiBold, maxLines = 1,
                        )
                        if (playlist.size > 1) {
                            ZText(
                                stringResource(R.string.viewer_position_of, index + 1, playlist.size) +
                                    (quality?.let { " · $it" } ?: ""),
                                color = Color(0xCCFFFFFF), size = 12.sp, maxLines = 1,
                            )
                        }
                    }
                    PlayerBarButton("إرسال ومشاركة", size = barBtn, onClick = { shareFile(context, download) }) {
                        ZIcon(LineIcon.Share, Color.White, 21.dp)
                    }
                    PlayerBarButton(
                        "معلومات الفيديو",
                        size = barBtn,
                        onClick = { otherPage = OtherPage.Properties },
                    ) {
                        ZText(
                            quality ?: "HD", color = Color.White, size = 11.sp,
                            weight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                    PlayerBarButton(
                        "الترجمة CC",
                        active = cuesOn && cues.isNotEmpty(),
                        size = barBtn,
                        onClick = {
                            if (cues.isEmpty()) {
                                otherPage = OtherPage.Subtitle
                            } else {
                                cuesOn = !cuesOn
                                showIndicator(if (cuesOn) "الترجمة ظاهرة" else "الترجمة مخفية")
                            }
                        },
                    ) {
                        ZText(
                            "CC", color = Color.White, size = 13.sp,
                            weight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                    PlayerBarButton("قائمة التشغيل", size = barBtn, onClick = { showPlaylist = true }) {
                        ZIcon(LineIcon.Playlist, Color.White, 22.dp)
                    }
                    PlayerBarButton("أدوات أخرى", size = barBtn, onClick = { otherPage = OtherPage.Grid }) {
                        ZIcon(LineIcon.MoreVertical, Color.White, 22.dp)
                    }
                }
            }

            // Side snapshot camera (portrait; in the bottom row when wide).
            if (!wide && snapshotOn) {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = safe[2].dp)) {
                    PlayerBarButton("لقطة إطار", size = 44.dp, onClick = { snapshot() }) {
                        PlayerGlyph(Glyph.Camera, Color.White, 22.dp)
                    }
                }
            }

            // Bottom: round tools, progress with times, transport row.
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xE6000000)),
                        ),
                    )
                    .padding(start = safe[0].dp, end = safe[2].dp, top = 26.dp, bottom = safe[3].dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Round tools in the screenshots' order (RTL: first is
                // rightmost), with a collapse arrow to the short row.
                Row(
                    Modifier.horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val circle = 44.dp
                    CircleTool(
                        if (toolsCollapsed) "توسيع الأدوات" else "طيّ الأدوات",
                        circle = circle,
                        onClick = { toolsCollapsed = !toolsCollapsed },
                    ) {
                        ZText(
                            if (toolsCollapsed) "›" else "‹",
                            color = Color.White, size = 22.sp,
                            weight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                    if (!toolsCollapsed) {
                        CircleTool("الوضع الليلي", active = night, circle = circle, onClick = {
                            night = !night
                            showIndicator(if (night) "الوضع الليلي يعمل" else "الوضع الليلي متوقف")
                        }) { ZIcon(LineIcon.Moon, Color.White, 22.dp) }
                        CircleTool(
                            "كرر AB",
                            active = abA != null || abBar,
                            circle = circle,
                            onClick = {
                                abBar = !abBar
                                if (abBar) {
                                    showIndicator("حرّك الفيديو ثم حدّد A وB، أو اسحب العلامتين")
                                }
                            },
                        ) {
                            ZText(
                                "AB", color = Color.White, size = 14.sp,
                                weight = FontWeight.Bold, maxLines = 1,
                            )
                        }
                        CircleTool(
                            REPEAT_SHORT[repeatMode],
                            active = repeatMode != 0,
                            circle = circle,
                            onClick = {
                                repeatMode = nextRepeatMode(repeatMode)
                                playerPrefs.edit().putInt("repeat2", repeatMode).apply()
                                showIndicator(REPEAT_LABELS[repeatMode])
                            },
                        ) { PlayerGlyph(Glyph.Repeat, Color.White, 23.dp) }
                        CircleTool("تشغيل نافذة", circle = circle, onClick = { enterPip() }) {
                            PlayerGlyph(Glyph.Pip, Color.White, 23.dp)
                        }
                        CircleTool(
                            "هدف التعادل",
                            active = eqPreset != "طبيعي", circle = circle,
                            onClick = { otherPage = OtherPage.Equalizer },
                        ) { PlayerGlyph(Glyph.Equalizer, Color.White, 23.dp) }
                        CircleTool("مرآة", active = mirror, circle = circle, onClick = {
                            mirror = !mirror
                            showIndicator(if (mirror) "المرآة تعمل" else "المرآة متوقفة")
                        }) { PlayerGlyph(Glyph.Mirror, Color.White, 23.dp) }
                    }
                    CircleTool(
                        ROTATION_LABELS[rotationMode],
                        active = rotationMode != 2, circle = circle, onClick = {
                            rotationMode = nextRotationMode(rotationMode)
                            playerPrefs.edit().putInt("rotation", rotationMode).apply()
                            // Forced modes turn phone, player and video
                            // together even for a vertical video and
                            // even with the system rotation lock on;
                            // حر follows the phone's own movement.
                            activity?.requestedOrientation =
                                orientationRequest(rotationMode)
                            showIndicator(
                                when (rotationMode) {
                                    0 -> "التدوير: عمودي ثابت"
                                    1 -> "التدوير: أفقي ثابت"
                                    else -> "التدوير: حر مع حركة الهاتف"
                                },
                            )
                        },
                    ) {
                        // Screen glyph in the current state's shape.
                        Box(
                            Modifier
                                .size(
                                    width = if (rotationMode == 0) 13.dp else 22.dp,
                                    height = if (rotationMode == 0) 22.dp else 13.dp,
                                )
                                .clip(RoundedCornerShape(3.dp))
                                .border(2.dp, Color.White, RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (rotationMode == 2) {
                                ZText(
                                    "↻", color = Color.White, size = 11.sp,
                                    weight = FontWeight.Bold, maxLines = 1,
                                )
                            }
                        }
                    }
                    if (toolsCollapsed) {
                        CircleTool("قفل", circle = circle, onClick = {
                            locked = true
                            PlayerPrefs.locked = true
                            unlockShown = false
                        }) { ZIcon(LineIcon.Lock, Color.White, 22.dp) }
                    }
                    CircleTool("كتم", active = muted, circle = circle, onClick = { toggleMute() }) {
                        PlayerGlyph(if (muted) Glyph.Mute else Glyph.Volume, Color.White, 23.dp)
                    }
                    CircleTool(
                        "لتشغيل في الخلفية", active = bgAudio, circle = circle, onClick = {
                            bgAudio = !bgAudio
                            PlayerPrefs.backgroundAudio = bgAudio
                            showIndicator(
                                if (bgAudio) "سيستمر الصوت عند إغلاق المشغّل"
                                else "خلفية الصوت متوقفة",
                            )
                        },
                    ) { ZIcon(LineIcon.Music, Color.White, 23.dp) }
                    CircleTool(
                        "سرعة " + speedLabel(speed),
                        active = speed != 1f, circle = circle,
                        onClick = { otherPage = OtherPage.Speed },
                    ) {
                        ZText(
                            speedLabel(speed).uppercase(), color = Color.White, size = 14.sp,
                            weight = FontWeight.Bold, maxLines = 1,
                        )
                    }
                    if (!toolsCollapsed) {
                        CircleTool("قفل", circle = circle, onClick = {
                            locked = true
                            PlayerPrefs.locked = true
                            unlockShown = false
                        }) { ZIcon(LineIcon.Lock, Color.White, 22.dp) }
                    }
                }

                // Scrub preview frame above the progress bar.
                scrub?.let { fraction ->
                    Column(
                        Modifier.align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xB3000000))
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        scrubFrame?.let { frame ->
                            Image(
                                frame.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(width = 168.dp, height = 96.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        ZText(
                            playerTime((fraction * duration).toInt()) + " / " + playerTime(duration),
                            color = Color.White, size = 14.sp, weight = FontWeight.Bold,
                        )
                    }
                }
                // Progress as the reference: current time at the left,
                // total at the right, thin bar between — forced LTR so
                // RTL never mirrors the clocks or clips a "-14:".
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ZText(
                        playerTime(scrub?.let { (it * duration).toInt() } ?: position),
                        Modifier.widthIn(min = 44.dp),
                        color = Color.White, size = 13.sp, weight = FontWeight.SemiBold,
                        maxLines = 1, align = TextAlign.Center,
                    )
                    BoxWithConstraints(Modifier.weight(1f).height(36.dp)) {
                        ThinSlider(
                            fraction = scrub ?: if (duration > 0) {
                                (position.toFloat() / duration).coerceIn(0f, 1f)
                            } else 0f,
                            onChange = { scrub = it },
                            onFinished = {
                                scrub?.let { seekToMs((it * duration).toInt()) }
                                scrub = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // Draggable A/B markers on the bar itself (1.8.1).
                        if (duration > 0 && (abBar || abA != null)) {
                            val barW = maxWidth
                            listOf("A" to abA, "B" to abB).forEach { (label, point) ->
                                if (point != null) {
                                    var markerDrag by remember(label) {
                                        mutableFloatStateOf(point.toFloat() / duration)
                                    }
                                    LaunchedEffect(point) {
                                        markerDrag = point.toFloat() / duration
                                    }
                                    Box(
                                        Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(
                                                start = (barW * markerDrag.coerceIn(0f, 1f) - 14.dp)
                                                    .coerceAtLeast(0.dp),
                                            )
                                            .size(28.dp).clip(CircleShape)
                                            .background(Color(0xFF6543E8))
                                            .border(1.5.dp, Color.White, CircleShape)
                                            .pointerInput(label, duration) {
                                                detectDragGestures(
                                                    onDragEnd = {
                                                        val ms = abPointFromFraction(
                                                            markerDrag, duration,
                                                        )
                                                        if (label == "A") {
                                                            abA = ms
                                                            if (abB != null && (abB ?: 0) <= ms) {
                                                                abB = null
                                                            }
                                                        } else {
                                                            abB = ms
                                                            if (abA != null && ms <= (abA ?: 0)) {
                                                                abA = null
                                                            }
                                                        }
                                                        showIndicator(
                                                            "نقطة $label عند " + playerTime(ms),
                                                        )
                                                    },
                                                ) { change, drag ->
                                                    change.consume()
                                                    val barPx = with(density) {
                                                        barW.toPx()
                                                    }.coerceAtLeast(1f)
                                                    markerDrag = (markerDrag +
                                                        drag.x / barPx).coerceIn(0f, 1f)
                                                }
                                            }
                                            .semantics {
                                                contentDescription =
                                                    "علامة $label، اسحب لتحديدها"
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ZText(
                                            label, color = Color.White, size = 12.sp,
                                            weight = FontWeight.Bold, maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    ZText(
                        playerTime(duration),
                        Modifier.widthIn(min = 44.dp),
                        color = Color(0xCCFFFFFF), size = 13.sp, maxLines = 1,
                        align = TextAlign.Center,
                    )
                }
                }
                if (abBar || abA != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ZText(
                            "AB: " + (abA?.let { playerTime(it) } ?: "—") + " ← " +
                                (abB?.let { playerTime(it) } ?: "—"),
                            color = Color(0xFFB7A6FF), size = 12.5.sp, maxLines = 1,
                            weight = FontWeight.Bold,
                        )
                        SoftButton("تحديد A هنا", {
                            abA = scrub?.let { (it * duration).toInt() } ?: position
                            if (abB != null && (abB ?: 0) <= (abA ?: 0)) abB = null
                            showIndicator("نقطة A عند " + playerTime(abA ?: 0))
                        })
                        SoftButton("تحديد B هنا", {
                            val at = scrub?.let { (it * duration).toInt() } ?: position
                            if (abA == null || at > (abA ?: 0)) {
                                abB = at
                                showIndicator(
                                    if (abA != null) "تكرار AB يعمل"
                                    else "نقطة B عند " + playerTime(at),
                                )
                            } else {
                                Toast.makeText(
                                    context, "نقطة B لازم تكون بعد A",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        })
                        if (abA != null || abB != null) {
                            SoftButton("مسح", {
                                abA = null; abB = null
                                showIndicator("توقف تكرار AB")
                            })
                        }
                    }
                }
                // Transport as the reference organises it: portrait is
                // lock / next / play / previous / aspect (RTL first is
                // rightmost); landscape adds ±10 and speed. Portrait
                // never squeezes eight buttons into the width.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PlayerBarButton("قفل الشاشة", onClick = {
                        locked = true
                        PlayerPrefs.locked = true
                        unlockShown = false
                    }) { ZIcon(LineIcon.Lock, Color.White, 21.dp) }
                    if (landscape) {
                        PlayerBarButton("تقديم 10 ثوانٍ", onClick = { seekBy(10_000, side = 1) }) {
                            ZText("10+", color = Color.White, size = 13.sp, weight = FontWeight.Bold)
                        }
                    }
                    PlayerBarButton(
                        "التالي",
                        enabled = index < playlist.lastIndex,
                        onClick = { goTo(index + 1) },
                    ) {
                        PlayerGlyph(
                            Glyph.Prev,
                            if (index < playlist.lastIndex) Color.White else Color(0x66FFFFFF),
                            22.dp,
                        )
                    }
                    Box(
                        Modifier.size(if (landscape) 58.dp else 56.dp)
                            .clip(CircleShape).background(Color(0xFF6543E8))
                            .border(1.dp, Color(0xFF8A6CFF), CircleShape)
                            .clickable(role = Role.Button, onClick = { togglePlay() })
                            .semantics {
                                contentDescription = if (playing) "إيقاف" else "تشغيل"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (playing) {
                            ZIcon(LineIcon.Pause, Color.White, 28.dp)
                        } else {
                            ZIcon(LineIcon.PlayFill, Color.White, 30.dp)
                        }
                    }
                    PlayerBarButton(
                        "السابق", enabled = index > 0, onClick = { goTo(index - 1) },
                    ) {
                        PlayerGlyph(
                            Glyph.Next,
                            if (index > 0) Color.White else Color(0x66FFFFFF), 22.dp,
                        )
                    }
                    if (landscape) {
                        PlayerBarButton("تأخير 10 ثوانٍ", onClick = { seekBy(-10_000, side = -1) }) {
                            ZText("10-", color = Color.White, size = 13.sp, weight = FontWeight.Bold)
                        }
                        PlayerBarButton("السرعة", active = speed != 1f, onClick = {
                            otherPage = OtherPage.Speed
                        }) {
                            ZText(
                                speedLabel(speed), color = Color.White, size = 12.sp,
                                weight = FontWeight.Bold, maxLines = 1,
                            )
                        }
                    }
                    PlayerBarButton(
                        "أبعاد الشاشة: " + listOf("احتواء", "ملء", "قصّ")[aspect],
                        active = aspect != 0,
                        onClick = {
                            aspect = (aspect + 1) % 3
                            playerPrefs.edit().putInt("aspect", aspect).apply()
                            showIndicator("أبعاد الشاشة: " + listOf("احتواء", "ملء", "قصّ")[aspect])
                        },
                    ) { PlayerGlyph(Glyph.Expand, Color.White, 21.dp) }
                }
            }
        }

        if (locked) {
            Box(
                Modifier.fillMaxSize().clickable { unlockShown = true },
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (unlockShown) {
                    Column(
                        Modifier.padding(bottom = 36.dp)
                            .clip(RoundedCornerShape(18.dp)).background(Color(0xB3000000))
                            .padding(horizontal = 22.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ZIcon(LineIcon.Lock, Color.White, 28.dp)
                        ZText(
                            stringResource(R.string.viewer_locked_hint),
                            color = Color.White, size = 14.sp,
                        )
                        SoftButton(stringResource(R.string.viewer_unlock), {
                            locked = false
                            PlayerPrefs.locked = false
                            unlockShown = false
                            controlsVisible = true
                        })
                    }
                } else {
                    ZIcon(
                        LineIcon.Lock, Color(0x99FFFFFF), 22.dp,
                        Modifier.padding(bottom = 28.dp),
                    )
                }
            }
        }
    }

    if (showPlaylist) {
        ZSheet(onDismiss = { showPlaylist = false }, label = "قائمة التشغيل") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetTitle("قائمة التشغيل") { SheetClose { showPlaylist = false } }
                ZText(
                    "${playlist.size} فيديو من مكتبة نزّلها",
                    size = 13.sp, color = Z.colors.muted,
                )
                LazyColumn(
                    Modifier.height(400.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(playlist) { item ->
                        val current = item.id == download.id
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (current) Z.colors.sel else Z.colors.surface)
                                .border(
                                    1.dp,
                                    if (current) Z.colors.accent else Z.colors.line,
                                    RoundedCornerShape(16.dp),
                                )
                                .clickable {
                                    showPlaylist = false
                                    if (!current) ViewerBus.current.value = item
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DownloadThumb(item, Z.colors.sunken, Z.colors.accent, size = 56.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                ZText(
                                    item.name, size = 14.sp, maxLines = 1,
                                    weight = if (current) FontWeight.Bold else FontWeight.Medium,
                                )
                                ZText(
                                    Units.size(item.total ?: item.done, units) +
                                        (item.video?.choice?.substringBefore(" · ")
                                            ?.let { " · $it" } ?: ""),
                                    size = 12.5.sp, color = Z.colors.muted, maxLines = 1,
                                )
                            }
                            if (current) {
                                ZIcon(
                                    if (playing) LineIcon.Pause else LineIcon.PlayFill,
                                    Z.colors.accent, 24.dp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pipProblem) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pipProblem = false },
            title = { ZText("النافذة العائمة ما اشتغلت", size = 17.sp, weight = FontWeight.Bold) },
            text = {
                ZText(
                    "غالبًا النافذة العائمة (PiP) مقفولة لنزّلها من إعدادات النظام. " +
                        "افتح الإعداد وفعّلها، ثم ارجع واضغط «تشغيل نافذة» مرة ثانية.",
                    size = 14.sp,
                )
            },
            confirmButton = {
                SoftButton("فتح إعداد النافذة العائمة", {
                    pipProblem = false
                    runCatching {
                        context.startActivity(
                            Intent(
                                "android.settings.PICTURE_IN_PICTURE_SETTINGS",
                                Uri.parse("package:" + context.packageName),
                            ),
                        )
                    }.onFailure {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + context.packageName),
                                ),
                            )
                        }
                    }
                })
            },
            dismissButton = {
                SoftButton("إغلاق", { pipProblem = false })
            },
        )
    }

    otherPage?.let { page ->
        PlayerOtherSheet(
            download = download,
            state = SheetState(
                page = page,
                muted = muted,
                night = night,
                mirror = mirror,
                bgAudio = bgAudio,
                bgOther = BackgroundAudio.downloadId?.let { it != download.id } == true,
                favorite = favorite,
                bookmarkMs = bookmarkMs,
                aspect = aspect,
                repeat = repeatMode,
                abA = abA,
                abB = abB,
                sleepMinutes = sleepMinutes,
                sleepEnd = sleepEnd,
                eqPreset = eqPreset,
                filter = filter,
                speed = speed,
                brightness = brightness,
                volume = volumeFraction,
                cuesCount = cues.size,
                cuesOn = cuesOn,
                subOffsetMs = subOffsetMs,
                audioTracks = audioTracks,
                audioSelected = audioSelected,
                position = position,
                duration = duration,
                videoW = videoW,
                videoH = videoH,
                quality = quality,
                snapshotOn = snapshotOn,
            ),
            actions = SheetActions(
                onPage = { otherPage = it },
                onClose = { otherPage = null },
                onEdit = { otherPage = null; showTools = true },
                onShare = { shareFile(context, download) },
                onOpenOther = { openInOtherApp(context, download) },
                onSnapshot = { snapshot() },
                onLock = {
                    otherPage = null
                    locked = true
                    PlayerPrefs.locked = true
                    unlockShown = false
                },
                onPip = { otherPage = null; enterPip() },
                onToggleBg = {
                    bgAudio = !bgAudio
                    PlayerPrefs.backgroundAudio = bgAudio
                    showIndicator(
                        if (bgAudio) "سيستمر الصوت عند إغلاق المشغّل" else "خلفية الصوت متوقفة",
                    )
                },
                onStopBg = { BackgroundAudio.stop(context) },
                onToggleFavorite = {
                    favorite = !favorite
                    playerPrefs.edit().putBoolean("fav_" + download.id, favorite).apply()
                    showIndicator(if (favorite) "أُضيف للمفضلة" else "أُزيل من المفضلة")
                },
                onSaveBookmark = {
                    bookmarkMs = position
                    playerPrefs.edit().putInt("mark_" + download.id, position).apply()
                    showIndicator("حُفظت الإشارة عند " + playerTime(position))
                },
                onGoBookmark = {
                    bookmarkMs?.let { seekToMs(it) }
                    otherPage = null
                },
                onClearBookmark = {
                    bookmarkMs = null
                    playerPrefs.edit().remove("mark_" + download.id).apply()
                },
                onDeleteFile = {
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.delete(uri, null, null) > 0
                            }.getOrDefault(false)
                        }
                        if (deleted) {
                            context.downloads.remove(download.id)
                            otherPage = null
                            ViewerBus.current.value = null
                            Toast.makeText(context, "حُذف الملف", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                context,
                                "ما قدرنا نحذف الملف من هنا؛ جرّب مدير الملفات",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
                onRemoveFromList = {
                    context.downloads.remove(download.id)
                    otherPage = null
                    ViewerBus.current.value = null
                },
                onFilter = {
                    filter = it
                    playerPrefs.edit().putInt("filter", it).apply()
                },
                onRepeat = {
                    repeatMode = it
                    playerPrefs.edit().putInt("repeat2", it).apply()
                },
                onBrightness = { setBrightnessValue(it) },
                onVolume = { setVolumeValue(it) },
                onToggleMute = { toggleMute() },
                onToggleNight = { night = !night },
                onToggleMirror = { mirror = !mirror },
                onAudioTrack = { track ->
                    val ok = runCatching {
                        val group = mp.currentTracks.groups
                            .filter { it.type == C.TRACK_TYPE_AUDIO }[track]
                        mp.trackSelectionParameters = mp.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(
                                androidx.media3.common.TrackSelectionOverride(
                                    group.mediaTrackGroup, 0,
                                ),
                            ).build()
                    }.isSuccess
                    if (ok) {
                        audioSelected = track
                        showIndicator("المقطع الصوتي ${track + 1}")
                    } else {
                        Toast.makeText(
                            context, "ما قدرنا نبدّل المقطع الصوتي", Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onPickSubtitle = { subtitlePicker.launch(arrayOf("*/*")) },
                onToggleCues = { cuesOn = !cuesOn },
                onSubOffset = {
                    subOffsetMs = it.coerceIn(-10_000, 10_000)
                    playerPrefs.edit().putInt("suboff_" + download.id, subOffsetMs).apply()
                },
                onSleep = { minutes, end ->
                    sleepMinutes = minutes
                    sleepEnd = end
                    showIndicator(
                        when {
                            end -> "سيتوقف عند نهاية الفيديو"
                            minutes > 0 -> "مؤقّت النوم: $minutes دقيقة"
                            else -> "مؤقّت النوم متوقف"
                        },
                    )
                },
                onEq = { applyEq(it) },
                onAb = {
                    when {
                        abA == null -> {
                            abA = position
                            showIndicator("نقطة A عند " + playerTime(position))
                        }
                        abB == null -> {
                            if (position > (abA ?: 0)) {
                                abB = position
                                showIndicator("تكرار AB يعمل")
                            } else {
                                Toast.makeText(
                                    context,
                                    "نقطة B لازم تكون بعد A",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        else -> {
                            abA = null
                            abB = null
                            showIndicator("توقف تكرار AB")
                        }
                    }
                },
                onAbClear = { abA = null; abB = null },
                onSpeed = { s ->
                    if (!applySpeedValue(s)) {
                        Toast.makeText(context, R.string.viewer_error, Toast.LENGTH_SHORT).show()
                    }
                },
                onAspect = {
                    aspect = it
                    playerPrefs.edit().putInt("aspect", it).apply()
                },
                onRetry = {
                    startAt = position
                    prepared = false
                    otherPage = null
                    preparePlayer()
                },
                onCopyDetails = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText(
                            "player",
                            download.name + " · " + (quality ?: "") + " · " +
                                playerTime(duration) + " · " +
                                Units.size(download.total ?: download.done, units),
                        ),
                    )
                    Toast.makeText(context, "نُسخت التفاصيل", Toast.LENGTH_SHORT).show()
                },
                onToggleSnapshot = {
                    snapshotOn = !snapshotOn
                    playerPrefs.edit().putBoolean("snapshot", snapshotOn).apply()
                },
            ),
            onDismiss = { otherPage = null },
        )
    }
    if (showTools) {
        VideoToolsSheet(download) { showTools = false }
    }
}

/** One cell of the «أخرى» grid: round icon, full name, state underneath. */
@Composable
private fun GridTool(
    label: String,
    sub: String? = null,
    active: Boolean = false,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val c = Z.colors
    Column(
        modifier.heightIn(min = 84.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(
                    when {
                        danger -> c.redBg
                        active -> c.accent
                        else -> c.sunken
                    },
                ),
            contentAlignment = Alignment.Center,
        ) { content() }
        ZText(
            label, size = 12.5.sp, maxLines = 2, align = TextAlign.Center,
            weight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (danger) c.red else c.ink,
        )
        if (sub != null) {
            ZText(
                sub, size = 11.sp, maxLines = 1, align = TextAlign.Center,
                color = if (active) c.accent else c.muted,
            )
        }
    }
}

@Composable
private fun ChoiceChips(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val c = Z.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { label ->
                    val i = options.indexOf(label)
                    val on = i == selected
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) c.accent else c.sunken)
                            .clickable(role = Role.Button) { onSelect(i) }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ZText(
                            label, size = 13.5.sp, maxLines = 2,
                            align = TextAlign.Center,
                            weight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) Color.White else c.ink,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LevelSlider(
    label: String,
    fraction: Float,
    onChange: (Float) -> Unit,
) {
    val c = Z.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZText(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.SemiBold)
            ZText(
                "${(fraction * 100).roundToInt()}%",
                size = 15.sp, weight = FontWeight.Bold, color = c.accent,
            )
        }
        ThinSlider(
            fraction = fraction,
            onChange = onChange,
            active = c.accent,
            inactive = c.sunken,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PropertyRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ZText(label, size = 13.5.sp, color = Z.colors.muted)
        ZText(
            value, Modifier.weight(1f), size = 14.sp,
            weight = FontWeight.Medium, align = TextAlign.End,
        )
    }
}

/**
 * «أخرى» (1.7): the full tool grid in Nazzilha's identity, with a page
 * per tool. Only real tools: no cast, no fake quality enhancement, and
 * HW/SW decoding explained as it is.
 */
@Composable
private fun PlayerOtherSheet(
    download: Download,
    state: SheetState,
    actions: SheetActions,
    onDismiss: () -> Unit,
) {
    val c = Z.colors
    val units = sizeUnits()
    val titles = mapOf(
        OtherPage.Grid to "أدوات المشغّل",
        OtherPage.Filter to "مرشح ألوان",
        OtherPage.Properties to "الخصائص",
        OtherPage.Instructions to "التعليمات",
        OtherPage.Problem to "مشكلة في التشغيل",
        OtherPage.Decoder to "فك التشفير HW/SW",
        OtherPage.Repeat to "التكرار",
        OtherPage.Levels to "السطوع والصوت",
        OtherPage.Audio to "المقطع الصوتي",
        OtherPage.Subtitle to "الترجمة",
        OtherPage.Sleep to "مؤقّت النوم",
        OtherPage.Equalizer to "معادل الصوت",
        OtherPage.Ab to "تكرار AB",
        OtherPage.Speed to "سرعة التشغيل",
        OtherPage.Aspect to "أبعاد الشاشة",
        OtherPage.Bookmark to "إشارة مرجعية",
        OtherPage.Delete to "حذف",
    )
    ZSheet(onDismiss = onDismiss, label = titles[state.page] ?: "أدوات المشغّل") {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.page != OtherPage.Grid) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .clickable(role = Role.Button) { actions.onPage(OtherPage.Grid) }
                            .semantics { contentDescription = "رجوع للأدوات" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(c.sunken),
                            contentAlignment = Alignment.Center,
                        ) { ZIcon(LineIcon.Back, c.ink, 20.dp) }
                    }
                }
                ZText(
                    titles[state.page] ?: "", Modifier.weight(1f),
                    size = 19.sp, weight = FontWeight.Bold,
                )
                SheetClose(onDismiss)
            }

            when (state.page) {
                OtherPage.Grid -> {
                    val repeatNames = REPEAT_SHORT
                    // Screenshot grouping and order; cast («إرسال» لشاشة)
                    // and quality-enhancement are absent because they
                    // would not work here — no fake buttons.
                    val groups: List<Pair<String?, List<@Composable (Modifier) -> Unit>>> = listOf(
                        null to listOf(
                            { m ->
                                GridTool(
                                    "مقطع صوتي",
                                    if (state.audioTracks.size > 1) {
                                        "${state.audioTracks.size} مقاطع"
                                    } else "مقطع واحد",
                                    modifier = m,
                                    onClick = { actions.onPage(OtherPage.Audio) },
                                ) { ZIcon(LineIcon.AudioBars, c.accent, 23.dp) }
                            },
                            { m ->
                                GridTool(
                                    "العنوان الفرعي",
                                    when {
                                        state.cuesCount == 0 -> "اختر ملفًا"
                                        state.cuesOn -> "ظاهرة"
                                        else -> "مخفية"
                                    },
                                    active = state.cuesOn && state.cuesCount > 0, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Subtitle) },
                                ) {
                                    ZIcon(
                                        LineIcon.Subtitles,
                                        if (state.cuesOn && state.cuesCount > 0) {
                                            Color.White
                                        } else c.accent,
                                        23.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "لتشغيل في الخلفية",
                                    if (state.bgAudio) "تعمل" else "متوقفة",
                                    active = state.bgAudio, modifier = m,
                                    onClick = actions.onToggleBg,
                                ) {
                                    ZIcon(
                                        LineIcon.Music,
                                        if (state.bgAudio) Color.White else c.accent, 23.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool("تشغيل نافذة", "PiP", modifier = m, onClick = actions.onPip) {
                                    PlayerGlyph(Glyph.Pip, c.accent, 24.dp)
                                }
                            },
                            { m ->
                                GridTool(
                                    "حذف", danger = true, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Delete) },
                                ) { PlayerGlyph(Glyph.Trash, c.red, 24.dp) }
                            },
                            { m ->
                                GridTool(
                                    "الإشارة المرجعية",
                                    state.bookmarkMs?.let { playerTime(it) } ?: "غير محفوظة",
                                    active = state.bookmarkMs != null, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Bookmark) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Bookmark,
                                        if (state.bookmarkMs != null) Color.White else c.accent,
                                        24.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "المفضلة", if (state.favorite) "في المفضلة" else null,
                                    active = state.favorite, modifier = m,
                                    onClick = actions.onToggleFavorite,
                                ) {
                                    ZIcon(
                                        if (state.favorite) LineIcon.StarFilled else LineIcon.Star,
                                        if (state.favorite) Color.White else c.accent, 23.dp,
                                    )
                                }
                            },
                        ),
                        "خيار التشغيل" to listOf(
                            { m ->
                                GridTool(
                                    "كرر AB",
                                    when {
                                        state.abB != null -> "يعمل"
                                        state.abA != null -> "حدّد B"
                                        else -> "متوقف"
                                    },
                                    active = state.abA != null, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Ab) },
                                ) {
                                    ZText(
                                        "AB", size = 15.sp, weight = FontWeight.Bold,
                                        color = if (state.abA != null) Color.White else c.accent,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "هدف التعادل", state.eqPreset,
                                    active = state.eqPreset != "طبيعي", modifier = m,
                                    onClick = { actions.onPage(OtherPage.Equalizer) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Equalizer,
                                        if (state.eqPreset != "طبيعي") Color.White else c.accent,
                                        24.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "مؤقّت",
                                    when {
                                        state.sleepEnd -> "نهاية الفيديو"
                                        state.sleepMinutes > 0 -> "${state.sleepMinutes} دقيقة"
                                        else -> "متوقف"
                                    },
                                    active = state.sleepEnd || state.sleepMinutes > 0, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Sleep) },
                                ) {
                                    ZIcon(
                                        LineIcon.Clock,
                                        if (state.sleepEnd || state.sleepMinutes > 0) {
                                            Color.White
                                        } else c.accent,
                                        23.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "التكرار", repeatNames[state.repeat] + " · " + REPEAT_DESCRIPTIONS[state.repeat],
                                    active = state.repeat != 0, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Repeat) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Repeat,
                                        if (state.repeat != 0) Color.White else c.accent, 24.dp,
                                    )
                                }
                            },
                        ),
                        null to listOf(
                            { m ->
                                GridTool("تعديل", "قص وتحويل", modifier = m, onClick = actions.onEdit) {
                                    PlayerGlyph(Glyph.Edit, c.accent, 24.dp)
                                }
                            },
                            { m ->
                                GridTool(
                                    "مرشح الألوان", FILTERS[state.filter].first,
                                    active = state.filter != 0, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Filter) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Filter,
                                        if (state.filter != 0) Color.White else c.accent, 24.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool("شارك", modifier = m, onClick = actions.onShare) {
                                    ZIcon(LineIcon.Share, c.accent, 23.dp)
                                }
                            },
                            { m ->
                                GridTool(
                                    "أخرى", "الخصائص", modifier = m,
                                    onClick = { actions.onPage(OtherPage.Properties) },
                                ) { ZIcon(LineIcon.MoreVertical, c.accent, 23.dp) }
                            },
                        ),
                        "فك التشفير" to listOf(
                            { m ->
                                GridTool(
                                    "فك التشفير", "HW يعمل", modifier = m,
                                    onClick = { actions.onPage(OtherPage.Decoder) },
                                ) { PlayerGlyph(Glyph.Decoder, c.accent, 24.dp) }
                            },
                            { m ->
                                GridTool("لقطة شاشة", modifier = m, onClick = actions.onSnapshot) {
                                    PlayerGlyph(Glyph.Camera, c.accent, 24.dp)
                                }
                            },
                            { m ->
                                GridTool(
                                    "السرعة", speedLabel(state.speed),
                                    active = state.speed != 1f, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Speed) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Gauge,
                                        if (state.speed != 1f) Color.White else c.accent, 24.dp,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "أبعاد الشاشة",
                                    listOf("احتواء", "ملء", "قصّ")[state.aspect],
                                    active = state.aspect != 0, modifier = m,
                                    onClick = { actions.onPage(OtherPage.Aspect) },
                                ) {
                                    PlayerGlyph(
                                        Glyph.Expand,
                                        if (state.aspect != 0) Color.White else c.accent, 24.dp,
                                    )
                                }
                            },
                        ),
                        "أدوات إضافية" to listOf(
                            { m ->
                                GridTool(
                                    "السطوع والصوت",
                                    "${(state.brightness * 100).roundToInt()}% · " +
                                        "${(state.volume * 100).roundToInt()}%",
                                    modifier = m,
                                    onClick = { actions.onPage(OtherPage.Levels) },
                                ) { ZIcon(LineIcon.Sun, c.accent, 23.dp) }
                            },
                            { m ->
                                GridTool(
                                    "التعليمات", modifier = m,
                                    onClick = { actions.onPage(OtherPage.Instructions) },
                                ) {
                                    ZText(
                                        "؟", size = 24.sp,
                                        weight = FontWeight.Bold, color = c.accent,
                                    )
                                }
                            },
                            { m ->
                                GridTool(
                                    "مشكلة تشغيل", modifier = m,
                                    onClick = { actions.onPage(OtherPage.Problem) },
                                ) { ZIcon(LineIcon.ShieldAlert, c.accent, 23.dp) }
                            },
                            { m ->
                                GridTool("قفل الشاشة", modifier = m, onClick = actions.onLock) {
                                    ZIcon(LineIcon.Lock, c.accent, 23.dp)
                                }
                            },
                            { m ->
                                GridTool(
                                    "فتح بتطبيق آخر", modifier = m,
                                    onClick = actions.onOpenOther,
                                ) { ZIcon(LineIcon.Globe, c.accent, 23.dp) }
                            },
                        ),
                    )
                    groups.forEach { (heading, tools) ->
                        if (heading != null) {
                            ZText(
                                heading, size = 15.sp, weight = FontWeight.Bold,
                                color = c.muted,
                            )
                        }
                        tools.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                row.forEach { tool -> tool(Modifier.weight(1f)) }
                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    if (state.bgOther) {
                        QuietButton(
                            "إيقاف صوت الخلفية لفيديو آخر",
                            actions.onStopBg, Modifier.fillMaxWidth(),
                        )
                    }
                    ZText(
                        "كل أداة هنا تعمل فعليًا؛ «إرسال» لشاشة و«تحسين الجودة» " +
                            "غير موجودين لأنهما لا يعملان هنا، بدل أزرار وهمية.",
                        size = 12.5.sp, color = c.muted,
                    )
                }

                OtherPage.Filter -> {
                    ZText(
                        "مرشح لوني فعلي فوق الصورة، يبقى محفوظًا للفيديوهات التالية.",
                        size = 13.5.sp, color = c.muted,
                    )
                    ChoiceChips(FILTERS.map { it.first }, state.filter, actions.onFilter)
                    ToolRow("الوضع الليلي (تعتيم إضافي)", state.night) { actions.onToggleNight() }
                    ToolRow("مرآة", state.mirror) { actions.onToggleMirror() }
                }

                OtherPage.Properties -> {
                    val dateFormat = remember {
                        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.ROOT)
                    }
                    PropertyRow("الاسم", download.name)
                    PropertyRow("الحجم", Units.size(download.total ?: download.done, units))
                    if (state.duration > 0) PropertyRow("المدة", playerTime(state.duration))
                    if (state.videoW > 0 && state.videoH > 0) {
                        PropertyRow("الدقة", "${state.videoW}×${state.videoH}")
                    }
                    state.quality?.let { PropertyRow("الجودة المختارة", it) }
                    PropertyRow(
                        "الصيغة",
                        download.name.substringAfterLast('.', "").uppercase()
                            .ifBlank { "غير معروفة" },
                    )
                    videoHubPlatform(download)?.let { PropertyRow("المصدر", it.title) }
                    download.addedAt?.let {
                        PropertyRow("أُضيف", dateFormat.format(Date(it)))
                    }
                    download.finishedAt?.let {
                        PropertyRow("اكتمل", dateFormat.format(Date(it)))
                    }
                    PropertyRow("مكان الحفظ", "Download/Nazzilha في مجلد نوعه")
                    PropertyRow("الترجمة", if (state.cuesCount > 0) "موجودة" else "لا ترجمة مرافقة")
                    QuietButton("نسخ التفاصيل", actions.onCopyDetails, Modifier.fillMaxWidth())
                }

                OtherPage.Instructions -> {
                    val lines = listOf(
                        "نقرة واحدة: إظهار الأدوات أو إخفاؤها، وتختفي وحدها أثناء التشغيل.",
                        "نقرتان على الطرف: تقديم أو رجوع 10 ثوانٍ، وفي الوسط تشغيل وإيقاف.",
                        "سحب عمودي يسار الشاشة: السطوع، ويمينها: الصوت، مع مؤشر ونسبة.",
                        "سحب عمودي في الوسط: الفيديو التالي أو السابق من مكتبتك.",
                        "ضغط مطوّل: سرعة مؤقتة، وترجع سرعتك عند رفع إصبعك.",
                        "اسحب شريط التقدم لمعاينة الإطار والوقت قبل الإفلات.",
                        "قفل الشاشة يمنع اللمسات العرضية؛ انقر لإظهار زر الفتح.",
                        "موضعك وسرعتك وسطوعك محفوظة عند إغلاق الفيديو وفتحه.",
                    )
                    lines.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier.padding(top = 7.dp).size(7.dp)
                                    .clip(CircleShape).background(c.accent),
                            )
                            ZText(line, Modifier.weight(1f), size = 14.5.sp)
                        }
                    }
                }

                OtherPage.Problem, OtherPage.Decoder -> {
                    if (state.page == OtherPage.Decoder) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.weight(1f).heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(28.dp)).background(c.accent)
                                    .semantics { contentDescription = "فك التشفير HW يعمل" },
                                contentAlignment = Alignment.Center,
                            ) {
                                ZText(
                                    "فك التشفير HW", color = Color.White, size = 14.5.sp,
                                    weight = FontWeight.Bold, maxLines = 1,
                                )
                            }
                            Box(
                                Modifier.weight(1f).heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(28.dp)).background(c.sunken)
                                    .semantics {
                                        contentDescription =
                                            "فك التشفير SW غير متاح داخل نزّلها"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ZText(
                                    "حفك التشفير SW", color = c.muted, size = 14.5.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                        ToolRow("لقطة شاشة (زر الكاميرا الجانبي)", state.snapshotOn) {
                            actions.onToggleSnapshot()
                        }
                    }
                    ZText(
                        if (state.page == OtherPage.Decoder) {
                            "المشغّل الداخلي (Media3) يفتح حاويات MP4 وMKV وWEBM وMOV وTS و3GP، " +
                                "والصوت MP3 وM4A وAAC وOGG وOPUS وFLAC وWAV. فكّ الترميز نفسه من جهازك (HW) — " +
                                "سريع ويوفّر البطارية. صيغ AVI وFLV وWMV وWMA لا حاوية لها هنا، " +
                                "ولن نضع زر فك برمجي (SW) يدّعي ما لا يعمل."
                        } else {
                            "إن توقّف الفيديو أو ظهرت الصورة بلا صوت، فغالبًا ترميزه لا يدعمه جهازك (HW) " +
                                "أو حاويته غير مدعومة هنا (مثل AVI وFLV). جرّب إعادة المحاولة، " +
                                "أو افتحه بتطبيق آخر، أو نزّله بجودة أو صيغة أخرى مثل MP4."
                        },
                        size = 14.5.sp,
                    )
                    PropertyRow("الملف", download.name)
                    state.quality?.let { PropertyRow("الجودة", it) }
                    if (state.videoW > 0) {
                        PropertyRow("الدقة", "${state.videoW}×${state.videoH}")
                    }
                    MainButton("إعادة المحاولة", actions.onRetry, Modifier.fillMaxWidth())
                    QuietButton("فتح بتطبيق آخر", actions.onOpenOther, Modifier.fillMaxWidth())
                    QuietButton("نسخ تفاصيل المشكلة", actions.onCopyDetails, Modifier.fillMaxWidth())
                }

                OtherPage.Repeat -> {
                    ZText("وضع التكرار", size = 15.sp, weight = FontWeight.SemiBold)
                    // Segmented bar as in the screenshots (RTL order):
                    // متسلسل، مرة واحدة 1، عشوائي، متواصل، بدون.
                    val segments = listOf(3, 1, 4, 2, 0)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                            .background(c.sunken).padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        segments.forEach { mode ->
                            val on = state.repeat == mode
                            Column(
                                Modifier.weight(1f).heightIn(min = 68.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(if (on) c.accent else Color.Transparent)
                                    .clickable(role = Role.Button) { actions.onRepeat(mode) }
                                    .semantics {
                                        contentDescription =
                                            REPEAT_SHORT[mode] + " — " + REPEAT_DESCRIPTIONS[mode]
                                    }
                                    .padding(horizontal = 2.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                PlayerGlyph(
                                    Glyph.Repeat,
                                    if (on) Color.White else c.muted, 18.dp,
                                )
                                ZText(
                                    REPEAT_SHORT[mode], size = 12.sp, maxLines = 1,
                                    align = TextAlign.Center,
                                    weight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    color = if (on) Color.White else c.ink,
                                )
                                ZText(
                                    REPEAT_DESCRIPTIONS[mode], size = 9.5.sp, maxLines = 2,
                                    align = TextAlign.Center,
                                    color = if (on) Color(0xE6FFFFFF) else c.muted,
                                )
                            }
                        }
                    }
                    ZText(
                        "المختار الآن: " + REPEAT_LABELS[state.repeat] + ". اختيارك محفوظ.",
                        size = 13.sp, color = c.muted,
                    )
                    LevelSlider("سطوع", state.brightness, actions.onBrightness)
                    LevelSlider("الصوت", state.volume, actions.onVolume)
                }

                OtherPage.Levels -> {
                    LevelSlider("السطوع", state.brightness, actions.onBrightness)
                    LevelSlider("الصوت", state.volume, actions.onVolume)
                    ToolRow("كتم الصوت", state.muted) { actions.onToggleMute() }
                    ToolRow("الوضع الليلي (تعتيم)", state.night) { actions.onToggleNight() }
                    ZText(
                        "نفس التحكم بالسحب العمودي على طرفي الشاشة أثناء المشاهدة.",
                        size = 13.sp, color = c.muted,
                    )
                }

                OtherPage.Audio -> {
                    if (state.audioTracks.size <= 1) {
                        ZText(
                            "هذا الملف فيه مقطع صوتي واحد، فلا شيء للتبديل بينه.",
                            size = 14.5.sp,
                        )
                    } else {
                        ZText(
                            "اختر المقطع الصوتي (لغة أو تعليق آخر إن وُجد بالملف):",
                            size = 14.sp, color = c.muted,
                        )
                        ChoiceChips(
                            state.audioTracks.indices.map { "صوت ${it + 1}" },
                            state.audioTracks.indexOf(state.audioSelected),
                        ) { actions.onAudioTrack(state.audioTracks[it]) }
                    }
                }

                OtherPage.Subtitle -> {
                    ZText(
                        when {
                            state.cuesCount == 0 ->
                                "لا ترجمة مرافقة لهذا الفيديو. اختر ملف SRT أو VTT من جهازك وستظهر متزامنة مع الصورة."
                            state.cuesOn -> "الترجمة ظاهرة ومتزامنة مع موضع التشغيل."
                            else -> "الترجمة موجودة لكنها مخفية."
                        },
                        size = 14.5.sp,
                    )
                    if (state.cuesCount > 0) {
                        ToolRow("إظهار الترجمة", state.cuesOn) { actions.onToggleCues() }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ZText("تزامن الترجمة", Modifier.weight(1f), size = 15.sp)
                            SoftButton("-0.5ث", { actions.onSubOffset(state.subOffsetMs - 500) })
                            ZText(
                                "%+.1fث".format(Locale.ROOT, state.subOffsetMs / 1000f),
                                size = 14.sp, weight = FontWeight.Bold, color = c.accent,
                            )
                            SoftButton("+0.5ث", { actions.onSubOffset(state.subOffsetMs + 500) })
                        }
                        if (state.subOffsetMs != 0) {
                            QuietButton(
                                "إعادة التزامن لصفر",
                                { actions.onSubOffset(0) }, Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    MainButton(
                        "اختيار ملف ترجمة SRT/VTT",
                        actions.onPickSubtitle, Modifier.fillMaxWidth(),
                        icon = LineIcon.Subtitles,
                    )
                }

                OtherPage.Sleep -> {
                    val options = listOf(0, 10, 15, 30, 45, 60)
                    ChoiceChips(
                        options.map { if (it == 0) "إيقاف" else "$it دقيقة" } + "نهاية الفيديو",
                        if (state.sleepEnd) options.size else options.indexOf(state.sleepMinutes),
                    ) { i ->
                        if (i == options.size) actions.onSleep(0, true)
                        else actions.onSleep(options[i], false)
                    }
                    ZText(
                        "عند انتهاء المؤقّت يتوقف التشغيل وحده، وموضعك يبقى محفوظًا.",
                        size = 13.sp, color = c.muted,
                    )
                }

                OtherPage.Equalizer -> {
                    val presets = listOf("طبيعي", "باس", "وضوح", "صوت بشري")
                    ChoiceChips(presets, presets.indexOf(state.eqPreset)) {
                        actions.onEq(presets[it])
                    }
                    ZText(
                        "معادل حقيقي على صوت هذا الفيديو؛ «طبيعي» يوقفه. يبقى يعمل بعد إغلاق هذه الورقة.",
                        size = 13.sp, color = c.muted,
                    )
                }

                OtherPage.Ab -> {
                    ZText(
                        when {
                            state.abB != null ->
                                "يُعاد المقطع من ${playerTime(state.abA ?: 0)} إلى ${playerTime(state.abB)} باستمرار."
                            state.abA != null ->
                                "نقطة A عند ${playerTime(state.abA)}. تقدّم بالفيديو ثم حدّد نقطة B."
                            else ->
                                "حدّد نقطة A عند بداية المقطع، ثم نقطة B عند نهايته، وسيُعاد بينهما."
                        },
                        size = 14.5.sp,
                    )
                    PropertyRow("الموضع الآن", playerTime(state.position))
                    MainButton(
                        when {
                            state.abA == null -> "تحديد نقطة A هنا"
                            state.abB == null -> "تحديد نقطة B هنا"
                            else -> "إلغاء تكرار AB"
                        },
                        actions.onAb, Modifier.fillMaxWidth(),
                    )
                    if (state.abA != null && state.abB == null) {
                        QuietButton("إلغاء نقطة A", actions.onAbClear, Modifier.fillMaxWidth())
                    }
                }

                OtherPage.Speed -> {
                    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)
                    ChoiceChips(
                        speeds.map { speedLabel(it) },
                        speeds.indexOfFirst { it == state.speed },
                    ) { actions.onSpeed(speeds[it]) }
                    LevelSlider(
                        "سرعة دقيقة: " + speedLabel(state.speed),
                        ((state.speed - 0.25f) / 2.75f).coerceIn(0f, 1f),
                    ) { fraction ->
                        val s = 0.25f + fraction * 2.75f
                        actions.onSpeed((s * 20).roundToInt() / 20f)
                    }
                    ZText(
                        "سرعتك محفوظة للفيديوهات التالية. الضغط المطوّل أثناء المشاهدة سرعة مؤقتة.",
                        size = 13.sp, color = c.muted,
                    )
                }

                OtherPage.Aspect -> {
                    ChoiceChips(
                        listOf("احتواء", "ملء الشاشة", "قصّ الأطراف"),
                        state.aspect, actions.onAspect,
                    )
                    ZText(
                        "«احتواء» يعرض الصورة كاملة، «ملء» يمدّها لحواف الشاشة، و«قصّ» يكبّرها ويقصّ الأطراف. اختيارك محفوظ.",
                        size = 13.sp, color = c.muted,
                    )
                    ToolRow("مرآة", state.mirror) { actions.onToggleMirror() }
                }

                OtherPage.Bookmark -> {
                    PropertyRow("الموضع الآن", playerTime(state.position))
                    PropertyRow(
                        "الإشارة المحفوظة",
                        state.bookmarkMs?.let { playerTime(it) } ?: "لا إشارة بعد",
                    )
                    MainButton(
                        "حفظ إشارة عند الموضع الآن",
                        actions.onSaveBookmark, Modifier.fillMaxWidth(),
                    )
                    if (state.bookmarkMs != null) {
                        QuietButton(
                            "الذهاب للإشارة " + playerTime(state.bookmarkMs),
                            actions.onGoBookmark, Modifier.fillMaxWidth(),
                        )
                        QuietButton(
                            "مسح الإشارة",
                            actions.onClearBookmark, Modifier.fillMaxWidth(),
                            color = c.red,
                        )
                    }
                }

                OtherPage.Delete -> {
                    ZText(
                        "«حذف الملف نهائيًا» يمسح «${download.name}» من جهازك ولا يمكن التراجع. «حذف من القائمة فقط» يبقي الملف في مجلده بمدير الملفات.",
                        size = 14.5.sp,
                    )
                    MainButton(
                        "حذف الملف نهائيًا",
                        actions.onDeleteFile, Modifier.fillMaxWidth(),
                        background = c.red,
                    )
                    QuietButton(
                        "حذف من القائمة فقط",
                        actions.onRemoveFromList, Modifier.fillMaxWidth(),
                    )
                    QuietButton("إلغاء", { actions.onPage(OtherPage.Grid) }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ToolRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZText(label, Modifier.weight(1f), size = 15.sp)
        ZSwitch(on, onChange)
    }
}

/**
 * The player's brightness (1.8.2): set on the Dialog window that
 * actually shows the video and on the activity behind it, from very
 * low (0.01) to full (1); -1 gives both back to the system.
 */
private fun applyBrightness(activity: Activity?, dialogWindow: android.view.Window?, value: Float) {
    val clamped = if (value < 0f) -1f else value.coerceIn(0.01f, 1f)
    for (window in listOfNotNull(dialogWindow, activity?.window)) {
        val attrs = window.attributes
        attrs.screenBrightness = clamped
        window.attributes = attrs
    }
}

/** SRT/VTT beside the video in Downloads, parsed to cues; empty when none. */
private fun subtitleCues(context: Context, download: Download): List<Triple<Int, Int, String>> {
    val base = download.name.substringBeforeLast('.')
    val uri = runCatching {
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            var found: Uri? = null
            while (cursor.moveToNext()) {
                val name = cursor.getString(1).orEmpty()
                if (name.startsWith(base) && (name.endsWith(".srt") || name.endsWith(".vtt"))) {
                    found = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0).toString())
                    break
                }
            }
            found
        }
    }.getOrNull() ?: return emptyList()
    val text = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
    }.getOrNull() ?: return emptyList()
    fun stamp(s: String): Int {
        val parts = s.trim().replace(',', '.').split(':', '.').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            4 -> ((parts[0] * 60 + parts[1]) * 60 + parts[2]) * 1000 + parts[3]
            3 -> (parts[0] * 60 + parts[1]) * 1000 + parts[2]
            else -> 0
        }
    }
    return text.split(Regex("\\n\\s*\\n")).mapNotNull { block ->
        val lines = block.lines().filter { it.isNotBlank() }
        val timing = lines.firstOrNull { "-->" in it } ?: return@mapNotNull null
        val (from, to) = timing.split("-->").map { stamp(it) }
        val body = lines.dropWhile { "-->" !in it }.drop(1).joinToString("\n")
            .replace(Regex("<[^>]+>"), "")
        if (body.isBlank()) null else Triple(from, to, body)
    }
}

@Composable
private fun ImageViewer(download: Download) {
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(download.id) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                download.uri?.toUri()?.let { context.contentResolver.openInputStream(it) }
                    ?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset += pan
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        bitmap?.let { bmp ->
            Image(
                bmp.asImageBitmap(), contentDescription = download.name,
                modifier = Modifier.fillMaxSize()
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
                    .transformable(state)
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                        })
                    },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun AudioViewer(download: Download) {
    val context = LocalContext.current
    val c = Z.colors
    val player = remember { ExoPlayer.Builder(context).build() }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var speed by remember { mutableFloatStateOf(1f) }
    var repeatMode by remember { mutableIntStateOf(0) }
    var bgOn by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val playlist = remember(download.id) {
        val done = context.downloads.list.value.filter {
            it.status == Status.Done && it.uri != null &&
                Viewers.of(it.name) == ViewerKind.Audio &&
                PlayableFormats.isPlayable(it.name)
        }
        if (done.any { it.id == download.id }) done else listOf(download) + done
    }
    val index = playlist.indexOfFirst { it.id == download.id }.coerceAtLeast(0)
    fun goTo(i: Int) {
        playlist.getOrNull(i)?.let { if (it.id != download.id) ViewerBus.current.value = it }
    }
    val latestRepeat by rememberUpdatedState(repeatMode)
    val latestIndex by rememberUpdatedState(index)
    val resumeAt = remember {
        if (BackgroundAudio.isPlaying(download.id)) BackgroundAudio.positionMs() else 0
    }
    LaunchedEffect(download.id) {
        if (resumeAt > 0) BackgroundAudio.stop(context)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    duration = player.duration.coerceAtLeast(0).toInt()
                }
                if (state == Player.STATE_ENDED) {
                    when (completionAction(latestRepeat, latestIndex, playlist.lastIndex, false)) {
                        CompletionAction.Replay -> { player.seekTo(0); player.play() }
                        CompletionAction.Next -> goTo(latestIndex + 1)
                        CompletionAction.Wrap -> goTo(0)
                        CompletionAction.Random -> {
                            var next = latestIndex
                            while (next == latestIndex) next = playlist.indices.random()
                            goTo(next)
                        }
                        CompletionAction.Stop -> { playing = false; position = duration }
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) { failed = true; playing = false }
        })
        runCatching {
            download.uri?.toUri()?.let { player.setMediaItem(MediaItem.fromUri(it)) }
            player.prepare()
            if (resumeAt > 0) player.seekTo(resumeAt.toLong())
            player.play()
        }.onFailure { failed = true }
        while (true) {
            runCatching {
                position = player.currentPosition.toInt()
                if (duration == 0) duration = player.duration.coerceAtLeast(0).toInt()
            }
            delay(300)
        }
    }
    val latestPlaying by rememberUpdatedState(playing)
    val latestPosition by rememberUpdatedState(position)
    val latestBg by rememberUpdatedState(bgOn)
    val latestSpeed by rememberUpdatedState(speed)
    DisposableEffect(download.id) {
        onDispose {
            // Closing the viewer keeps the music going (notification stop
            // button); switching tracks in the playlist does not.
            if (ViewerBus.current.value == null && latestBg && latestPlaying) {
                BackgroundAudio.start(context, download, latestPosition, latestSpeed)
            }
            runCatching { player.release() }
        }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DownloadThumb(download, c.sunken, c.ink, size = 140.dp)
        Spacer(Modifier.height(14.dp))
        ZText(download.name, size = 17.sp, weight = FontWeight.Bold, maxLines = 2, align = TextAlign.Center)
        if (playlist.size > 1) {
            ZText(
                stringResource(R.string.viewer_position_of, index + 1, playlist.size),
                size = 12.5.sp, color = c.muted,
            )
        }
        if (failed) {
            ZText(
                "ما قدرنا نشغّل هذا الملف هنا؛ جرّب «فتح بتطبيق آخر» فوق.",
                size = 13.5.sp, color = c.red, align = TextAlign.Center,
            )
        }
        ThinSlider(
            fraction = if (duration > 0) {
                (position.toFloat() / duration).coerceIn(0f, 1f)
            } else 0f,
            onChange = {
                runCatching { player.seekTo((it * duration).toLong()) }
                position = (it * duration).toInt()
            },
            active = c.accent, inactive = c.sunken,
            modifier = Modifier.fillMaxWidth(),
        )
        ZText("${fmt(position)} / ${fmt(duration)}", size = 13.sp, color = c.muted)
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBarButton("السابق", enabled = index > 0, onClick = { goTo(index - 1) }) {
                PlayerGlyph(Glyph.Prev, if (index > 0) c.ink else c.muted, 22.dp)
            }
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(c.accent)
                    .clickable(role = Role.Button) {
                        runCatching { if (player.isPlaying) player.pause() else player.play() }
                    }
                    .semantics { contentDescription = if (playing) "إيقاف" else "تشغيل" },
                contentAlignment = Alignment.Center,
            ) {
                ZIcon(
                    if (playing) LineIcon.Pause else LineIcon.PlayFill,
                    Color.White, 30.dp,
                )
            }
            PlayerBarButton(
                "التالي", enabled = index < playlist.lastIndex,
                onClick = { goTo(index + 1) },
            ) {
                PlayerGlyph(
                    Glyph.Next,
                    if (index < playlist.lastIndex) c.ink else c.muted, 22.dp,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SoftButton(REPEAT_LABELS[repeatMode], {
                repeatMode = nextRepeatMode(repeatMode)
            })
            listOf(0.5f, 1f, 1.5f, 2f).forEach { s ->
                SoftButton(speedLabel(s), {
                    speed = s
                    runCatching { player.setPlaybackSpeed(s) }
                })
            }
            SoftButton(if (bgOn) "خلفية: تعمل" else "خلفية: متوقفة", { bgOn = !bgOn })
        }
        ZText(
            "إغلاق المشغّل يبقي الموسيقى تعمل بالخلفية ما دامت «خلفية» مفعّلة، " +
                "وإيقافها من الإشعار. قد يوقفها النظام إن قتل التطبيق.",
            size = 12.sp, color = c.muted, align = TextAlign.Center,
        )
    }
}

private data class ZipEntry(val path: String, val size: Long, val folder: Boolean)

@Composable
private fun ArchiveViewer(download: Download) {
    val context = LocalContext.current
    val c = Z.colors
    var entries by remember { mutableStateOf<List<ZipEntry>?>(null) }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(download.id) {
        entries = withContext(Dispatchers.IO) {
            runCatching {
                val list = mutableListOf<ZipEntry>()
                context.contentResolver.openInputStream(download.uri!!.toUri())?.use { input ->
                    ZipInputStream(input).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            Viewers.safeEntryPath(entry.name)?.let {
                                list += ZipEntry(it, entry.size, entry.isDirectory)
                            }
                            entry = zip.nextEntry
                        }
                    }
                }
                list
            }.getOrElse { bad = true; emptyList() }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (bad) ZText(stringResource(R.string.viewer_archive_bad), color = c.red)
        MainButton(stringResource(R.string.viewer_extract_all), onClick = {
            if (busy) return@MainButton
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) { extractAll(context, download) }
                busy = false
                Toast.makeText(
                    context,
                    if (ok) R.string.viewer_extract_done else R.string.viewer_archive_bad,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(entries.orEmpty()) { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZIcon(if (entry.folder) LineIcon.Folder else LineIcon.File, c.muted, 20.dp)
                    ZText(entry.path, Modifier.weight(1f), size = 14.sp, maxLines = 1)
                    if (!entry.folder && entry.size >= 0) {
                        ZText(Units.size(entry.size, sizeUnits()), size = 13.sp, color = c.muted)
                    }
                }
            }
        }
    }
}

/** Extract into Download/Nazzilha/ملفات/<archive>/, zip-slip guarded. */
private fun extractAll(context: Context, download: Download): Boolean = runCatching {
    val folder = download.name.substringBeforeLast('.')
    context.contentResolver.openInputStream(download.uri!!.toUri())?.use { input ->
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val safe = Viewers.safeEntryPath(entry.name)
                if (safe != null && !entry.isDirectory) {
                    val name = safe.substringAfterLast('/')
                    val sub = safe.substringBeforeLast('/', "")
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            "Download/Nazzilha/ملفات/$folder" + if (sub.isEmpty()) "" else "/$sub",
                        )
                    }
                    val out = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (out != null) {
                        context.contentResolver.openOutputStream(out)?.use { zip.copyTo(it) }
                    }
                }
                entry = zip.nextEntry
            }
        }
    }
    true
}.getOrDefault(false)

@Composable
private fun TextViewer(download: Download) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    LaunchedEffect(download.id) {
        text = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(download.uri!!.toUri())
                    ?.readBytes()?.take(200_000)?.toByteArray()?.toString(Charsets.UTF_8)
            }.getOrNull().orEmpty()
        }
    }
    ZText(
        text, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        size = 14.sp,
    )
}

@Composable
private fun PdfViewer(download: Download) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(download.id, page) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val fd: ParcelFileDescriptor = context.contentResolver
                    .openFileDescriptor(download.uri!!.toUri(), "r") ?: return@runCatching null
                PdfRenderer(fd).use { renderer ->
                    count = renderer.pageCount
                    renderer.openPage(page.coerceIn(0, renderer.pageCount - 1)).use { p ->
                        val bmp = Bitmap.createBitmap(p.width * 2, p.height * 2, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }.getOrNull()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            bitmap?.let {
                Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SoftButton("‹", { if (page > 0) page-- })
            ZText("${page + 1} / $count", size = 14.sp)
            SoftButton("›", { if (page < count - 1) page++ })
        }
    }
}

@Composable
private fun ApkViewer(download: Download) {
    val context = LocalContext.current
    var info by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(download.id) {
        info = withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(context.cacheDir, "inspect.apk")
                context.contentResolver.openInputStream(download.uri!!.toUri())?.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                val pkg = context.packageManager.getPackageArchiveInfo(tmp.path, 0)
                listOfNotNull(
                    pkg?.applicationInfo?.loadLabel(context.packageManager)?.toString(),
                    pkg?.packageName,
                    pkg?.versionName?.let { "v$it" },
                )
            }.getOrDefault(emptyList())
        }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DownloadThumb(download, Z.colors.sunken, Z.colors.ink, size = 96.dp)
        info.forEach { ZText(it, size = 16.sp, weight = FontWeight.SemiBold) }
        MainButton(stringResource(R.string.viewer_install), onClick = { openInOtherApp(context, download) })
    }
}

/** Parses SRT/VTT text to cues (shared by sidecar and picked files). */
private fun parseCues(text: String): List<Triple<Int, Int, String>> {
    fun stamp(s: String): Int {
        val parts = s.trim().replace(',', '.').split(':', '.').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            4 -> ((parts[0] * 60 + parts[1]) * 60 + parts[2]) * 1000 + parts[3]
            3 -> (parts[0] * 60 + parts[1]) * 1000 + parts[2]
            else -> 0
        }
    }
    return text.split(Regex("\\n\\s*\\n")).mapNotNull { block ->
        val lines = block.lines().filter { it.isNotBlank() }
        val timing = lines.firstOrNull { "-->" in it } ?: return@mapNotNull null
        val (from, to) = timing.split("-->").map { stamp(it) }
        val body = lines.dropWhile { "-->" !in it }.drop(1).joinToString("\n")
            .replace(Regex("<[^>]+>"), "")
        if (body.isBlank()) null else Triple(from, to, body)
    }
}
