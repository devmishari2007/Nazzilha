package io.github.motalim_ai.zajil.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.browser.BrowserController
import io.github.motalim_ai.zajil.browser.Found

/** The sections of the bottom bar. */
enum class Tab(val icon: LineIcon, val label: Int) {
    Downloads(LineIcon.Downloads, R.string.tab_downloads),
    Videos(LineIcon.Video, R.string.filter_video),
    Browse(LineIcon.Globe, R.string.browse),
    Queues(LineIcon.Queues, R.string.queues),
    Settings(LineIcon.Settings, R.string.settings),
}

/** What the screens below the bar leave free for it: the bar, its margin, and a little air. */
// Bar height + its bottom margin + air, so the last card of any list
// ends whole above the floating bar, never under it (user screenshot).
private val BAR_SPACE = 76.dp + 14.dp + 48.dp

/**
 * The app's screen (D5): the section the user is in, the floating bar
 * with «New link» in its notch, and the screens opened from a section
 * (all downloads, a download's details, the protection).
 */
@Composable
fun ZajilScreen(
    actions: DownloadActions,
    onNewLink: () -> Unit,
    onClipboard: () -> Unit,
    browser: BrowserController,
    onFound: (Found) -> Unit,
    browseRequests: Int = 0,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Downloads) }
    // A link opened in the browser from elsewhere (the video sheet's «Open it in Browse»).
    LaunchedEffect(browseRequests) { if (browseRequests > 0) tab = Tab.Browse }
    var signIns by rememberSaveable { mutableStateOf(false) }
    // «All downloads», with its filter, while it is open.
    var all by rememberSaveable { mutableStateOf<Filter?>(null) }
    var details by rememberSaveable { mutableStateOf<Long?>(null) }
    var protecting by rememberSaveable { mutableStateOf(false) }
    val page by browser.page.collectAsStateWithLifecycle()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom = PaddingValues(bottom = BAR_SPACE + nav)

    // Back from another section: the downloads.
    BackHandler(enabled = tab != Tab.Downloads) { tab = Tab.Downloads }
    BackHandler(enabled = tab == Tab.Downloads && all != null) { all = null }

    ZBackground {
        val shown = details
        val still = reducedMotion()
        // Sections cross-fade with a short slide (1.1); reduced motion: instant.
        AnimatedContent(
            targetState = Triple(tab, protecting, shown),
            transitionSpec = {
                if (still) {
                    fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                } else {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 14 }) togetherWith fadeOut(tween(140))
                }
            },
            label = "section",
        ) { (tabNow, protectingNow, shownNow) ->
        when {
            protectingNow -> ProtectionScreen(onBack = { protecting = false })
            shownNow != null -> DetailsScreen(shownNow, actions, onBack = { details = null })
            else -> when (tabNow) {
                Tab.Downloads -> {
                    val filter = all
                    if (filter != null) {
                        AllDownloads(filter, onFilter = { all = it }, onBack = { all = null }, onDetails = { details = it }, actions = actions, bottomPadding = bottom)
                    } else {
                        HomeScreen(
                            actions,
                            bottom,
                            onAll = { all = it },
                            onDetails = { details = it },
                            onProtection = { protecting = true },
                            onQueues = { tab = Tab.Queues },
                            onClipboard = onClipboard,
                            onNewLink = onNewLink,
                            onBrowse = { url -> browser.open(url); tab = Tab.Browse },
                            onVideos = { tab = Tab.Videos },
                            instagramSignedIn = browser.instagramSignedIn(),
                        )
                    }
                }
                Tab.Videos -> VideoHubScreen(
                    actions,
                    bottom,
                    onBrowse = { url -> browser.open(url); tab = Tab.Browse },
                    instagramSignedIn = browser.instagramSignedIn(),
                )
                Tab.Browse -> BrowseScreen(browser, onFound, onSignIns = { signIns = true }, bottom, onSettings = { tab = Tab.Settings })
                Tab.Queues -> QueueScreen(bottom)
                Tab.Settings -> SettingsScreen(bottom, browser, onSignIns = { signIns = true }, onProtection = { protecting = true })
            }
        }
        }
        // The browser's page has its own bar; the screens opened from a section have none.
        if (!protecting && shown == null && !(tab == Tab.Browse && page != null)) {
            BottomBar(
                tab,
                onTab = {
                    tab = it
                    all = null
                },
                onAdd = onNewLink,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 14.dp + nav),
            )
        }
    }
    if (signIns) SignInsSheet(browser, onDismiss = { signIns = false })
    ViewerHost()
}

/**
 * The floating bar (Nazzilha 1.1): a clean dock — the four sections with
 * icon and name, the chosen one on a violet tint, and «New link» as a
 * raised violet square in the middle. Order is fixed in both languages:
 * settings and queues on the left, browse and downloads on the right.
 */
@Composable
private fun BottomBar(tab: Tab, onTab: (Tab) -> Unit, onAdd: () -> Unit, modifier: Modifier) {
    val c = Z.colors
    val shape = RoundedCornerShape(24.dp)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier
                .fillMaxWidth()
                .height(76.dp)
                .dropShadow(c.barShadow, 16.dp, 6.dp, (-8).dp, 24.dp)
                .clip(shape)
                .background(c.surface)
                .border(1.dp, c.line, shape)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabButton(Tab.Settings, tab, onTab, Modifier.weight(1f))
            TabButton(Tab.Queues, tab, onTab, Modifier.weight(1f))
            val add = stringResource(R.string.new_link)
            Box(
                Modifier
                    .size(52.dp)
                    .dropShadow(Color(0x806543E8), 14.dp, 6.dp, (-6).dp, 18.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(c.accent)
                    .clickable(onClickLabel = add, role = Role.Button, onClick = onAdd)
                    .semantics { contentDescription = add },
                contentAlignment = Alignment.Center,
            ) {
                ZIcon(LineIcon.Plus, Color.White, 26.dp)
            }
            TabButton(Tab.Videos, tab, onTab, Modifier.weight(1f))
            TabButton(Tab.Browse, tab, onTab, Modifier.weight(1f))
            TabButton(Tab.Downloads, tab, onTab, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TabButton(t: Tab, chosen: Tab, onTab: (Tab) -> Unit, modifier: Modifier) {
    val c = Z.colors
    val on = t == chosen
    val label = stringResource(t.label)
    val tint by animateColorAsState(if (on) c.accent else c.muted, label = "tab tint")
    val ground by animateColorAsState(if (on) c.sel else Color.Transparent, label = "tab ground")
    Column(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ground)
            .semantics {
                selected = on
                contentDescription = label
            }
            .clickable(role = Role.Tab, onClick = { onTab(t) }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ZIcon(t.icon, tint, 24.dp)
        ZText(label, size = 11.5.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = tint, maxLines = 1)
    }
}