package io.github.motalim_ai.zajil.ui

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.NetworkState
import io.github.motalim_ai.zajil.downloads.Queue
import io.github.motalim_ai.zajil.downloads.QueuePlan
import io.github.motalim_ai.zajil.downloads.QueueRules
import io.github.motalim_ai.zajil.downloads.QueueSettings
import io.github.motalim_ai.zajil.downloads.Status
import java.time.DayOfWeek
import java.time.LocalTime

/** The week as the design shows it: Saturday first. */
private val WEEK = listOf(
    DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
    DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
)

/**
 * «الطوابير» (D5; card redesigned 1.8.3 in Nazzilha's violet, no
 * longer the home hero's layered card): each queue is a surface card
 * with a violet gradient tile, its state, active/waiting/done counts,
 * and chips saying its parallel limit, Wi-Fi rule and schedule, with
 * the same settings rows underneath.
 */
@Composable
fun QueueScreen(bottomPadding: PaddingValues) {
    val center = LocalContext.current.downloads
    val queues by center.settings.queues.collectAsStateWithLifecycle()
    val list by center.list.collectAsStateWithLifecycle()
    val network by center.networkState.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var naming by rememberSaveable { mutableStateOf<Long?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val c = Z.colors

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomPadding.calculateBottomPadding())) {
        TabHeader(stringResource(R.string.queues)) {
            HeaderButton(stringResource(R.string.new_queue), { creating = true }, LineIcon.Plus)
        }
        val main = queues.first()
        RiseIn(0) { MainQueue(main, list.filter { QueuePlan.queueOf(it, queues) == main.id }, network) }
        for ((qi, queue) in queues.drop(1).withIndex()) {
            RiseIn(qi + 1) {
            OtherQueue(
                queue,
                list.filter { QueuePlan.queueOf(it, queues) == queue.id },
                network,
                expanded = open == queue.id,
                onToggle = { open = if (open == queue.id) null else queue.id },
                onRename = { naming = queue.id },
                onDelete = {
                    center.deleteQueue(queue.id)
                    open = null
                },
            )
            }
        }
        ZText(
            stringResource(R.string.queue_footer),
            Modifier.padding(horizontal = 22.dp, vertical = 16.dp).fillMaxWidth(),
            size = 12.5.sp,
            color = c.muted,
        )
    }
    if (creating) {
        NameSheet(stringResource(R.string.new_queue), "", stringResource(R.string.create_queue), onDismiss = { creating = false }) { name ->
            open = center.createQueue(name)
        }
    }
    naming?.let { id ->
        val queue = queues.firstOrNull { it.id == id }
        if (queue != null) {
            NameSheet(stringResource(R.string.rename_queue), queue.name, stringResource(R.string.save_name), onDismiss = { naming = null }) { name ->
                center.settings.rename(id, name)
            }
        }
    }
}

/** «2 يحمّلان الآن، 3 في الانتظار», or the queue's state in a word. */
@Composable
private fun queueLine(list: List<Download>, rules: QueueRules, network: NetworkState): String {
    val running = list.count { it.status == Status.Running }
    val waiting = list.count { it.status == Status.Queued }
    val counts = listOfNotNull(
        running.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.queue_downloading, it, it) },
        waiting.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.queue_waiting, it, it) },
    )
    return counts.ifEmpty { listOf(queueState(list, rules, network)) }.joinToString(stringResource(R.string.list_sep))
}

/** The main queue's state, in a word or two. */
@Composable
fun queueState(list: List<Download>, rules: QueueRules, network: NetworkState): String {
    val waiting = list.any { it.status == Status.Queued }
    val running = list.any { it.status == Status.Running }
    return when {
        rules.scheduled && !rules.open && !running -> stringResource(R.string.queue_starts_at, timeText(rules.startAt))
        waiting && !network.connected -> stringResource(R.string.wait_network)
        waiting && rules.wifiOnly && !network.unmetered -> stringResource(R.string.wait_wifi)
        running || waiting -> stringResource(R.string.queue_running)
        else -> stringResource(R.string.queue_empty)
    }
}

/** A queue's downloads by stage, for its card's three counts (1.8.3). */
data class QueueCounts(val active: Int, val waiting: Int, val done: Int)

