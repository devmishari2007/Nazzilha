package io.github.motalim_ai.zajil.ui

import android.app.LocaleManager
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.LocaleList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.browser.BrowserController
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.browser.BrowserProxy
import io.github.motalim_ai.zajil.downloads.AppStyle
import io.github.motalim_ai.zajil.downloads.Look
import io.github.motalim_ai.zajil.downloads.ProxyType
import io.github.motalim_ai.zajil.downloads.Prefs
import io.github.motalim_ai.zajil.downloads.Publisher
import io.github.motalim_ai.zajil.protection
import io.github.motalim_ai.zajil.video.ToolsUpdate
import io.github.motalim_ai.zajil.video.YtDlp
import kotlinx.coroutines.launch

private enum class Asking { Language, Look, Style, Proxy, Connections, SpeedLimit, SavePlace, Quality, Wallpaper, Legal, Vault, WhatsAppStatus }

/** Settings (D5): grouped white cards, each row with its icon, and the green note at the end. */
@Composable
fun SettingsScreen(bottomPadding: PaddingValues, browser: BrowserController, onSignIns: () -> Unit, onProtection: () -> Unit) {
    val context = LocalContext.current
    val center = context.downloads
    val prefs by center.prefs.prefs.collectAsStateWithLifecycle()
    val queues by center.settings.queues.collectAsStateWithLifecycle()
    val protection by context.protection.settings.collectAsStateWithLifecycle()
    val c = Z.colors
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }
    val units = sizeUnits()
    // Android's own folder picker: the folder's permission is kept, the old one's given back.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }.isFailure) return@rememberLauncherForActivityResult
        center.prefs.prefs.value.saveTree?.takeIf { it != tree.toString() }?.let { old -> releaseFolder(context, old) }
        center.prefs.update { it.copy(saveTree = tree.toString()) }
    }
    // A gallery photo under the glass style (Nazzilha 1.0): the system
    // photo picker, no broad storage permission; its read permission kept.
    val pickWallpaper = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        center.prefs.update { it.copy(wallpaper = uri.toString()) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = bottomPadding.calculateBottomPadding()),
    ) {
        TabHeader(stringResource(R.string.settings))
        Group(stringResource(R.string.group_download), 0) {
            SettingRow(
                stringResource(R.string.save_place),
                value = prefs.saveTree?.let(Publisher::shownTree) ?: "Download/Nazzilha",
                icon = LineIcon.Folder,
                iconBackground = c.sel,
                iconTint = c.blue,
                onClick = { asking = Asking.SavePlace },
            )
            RowLine()
            SettingRow(
                stringResource(R.string.folder_per_type),
                hint = stringResource(R.string.folder_per_type_hint),
                icon = LineIcon.Archive,
                onClick = { center.prefs.update { it.copy(folderPerType = !it.folderPerType) } },
            ) {
                ZSwitch(prefs.folderPerType, { on -> center.prefs.update { it.copy(folderPerType = on) } })
            }
            RowLine()
            SettingRow(
                stringResource(R.string.connections_per_file),
                value = "${prefs.connections}",
                icon = LineIcon.Plug,
                iconBackground = c.greenBg,
                iconTint = c.green,
                onClick = { asking = Asking.Connections },
            )
            RowLine()
            SettingRow(
                stringResource(R.string.speed_limit),
                value = prefs.speedLimit?.let { stringResource(R.string.per_second, Units.size(it, units)) }
                    ?: stringResource(R.string.no_limit),
                icon = LineIcon.Bolt,
                iconBackground = c.amberBg,
                iconTint = c.amber,
                onClick = { asking = Asking.SpeedLimit },
            )
            RowLine()
            // The main queue's rule, as on its card in «Queues».
            val main = queues.first()
            SettingRow(
                stringResource(R.string.wifi_only),
                icon = LineIcon.Wifi,
                iconBackground = c.purpleBg,
                iconTint = c.purple,
                onClick = { center.settings.update(main.id) { it.copy(wifiOnly = !it.wifiOnly) } },
            ) {
                ZSwitch(main.rules.wifiOnly, { on -> center.settings.update(main.id) { it.copy(wifiOnly = on) } })
            }
            RowLine()
            SettingRow(
                stringResource(R.string.exact_schedule),
                hint = stringResource(R.string.exact_schedule_hint),
                icon = LineIcon.Clock,
                onClick = { setExactSchedule(context, !prefs.exactSchedule) { on -> center.prefs.update { it.copy(exactSchedule = on) } } },
            ) {
                ZSwitch(prefs.exactSchedule, { on -> setExactSchedule(context, on) { center.prefs.update { p -> p.copy(exactSchedule = it) } } })
            }
            RowLine()
            SettingRow(
                stringResource(R.string.open_links),
                hint = stringResource(R.string.open_links_hint),
                icon = LineIcon.Link,
                onClick = { setOpenLinks(context, !prefs.openLinks) { on -> center.prefs.update { it.copy(openLinks = on) } } },
            ) {
                ZSwitch(prefs.openLinks, { on -> setOpenLinks(context, on) { center.prefs.update { p -> p.copy(openLinks = it) } } })
            }
            RowLine()
            SettingRow(
                "اختصار الرابط المنسوخ",
                hint = "لما تنسخ رابطًا وتفتح نزّلها، تظهر ورقة التحميل مباشرة. أندرويد يمنع مراقبة الحافظة بالخلفية، فالتعرف عند فتح التطبيق أو الرجوع له فقط.",
                icon = LineIcon.Clipboard,
                onClick = { center.prefs.update { it.copy(clipboardOffer = !it.clipboardOffer) } },
            ) {
                ZSwitch(prefs.clipboardOffer, { on -> center.prefs.update { it.copy(clipboardOffer = on) } })
            }
        }
        Group(stringResource(R.string.group_video), 1) {
            SettingRow(
                stringResource(R.string.preferred_quality),
                value = "${prefs.videoHeight}p",
                icon = LineIcon.Video,
                iconBackground = c.redBg,
                iconTint = c.red,
                onClick = { asking = Asking.Quality },
            )
            RowLine()
            VideoTools()
        }
        Group(stringResource(R.string.group_look), 2) {
            // The app's language (1.8.4): chosen at first run, changeable
            // here on every Android; save folders follow it.
            SettingRow(
                stringResource(R.string.language),
                value = stringResource(languageName(prefs.appLanguage.ifEmpty { appLanguage(context) })),
                icon = LineIcon.Languages,
                onClick = { asking = Asking.Language },
            )
            RowLine()
            SettingRow(
                stringResource(R.string.onb_replay),
                hint = stringResource(R.string.onb_replay_hint),
                icon = LineIcon.Info,
                onClick = { center.prefs.update { it.copy(onboardingDone = false) } },
            )
            RowLine()
            SettingRow(stringResource(R.string.look), value = stringResource(lookName(prefs.look)), icon = LineIcon.Moon, onClick = { asking = Asking.Look })
            RowLine()
            SettingRow(stringResource(R.string.app_style), value = stringResource(styleName(prefs.style)), icon = LineIcon.Image, onClick = { asking = Asking.Style })
            RowLine()
            SettingRow(
                stringResource(R.string.wallpaper),
                hint = stringResource(R.string.wallpaper_hint),
                value = stringResource(if (prefs.wallpaper == null) R.string.wallpaper_builtin else R.string.wallpaper_custom),
                icon = LineIcon.Image,
                onClick = { asking = Asking.Wallpaper },
            )
        }
        Group(stringResource(R.string.group_browser), 3) {
            val sites by browser.store.sites.collectAsStateWithLifecycle()
            val recent by browser.store.recent.collectAsStateWithLifecycle()
            val history by browser.store.history.collectAsStateWithLifecycle()
            SettingRow(
                stringResource(R.string.group_protection),
                hint = stringResource(R.string.protection_short),
                value = stringResource(if (protection.on.isEmpty()) R.string.guards_off else R.string.guards_on),
                icon = LineIcon.Shield,
                iconBackground = c.greenBg,
                iconTint = c.green,
                onClick = onProtection,
            )
            RowLine()
            SettingRow(
                stringResource(R.string.manage_sign_ins),
                hint = stringResource(R.string.sign_ins_short),
                value = pluralStringResource(R.plurals.sites, sites.size, sites.size),
                icon = LineIcon.Lock,
                onClick = onSignIns,
            )
            RowLine()
            SettingRow(
                stringResource(R.string.proxy),
                hint = stringResource(R.string.proxy_hint),
                value = if (prefs.proxyOn) "${prefs.proxyHost}:${prefs.proxyPort}" else stringResource(R.string.proxy_off),
                icon = LineIcon.Globe,
                onClick = { asking = Asking.Proxy },
            )
            RowLine()
            val nothing = recent.isEmpty() && history.isEmpty()
            SettingRow(
                stringResource(R.string.clear_visited),
                value = stringResource(if (nothing) R.string.nothing_to_clear else R.string.clear),
                valueColor = if (nothing) c.muted else c.red,
                icon = LineIcon.History,
                onClick = if (nothing) null else ({ browser.store.clearRecent() }),
                chevron = false,
            )
        }
        Group(stringResource(R.string.group_tools), 4) {
            SettingRow(
                stringResource(R.string.vault_title),
                hint = stringResource(R.string.vault_row_hint),
                icon = LineIcon.Lock,
                iconBackground = c.purpleBg,
                iconTint = c.purple,
                onClick = { asking = Asking.Vault },
            )
            RowLine()
            SettingRow(
                stringResource(R.string.wa_title),
                hint = stringResource(R.string.wa_row_hint),
                icon = LineIcon.Image,
                iconBackground = c.greenBg,
                iconTint = c.green,
                onClick = { asking = Asking.WhatsAppStatus },
            )
        }
        Group(stringResource(R.string.group_about), 5) {
            AppUpdateRows()
            RowLine()
            SettingRow(
                stringResource(R.string.legal_notices),
                icon = LineIcon.Info,
                onClick = { asking = Asking.Legal },
            )
        }
        Group(stringResource(R.string.group_my_info), 6) {
            DeveloperInfo()
        }
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp)) { PromiseNote() }
    }

    when (asking) {
        Asking.Language -> LanguageSheet(onDismiss = { asking = null })
        Asking.Look -> ChoiceSheet(
            stringResource(R.string.look),
            Look.entries.map { it to stringResource(lookName(it)) },
            prefs.look,
            onChoose = { look -> center.prefs.update { it.copy(look = look) } },
            onDismiss = { asking = null },
        )
        Asking.Style -> ChoiceSheet(
            stringResource(R.string.app_style),
            AppStyle.entries.map { it to stringResource(styleName(it)) },
            prefs.style,
            onChoose = { style -> center.prefs.update { it.copy(style = style) } },
            onDismiss = { asking = null },
        )
        Asking.Proxy -> ProxySheet(prefs, onSave = { updated ->
            center.prefs.update { updated }
            BrowserProxy.apply(updated)
        }, onDismiss = { asking = null })
        Asking.Connections -> ChoiceSheet(
            stringResource(R.string.connections_per_file),
            Prefs.CONNECTIONS.map { it to pluralStringResource(R.plurals.connections, it, "$it") },
            prefs.connections,
            onChoose = { n -> center.prefs.update { it.copy(connections = n) } },
            onDismiss = { asking = null },
        )
        Asking.SavePlace -> ChoiceSheet(
            stringResource(R.string.save_place),
            listOf(false to stringResource(R.string.save_default), true to stringResource(R.string.save_choose)),
            chosen = prefs.saveTree != null,
            onChoose = { choose ->
                if (choose) {
                    pickFolder.launch(null)
                } else {
                    prefs.saveTree?.let { old -> releaseFolder(context, old) }
                    center.prefs.update { it.copy(saveTree = null) }
                }
            },
            onDismiss = { asking = null },
        )
        Asking.SpeedLimit -> ChoiceSheet(
            stringResource(R.string.speed_limit),
            Prefs.SPEED_LIMITS.map {
                it to (it?.let { rate -> stringResource(R.string.per_second, Units.size(rate, units)) } ?: stringResource(R.string.no_limit))
            },
            prefs.speedLimit,
            onChoose = { rate -> center.prefs.update { it.copy(speedLimit = rate) } },
            onDismiss = { asking = null },
        )
        Asking.Wallpaper -> ChoiceSheet(
            stringResource(R.string.wallpaper),
            listOf(false to stringResource(R.string.wallpaper_reset), true to stringResource(R.string.wallpaper_choose)),
            chosen = prefs.wallpaper != null,
            onChoose = { choose ->
                if (choose) {
                    pickWallpaper.launch(
                        androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                } else {
                    center.prefs.update { it.copy(wallpaper = null) }
                }
            },
            onDismiss = { asking = null },
        )
        Asking.Vault -> VaultScreen(onClose = { asking = null })
        Asking.WhatsAppStatus -> WhatsAppStatusSheet(onDismiss = { asking = null })
        Asking.Legal -> ZSheet(onDismiss = { asking = null }, label = stringResource(R.string.legal_notices)) {
            SheetTitle(stringResource(R.string.legal_notices)) { SheetClose { asking = null } }
            ZText(stringResource(R.string.legal_text), size = 14.5.sp, color = Z.colors.muted)
        }
        Asking.Quality -> ChoiceSheet(
            stringResource(R.string.preferred_quality),
            Prefs.VIDEO_HEIGHTS.map { it to "${it}p" },
            prefs.videoHeight,
            onChoose = { h -> center.prefs.update { it.copy(videoHeight = h) } },
            onDismiss = { asking = null },
        )
        null -> {}
    }
}

