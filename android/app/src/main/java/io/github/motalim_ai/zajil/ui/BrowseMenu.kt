package io.github.motalim_ai.zajil.ui

import android.content.Context
import android.content.Intent
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.MainActivity
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.browser.BrowserController
import io.github.motalim_ai.zajil.browser.HomeData
import io.github.motalim_ai.zajil.browser.PageState
import io.github.motalim_ai.zajil.browser.SiteIcons
import java.net.URLEncoder
import java.time.LocalDate

/**
 * The browser's 1.4 additions, inspired by richer browsers and kept honest:
 * a privacy report from real counters, most-visited from local history, a
 * full page menu, and find-in-page.
 */

/** «تقرير الخصوصية»: today's and all-time blocked counts, and the history's size. */
@Composable
fun PrivacyReportCard(browser: BrowserController) {
    val c = Z.colors
    val today by browser.protection.today.collectAsStateWithLifecycle()
    val total by browser.protection.total.collectAsStateWithLifecycle()
    val history by browser.store.history.collectAsStateWithLifecycle()
    val day = today.on(LocalDate.now().toEpochDay())
    SectionLabel(stringResource(R.string.privacy_report))
    ZCard(Modifier.padding(horizontal = 18.dp), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconCircle(LineIcon.Shield, c.greenBg, c.green, 44.dp, 22.dp)
            Column(Modifier.weight(1f)) {
                ZText(stringResource(R.string.blocked_today_label) + ": " + day.total, size = 16.sp, weight = FontWeight.SemiBold)
                ZText(
                    stringResource(R.string.ads_trackers_harmful, day.ads, day.trackers, day.malware),
                    size = 13.sp,
                    color = c.muted,
                )
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ReportStat(stringResource(R.string.blocked_total_label), "${total.total}", Modifier.weight(1f))
            ReportStat(stringResource(R.string.pages_in_history), "${history.size}", Modifier.weight(1f))
        }
        ZText(stringResource(R.string.privacy_report_note), Modifier.padding(top = 10.dp), size = 12.5.sp, color = c.faint)
    }
}

@Composable
private fun ReportStat(label: String, value: String, modifier: Modifier) {
    val c = Z.colors
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(c.sunken).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        ZText(value, size = 20.sp, weight = FontWeight.Bold)
        ZText(label, size = 12.5.sp, color = c.muted)
    }
}

/** «الأكثر زيارة»: from the local history only; nothing is shown in private mode. */
@Composable
fun MostVisitedCard(browser: BrowserController) {
    val history by browser.store.history.collectAsStateWithLifecycle()
    val icons by browser.store.icons.icons.collectAsStateWithLifecycle()
    val most = remember(history) { HomeData.mostVisited(history) }
    if (most.isEmpty()) return
    SectionLabel(stringResource(R.string.most_visited))
    ZCard(
        Modifier.padding(horizontal = 18.dp),
        padding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
    ) {
        most.forEachIndexed { i, visit ->
            if (i > 0) RowLine()
            SiteRow(
                visit.url,
                visit.title.ifBlank { hostOf(visit.url) },
                hostOf(visit.url),
                SiteIcons.siteOf(visit.url)?.let { icons[it] },
                LineIcon.Clock,
                onClick = { browser.open(visit.url) },
            )
        }
    }
}