/** Pure, so it is unit-tested: merging/publishing is active; paused still waits its turn. */
fun queueCounts(statuses: List<Status>): QueueCounts = QueueCounts(
    active = statuses.count {
        it == Status.Running || it == Status.Merging || it == Status.Decrypting || it == Status.Publishing
    },
    waiting = statuses.count {
        it == Status.Queued || it == Status.Paused || it == Status.Interrupted || it == Status.NeedsLocalNetwork
    },
    done = statuses.count { it == Status.Done },
)

/** The violet gradient tile a queue card leads with; muted while it rests. */
@Composable
private fun QueueTile(running: Boolean, size: androidx.compose.ui.unit.Dp = 52.dp) {
    val c = Z.colors
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (running) {
                    Brush.linearGradient(listOf(Color(0xFF8A6CFF), Color(0xFF4B2ED6)))
                } else {
                    Brush.linearGradient(listOf(c.sel, c.purpleBg))
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        ZIcon(LineIcon.Queues, if (running) Color.White else c.accent, 26.dp)
    }
}

/** «يعمل / ينتظر موعده / متوقف», with its dot, on a tinted pill. */
@Composable
private fun QueueStatePill(list: List<Download>, rules: QueueRules, network: NetworkState) {
    val c = Z.colors
    val running = list.any { it.status == Status.Running }
    val waiting = list.any { it.status == Status.Queued }
    val (bg, fg, label) = when {
        running -> Triple(c.greenBg, c.green, stringResource(R.string.queue_working))
        rules.scheduled && !rules.open && waiting ->
            Triple(c.amberBg, c.amber, stringResource(R.string.queue_starts_at, timeText(rules.startAt)))
        waiting && !network.connected -> Triple(c.amberBg, c.amber, stringResource(R.string.wait_network))
        waiting && rules.wifiOnly && !network.unmetered -> Triple(c.amberBg, c.amber, stringResource(R.string.wait_wifi))
        waiting -> Triple(c.sel, c.accent, stringResource(R.string.pill_waiting))
        else -> Triple(c.sunken, c.muted, stringResource(R.string.queue_resting))
    }
    Row(
        Modifier.height(32.dp).clip(CircleShape).background(bg).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(fg))
        ZText(label, size = 13.sp, weight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

/** نشط / منتظر / مكتمل, three equal tinted cells that never squeeze. */
@Composable
private fun QueueStats(list: List<Download>) {
    val c = Z.colors
    val counts = queueCounts(list.map { it.status })
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QueueStat(counts.active, stringResource(R.string.summary_active), c.accent, c.sel)
        QueueStat(counts.waiting, stringResource(R.string.summary_waiting), c.amber, c.amberBg)
        QueueStat(counts.done, stringResource(R.string.summary_done), c.green, c.greenBg)
    }
}

@Composable
private fun RowScope.QueueStat(count: Int, label: String, color: Color, tint: Color) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(tint).padding(vertical = 9.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        ZText("$count", size = 19.sp, weight = FontWeight.Bold, color = color, maxLines = 1)
        ZText(
            label, size = 12.sp, color = Z.colors.muted, maxLines = 1,
            align = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** The queue's rules at a glance: parallel limit, network, schedule. */
@Composable
private fun QueueChips(rules: QueueRules, network: NetworkState) {
    val c = Z.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("حتى ${rules.maxRunning} معًا", c.sel, c.accent, icon = LineIcon.Downloads)
        if (rules.wifiOnly) {
            Pill(stringResource(R.string.wifi_only_short), c.purpleBg, c.purple, icon = LineIcon.Wifi)
        } else {
            Pill("أي شبكة", c.sunken, c.muted, icon = LineIcon.Globe)
        }
        if (rules.scheduled) {
            Pill(
                stringResource(R.string.queue_starts_at, timeText(rules.startAt)),
                c.amberBg, c.amber, icon = LineIcon.Clock,
            )
        } else {
            Pill("بلا جدولة", c.sunken, c.muted, icon = LineIcon.Clock)
        }
        if (!network.connected) {
            Pill(stringResource(R.string.wait_network), c.redBg, c.red, icon = LineIcon.Wifi)
        }
    }
}

@Composable
private fun MainQueue(queue: Queue, list: List<Download>, network: NetworkState) {
    val rules = queue.rules
    val c = Z.colors
    val running = list.any { it.status == Status.Running }
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier
            .padding(start = 18.dp, end = 18.dp, top = 16.dp)
            .fillMaxWidth()
            .cardShadow(26.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.5.dp, c.sel, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QueueTile(running)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ZText(queueName(queue), size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
                ZText(queueLine(list, rules, network), size = 13.5.sp, color = c.muted, maxLines = 2)
            }
            QueueStatePill(list, rules, network)
        }
        QueueStats(list)
        QueueChips(rules, network)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.purpleBg.copy(alpha = 0.55f))
                .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            QueueRows(queue, list, onBlue = false)
        }
    }
}