/**
 * A scheduled queue starts by itself (0.5.0): turning it on asks Android for
 * the exact-alarm permission (its own screen, from Android 12); the job
 * scheduler remains the fallback if it is refused.
 */
private fun setExactSchedule(context: Context, on: Boolean, save: (Boolean) -> Unit) {
    save(on)
    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms != null && !alarms.canScheduleExactAlarms()) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)),
                )
            }
        }
    }
}

/** Opening video-site links in Zajil (0.5.0): the alias, on or off at once. */
private fun setOpenLinks(context: Context, on: Boolean, save: (Boolean) -> Unit) {
    runCatching {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, "io.github.motalim_ai.zajil.OpenLinkAlias"),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
    save(on)
}

/** The app's language: the system's, Arabic or English (Android 13 and later). */
@Composable
fun LanguageSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    ChoiceSheet(
        stringResource(R.string.language),
        listOf("" to stringResource(R.string.as_system), "ar" to stringResource(R.string.arabic), "en" to stringResource(R.string.english)),
        appLanguage(context),
        onChoose = { chooseLanguage(context, it) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun Group(title: String, index: Int = 0, content: @Composable ColumnScope.() -> Unit) {
    RiseIn(index) {
        Column {
            SectionLabel(title)
            ZCard(Modifier.padding(horizontal = 18.dp), content = content)
        }
    }
}

/**
 * yt-dlp's version, and a newer one from the signed list when the user asks
 * (ADR-0012, section 8). Nothing is checked unless the row is tapped.
 */
@Composable
private fun VideoTools() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Z.colors
    var version by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<ToolsState>(ToolsState.Idle) }
    LaunchedEffect(Unit) { version = runCatching { YtDlp.version(context) }.getOrNull() }
    val check = {
        state = ToolsState.Checking
        scope.launch {
            state = ToolsUpdate.check(context).fold(
                onSuccess = { offer -> if (offer == null) ToolsState.Latest else ToolsState.Offered(offer) },
                onFailure = { ToolsState.Failed },
            )
        }
    }
    val hint = listOfNotNull(
        stringResource(R.string.ytdlp_version, version ?: "…"),
        stringResource(
            when (state) {
                ToolsState.Idle -> R.string.tools_signed
                ToolsState.Checking -> R.string.ytdlp_checking
                ToolsState.Latest -> R.string.ytdlp_latest
                ToolsState.Failed -> R.string.ytdlp_failed
                ToolsState.Done -> R.string.ytdlp_done
                is ToolsState.Offered -> R.string.tools_signed
            },
        ),
    ).joinToString(stringResource(R.string.list_sep))
    when (val s = state) {
        is ToolsState.Offered -> SettingRow(
            stringResource(R.string.video_tools),
            hint = hint,
            value = stringResource(R.string.ytdlp_update_to, s.offer.tools.ytDlpVersion),
            valueColor = c.accent,
            icon = LineIcon.Update,
            iconBackground = c.greenBg,
            iconTint = c.green,
            onClick = {
                state = ToolsState.Checking
                scope.launch {
                    state = if (ToolsUpdate.apply(context, s.offer).isSuccess) ToolsState.Done else ToolsState.Failed
                }
            },
        )
        else -> SettingRow(
            stringResource(R.string.video_tools),
            hint = hint,
            icon = LineIcon.Update,
            iconBackground = c.greenBg,
            iconTint = c.green,
            onClick = if (s == ToolsState.Checking) null else ({ check() }),
        ) {
            Pill(stringResource(if (version != null) R.string.tools_ready else R.string.ytdlp_checking), c.greenBg, c.green, height = 28.dp)
        }
    }
}

