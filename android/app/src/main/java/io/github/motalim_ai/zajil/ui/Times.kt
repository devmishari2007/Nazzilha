package io.github.motalim_ai.zajil.ui

import android.content.Context
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale

/**
 * A download's times in the user's words (1.2): when it was added, how
 * long it has been going and what is left, when it finished and how long
 * it took, and when it last stopped. Pure formatting lives here so it can
 * be tested; the words come from the string resources.
 */
object Times {
    /** «اليوم 2:58 م», «أمس 9:10 ص», or «12 كانون الأول 2:58 م» before that. */
    fun clock(context: Context, at: Long, now: Long = System.currentTimeMillis()): String {
        val locale = context.resources.configuration.locales[0]
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val time = Instant.ofEpochMilli(at).atZone(zone)
            .format(DateTimeFormatter.ofPattern("h:mm a", locale).withDecimalStyle(DecimalStyle.STANDARD))
        return when (today.toEpochDay() - day.toEpochDay()) {
            0L -> context.getString(R.string.time_today_at, time)
            1L -> context.getString(R.string.time_yesterday_at, time)
            else -> {
                val date = day.format(
                    DateTimeFormatter.ofPattern("d MMM", locale).withDecimalStyle(DecimalStyle.STANDARD),
                )
                "$date $time"
            }
        }
    }

    /** A span in words: «45 ثانية», «3 دقائق», «ساعة و5 دقائق», «يومان». */
    fun duration(context: Context, millis: Long): String {
        val arabic = context.resources.configuration.locales[0].language == "ar"
        return duration(millis, arabic)
    }

    /** [duration] without a context, for tests. */
    fun duration(millis: Long, arabic: Boolean): String {
        val seconds = (millis.coerceAtLeast(0) + 500) / 1000
        if (seconds < 60) return if (arabic) {
            when (seconds) {
                0L, 1L -> "ثانية"
                2L -> "ثانيتان"
                in 3..10 -> "$seconds ثوانٍ"
                else -> "$seconds ثانية"
            }
        } else {
            if (seconds == 1L) "1 second" else "$seconds seconds"
        }
        val minutes = seconds / 60
        if (minutes < 60) return if (arabic) {
            when (minutes) {
                1L -> "دقيقة"
                2L -> "دقيقتان"
                in 3..10 -> "$minutes دقائق"
                else -> "$minutes دقيقة"
            }
        } else {
            if (minutes == 1L) "1 minute" else "$minutes minutes"
        }
        val hours = minutes / 60
        val restMinutes = minutes % 60
        if (hours < 24) {
            val hourPart = if (arabic) {
                when (hours) {
                    1L -> "ساعة"
                    2L -> "ساعتان"
                    in 3..10 -> "$hours ساعات"
                    else -> "$hours ساعة"
                }
            } else {
                if (hours == 1L) "1 hour" else "$hours hours"
            }
            if (restMinutes == 0L) return hourPart
            val minutePart = duration(restMinutes * 60_000, arabic)
            return if (arabic) "$hourPart و$minutePart" else "$hourPart $minutePart"
        }
        val days = hours / 24
        return if (arabic) {
            when (days) {
                1L -> "يوم"
                2L -> "يومان"
                in 3..10 -> "$days أيام"
                else -> "$days يومًا"
            }
        } else {
            if (days == 1L) "1 day" else "$days days"
        }
    }

    /** How long ago, for a stopped or waiting download: «قبل ساعة». */
    fun ago(context: Context, at: Long, now: Long = System.currentTimeMillis()): String {
        val span = now - at
        if (span < 60_000) return context.getString(R.string.time_just_now)
        return context.getString(R.string.time_ago, duration(context, span))
    }

    /**
     * The one time line under a download's name (1.2): what its clock says
     * now. Null when nothing is known (a download from before times were
     * kept, with no file time to infer from).
     */
    fun line(context: Context, download: Download, speed: Long, now: Long = System.currentTimeMillis()): String? {
        val sep = context.getString(R.string.list_sep)
        return when (download.status) {
            Status.Running, Status.Merging, Status.Decrypting, Status.Publishing -> {
                val parts = mutableListOf<String>()
                download.startedAt?.let {
                    parts += context.getString(R.string.time_elapsed, duration(context, now - it))
                }
                val total = download.total?.takeIf { it > 0 }
                if (total != null && speed > 0 && download.done < total) {
                    parts += context.getString(
                        R.string.time_left_words,
                        duration(context, (total - download.done) * 1000 / speed),
                    )
                }
                parts.ifEmpty { null }?.joinToString(sep)
            }
            Status.Done -> {
                val finished = download.finishedAt ?: return null
                val parts = mutableListOf(context.getString(R.string.time_finished, clock(context, finished, now)))
                val started = download.startedAt ?: download.addedAt
                if (started != null && finished > started) {
                    parts += context.getString(R.string.time_took, duration(context, finished - started))
                }
                parts.joinToString(sep)
            }
            Status.Paused, Status.Interrupted, Status.Failed, Status.NeedsLocalNetwork -> {
                val at = download.statusAt ?: download.addedAt ?: return null
                val word = when (download.status) {
                    Status.Failed -> R.string.time_failed_at
                    Status.NeedsLocalNetwork -> R.string.time_waiting_since
                    else -> R.string.time_stopped
                }
                context.getString(word, ago(context, at, now))
            }
            Status.Queued -> download.addedAt?.let {
                context.getString(R.string.time_added, ago(context, it, now))
            }
        }
    }

    /** Locale of the words, for a caller that only has a language tag. */
    fun arabic(locale: Locale): Boolean = locale.language == "ar"
}