/** A queue's settings, as rows: on the blue card or in a white one. */
@Composable
private fun ColumnScope.QueueRows(queue: Queue, list: List<Download>, onBlue: Boolean, withRun: Boolean = true) {
    val context = LocalContext.current
    val center = context.downloads
    val settings = center.settings
    val rules = queue.rules
    val c = Z.colors
    val ink = if (onBlue) Color.White else c.ink
    val sub = if (onBlue) c.heroSub else c.faint
    val line = if (onBlue) Color(0x2EFFFFFF) else c.lineSoft
    PanelRow(stringResource(R.string.max_running), null, ink, sub) {
        Stepper(rules.maxRunning, 1, QueueSettings.MAX, { n -> settings.update(queue.id) { it.copy(maxRunning = n) } }, onBlue = onBlue)
    }
    RowLine(line)
    PanelRow(stringResource(R.string.wifi_only), stringResource(R.string.wifi_only_hint), ink, sub, onClick = { settings.update(queue.id) { it.copy(wifiOnly = !it.wifiOnly) } }) {
        ZSwitch(rules.wifiOnly, { on -> settings.update(queue.id) { it.copy(wifiOnly = on) } }, onBlue = onBlue)
    }
    RowLine(line)
    val pickTime = {
        TimePickerDialog(
            context,
            { _, hour, minute -> settings.update(queue.id) { it.copy(scheduled = true, startAt = LocalTime.of(hour, minute), open = false) } },
            rules.startAt.hour,
            rules.startAt.minute,
            DateFormat.is24HourFormat(context),
        ).show()
    }
    PanelRow(
        stringResource(R.string.schedule),
        stringResource(if (rules.scheduled) R.string.schedule_hint else R.string.schedule_off_hint),
        ink,
        sub,
        onClick = pickTime,
    ) {
        if (rules.scheduled) ZText(timeText(rules.startAt), size = 15.sp, weight = FontWeight.Bold, color = ink)
        // Turned on, the queue waits for the next start time.
        ZSwitch(rules.scheduled, { on -> settings.update(queue.id) { it.copy(scheduled = on, open = false) } }, onBlue = onBlue)
    }
    if (rules.scheduled) {
        Days(rules.days, onBlue, Modifier.padding(bottom = 12.dp)) { days -> settings.update(queue.id) { it.copy(days = days) } }
    }
    if (withRun) {
        RowLine(line)
        val busy = list.any { it.status == Status.Running || it.status == Status.Queued }
        PanelRow(
            stringResource(if (busy) R.string.stop_queue else R.string.run_queue),
            null,
            ink,
            sub,
        ) {
            SoftButton(
                stringResource(if (busy) R.string.stop_word else R.string.run_word),
                { if (busy) center.stopQueue(queue.id) else center.runQueue(queue.id) },
                color = if (onBlue) c.accent else if (busy) c.red else c.blue,
                background = if (onBlue) Color.White else if (busy) c.redBg else c.sel,
            )
        }
    }
}

@Composable
private fun PanelRow(
    label: String,
    hint: String?,
    ink: Color,
    sub: Color,
    onClick: (() -> Unit)? = null,
    end: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            ZText(label, size = 14.5.sp, color = ink)
            if (hint != null) ZText(hint, size = 12.5.sp, color = sub)
        }
        end()
    }
}