private sealed interface ToolsState {
    data object Idle : ToolsState
    data object Checking : ToolsState
    data object Latest : ToolsState
    data object Failed : ToolsState
    data object Done : ToolsState
    data class Offered(val offer: ToolsUpdate.Offer) : ToolsState
}

private fun styleName(style: AppStyle) = when (style) {
    AppStyle.Violet -> R.string.style_violet
    AppStyle.Beige -> R.string.style_beige
    AppStyle.Glass -> R.string.style_glass
    AppStyle.Cartoon -> R.string.style_cartoon
}

private fun lookName(look: Look) = when (look) {
    Look.System -> R.string.as_system
    Look.Light -> R.string.look_light
    Look.Dark -> R.string.look_dark
}

private fun languageName(tag: String) = when (tag) {
    "ar" -> R.string.arabic
    "en" -> R.string.english
    else -> R.string.as_system
}

/** The app's own language ("": the system's), from Android 13. */
internal fun appLanguage(context: android.content.Context): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return ""
    val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales ?: return ""
    return if (locales.isEmpty) "" else locales[0].language
}

/** The language the save folders are named in: the chosen one, else the app's current. */
internal fun folderLanguage(context: android.content.Context): String {
    val chosen = io.github.motalim_ai.zajil.downloads.AppPrefs(context).prefs.value.appLanguage
    if (chosen.isNotEmpty()) return chosen
    return context.resources.configuration.locales[0].language
}

