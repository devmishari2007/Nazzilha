package io.github.motalim_ai.zajil.ui

import android.app.Activity
import android.net.Uri
import android.provider.DocumentsContract
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.motalim_ai.zajil.R
import io.github.motalim_ai.zajil.downloads
import io.github.motalim_ai.zajil.downloads.Download
import io.github.motalim_ai.zajil.downloads.Status
import io.github.motalim_ai.zajil.downloads.Vault
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The encrypted vault's full page (1.8), replacing the 1.6 sheet:
 * create (PIN pad or password, confirmed), unlock with shake/haptic
 * on a wrong try and a persisted growing wait, restore a previous
 * vault by picking its folder (after a reinstall or on another
 * phone), migrate the old plain vault, the file list inside (open
 * decrypted-temp in the viewer, move out, delete), change the
 * credential, and the forgot path whose only end is wiping the
 * vault after typing the confirmation word.
 *
 * Mount it only while shown (an overlay over the current tab):
 * leaving the page, backgrounding the app or turning the screen off
 * locks the vault and wipes the key and decrypted copies, and
 * FLAG_SECURE keeps the page out of screenshots and recents previews
 * while it is up.
 */
private enum class VaultPhase { Loading, None, Create, LegacyPin, Unlock, Open, Change, Forgot, Wipe }