/** The page menu (1.4): share, find, translate, shortcut, desktop, private, protection, settings. */
@Composable
fun BrowserMenuSheet(
    browser: BrowserController,
    state: PageState,
    onFind: () -> Unit,
    onProtection: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val private by browser.privateMode.collectAsStateWithLifecycle()
    val desktop by browser.store.desktop.collectAsStateWithLifecycle()
    var translating by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }
    if (translating) {
        ChoiceSheet(
            stringResource(R.string.translate_page),
            listOf(true to stringResource(R.string.translate_open), false to stringResource(R.string.cancel_sheet)),
            chosen = null,
            onChoose = { go ->
                translating = false
                if (go == true) {
                    val target = "https://translate.google.com/translate?sl=auto&tl=ar&u=" +
                        URLEncoder.encode(state.url, "UTF-8")
                    browser.open(target)
                    onDismiss()
                }
            },
            onDismiss = { translating = false },
        )
        return
    }
    ActionSheet(
        stringResource(R.string.browser_menu),
        listOf(
            ActionItem(LineIcon.Share, stringResource(R.string.share_link)) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, state.url)
                    .putExtra(Intent.EXTRA_SUBJECT, state.title)
                runCatching { context.startActivity(Intent.createChooser(send, state.title)) }
                onDismiss()
            },
            ActionItem(LineIcon.Search, stringResource(R.string.find_in_page)) { onFind(); onDismiss() },
            ActionItem(LineIcon.Languages, stringResource(R.string.translate_page)) { translating = true },
            ActionItem(LineIcon.Plus, stringResource(R.string.add_home_shortcut)) {
                refused = !pinShortcut(context, state.title.ifBlank { hostOf(state.url) }, state.url)
                if (!refused) onDismiss()
            },
            ActionItem(
                LineIcon.Globe,
                stringResource(R.string.desktop_mode) + if (desktop) " ✓" else "",
            ) { browser.setDesktop(!desktop); onDismiss() },
            ActionItem(
                LineIcon.Private,
                stringResource(if (private) R.string.private_on else R.string.private_mode),
            ) { browser.setPrivate(!private); onDismiss() },
            ActionItem(LineIcon.Shield, stringResource(R.string.group_protection)) { onProtection(); onDismiss() },
            ActionItem(LineIcon.Settings, stringResource(R.string.settings)) { onSettings(); onDismiss() },
        ),
        onDismiss = onDismiss,
    )
    if (refused) {
        // The sheet stays; the refusal is said plainly under it on reopen.
        ZText(stringResource(R.string.shortcut_refused), size = 13.sp, color = Z.colors.red)
    }
}

/** A pinned home-screen shortcut that reopens this page in Nazzilha's browser. */
private fun pinShortcut(context: Context, title: String, url: String): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
    val intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .putExtra(MainActivity.EXTRA_OPEN_URL, url)
    val info = ShortcutInfoCompat.Builder(context, "site-" + url.hashCode())
        .setShortLabel(title.take(24).ifBlank { hostOf(url) })
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(intent)
        .build()
    return runCatching { ShortcutManagerCompat.requestPinShortcut(context, info, null) }.getOrDefault(false)
}

/** Find in page: a query bar with the match count and next/previous. */
@Composable
fun FindBar(view: WebView?, onClose: () -> Unit) {
    val c = Z.colors
    var query by remember { mutableStateOf("") }
    var active by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        view?.setFindListener { activeMatch, numberOfMatches, _ ->
            active = if (numberOfMatches == 0) 0 else activeMatch + 1
            total = numberOfMatches
        }
        onDispose {
            view?.setFindListener(null)
            view?.clearMatches()
        }
    }
    Row(
        Modifier.fillMaxWidth().background(c.surface).border(1.dp, c.line).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ZField(
            query,
            {
                query = it
                if (it.isBlank()) view?.clearMatches() else view?.findAllAsync(it)
            },
            stringResource(R.string.find_hint),
            Modifier.weight(1f),
            icon = LineIcon.Search,
        )
        ZText(
            if (query.isBlank()) "" else if (total == 0) stringResource(R.string.find_none)
            else stringResource(R.string.find_count, active, total),
            size = 13.sp,
            color = c.muted,
        )
        FindButton(LineIcon.ChevronDown, stringResource(R.string.find_next)) { view?.findNext(true) }
        FindButton(LineIcon.Close, stringResource(R.string.cancel_sheet), onClose)
    }
}

@Composable
private fun FindButton(icon: LineIcon, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        ZIcon(icon, Z.colors.softInk, 20.dp)
    }
}