/** The days a scheduled queue starts on: Saturday first; at least one stays on. */
@Composable
private fun Days(days: Set<DayOfWeek>, onBlue: Boolean, modifier: Modifier = Modifier, onChange: (Set<DayOfWeek>) -> Unit) {
    val c = Z.colors
    val locale = LocalConfiguration.current.locales[0]
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        WEEK.forEach { day ->
            val on = day in days
            val name = day.getDisplayName(java.time.format.TextStyle.FULL, locale)
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .toggleable(on, role = Role.Checkbox) { now -> if (now) onChange(days + day) else if (days.size > 1) onChange(days - day) }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                on && onBlue -> Color.White
                                on -> c.accent
                                onBlue -> Color(0x24FFFFFF)
                                else -> c.sunken
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    ZText(
                        day.getDisplayName(java.time.format.TextStyle.NARROW, locale),
                        size = 14.sp,
                        weight = FontWeight.SemiBold,
                        color = when {
                            on && onBlue -> c.accent
                            on -> Color.White
                            onBlue -> c.heroSub
                            else -> c.chevron
                        },
                        style = TextStyle(textDecoration = if (on) null else TextDecoration.LineThrough),
                    )
                }
            }
        }
    }
}

/** Another queue, in the main card's violet language (1.8.3): state, counts and rules up front; settings when opened. */
@Composable
private fun OtherQueue(
    queue: Queue,
    list: List<Download>,
    network: NetworkState,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val center = LocalContext.current.downloads
    val rules = queue.rules
    val c = Z.colors
    val busy = list.any { it.status == Status.Running || it.status == Status.Queued }
    val running = list.any { it.status == Status.Running }
    ZCard(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp), radius = 26.dp, padding = PaddingValues(16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QueueTile(running, size = 48.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ZText(queueName(queue), size = 17.sp, weight = FontWeight.Bold, maxLines = 1)
                ZText(queueLine(list, rules, network), size = 13.sp, color = c.muted, maxLines = 2)
            }
            QueueStatePill(list, rules, network)
        }
        Column(
            Modifier.padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QueueStats(list)
            QueueChips(rules, network)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!rules.scheduled) {
                    SoftButton(
                        stringResource(if (busy) R.string.stop_word else R.string.run_word),
                        { if (busy) center.stopQueue(queue.id) else center.runQueue(queue.id) },
                        color = if (busy) c.red else c.accent,
                        background = if (busy) c.redBg else c.sel,
                        height = 38.dp,
                    )
                }
                Box(Modifier.weight(1f))
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onToggle)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ZText(
                        if (expanded) "إخفاء الإعدادات" else "الإعدادات",
                        size = 13.5.sp, weight = FontWeight.SemiBold, color = c.accent, maxLines = 1,
                    )
                    ZIcon(
                        LineIcon.ChevronDown, c.accent, 18.dp,
                        Modifier.rotate(if (expanded) 180f else 0f),
                    )
                }
            }
        }
        if (rules.scheduled && !expanded) {
            Days(rules.days, onBlue = false, Modifier.padding(top = 12.dp)) { days -> center.settings.update(queue.id) { it.copy(days = days) } }
            // What happens at the time; while it runs, how it is doing.
            ZText(
                if (busy) queueLine(list, rules, network) else stringResource(R.string.schedule_hint),
                Modifier.padding(top = 8.dp),
                size = 12.5.sp,
                color = c.faint,
            )
        }
        if (!expanded) return@ZCard
        RowLine()
        QueueRows(queue, list, onBlue = false, withRun = rules.scheduled)
        RowLine()
        SettingRow(stringResource(R.string.rename_queue), onClick = onRename)
        RowLine()
        SettingRow(
            stringResource(R.string.delete_queue),
            hint = stringResource(R.string.delete_queue_hint),
            onClick = onDelete,
            labelColor = c.red,
            chevron = false,
        )
    }
}

/** A queue's name: the main queue's is the app's, in the app's language. */
@Composable
fun queueName(queue: Queue): String = if (queue.main) stringResource(R.string.main_queue) else queue.name

/** A short name, typed in a sheet: a new queue's, or a queue's new one. */
@Composable
private fun NameSheet(title: String, initial: String, action: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val ok = name.isNotBlank()
    ZSheet(onDismiss = onDismiss, label = title) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SheetTitle(title)
            ZField(name, { name = it.take(QueueSettings.MAX_NAME) }, stringResource(R.string.queue_name))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton(
                    action,
                    onClick = {
                        if (ok) {
                            onDone(name.trim())
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(2f),
                    enabled = ok,
                )
                QuietButton(stringResource(R.string.cancel_sheet), onClick = onDismiss, modifier = Modifier.weight(1f))
            }
        }
    }
}