@Composable
fun VaultScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val center = context.downloads
    val c = Z.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val tick = rememberTick()

    var phase by remember { mutableStateOf(VaultPhase.Loading) }
    var vaultState by remember { mutableStateOf<Vault.State?>(null) }
    var kind by remember { mutableStateOf(Vault.CredentialKind.Pin) }
    var entry by remember { mutableStateOf("") }
    var firstEntry by remember { mutableStateOf("") }
    var step by remember { mutableIntStateOf(0) }
    var legacyMode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf<Int?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteBad by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<Vault.Item>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf<Vault.Item?>(null) }
    var lockoutMs by remember { mutableLongStateOf(0L) }
    var shakes by remember { mutableIntStateOf(0) }
    val shakeX = remember { Animatable(0f) }

    fun say(text: String, bad: Boolean = false) {
        note = text
        noteBad = bad
    }

    fun fail(text: String) {
        say(text, bad = true)
        shakes++
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun resetEntry() {
        entry = ""
        firstEntry = ""
        step = 0
    }

    suspend fun refresh(toOpen: Boolean = false) {
        val state = withContext(Dispatchers.IO) { Vault.state(context) }
        vaultState = state
        lockoutMs = withContext(Dispatchers.IO) { Vault.lockoutRemainingMs(context) }
        when (state.status) {
            Vault.Status.Unlocked -> {
                items = withContext(Dispatchers.IO) { Vault.list(context) }
                phase = VaultPhase.Open
            }
            Vault.Status.Locked -> {
                if (!toOpen) {
                    kind = state.kind ?: Vault.CredentialKind.Pin
                    phase = VaultPhase.Unlock
                }
            }
            Vault.Status.Legacy -> phase = VaultPhase.LegacyPin
            Vault.Status.None -> phase = VaultPhase.None
        }
    }

    // Screenshot/recents protection while the page is up, and the
    // key dies with the page.
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            Vault.lock(context)
        }
    }

    // Backgrounding or screen-off locks at once.
    val lifecycleOwner = LocalLifecycleOwner.current
    val phaseNow by rememberUpdatedState(phase)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                Vault.lock(context)
                if (ViewerBus.current.value?.uri?.contains("vault-open") == true) {
                    ViewerBus.current.value = null
                }
                if (phaseNow == VaultPhase.Open || phaseNow == VaultPhase.Change) {
                    items = emptyList()
                    resetEntry()
                    phase = VaultPhase.Unlock
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        // A killed process may have left decrypted copies behind.
        if (!Vault.isUnlocked()) Vault.lock(context)
        refresh()
    }

    LaunchedEffect(shakes) {
        if (shakes == 0) return@LaunchedEffect
        for (offset in listOf(-14f, 12f, -8f, 6f, 0f)) {
            shakeX.animateTo(offset, tween(55))
        }
    }

    // The lockout countdown.
    LaunchedEffect(phase, lockoutMs > 0) {
        while (lockoutMs > 0) {
            delay(500)
            lockoutMs = withContext(Dispatchers.IO) { Vault.lockoutRemainingMs(context) }
        }
    }

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        busy = true
        busyText = R.string.vault_busy_working
        scope.launch {
            val result = withContext(Dispatchers.IO) { Vault.adoptTree(context, tree) }
            busy = false
            busyText = null
            when (result) {
                Vault.AdoptResult.FoundPin, Vault.AdoptResult.FoundPassword -> {
                    resetEntry()
                    refresh()
                    say(context.getString(R.string.vault_restore_found))
                    tick()
                }
                Vault.AdoptResult.NoHeader ->
                    fail(context.getString(R.string.vault_restore_not_found))
                Vault.AdoptResult.Failed ->
                    fail(context.getString(R.string.tools_failed))
            }
        }
    }

    fun pickVaultFolder() {
        // Start the picker at the vault folder when it exists.
        val initial = runCatching {
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download/Nazzilha/${Vault.FOLDER_NAME}",
            )
        }.getOrNull()
        pickFolder.launch(initial)
    }

    fun migrationNote(migrated: Int, left: Int) {
        when {
            left > 0 -> say(context.getString(R.string.vault_migration_left, left), bad = true)
            migrated > 0 -> say(context.getString(R.string.vault_migrated, migrated))
        }
    }

    fun submit() {
        if (busy || lockoutMs > 0) return
        when (phase) {
            VaultPhase.LegacyPin -> {
                if (entry.length !in 4..8) {
                    fail(context.getString(R.string.vault_too_short))
                    return
                }
                busy = true
                busyText = R.string.vault_busy_unlocking
                val pin = entry
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { Vault.verifyLegacyPin(context, pin) }
                    busy = false
                    busyText = null
                    lockoutMs = withContext(Dispatchers.IO) { Vault.lockoutRemainingMs(context) }
                    if (ok) {
                        legacyMode = true
                        kind = Vault.CredentialKind.Pin
                        resetEntry()
                        note = null
                        phase = VaultPhase.Create
                        tick()
                    } else {
                        resetEntry()
                        fail(context.getString(R.string.vault_legacy_wrong))
                    }
                }
            }
            VaultPhase.Unlock -> {
                if (entry.isEmpty()) return
                busy = true
                busyText = R.string.vault_busy_unlocking
                val credential = entry
                scope.launch {
                    val result = withContext(Dispatchers.IO) { Vault.unlock(context, credential) }
                    busy = false
                    busyText = null
                    when (result) {
                        is Vault.UnlockResult.Success -> {
                            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                Vault.lock(context)
                                resetEntry()
                                phase = VaultPhase.Unlock
                                return@launch
                            }
                            resetEntry()
                            note = null
                            refresh(toOpen = true)
                            migrationNote(result.migrated, result.migrationLeft)
                            tick()
                        }
                        is Vault.UnlockResult.Wrong -> {
                            resetEntry()
                            lockoutMs = result.delayMs
                            fail(context.getString(R.string.vault_wrong))
                        }
                        is Vault.UnlockResult.LockedOut -> {
                            lockoutMs = result.remainingMs
                            fail(context.getString(R.string.vault_wrong))
                        }
                        Vault.UnlockResult.NoVault -> {
                            resetEntry()
                            refresh()
                            fail(context.getString(R.string.vault_no_vault_here))
                        }
                        Vault.UnlockResult.Corrupt ->
                            fail(context.getString(R.string.vault_corrupt))
                    }
                }
            }
            VaultPhase.Create, VaultPhase.Change -> {
                if (step == 0) {
                    if (!Vault.validCredential(kind, entry)) {
                        fail(context.getString(R.string.vault_too_short))
                        return
                    }
                    firstEntry = entry
                    entry = ""
                    step = 1
                    note = null
                    tick()
                    return
                }
                if (entry != firstEntry) {
                    resetEntry()
                    fail(context.getString(R.string.vault_mismatch))
                    return
                }
                val credential = entry
                val chosenKind = kind
                val changing = phase == VaultPhase.Change
                busy = true
                busyText = if (changing) R.string.vault_busy_working else R.string.vault_busy_creating
                scope.launch {
                    if (changing) {
                        val result = withContext(Dispatchers.IO) {
                            Vault.changeCredential(context, credential, chosenKind)
                        }
                        busy = false
                        busyText = null
                        resetEntry()
                        when (result) {
                            Vault.ChangeResult.Success -> {
                                phase = VaultPhase.Open
                                say(context.getString(R.string.vault_changed))
                                tick()
                            }
                            Vault.ChangeResult.OldStillValid -> {
                                phase = VaultPhase.Open
                                say(context.getString(R.string.vault_change_old_still), bad = true)
                            }
                            Vault.ChangeResult.Failed ->
                                fail(context.getString(R.string.vault_change_failed))
                        }
                    } else {
                        val result = withContext(Dispatchers.IO) {
                            if (legacyMode) {
                                Vault.createAfterLegacy(context, credential, chosenKind)
                            } else {
                                Vault.create(context, credential, chosenKind)
                            }
                        }
                        busy = false
                        busyText = null
                        if (result == null) {
                            resetEntry()
                            fail(context.getString(R.string.tools_failed))
                        } else {
                            legacyMode = false
                            resetEntry()
                            note = null
                            refresh(toOpen = true)
                            if (result.migrated > 0 || result.migrationLeft > 0) {
                                migrationNote(result.migrated, result.migrationLeft)
                            } else {
                                say(context.getString(R.string.vault_created))
                            }
                            tick()
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    BackHandler {
        when (phase) {
            VaultPhase.Change -> {
                resetEntry()
                phase = VaultPhase.Open
            }
            VaultPhase.Forgot, VaultPhase.Wipe -> {
                resetEntry()
                phase = VaultPhase.Unlock
            }
            VaultPhase.Create -> {
                resetEntry()
                scope.launch { refresh() }
            }
            else -> onClose()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(c.bg, c.bgBottom))),
    ) {
        // Violet glow behind the lock, in Nazzilha's identity.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 40.dp)
                .size(300.dp)
                .clip(CircleShape)
                .background(c.accent.copy(alpha = 0.10f)),
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 95.dp)
                .size(190.dp)
                .clip(CircleShape)
                .background(c.accent.copy(alpha = 0.10f)),
        )
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(c.surface)
                        .border(1.dp, c.line, CircleShape)
                        .clickable(role = Role.Button) { onClose() },
                    contentAlignment = Alignment.Center,
                ) { ZIcon(LineIcon.Close, c.ink, 20.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    ZText(
                        stringResource(R.string.vault_title),
                        size = 19.sp, weight = FontWeight.Bold, maxLines = 1,
                    )
                    ZText(
                        stringResource(R.string.vault_subtitle),
                        size = 12.5.sp, color = c.muted, maxLines = 1,
                    )
                }
                if (phase == VaultPhase.Open) {
                    SoftButton(stringResource(R.string.vault_lock), {
                        Vault.lock(context)
                        items = emptyList()
                        resetEntry()
                        note = null
                        scope.launch { refresh() }
                    })
                }
            }

            if (busy) {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    ThinBar(null)
                    busyText?.let {
                        ZText(
                            stringResource(it),
                            Modifier.padding(top = 8.dp),
                            size = 13.sp, color = c.muted,
                        )
                    }
                }
            }
            note?.let {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Note(
                        it,
                        if (noteBad) c.redBg else c.greenBg,
                        if (noteBad) c.red else c.green,
                        LineIcon.Info,
                    )
                }
            }

            when (phase) {
                VaultPhase.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ThinBar(null, Modifier.width(180.dp))
                }
                VaultPhase.Open -> VaultFileList(
                    items = items,
                    busy = busy,
                    folderShown = vaultState?.folderShown,
                    onOpen = { item ->
                        if (busy) return@VaultFileList
                        busy = true
                        busyText = R.string.vault_busy_working
                        scope.launch {
                            val file = withContext(Dispatchers.IO) { Vault.openTemp(context, item) }
                            busy = false
                            busyText = null
                            if (file == null) {
                                fail(context.getString(R.string.vault_open_failed))
                            } else {
                                ViewerBus.current.value = Download(
                                    id = -kotlin.math.abs(item.id.hashCode().toLong()) - 1,
                                    url = "",
                                    status = Status.Done,
                                    uri = Uri.fromFile(file).toString(),
                                    shownName = item.name,
                                    total = item.size,
                                    finishedAt = item.addedAt.takeIf { it > 0 },
                                )
                            }
                        }
                    },
                    onMoveOut = { item ->
                        if (busy) return@VaultFileList
                        busy = true
                        busyText = R.string.vault_busy_working
                        scope.launch {
                            val published = withContext(Dispatchers.IO) {
                                Vault.moveOut(context, item)
                            }
                            busy = false
                            busyText = null
                            if (published == null) {
                                fail(context.getString(R.string.vault_move_out_failed))
                            } else {
                                item.downloadId?.let { center.relinkVaultOut(it, published) }
                                say(context.getString(R.string.vault_moved_out))
                                refresh(toOpen = true)
                            }
                        }
                    },
                    onDelete = { confirmDelete = it },
                    onChangeCredential = {
                        kind = vaultState?.kind ?: Vault.CredentialKind.Pin
                        resetEntry()
                        note = null
                        phase = VaultPhase.Change
                    },
                )
                else -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    VaultHero(open = false)
                    Spacer(Modifier.height(18.dp))
                    when (phase) {
                        VaultPhase.None -> {
                            ZText(
                                stringResource(R.string.vault_create_title),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            ZText(
                                stringResource(R.string.vault_create_body),
                                Modifier.padding(top = 8.dp),
                                size = 14.sp, color = c.muted, align = TextAlign.Center,
                            )
                            Spacer(Modifier.height(18.dp))
                            MainButton(
                                stringResource(R.string.vault_create),
                                onClick = {
                                    legacyMode = false
                                    kind = Vault.CredentialKind.Pin
                                    resetEntry()
                                    note = null
                                    phase = VaultPhase.Create
                                },
                                modifier = Modifier.fillMaxWidth(),
                                icon = LineIcon.Lock,
                            )
                            Spacer(Modifier.height(14.dp))
                            ZCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp)) {
                                    ZText(
                                        stringResource(R.string.vault_restore_title),
                                        size = 16.sp, weight = FontWeight.SemiBold,
                                    )
                                    ZText(
                                        stringResource(R.string.vault_restore_body),
                                        Modifier.padding(top = 6.dp),
                                        size = 13.5.sp, color = c.muted,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    QuietButton(
                                        stringResource(R.string.vault_restore_pick),
                                        onClick = { if (!busy) pickVaultFolder() },
                                        modifier = Modifier.fillMaxWidth(),
                                        height = 52.dp,
                                        icon = LineIcon.Folder,
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Note(
                                stringResource(R.string.vault_create_existing_warning),
                                c.amberBg, c.amber, LineIcon.ShieldAlert,
                            )
                        }
                        VaultPhase.LegacyPin -> {
                            ZText(
                                stringResource(R.string.vault_legacy_title),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            ZText(
                                stringResource(R.string.vault_legacy_body),
                                Modifier.padding(top = 8.dp),
                                size = 14.sp, color = c.muted, align = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.graphicsLayer { translationX = shakeX.value }) {
                                PinEntry(
                                    entry = entry,
                                    onEntry = { entry = it },
                                    enabled = !busy && lockoutMs == 0L,
                                    maxLength = 8,
                                    onSubmit = { submit() },
                                )
                            }
                            LockoutLine(lockoutMs)
                            Spacer(Modifier.height(14.dp))
                            MainButton(
                                stringResource(R.string.vault_legacy_continue),
                                onClick = { submit() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && lockoutMs == 0L && entry.length in 4..8,
                                icon = LineIcon.LockOpen,
                            )
                        }
                        VaultPhase.Unlock -> {
                            ZText(
                                stringResource(R.string.vault_unlock_title),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            vaultState?.folderShown?.let { folder ->
                                ZText(
                                    stringResource(R.string.vault_folder_label, folder),
                                    Modifier.padding(top = 6.dp),
                                    size = 12.5.sp, color = c.faint, align = TextAlign.Center,
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.graphicsLayer { translationX = shakeX.value }) {
                                if (kind == Vault.CredentialKind.Pin) {
                                    PinEntry(
                                        entry = entry,
                                        onEntry = { entry = it },
                                        enabled = !busy && lockoutMs == 0L,
                                        maxLength = 12,
                                        onSubmit = { submit() },
                                    )
                                } else {
                                    PasswordEntry(
                                        entry = entry,
                                        onEntry = { entry = it },
                                        hint = stringResource(R.string.vault_enter_password_hint),
                                        enabled = !busy && lockoutMs == 0L,
                                        onSubmit = { submit() },
                                    )
                                }
                            }
                            LockoutLine(lockoutMs)
                            Spacer(Modifier.height(14.dp))
                            MainButton(
                                stringResource(R.string.vault_unlock),
                                onClick = { submit() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && lockoutMs == 0L && entry.isNotEmpty(),
                                icon = LineIcon.LockOpen,
                            )
                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = {
                                kind = if (kind == Vault.CredentialKind.Pin) {
                                    Vault.CredentialKind.Password
                                } else {
                                    Vault.CredentialKind.Pin
                                }
                                entry = ""
                            }) {
                                ZText(
                                    stringResource(
                                        if (kind == Vault.CredentialKind.Pin) {
                                            R.string.vault_use_password_instead
                                        } else {
                                            R.string.vault_use_pin_instead
                                        },
                                    ),
                                    size = 13.5.sp, color = c.link,
                                )
                            }
                            TextButton(onClick = {
                                resetEntry()
                                note = null
                                phase = VaultPhase.Forgot
                            }) {
                                ZText(
                                    stringResource(R.string.vault_forgot),
                                    size = 13.5.sp, color = c.red,
                                )
                            }
                            TextButton(onClick = { if (!busy) pickVaultFolder() }) {
                                ZText(
                                    stringResource(R.string.vault_restore_pick),
                                    size = 13.5.sp, color = c.muted,
                                )
                            }
                        }
                        VaultPhase.Create, VaultPhase.Change -> {
                            val changing = phase == VaultPhase.Change
                            ZText(
                                stringResource(
                                    if (changing) R.string.vault_change_title else R.string.vault_create_title,
                                ),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            ZText(
                                stringResource(
                                    when {
                                        changing -> R.string.vault_change_body
                                        step == 1 && kind == Vault.CredentialKind.Pin -> R.string.vault_confirm_hint
                                        step == 1 -> R.string.vault_confirm_password_hint
                                        kind == Vault.CredentialKind.Pin -> R.string.vault_pin_strong_hint
                                        else -> R.string.vault_password_strong_hint
                                    },
                                ),
                                Modifier.padding(top = 8.dp),
                                size = 14.sp, color = c.muted, align = TextAlign.Center,
                            )
                            if (step == 0) {
                                Spacer(Modifier.height(16.dp))
                                Segmented(
                                    options = listOf(
                                        Vault.CredentialKind.Pin to stringResource(R.string.vault_choose_pin),
                                        Vault.CredentialKind.Password to stringResource(R.string.vault_choose_password),
                                    ),
                                    chosen = kind,
                                    onChoose = {
                                        kind = it
                                        entry = ""
                                    },
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.graphicsLayer { translationX = shakeX.value }) {
                                if (kind == Vault.CredentialKind.Pin) {
                                    PinEntry(
                                        entry = entry,
                                        onEntry = { entry = it },
                                        enabled = !busy,
                                        maxLength = 12,
                                        onSubmit = { submit() },
                                    )
                                } else {
                                    Column {
                                        PasswordEntry(
                                            entry = entry,
                                            onEntry = { entry = it },
                                            hint = stringResource(R.string.vault_password_label),
                                            enabled = !busy,
                                            onSubmit = { submit() },
                                        )
                                        if (step == 0) StrengthLine(entry)
                                    }
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            MainButton(
                                stringResource(
                                    when {
                                        step == 0 -> R.string.vault_next
                                        changing -> R.string.vault_change_credential
                                        else -> R.string.vault_create
                                    },
                                ),
                                onClick = { submit() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && entry.isNotEmpty(),
                                icon = LineIcon.Lock,
                            )
                            TextButton(onClick = {
                                resetEntry()
                                note = null
                                if (changing) phase = VaultPhase.Open else scope.launch { refresh() }
                            }) {
                                ZText(stringResource(R.string.cancel_sheet), size = 13.5.sp, color = c.muted)
                            }
                        }
                        VaultPhase.Forgot -> {
                            ZText(
                                stringResource(R.string.vault_forgot_title),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            ZText(
                                stringResource(R.string.vault_forgot_body),
                                Modifier.padding(top = 8.dp),
                                size = 14.5.sp, color = c.muted, align = TextAlign.Center,
                            )
                            Spacer(Modifier.height(18.dp))
                            MainButton(
                                stringResource(R.string.vault_forgot_understand),
                                onClick = {
                                    resetEntry()
                                    phase = VaultPhase.Wipe
                                },
                                modifier = Modifier.fillMaxWidth(),
                                background = c.red,
                                icon = LineIcon.ShieldAlert,
                            )
                            TextButton(onClick = { phase = VaultPhase.Unlock }) {
                                ZText(stringResource(R.string.cancel_sheet), size = 13.5.sp, color = c.muted)
                            }
                        }
                        VaultPhase.Wipe -> {
                            val wipeWord = stringResource(R.string.vault_wipe_word)
                            ZText(
                                stringResource(R.string.vault_forgot_title),
                                size = 20.sp, weight = FontWeight.Bold, align = TextAlign.Center,
                            )
                            ZText(
                                stringResource(R.string.vault_wipe_confirm_body),
                                Modifier.padding(top = 8.dp),
                                size = 14.5.sp, color = c.muted, align = TextAlign.Center,
                            )
                            ZText(
                                wipeWord,
                                Modifier.padding(top = 14.dp),
                                size = 26.sp, weight = FontWeight.Bold, color = c.red,
                                align = TextAlign.Center,
                            )
                            Spacer(Modifier.height(14.dp))
                            ZField(
                                value = entry,
                                onValue = { entry = it },
                                hint = wipeWord,
                                modifier = Modifier.fillMaxWidth(),
                                icon = LineIcon.Close,
                            )
                            Spacer(Modifier.height(14.dp))
                            MainButton(
                                stringResource(R.string.vault_wipe_button),
                                onClick = {
                                    if (busy) return@MainButton
                                    busy = true
                                    busyText = R.string.vault_busy_working
                                    scope.launch {
                                        val gone = withContext(Dispatchers.IO) { Vault.wipe(context) }
                                        busy = false
                                        busyText = null
                                        resetEntry()
                                        refresh()
                                        if (gone) {
                                            say(context.getString(R.string.vault_wiped))
                                        } else {
                                            fail(context.getString(R.string.vault_wipe_failed))
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && entry.trim().equals(wipeWord, ignoreCase = true),
                                background = c.red,
                                icon = LineIcon.Close,
                            )
                            TextButton(onClick = {
                                resetEntry()
                                phase = VaultPhase.Unlock
                            }) {
                                ZText(stringResource(R.string.cancel_sheet), size = 13.5.sp, color = c.muted)
                            }
                        }
                        else -> Unit
                    }
                    Spacer(Modifier.height(22.dp))
                    ZText(
                        stringResource(R.string.vault_limits),
                        size = 12.sp, color = c.faint, align = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { ZText(stringResource(R.string.delete), size = 17.sp, weight = FontWeight.Bold) },
            text = {
                ZText(
                    stringResource(R.string.vault_delete_confirm, item.name),
                    size = 14.sp, color = c.muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        val gone = withContext(Dispatchers.IO) { Vault.delete(context, item) }
                        if (gone) {
                            item.downloadId?.let { center.setVaulted(it, false) }
                            say(context.getString(R.string.vault_deleted))
                            refresh(toOpen = true)
                        } else {
                            fail(context.getString(R.string.tools_failed))
                        }
                    }
                }) { ZText(stringResource(R.string.delete), color = c.red, weight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    ZText(stringResource(R.string.cancel_sheet))
                }
            },
            containerColor = c.surface,
        )
    }
}

/** The violet lock medallion; it springs open when the vault does. */
@Composable
private fun VaultHero(open: Boolean) {
    val c = Z.colors
    val scale by animateFloatAsState(
        if (open) 1.08f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 260f),
        label = "vault-hero",
    )
    Box(
        Modifier
            .size(104.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(c.heroInner, c.accent))),
        contentAlignment = Alignment.Center,
    ) {
        ZIcon(if (open) LineIcon.LockOpen else LineIcon.Lock, Color.White, 46.dp)
    }
}

@Composable
private fun LockoutLine(lockoutMs: Long) {
    if (lockoutMs <= 0) return
    val totalSeconds = (lockoutMs + 999) / 1000
    val clock = "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    ZText(
        stringResource(R.string.vault_try_again_in) + " " + clock,
        Modifier.padding(top = 12.dp),
        size = 13.5.sp, color = Z.colors.red, weight = FontWeight.SemiBold,
        align = TextAlign.Center,
    )
}

/** Dots over a comfortable digit pad; digits tick, erase is a key too. */
@Composable
private fun PinEntry(
    entry: String,
    onEntry: (String) -> Unit,
    enabled: Boolean,
    maxLength: Int,
    onSubmit: () -> Unit,
) {
    val c = Z.colors
    val tick = rememberTick()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val slots = maxOf(4, entry.length)
            for (i in 0 until slots) {
                val filled = i < entry.length
                val color by animateColorAsState(
                    if (filled) c.accent else c.outline, label = "pin-dot",
                )
                Box(
                    Modifier
                        .size(if (filled) 14.dp else 11.dp)
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("erase", "0", "done"),
        )
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { key ->
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    !enabled -> c.sunken.copy(alpha = 0.5f)
                                    key == "done" -> c.accent
                                    else -> c.surface
                                },
                            )
                            .border(1.dp, c.line, CircleShape)
                            .clickable(enabled = enabled, role = Role.Button) {
                                tick()
                                when (key) {
                                    "erase" -> onEntry(entry.dropLast(1))
                                    "done" -> onSubmit()
                                    else -> if (entry.length < maxLength) onEntry(entry + key)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (key) {
                            "erase" -> ZIcon(LineIcon.Back, c.ink, 24.dp)
                            "done" -> ZIcon(LineIcon.Check, Color.White, 26.dp)
                            else -> ZText(key, size = 26.sp, weight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** A password field with show/hide; the keyboard never learns it (no autofill hints). */
@Composable
private fun PasswordEntry(
    entry: String,
    onEntry: (String) -> Unit,
    hint: String,
    enabled: Boolean,
    onSubmit: () -> Unit,
) {
    val c = Z.colors
    var shown by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZIcon(LineIcon.Lock, c.muted, 20.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (entry.isEmpty()) ZText(hint, color = c.muted, size = 15.sp, maxLines = 1)
            BasicTextField(
                value = entry,
                onValueChange = { if (it.length <= 128) onEntry(it) },
                singleLine = true,
                enabled = enabled,
                visualTransformation = if (shown) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                textStyle = TextStyle(
                    fontFamily = Plex, fontSize = 16.sp, color = c.ink,
                    textDirection = TextDirection.Content,
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(onClick = { shown = !shown }) {
            ZText(
                stringResource(if (shown) R.string.vault_hide else R.string.vault_show),
                size = 13.sp, color = c.link, weight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun StrengthLine(password: String) {
    if (password.isEmpty()) return
    val c = Z.colors
    var score = 0
    if (password.length >= 8) score++
    if (password.length >= 12) score++
    if (password.any(Char::isDigit) && password.any(Char::isLetter)) score++
    if (password.any { !it.isLetterOrDigit() }) score++
    val (label, color) = when {
        score <= 1 -> R.string.vault_strength_weak to c.red
        score == 2 -> R.string.vault_strength_fair to c.amber
        else -> R.string.vault_strength_strong to c.green
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (i in 0 until 4) {
            Box(
                Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (i < score) color else c.track),
            )
        }
        ZText(stringResource(label), size = 12.5.sp, color = color, weight = FontWeight.SemiBold)
    }
}

/** Inside the open vault: the files, and the way to change the key. */
@Composable
private fun VaultFileList(
    items: List<Vault.Item>,
    busy: Boolean,
    folderShown: String?,
    onOpen: (Vault.Item) -> Unit,
    onMoveOut: (Vault.Item) -> Unit,
    onDelete: (Vault.Item) -> Unit,
    onChangeCredential: () -> Unit,
) {
    val c = Z.colors
    val context = LocalContext.current
    val units = sizeUnits()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                VaultHero(open = true)
                Spacer(Modifier.height(12.dp))
                ZText(
                    stringResource(R.string.vault_count, items.size),
                    size = 16.sp, weight = FontWeight.SemiBold,
                )
                folderShown?.let { folder ->
                    ZText(
                        stringResource(R.string.vault_folder_label, folder),
                        Modifier.padding(top = 4.dp),
                        size = 12.5.sp, color = c.faint,
                    )
                }
                Spacer(Modifier.height(12.dp))
                QuietButton(
                    stringResource(R.string.vault_change_credential),
                    onClick = { if (!busy) onChangeCredential() },
                    modifier = Modifier.fillMaxWidth(),
                    height = 50.dp,
                    icon = LineIcon.Lock,
                )
            }
        }
        if (items.isEmpty()) {
            item {
                EmptyState(
                    LineIcon.Lock,
                    stringResource(R.string.vault_empty),
                    stringResource(R.string.vault_empty_hint),
                )
            }
        }
        items(items, key = { it.id }) { item ->
            ZCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(
                            if (item.damaged) LineIcon.ShieldAlert else Kind.ofName(item.name).icon,
                            if (item.damaged) c.redBg else c.sel,
                            if (item.damaged) c.red else c.accent,
                            size = 44.dp, iconSize = 22.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            ZText(item.name, size = 15.sp, weight = FontWeight.SemiBold, maxLines = 2)
                            val facts = buildList {
                                if (!item.damaged) add(Units.size(item.size, units))
                                if (item.addedAt > 0) add(Times.clock(context, item.addedAt))
                            }
                            if (facts.isNotEmpty()) {
                                ZText(
                                    facts.joinToString(" • "),
                                    Modifier.padding(top = 3.dp),
                                    size = 12.5.sp, color = c.muted, maxLines = 1,
                                )
                            }
                        }
                    }
                    if (item.damaged) {
                        ZText(
                            stringResource(R.string.vault_damaged_hint),
                            Modifier.padding(top = 10.dp),
                            size = 12.5.sp, color = c.red,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!item.damaged) {
                            SoftButton(stringResource(R.string.vault_open_file), {
                                if (!busy) onOpen(item)
                            })
                            SoftButton(stringResource(R.string.vault_move_out), {
                                if (!busy) onMoveOut(item)
                            })
                        }
                        SoftButton(
                            stringResource(R.string.delete),
                            { if (!busy) onDelete(item) },
                            color = c.red, background = c.redBg,
                        )
                    }
                }
            }
        }
        item {
            Column {
                Note(stringResource(R.string.vault_hint), c.sel, c.blue, LineIcon.Shield)
                Spacer(Modifier.height(10.dp))
                ZText(
                    stringResource(R.string.vault_limits),
                    size = 12.sp, color = c.faint, align = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}