internal fun setAppLanguage(context: android.content.Context, tag: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    context.getSystemService(LocaleManager::class.java)?.applicationLocales =
        if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
}

/** Gives back the permission of a folder no longer used. */
private fun releaseFolder(context: Context, tree: String) {
    runCatching {
        context.contentResolver.releasePersistableUriPermission(
            Uri.parse(tree),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
}



/** The user's own browser proxy (1.4) and the visible-IP check. */
@Composable
private fun ProxySheet(prefs: Prefs, onSave: (Prefs) -> Unit, onDismiss: () -> Unit) {
    val c = Z.colors
    val scope = rememberCoroutineScope()
    var host by rememberSaveable { mutableStateOf(prefs.proxyHost) }
    var port by rememberSaveable { mutableStateOf(if (prefs.proxyPort > 0) "${prefs.proxyPort}" else "") }
    var type by rememberSaveable { mutableStateOf(prefs.proxyType) }
    var note by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val bad = stringResource(R.string.proxy_bad)
    val applied = stringResource(R.string.proxy_applied)
    val failed = stringResource(R.string.ip_failed)
    val ipTemplate = stringResource(R.string.ip_is, "%s")
    ZSheet(onDismiss = onDismiss, label = stringResource(R.string.proxy)) {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
            SheetTitle(stringResource(R.string.proxy)) { SheetClose(onDismiss) }
            ZText(stringResource(R.string.proxy_hint), size = 13.5.sp, color = c.muted)
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                ProxyType.entries.forEach { t ->
                    QuietButton(
                        if (t == ProxyType.Http) "HTTP" else "SOCKS5",
                        onClick = { type = t },
                        modifier = Modifier.weight(1f),
                        color = if (type == t) c.accent else c.ink,
                        raised = type == t,
                    )
                }
            }
            ZField(host, { host = it }, stringResource(R.string.proxy_host), icon = LineIcon.Globe)
            ZField(port, { port = it.filter(Char::isDigit).take(5) }, stringResource(R.string.proxy_port), icon = LineIcon.Link)
            MainButton(stringResource(R.string.proxy_apply), onClick = {
                val p = port.toIntOrNull() ?: 0
                if (host.isBlank() || p !in 1..65535 || host.any { it.isWhitespace() || it == '/' }) {
                    note = bad
                } else {
                    onSave(prefs.copy(proxyHost = host.trim(), proxyPort = p, proxyType = type))
                    note = applied
                }
            })
            if (prefs.proxyOn) {
                QuietButton(stringResource(R.string.proxy_turn_off), onClick = {
                    onSave(prefs.copy(proxyHost = "", proxyPort = 0))
                    host = ""
                    port = ""
                    note = applied
                })
            }
            QuietButton(
                if (checking) stringResource(R.string.checking_ip) else stringResource(R.string.check_ip),
                onClick = {
                    if (!checking) {
                        checking = true
                        val current = prefs.copy(
                            proxyHost = host.trim(),
                            proxyPort = port.toIntOrNull() ?: 0,
                            proxyType = type,
                        )
                        scope.launch {
                            val ip = BrowserProxy.visibleIp(current)
                            checking = false
                            note = ip?.let { ipTemplate.format(it) } ?: failed
                        }
                    }
                },
            )
            ZText(stringResource(R.string.ip_note), size = 12.5.sp, color = c.faint)
            note?.let { ZText(it, size = 13.5.sp, color = c.green) }
        }
    }
}
