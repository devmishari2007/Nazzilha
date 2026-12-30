package io.github.motalim_ai.zajil.downloads

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import io.github.motalim_ai.zajil.R
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * The encrypted vault (1.8), replacing the 1.6 PIN-gated plain folder.
 *
 * Crypto (all in [VaultCrypto], pure JVM so unit tests cover it):
 * a random 256-bit vault key (DEK) encrypts every file with AES-256-GCM
 * under a per-file key derived from the DEK (HMAC-SHA256) and a unique
 * nonce per 1 MiB chunk; the name, type, size and dates live in an
 * encrypted, fixed-size metadata chunk, so nothing about a file is
 * visible on disk. The DEK itself is wrapped (AES-256-GCM) under a key
 * derived from the user's PIN or password with PBKDF2-HMAC-SHA256,
 * [VaultCrypto.ITERATIONS] iterations and a random 32-byte salt. The
 * salt, iteration count, wrapped DEK and a verifier live in a small
 * header file inside the vault folder; a wrong credential fails the
 * GCM unwrap, and changing the credential only re-wraps the DEK — the
 * files are never re-encrypted. Any flipped byte, truncation or chunk
 * reordering fails GCM authentication.
 *
 * Where it lives: `Download/Nazzilha/خزنة`, a public folder that
 * survives uninstalling the app, written the same way [Publisher]
 * writes downloads — MediaStore's Downloads collection on Android 10+
 * (no permission), the plain path with the already-declared
 * WRITE_EXTERNAL_STORAGE (maxSdk 28) on Android 8/9. Blob names are
 * random hex with no revealing extension (the system may append a
 * uniform `.bin`); the header is `header`/`header-alt`.
 *
 * The one hard platform limit: after uninstall + reinstall (or on
 * another phone) Android no longer attributes those MediaStore files
 * to this install, so the app cannot even see the folder without a
 * storage permission — which this app does not ask for. The way back
 * is [adoptTree]: the user picks the vault folder once in the system
 * picker (SAF, persistable grant, still no manifest permission), the
 * header is found there, and from then on only the previous PIN or
 * password opens it — creating a new vault over it is refused. The
 * same folder copied to another phone opens with the same credential
 * and no other.
 *
 * Session: a successful [unlock]/[create] keeps the DEK in memory
 * only; [lock] wipes it and the decrypted-open cache. [moveIn],
 * [list], [moveOut], [delete] and [openTemp] work only while
 * unlocked and fail plainly otherwise, so existing callers keep their
 * signatures. All of them block on file/crypto work: call off the
 * main thread ([moveOut] suspends because [Publisher] does).
 *
 * Migration: a 1.6/1.7 vault (`filesDir/vault` + PIN hash in prefs)
 * is detected as [Status.Legacy]. The old PIN is verified once
 * ([verifyLegacyPin]), the user sets the new credential
 * ([createAfterLegacy]), every legacy file is encrypted into the new
 * vault and read back and hash-checked before its plain copy is
 * deleted. If migration is interrupted, the leftovers are migrated
 * on the next successful unlock.
 */
object Vault {
    /** How the user chose to unlock: a digits-only PIN pad, or a password field. */
    enum class CredentialKind { Pin, Password }

    enum class Status {
        /** No header visible and no legacy vault: create, or restore by picking the folder. */
        None,

        /** A header is visible; only its credential opens it. */
        Locked,

        /** A 1.6/1.7 plain vault waits for its old PIN, then migration. */
        Legacy,

        /** Open in this process; the DEK is in memory. */
        Unlocked,
    }

    data class State(
        val status: Status,
        /** The credential kind the header asks for (a UX hint; either input may be tried). */
        val kind: CredentialKind?,
        /** Plain 1.6/1.7 files still waiting to migrate. */
        val legacyCount: Int,
        /** The folder as shown to the user, e.g. `Download/Nazzilha/خزنة`. */
        val folderShown: String,
    )

    /** One file in the vault, as the screen shows it (metadata decrypted). */
    data class Item(
        /** The blob's name in the vault folder; the store key for every operation. */
        val id: String,
        /** The name it had outside the vault (what it gets back on the way out). */
        val name: String,
        val size: Long,
        /** When it went into the vault (milliseconds since 1970). */
        val addedAt: Long,
        val mime: String?,
        /**
         * Where [openTemp] puts the decrypted copy for a viewer. It does
         * not exist until opened, and is wiped on [lock]; never the
         * encrypted blob itself.
         */
        val file: File,
        /** The download record it came from, when known (to un-hide it on the way out). */
        val downloadId: Long? = null,
        /** Its metadata would not decrypt (tampered, or another vault's blob): delete-only. */
        val damaged: Boolean = false,
    )

    sealed interface UnlockResult {
        data class Success(val migrated: Int, val migrationLeft: Int) : UnlockResult
        /** Wrong credential; [delayMs] is the enforced wait before the next try (0 = none). */
        data class Wrong(val delayMs: Long) : UnlockResult
        data class LockedOut(val remainingMs: Long) : UnlockResult
        data object NoVault : UnlockResult
        /** A header file exists but does not parse: not a password problem. */
        data object Corrupt : UnlockResult
    }

    data class CreateResult(val migrated: Int, val migrationLeft: Int)

    enum class AdoptResult { FoundPin, FoundPassword, NoHeader, Failed }

    enum class ChangeResult { Success, Failed, OldStillValid }

    private const val PREFS = "vault"
    private const val TREE_URI = "tree_uri"
    private const val FAIL_COUNT = "fail_count"
    private const val LOCKOUT_UNTIL = "lockout_until"
    // 1.6/1.7 legacy PIN keys, read only for migration, removed after it.
    private const val PIN_SALT = "pin_salt"
    private const val PIN_HASH = "pin_hash"
    private const val PIN_ITERATIONS = "pin_iterations"

    /** The vault folder inside `Download/Nazzilha` (visible on purpose; contents are encrypted). */
    const val FOLDER_NAME = "خزنة"
    private const val RELATIVE_PATH = "Download/Nazzilha/$FOLDER_NAME"
    private const val HEADER_A = "header"
    private const val HEADER_B = "header-alt"

    // ---- Session (DEK in memory only) ----------------------------------

    private class Session(
        val dek: ByteArray,
        val vaultId: ByteArray,
        var generation: Long,
        var headerName: String,
        var kind: CredentialKind,
    )

    @Volatile
    private var session: Session? = null

    /** Set by [verifyLegacyPin]; lets [createAfterLegacy] run in the same sitting. */
    @Volatile
    private var legacyVerified = false

    fun isUnlocked(): Boolean = session != null

    /** Wipes the DEK from memory and deletes every decrypted-open copy. */
    fun lock(context: Context) {
        session?.dek?.fill(0)
        session = null
        legacyVerified = false
        runCatching { File(context.cacheDir, "vault-open").deleteRecursively() }
        runCatching { File(context.cacheDir, "vault-out").deleteRecursively() }
    }

    // ---- State ----------------------------------------------------------

    fun state(context: Context): State {
        val headers = runCatching { headers(context, store(context)) }.getOrDefault(emptyList())
        val legacy = legacyFiles(context).size
        val status = when {
            session != null -> Status.Unlocked
            headers.isNotEmpty() -> Status.Locked
            legacy > 0 || hasLegacyPin(context) -> Status.Legacy
            else -> Status.None
        }
        return State(
            status = status,
            kind = session?.kind ?: headers.maxByOrNull { it.header.generation }?.header?.kind,
            legacyCount = legacy,
            folderShown = folderShown(context),
        )
    }

    private fun folderShown(context: Context): String {
        val tree = prefs(context).getString(TREE_URI, null)
        return if (tree != null && safGrantHeld(context, tree)) {
            Publisher.shownTree(tree)
        } else {
            RELATIVE_PATH
        }
    }

    // ---- Credential policy ----------------------------------------------

    /** A PIN is 4–12 digits (1.6/1.7 PINs were 4–8, so old ones still fit). */
    fun validPin(pin: String): Boolean = pin.length in 4..12 && pin.all(Char::isDigit)

    fun validCredential(kind: CredentialKind, credential: String): Boolean = when (kind) {
        CredentialKind.Pin -> validPin(credential)
        CredentialKind.Password -> credential.length in 8..128 && credential.isNotBlank()
    }

    // ---- Create / unlock / change ----------------------------------------

    /**
     * Creates a brand-new vault. Refused (null) when a header is already
     * visible — an existing vault is never created over — and when a
     * legacy vault waits (that path is [verifyLegacyPin] +
     * [createAfterLegacy], so its files are migrated, not orphaned).
     */
    fun create(context: Context, credential: String, kind: CredentialKind): CreateResult? {
        if (!validCredential(kind, credential)) return null
        val store = store(context)
        if (runCatching { headers(context, store) }.getOrDefault(emptyList()).isNotEmpty()) return null
        if (legacyFiles(context).isNotEmpty() || hasLegacyPin(context)) return null
        return createVault(context, store, credential, kind)
    }

    /** Verifies the 1.6/1.7 PIN once, so [createAfterLegacy] may run. Counts toward lockout. */
    fun verifyLegacyPin(context: Context, pin: String): Boolean {
        if (lockoutRemainingMs(context) > 0) return false
        val ok = checkLegacyPin(context, pin)
        if (ok) {
            legacyVerified = true
            resetFailures(context)
        } else {
            registerFailure(context)
        }
        return ok
    }

    /**
     * Creates the encrypted vault after [verifyLegacyPin] and migrates
     * every legacy file into it. The new credential may be the same
     * digits as the old PIN, or a password — the user's choice.
     */
    fun createAfterLegacy(context: Context, credential: String, kind: CredentialKind): CreateResult? {
        if (!legacyVerified || !validCredential(kind, credential)) return null
        val store = store(context)
        if (runCatching { headers(context, store) }.getOrDefault(emptyList()).isNotEmpty()) return null
        val result = createVault(context, store, credential, kind) ?: return null
        legacyVerified = false
        return result
    }

    private fun createVault(
        context: Context,
        store: VaultStore,
        credential: String,
        kind: CredentialKind,
    ): CreateResult? {
        val random = SecureRandom()
        val dek = ByteArray(32).also(random::nextBytes)
        val vaultId = ByteArray(16).also(random::nextBytes)
        val headerBytes = VaultCrypto.wrapHeader(dek, vaultId, credential, kind, generation = 1, random = random)
        val actual = runCatching { store.create(HEADER_A) { it.write(headerBytes) } }.getOrNull()
        if (actual == null) {
            dek.fill(0)
            return null
        }
        // Read it back and prove the credential opens what was written
        // before anything depends on it.
        val readBack = runCatching { store.open(actual)?.use { it.readBytes() } }.getOrNull()
        val proven = readBack != null &&
            VaultCrypto.unwrapHeader(readBack, credential)?.let { MessageDigest.isEqual(it, dek) } == true
        if (!proven) {
            runCatching { store.delete(actual) }
            dek.fill(0)
            return null
        }
        session = Session(dek, vaultId, generation = 1, headerName = actual, kind = kind)
        resetFailures(context)
        val (migrated, left) = migrateLegacy(context, store)
        return CreateResult(migrated, left)
    }

    /**
     * Opens the vault with its credential. Tries the newest header
     * first; an older same-vault header is tried only if the newest
     * will not unwrap (a credential change interrupted mid-way), and
     * stale same-vault headers are cleaned up after a success so an
     * old credential stops working. Wrong tries feed the persisted,
     * growing lockout.
     */
    fun unlock(context: Context, credential: String): UnlockResult {
        val remaining = lockoutRemainingMs(context)
        if (remaining > 0) return UnlockResult.LockedOut(remaining)
        val store = store(context)
        val entries = runCatching { store.entries() }.getOrDefault(emptyList())
        val headerEntries = entries.filter { isHeaderName(it.name) }
        if (headerEntries.isEmpty()) return UnlockResult.NoVault
        val parsed = headerEntries.mapNotNull { entry ->
            val bytes = runCatching { store.open(entry.name)?.use { it.readBytes() } }.getOrNull()
                ?: return@mapNotNull null
            VaultCrypto.parseHeader(bytes)?.let { ParsedHeader(entry.name, it, bytes) }
        }
        if (parsed.isEmpty()) return UnlockResult.Corrupt
        for (candidate in parsed.sortedByDescending { it.header.generation }) {
            val dek = VaultCrypto.unwrapHeader(candidate.bytes, credential) ?: continue
            if (!VaultCrypto.verifierOk(dek, candidate.header)) {
                dek.fill(0)
                continue
            }
            session = Session(
                dek, candidate.header.vaultId, candidate.header.generation,
                candidate.name, candidate.header.kind,
            )
            resetFailures(context)
            // An interrupted credential change may have left the older
            // header of this same vault behind; it must not keep the
            // old credential alive.
            parsed.filter {
                it.name != candidate.name &&
                    it.header.vaultId.contentEquals(candidate.header.vaultId) &&
                    it.header.generation < candidate.header.generation
            }.forEach { runCatching { store.delete(it.name) } }
            val (migrated, left) = migrateLegacy(context, store)
            return UnlockResult.Success(migrated, left)
        }
        return UnlockResult.Wrong(registerFailure(context))
    }

    /**
     * Changes the credential by re-wrapping the same DEK under a fresh
     * salt: files are untouched. The new header is written to the
     * other slot and proven by read-back before the old slot is
     * deleted, so a crash mid-change leaves one working credential,
     * never none.
     */
    fun changeCredential(context: Context, credential: String, kind: CredentialKind): ChangeResult {
        val current = session ?: return ChangeResult.Failed
        if (!validCredential(kind, credential)) return ChangeResult.Failed
        val store = store(context)
        val generation = current.generation + 1
        val headerBytes = VaultCrypto.wrapHeader(
            current.dek, current.vaultId, credential, kind, generation, SecureRandom(),
        )
        val wanted = if (baseName(current.headerName) == HEADER_A) HEADER_B else HEADER_A
        // Clear the target slot only if what sits there is this vault's
        // older header or unreadable; another vault's header is left
        // alone and a random slot name is used instead.
        val existing = runCatching { store.entries() }.getOrDefault(emptyList())
            .firstOrNull { baseName(it.name) == wanted }
        var target = wanted
        if (existing != null) {
            val bytes = runCatching { store.open(existing.name)?.use { it.readBytes() } }.getOrNull()
            val parsed = bytes?.let(VaultCrypto::parseHeader)
            if (parsed == null || parsed.vaultId.contentEquals(current.vaultId)) {
                runCatching { store.delete(existing.name) }
            } else {
                target = "header-" + randomHex(4)
            }
        }
        val actual = runCatching { store.create(target) { it.write(headerBytes) } }.getOrNull()
            ?: return ChangeResult.Failed
        val readBack = runCatching { store.open(actual)?.use { it.readBytes() } }.getOrNull()
        val proven = readBack != null &&
            VaultCrypto.unwrapHeader(readBack, credential)?.let { MessageDigest.isEqual(it, current.dek) } == true
        if (!proven) {
            runCatching { store.delete(actual) }
            return ChangeResult.Failed
        }
        val oldName = current.headerName
        current.generation = generation
        current.headerName = actual
        current.kind = kind
        val oldGone = runCatching { store.delete(oldName) }.getOrDefault(false)
        return if (oldGone) ChangeResult.Success else ChangeResult.OldStillValid
    }

    // ---- Restore by picking the folder (reinstall / other phone) ---------

    /**
     * Adopts a folder the user picked in the system picker as the vault
     * folder, but only if a parseable header is really inside it; the
     * persistable grant is kept so the folder stays reachable. After
     * this, [state] is [Status.Locked] and only the previous credential
     * opens it. A folder without a header is not adopted and its grant
     * is handed back.
     */
    fun adoptTree(context: Context, tree: Uri): AdoptResult {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }
        val saf = SafStore(context, tree)
        val found = runCatching { headers(context, saf) }.getOrDefault(emptyList())
        if (found.isEmpty()) {
            runCatching { context.contentResolver.releasePersistableUriPermission(tree, flags) }
            return AdoptResult.NoHeader
        }
        lock(context)
        prefs(context).edit().putString(TREE_URI, tree.toString()).apply()
        val kind = found.maxByOrNull { it.header.generation }?.header?.kind
        return if (kind == CredentialKind.Pin) AdoptResult.FoundPin else AdoptResult.FoundPassword
    }

    // ---- Forgot the credential: wipe --------------------------------------

    /**
     * Deletes the whole vault for good: every blob and header in the
     * folder, any legacy plain files, the prefs and the folder grant.
     * The empty folder itself may remain (Android gives no way to
     * remove a MediaStore/SAF folder we only hold files in). True when
     * the folder is empty afterwards. There is no undo and no other
     * recovery — that is the point the UI must make before calling.
     */
    fun wipe(context: Context): Boolean {
        val store = store(context)
        lock(context)
        var allGone = true
        runCatching { store.entries() }.getOrDefault(emptyList()).forEach { entry ->
            if (!runCatching { store.delete(entry.name) }.getOrDefault(false)) allGone = false
        }
        val left = runCatching { store.entries() }.getOrDefault(emptyList())
        if (left.isNotEmpty()) allGone = false
        runCatching { File(context.filesDir, "vault").deleteRecursively() }
        val tree = prefs(context).getString(TREE_URI, null)
        if (tree != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(tree), flags) }
        }
        prefs(context).edit().clear().apply()
        return allGone
    }

    // ---- Lockout -----------------------------------------------------------

    /** Milliseconds until the next unlock try is allowed (0 = now). Survives restart. */
    fun lockoutRemainingMs(context: Context): Long =
        (prefs(context).getLong(LOCKOUT_UNTIL, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

    /**
     * Records a wrong try and returns the enforced wait. The wait is
     * a speed bump for someone holding the phone; the real defence
     * against a copied folder is PBKDF2's cost. Deleting the app
     * resets the counter — said plainly, not hidden.
     */
    private fun registerFailure(context: Context): Long {
        val store = prefs(context)
        val count = store.getInt(FAIL_COUNT, 0) + 1
        val delayMs = when {
            count < 3 -> 0L
            count == 3 -> 30_000L
            count == 4 -> 60_000L
            count == 5 -> 120_000L
            count == 6 -> 300_000L
            count == 7 -> 600_000L
            count == 8 -> 900_000L
            else -> 1_800_000L
        }
        store.edit()
            .putInt(FAIL_COUNT, count)
            .putLong(LOCKOUT_UNTIL, System.currentTimeMillis() + delayMs)
            .apply()
        return delayMs
    }

    private fun resetFailures(context: Context) {
        prefs(context).edit().remove(FAIL_COUNT).remove(LOCKOUT_UNTIL).apply()
    }

    // ---- The files ----------------------------------------------------------

    /** Everything in the vault, newest first. Empty while locked. */
    fun list(context: Context): List<Item> {
        val current = session ?: return emptyList()
        val store = store(context)
        return runCatching { store.entries() }.getOrDefault(emptyList())
            .filter { isBlobName(it.name) }
            .map { entry -> itemOf(context, store, current, entry) }
            .sortedByDescending { it.addedAt }
    }

    private fun itemOf(context: Context, store: VaultStore, current: Session, entry: VaultStore.Entry): Item {
        val meta = runCatching {
            store.open(entry.name)?.use { VaultCrypto.readMeta(current.dek, current.vaultId, it) }
        }.getOrNull()
        return if (meta == null) {
            Item(
                id = entry.name,
                name = context.getString(R.string.vault_damaged_file),
                size = entry.size,
                addedAt = 0L,
                mime = null,
                file = openCacheFile(context, entry.name, "file"),
                damaged = true,
            )
        } else {
            Item(
                id = entry.name,
                name = meta.name,
                size = meta.size,
                addedAt = meta.addedAt,
                mime = meta.mime,
                file = openCacheFile(context, entry.name, meta.name),
                downloadId = meta.downloadId,
            )
        }
    }

    /**
     * Encrypts [download]'s finished file into the vault and deletes
     * the public copy, so it leaves the gallery and the save folder.
     * Only while unlocked. True only when the encrypted blob is stored
     * (size and metadata read back) and the public copy is gone; on
     * any failure the blob is removed and the public file stays.
     */
    fun moveIn(context: Context, download: Download): Boolean {
        val current = session ?: return false
        val uri = download.uri?.let(Uri::parse)
        val local = download.file?.let(::File)?.takeIf { it.isFile }
        if (uri == null && local == null) return false
        val name = cleanName(download.name)
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        val store = store(context)
        val blobName = randomHex(16)
        var plainBytes = -1L
        val actual = runCatching {
            store.create(blobName) { out ->
                val input = openSource(context, uri, local) ?: throw IllegalStateException("no source")
                input.use { from ->
                    val meta = VaultCrypto.Meta(
                        name = name,
                        mime = mime,
                        size = -1L, // filled below by re-encrypting? no: see size probe
                        addedAt = System.currentTimeMillis(),
                        downloadId = download.id,
                        finishedAt = download.finishedAt,
                    )
                    plainBytes = encryptWithSizeProbe(current, meta, from, out, knownSize(context, uri, local, download))
                }
            }
        }.getOrNull() ?: return false
        if (plainBytes < 0 || session !== current) {
            runCatching { store.delete(actual) }
            return false
        }
        // Read back: exact stored size and a decryptable metadata chunk
        // whose size matches what was encrypted.
        val entry = runCatching { store.entries() }.getOrDefault(emptyList())
            .firstOrNull { it.name == actual }
        val meta = runCatching {
            store.open(actual)?.use { VaultCrypto.readMeta(current.dek, current.vaultId, it) }
        }.getOrNull()
        val storedOk = entry != null &&
            entry.size == VaultCrypto.storedSize(plainBytes) &&
            meta != null && meta.size == plainBytes
        if (!storedOk || !deletePublic(context, uri, local)) {
            runCatching { store.delete(actual) }
            return false
        }
        return true
    }

    /**
     * The metadata chunk carries the plaintext size, but a content URI
     * does not always say it up front. When the size is known, encrypt
     * in one pass; when it is not, the source is first spooled to a
     * private cache file (counted as it goes), then encrypted from
     * there — the spool is deleted either way.
     */
    private fun encryptWithSizeProbe(
        current: Session,
        meta: VaultCrypto.Meta,
        from: InputStream,
        out: OutputStream,
        knownSize: Long?,
    ): Long {
        if (knownSize != null && knownSize >= 0) {
            return VaultCrypto.encrypt(current.dek, current.vaultId, meta.copy(size = knownSize), from, out)
        }
        val spool = File.createTempFile("vault-in-", ".part")
        try {
            var count = 0L
            spool.outputStream().use { to ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = from.read(buffer)
                    if (read < 0) break
                    to.write(buffer, 0, read)
                    count += read
                }
            }
            return spool.inputStream().use { spooled ->
                VaultCrypto.encrypt(current.dek, current.vaultId, meta.copy(size = count), spooled, out)
            }
        } finally {
            spool.delete()
        }
    }

    private fun knownSize(context: Context, uri: Uri?, local: File?, download: Download): Long? {
        local?.let { return it.length() }
        if (uri?.scheme == "file") return uri.path?.let { File(it).length() }
        if (uri != null) {
            val fromResolver = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                    ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
            }.getOrNull()
            if (fromResolver != null && fromResolver >= 0) return fromResolver
        }
        return download.total?.takeIf { it >= 0 }
    }

    private fun openSource(context: Context, uri: Uri?, local: File?): InputStream? = when {
        uri != null && uri.scheme == "file" -> uri.path?.let { File(it).inputStream() }
        uri != null -> context.contentResolver.openInputStream(uri)
        else -> local?.inputStream()
    }

    /** Deletes the copy outside the vault: MediaStore, the chosen folder, or a plain file. */
    private fun deletePublic(context: Context, uri: Uri?, local: File?): Boolean {
        if (uri == null) return local?.delete() == true
        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            return File(path).delete()
        }
        val resolver = context.contentResolver
        val gone = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        if (gone) return true
        return runCatching {
            DocumentsContract.isDocumentUri(context, uri) && DocumentsContract.deleteDocument(resolver, uri)
        }.getOrDefault(false)
    }

    /**
     * Decrypts [item] into the private open-cache for an in-app
     * viewer. The copy is verified (every GCM tag) before it is
     * handed out and wiped on [lock]. Null while locked or on any
     * authentication failure — a tampered blob never opens.
     */
    fun openTemp(context: Context, item: Item): File? {
        val current = session ?: return null
        if (item.damaged) return null
        val store = store(context)
        val target = openCacheFile(context, item.id, item.name)
        val part = File(target.parentFile, target.name + ".part")
        val ok = runCatching {
            target.parentFile?.mkdirs()
            target.delete()
            val meta = store.open(item.id)?.use { from ->
                part.outputStream().use { to ->
                    VaultCrypto.decrypt(current.dek, current.vaultId, from, to).first
                }
            } ?: return@runCatching false
            meta.size == part.length() && part.renameTo(target)
        }.getOrDefault(false)
        if (!ok) {
            part.delete()
            return null
        }
        return target
    }

    /**
     * Takes [item] back out to the downloads, through [Publisher] with
     * the user's own save settings, under its original name. The blob
     * is removed only after the publish succeeded; null when it could
     * not go out and is still in the vault.
     */
    suspend fun moveOut(context: Context, item: Item): Publisher.Published? {
        val current = session ?: return null
        if (item.damaged) return null
        val store = store(context)
        val stagingDir = File(context.cacheDir, "vault-out").apply { mkdirs() }
        val staging = File(stagingDir, cleanName(item.name))
        val staged = runCatching {
            val meta = store.open(item.id)?.use { from ->
                staging.outputStream().use { to ->
                    VaultCrypto.decrypt(current.dek, current.vaultId, from, to).first
                }
            } ?: return@runCatching false
            meta.size == staging.length()
        }.getOrDefault(false)
        if (!staged) {
            staging.delete()
            return null
        }
        val prefs = AppPrefs(context).prefs.value
        val published = runCatching { Publisher.publish(context, staging, prefs) }.getOrNull()
        if (published == null) {
            staging.delete()
            return null
        }
        runCatching { store.delete(item.id) }
        return published
    }

    /** Deletes [item] from the vault for good. Only while unlocked. */
    fun delete(context: Context, item: Item): Boolean {
        if (session == null) return false
        return runCatching { store(context).delete(item.id) }.getOrDefault(false)
    }

    private fun openCacheFile(context: Context, blobName: String, displayName: String): File =
        File(File(context.cacheDir, "vault-open/${blobName.hashCode()}"), cleanName(displayName))

    /** A display name with no path in it and no control or direction marks. */
    private fun cleanName(name: String): String {
        val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { !it.isISOControl() && it !in "\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069" }
            .trim()
            .take(180)
        return cleaned.ifEmpty { "file" }
    }

    // ---- Legacy 1.6/1.7 vault ----------------------------------------------

    private fun legacyDir(context: Context): File = File(context.filesDir, "vault")

    private fun legacyFiles(context: Context): List<File> =
        legacyDir(context).listFiles()
            .orEmpty()
            .filter { it.isFile && !it.name.endsWith(".json") && !it.name.endsWith(".part") }

    private fun hasLegacyPin(context: Context): Boolean = prefs(context).contains(PIN_HASH)

    private fun checkLegacyPin(context: Context, pin: String): Boolean {
        if (pin.length !in 4..8 || !pin.all(Char::isDigit)) return false
        val store = prefs(context)
        val salt = store.getString(PIN_SALT, null)
            ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return false
        val expected = store.getString(PIN_HASH, null)
            ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return false
        val iterations = store.getInt(PIN_ITERATIONS, 120_000).coerceAtLeast(1)
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        val derived = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return MessageDigest.isEqual(derived, expected)
    }

    /**
     * Encrypts every legacy plain file into the open vault. Each file
     * is read back decrypted and hash-compared with the original
     * before the plain copy (and its sidecar) is deleted, so an
     * interruption or a bad write loses nothing: whatever is left
     * stays legacy and is retried on the next unlock.
     */
    private fun migrateLegacy(context: Context, store: VaultStore): Pair<Int, Int> {
        val current = session ?: return 0 to legacyFiles(context).size
        var migrated = 0
        for (file in legacyFiles(context)) {
            if (migrateOne(context, store, current, file)) migrated++
        }
        val left = legacyFiles(context).size
        if (left == 0) {
            prefs(context).edit().remove(PIN_SALT).remove(PIN_HASH).remove(PIN_ITERATIONS).apply()
            runCatching { legacyDir(context).deleteRecursively() }
        }
        return migrated to left
    }

    private fun migrateOne(context: Context, store: VaultStore, current: Session, file: File): Boolean {
        val id = file.name.substringBeforeLast('.')
        val sidecar = File(legacyDir(context), "$id.json")
        val metaJson = runCatching { JSONObject(sidecar.readText()) }.getOrNull()
        val meta = VaultCrypto.Meta(
            name = cleanName(metaJson?.optString("name")?.takeIf { it.isNotBlank() } ?: file.name),
            mime = metaJson?.optString("mime")?.takeIf { it.isNotBlank() },
            size = file.length(),
            addedAt = metaJson?.optLong("added_at")?.takeIf { it > 0 } ?: file.lastModified(),
            downloadId = metaJson?.takeIf { it.has("download_id") && !it.isNull("download_id") }
                ?.optLong("download_id"),
            finishedAt = metaJson?.takeIf { it.has("finished_at") && !it.isNull("finished_at") }
                ?.optLong("finished_at"),
        )
        val blobName = randomHex(16)
        var plainHash: ByteArray? = null
        val actual = runCatching {
            store.create(blobName) { out ->
                file.inputStream().use { from ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    VaultCrypto.encrypt(current.dek, current.vaultId, meta, from, out, digest)
                    plainHash = digest.digest()
                }
            }
        }.getOrNull() ?: return false
        val verified = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val readMeta = store.open(actual)?.use { from ->
                VaultCrypto.decrypt(current.dek, current.vaultId, from, null, digest).first
            }
            readMeta != null && readMeta.size == file.length() &&
                plainHash != null && MessageDigest.isEqual(digest.digest(), plainHash)
        }.getOrDefault(false)
        if (!verified) {
            runCatching { store.delete(actual) }
            return false
        }
        val gone = file.delete()
        sidecar.delete()
        return gone
    }

    // ---- Compatibility with the 1.6/1.7 sheet (until it is replaced) --------

    /** True when any vault (new, legacy, or open) exists. */
    fun hasPin(context: Context): Boolean = state(context).status != Status.None

    /** Opens the vault with a PIN; the old sheet's gate, now a real unlock. */
    fun checkPin(context: Context, pin: String): Boolean =
        unlock(context, pin) is UnlockResult.Success

    /** Creates a PIN vault when none exists; false otherwise (never replaces a credential). */
    fun setPin(context: Context, pin: String): Boolean =
        create(context, pin, CredentialKind.Pin) != null

    // ---- Store plumbing -------------------------------------------------------

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun safGrantHeld(context: Context, tree: String): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri.toString() == tree && it.isReadPermission && it.isWritePermission
        }

    private fun store(context: Context): VaultStore {
        val tree = prefs(context).getString(TREE_URI, null)
        if (tree != null && safGrantHeld(context, tree)) return SafStore(context, Uri.parse(tree))
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStoreStore(context)
        } else {
            LegacyPathStore()
        }
    }

    private data class ParsedHeader(val name: String, val header: VaultCrypto.Header, val bytes: ByteArray)

    private fun headers(context: Context, store: VaultStore): List<ParsedHeader> =
        store.entries()
            .filter { isHeaderName(it.name) }
            .mapNotNull { entry ->
                val bytes = runCatching { store.open(entry.name)?.use { it.readBytes() } }.getOrNull()
                    ?: return@mapNotNull null
                VaultCrypto.parseHeader(bytes)?.let { ParsedHeader(entry.name, it, bytes) }
            }

    /** `header`, `header.bin`, `header (1).bin`, `header-alt…`: slot files, never blobs. */
    private fun isHeaderName(name: String): Boolean =
        name == HEADER_A || name == HEADER_B ||
            name.startsWith("$HEADER_A.") || name.startsWith("$HEADER_B.") ||
            name.startsWith("$HEADER_A ") || name.startsWith("$HEADER_B ") ||
            name.startsWith("header-")

    private fun baseName(name: String): String = name.substringBeforeLast('.').substringBefore(' ')

    /** Random hex blob names; the system may append a uniform extension like `.bin`. */
    private fun isBlobName(name: String): Boolean =
        Regex("^[0-9a-f]{32}(\\..+)?$").matches(name)

    private fun randomHex(bytes: Int): String =
        ByteArray(bytes).also(SecureRandom()::nextBytes)
            .joinToString("") { "%02x".format(it) }

    /** The vault folder as a store of named byte blobs; names are what the system kept. */
    private interface VaultStore {
        data class Entry(val name: String, val size: Long)

        fun entries(): List<Entry>
        fun open(name: String): InputStream?

        /** Writes a new blob; returns the name it actually got, or null (partial removed). */
        fun create(name: String, write: (OutputStream) -> Unit): String?
        fun delete(name: String): Boolean
    }

    /**
     * Android 10+: MediaStore Downloads, exactly [Publisher]'s route —
     * insert with a relative path, no permission. Only this install's
     * own files are visible, which is why a reinstall needs [adoptTree].
     */
    private class MediaStoreStore(private val context: Context) : VaultStore {
        private val resolver get() = context.contentResolver

        private fun rows(): List<Pair<Uri, VaultStore.Entry>> {
            val columns = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.RELATIVE_PATH,
            )
            val selection = "(${MediaStore.Downloads.RELATIVE_PATH} = ? OR ${MediaStore.Downloads.RELATIVE_PATH} = ?)"
            val args = arrayOf("$RELATIVE_PATH/", RELATIVE_PATH)
            val found = mutableListOf<Pair<Uri, VaultStore.Entry>>()
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, columns, selection, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(3)?.trimEnd('/') ?: continue
                    if (path != RELATIVE_PATH) continue
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0),
                    )
                    found += uri to VaultStore.Entry(c.getString(1) ?: continue, c.getLong(2))
                }
            }
            return found
        }

        override fun entries(): List<VaultStore.Entry> = rows().map { it.second }

        override fun open(name: String): InputStream? =
            rows().firstOrNull { it.second.name == name }?.first
                ?.let { resolver.openInputStream(it) }

        override fun create(name: String, write: (OutputStream) -> Unit): String? {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            return try {
                resolver.openOutputStream(uri)!!.use(write)
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null, null,
                )
                val actual = resolver.query(
                    uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null,
                )?.use { if (it.moveToFirst()) it.getString(0) else null }
                actual ?: name
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                null
            }
        }

        override fun delete(name: String): Boolean =
            rows().firstOrNull { it.second.name == name }?.first
                ?.let { runCatching { resolver.delete(it, null, null) > 0 }.getOrDefault(false) }
                ?: false
    }

    /** A folder the user granted through the picker (restore / other phone). */
    private class SafStore(private val context: Context, private val tree: Uri) : VaultStore {
        private val resolver get() = context.contentResolver

        private fun children(): List<Pair<Uri, VaultStore.Entry>> {
            val treeId = DocumentsContract.getTreeDocumentId(tree)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val found = mutableListOf<Pair<Uri, VaultStore.Entry>>()
            resolver.query(childrenUri, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    found += docUri to VaultStore.Entry(
                        c.getString(1) ?: continue,
                        if (c.isNull(2)) -1L else c.getLong(2),
                    )
                }
            }
            return found
        }

        override fun entries(): List<VaultStore.Entry> = children().map { it.second }

        override fun open(name: String): InputStream? =
            children().firstOrNull { it.second.name == name }?.first
                ?.let { resolver.openInputStream(it) }

        override fun create(name: String, write: (OutputStream) -> Unit): String? {
            val treeId = DocumentsContract.getTreeDocumentId(tree)
            val dirUri = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
            val uri = DocumentsContract.createDocument(
                resolver, dirUri, "application/octet-stream", name,
            ) ?: return null
            return try {
                resolver.openOutputStream(uri)!!.use(write)
                val actual = resolver.query(
                    uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
                )?.use { if (it.moveToFirst()) it.getString(0) else null }
                actual ?: name
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                null
            }
        }

        override fun delete(name: String): Boolean =
            children().firstOrNull { it.second.name == name }?.first
                ?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) }.getOrDefault(false) }
                ?: false
    }

    /**
     * Android 8/9: the folder by its path, with the WRITE_EXTERNAL_STORAGE
     * the app already declares for those versions (maxSdk 28) — the same
     * route [Publisher] takes there. Path access also means the folder
     * is found again after a reinstall once that permission is granted.
     */
    private class LegacyPathStore : VaultStore {
        @Suppress("DEPRECATION")
        private fun dir(): File = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Nazzilha/$FOLDER_NAME",
        )

        override fun entries(): List<VaultStore.Entry> =
            dir().listFiles().orEmpty()
                .filter { it.isFile }
                .map { VaultStore.Entry(it.name, it.length()) }

        override fun open(name: String): InputStream? =
            File(dir(), name).takeIf { it.isFile }?.inputStream()

        override fun create(name: String, write: (OutputStream) -> Unit): String? {
            val folder = dir()
            if (!folder.isDirectory && !folder.mkdirs()) return null
            var target = File(folder, name)
            var n = 1
            while (target.exists()) {
                target = File(folder, "$name (${n++})")
            }
            return try {
                target.outputStream().use(write)
                target.name
            } catch (e: Exception) {
                target.delete()
                null
            }
        }

        override fun delete(name: String): Boolean = File(dir(), name).delete()
    }
}

/**
 * The vault's cryptography, pure JVM (no Android types) so unit tests
 * prove it: header wrap/unwrap, per-file chunked AES-256-GCM with an
 * encrypted metadata chunk, tamper/truncation/reorder detection.
 *
 * Header layout (binary): magic `NZVLT1`, kind byte, generation int64,
 * vault id 16, iterations int32, salt length byte + salt, wrapped-DEK
 * length byte + (IV 12 + ciphertext), verifier length byte +
 * (IV 12 + ciphertext of a known constant under the DEK).
 *
 * File layout: prologue `NZVF1` + file id 16 + nonce prefix 4, then
 * frames of int32 length + ciphertext. Frame 0 is the metadata JSON
 * padded to a fixed [META_PLAIN_BYTES]; the rest are up to
 * [CHUNK_BYTES] of plaintext each, the last flagged in its AAD.
 * Per-file key = HMAC-SHA256(DEK, label ‖ file id); chunk nonce =
 * prefix ‖ int64 chunk index; AAD = prologue ‖ vault id ‖ index ‖
 * last-flag, so chunks cannot move between files, vaults or places.
 */
internal object VaultCrypto {
    /** PBKDF2-HMAC-SHA256 iterations for new headers (OWASP's 2023 figure). */
    const val ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT_BYTES = 32
    private const val DEK_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    const val CHUNK_BYTES = 1_048_576
    const val META_PLAIN_BYTES = 4096
    private val HEADER_MAGIC = "NZVLT1".toByteArray(Charsets.US_ASCII)
    private val FILE_MAGIC = "NZVF1".toByteArray(Charsets.US_ASCII)
    private val VERIFIER_PLAIN = "nazzilha-vault-ok-v1".toByteArray(Charsets.US_ASCII)
    private const val PROLOGUE_BYTES = 5 + 16 + 4

    class Tampered(message: String) : Exception(message)

    data class Header(
        val kind: Vault.CredentialKind,
        val generation: Long,
        val vaultId: ByteArray,
        val iterations: Int,
        val salt: ByteArray,
        val wrappedDek: ByteArray,
        val verifier: ByteArray,
    )

    data class Meta(
        val name: String,
        val mime: String?,
        val size: Long,
        val addedAt: Long,
        val downloadId: Long?,
        val finishedAt: Long?,
    )

    // ---- Header ---------------------------------------------------------

    fun wrapHeader(
        dek: ByteArray,
        vaultId: ByteArray,
        credential: String,
        kind: Vault.CredentialKind,
        generation: Long,
        random: SecureRandom,
        iterations: Int = ITERATIONS,
    ): ByteArray {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val kek = deriveKek(credential, salt, iterations)
        val wrapped = gcmEncrypt(kek, dek, headerAad(vaultId, generation), random)
        val verifier = gcmEncrypt(dek, VERIFIER_PLAIN, verifierAad(vaultId), random)
        kek.fill(0)
        val out = ByteArrayOutputStream()
        out.write(HEADER_MAGIC)
        out.write(if (kind == Vault.CredentialKind.Pin) 1 else 0)
        out.write(longBytes(generation))
        out.write(vaultId)
        out.write(intBytes(iterations))
        out.write(salt.size); out.write(salt)
        out.write(wrapped.size); out.write(wrapped)
        out.write(verifier.size); out.write(verifier)
        return out.toByteArray()
    }

    /** Parses without the credential; null when the bytes are not a sane header. */
    fun parseHeader(bytes: ByteArray): Header? {
        return try {
            var pos = 0
            fun take(n: Int): ByteArray {
                if (n < 0 || pos + n > bytes.size) throw Tampered("short header")
                return bytes.copyOfRange(pos, pos + n).also { pos += n }
            }
            if (!take(HEADER_MAGIC.size).contentEquals(HEADER_MAGIC)) return null
            val kind = when (take(1)[0].toInt()) {
                0 -> Vault.CredentialKind.Password
                1 -> Vault.CredentialKind.Pin
                else -> return null
            }
            val generation = longFrom(take(8))
            if (generation < 1) return null
            val vaultId = take(16)
            val iterations = intFrom(take(4))
            // A tampered count must neither weaken the KDF silently
            // (the unwrap would fail anyway) nor hang the phone.
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) return null
            val salt = take(take(1)[0].toInt() and 0xFF)
            if (salt.size !in 16..64) return null
            val wrapped = take(take(1)[0].toInt() and 0xFF)
            if (wrapped.size != IV_BYTES + DEK_BYTES + TAG_BITS / 8) return null
            val verifier = take(take(1)[0].toInt() and 0xFF)
            if (verifier.size != IV_BYTES + VERIFIER_PLAIN.size + TAG_BITS / 8) return null
            if (pos != bytes.size) return null
            Header(kind, generation, vaultId, iterations, salt, wrapped, verifier)
        } catch (e: Exception) {
            null
        }
    }

    /** The DEK, or null when the credential is wrong (or the header was tampered with). */
    fun unwrapHeader(bytes: ByteArray, credential: String): ByteArray? {
        val header = parseHeader(bytes) ?: return null
        val kek = deriveKek(credential, header.salt, header.iterations)
        return try {
            gcmDecrypt(kek, header.wrappedDek, headerAad(header.vaultId, header.generation))
                ?.takeIf { it.size == DEK_BYTES }
        } finally {
            kek.fill(0)
        }
    }

    fun verifierOk(dek: ByteArray, header: Header): Boolean =
        gcmDecrypt(dek, header.verifier, verifierAad(header.vaultId))
            ?.let { MessageDigest.isEqual(it, VERIFIER_PLAIN) } == true

    private fun headerAad(vaultId: ByteArray, generation: Long): ByteArray =
        "nazzilha-vault-header-v1".toByteArray(Charsets.US_ASCII) + vaultId + longBytes(generation)

    private fun verifierAad(vaultId: ByteArray): ByteArray =
        "nazzilha-vault-verifier-v1".toByteArray(Charsets.US_ASCII) + vaultId

    /**
     * PBKDF2-HMAC-SHA256. The credential is first hashed with SHA-256
     * and hex-encoded so the PBKDF2 input is plain ASCII on every
     * platform (providers differ on non-ASCII password chars); the
     * guessing cost is unchanged, PBKDF2 dominates it.
     */
    private fun deriveKek(credential: String, salt: ByteArray, iterations: Int): ByteArray {
        val normalized = MessageDigest.getInstance("SHA-256")
            .digest(credential.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val spec = PBEKeySpec(normalized.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun gcmEncrypt(key: ByteArray, plain: ByteArray, aad: ByteArray, random: SecureRandom): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return iv + cipher.doFinal(plain)
    }

    private fun gcmDecrypt(key: ByteArray, ivAndCipher: ByteArray, aad: ByteArray): ByteArray? {
        if (ivAndCipher.size <= IV_BYTES) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, ivAndCipher.copyOfRange(0, IV_BYTES)),
            )
            cipher.updateAAD(aad)
            cipher.doFinal(ivAndCipher.copyOfRange(IV_BYTES, ivAndCipher.size))
        } catch (e: Exception) {
            null
        }
    }

    // ---- Files ------------------------------------------------------------

    /** Exact stored size for [plainBytes] of plaintext, for read-back checks. */
    fun storedSize(plainBytes: Long): Long {
        val dataChunks = maxOf(1L, (plainBytes + CHUNK_BYTES - 1) / CHUNK_BYTES)
        val frames = 1 + dataChunks
        return PROLOGUE_BYTES + frames * (4L + TAG_BITS / 8) + META_PLAIN_BYTES + plainBytes
    }

    /**
     * Encrypts [input] (exactly [Meta.size] bytes) to [output].
     * Returns the plaintext byte count; throws [Tampered] when the
     * input is shorter or longer than the metadata claims.
     */
    fun encrypt(
        dek: ByteArray,
        vaultId: ByteArray,
        meta: Meta,
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest? = null,
        random: SecureRandom = SecureRandom(),
    ): Long {
        val fileId = ByteArray(16).also(random::nextBytes)
        val noncePrefix = ByteArray(4).also(random::nextBytes)
        val prologue = FILE_MAGIC + fileId + noncePrefix
        val fileKey = fileKey(dek, fileId)
        output.write(prologue)
        writeFrame(output, encryptChunk(fileKey, prologue, vaultId, noncePrefix, 0, false, metaPlain(meta)))
        var index = 1L
        var total = 0L
        var pending = readChunk(input)
        while (true) {
            val next = if (pending.size < CHUNK_BYTES) null else readChunk(input)
            val last = next == null || next.isEmpty()
            digest?.update(pending)
            total += pending.size
            writeFrame(output, encryptChunk(fileKey, prologue, vaultId, noncePrefix, index, last, pending))
            index++
            if (last) break
            pending = checkNotNull(next)
        }
        output.flush()
        fileKey.fill(0)
        if (total != meta.size) throw Tampered("size mismatch: $total != ${meta.size}")
        return total
    }

    /** Reads only the metadata frame; null on any authentication failure. */
    fun readMeta(dek: ByteArray, vaultId: ByteArray, input: InputStream): Meta? {
        return try {
            val prologue = readExactly(input, PROLOGUE_BYTES)
            val fileKey = checkedFileKey(dek, prologue)
            val frame = readFrame(input) ?: return null
            val plain = decryptChunk(fileKey, prologue, vaultId, noncePrefixOf(prologue), 0, false, frame)
            fileKey.fill(0)
            metaFrom(plain)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Decrypts the whole blob, verifying every chunk, the final-chunk
     * flag, exact EOF and the metadata size. Plaintext goes to
     * [output] (null = verify/hash only). Throws [Tampered] on any
     * flipped byte, truncation, reordering or trailing garbage; the
     * caller must discard whatever partial plaintext was written.
     */
    fun decrypt(
        dek: ByteArray,
        vaultId: ByteArray,
        input: InputStream,
        output: OutputStream?,
        digest: MessageDigest? = null,
    ): Pair<Meta, Long> {
        val prologue = readExactly(input, PROLOGUE_BYTES)
        val fileKey = checkedFileKey(dek, prologue)
        val noncePrefix = noncePrefixOf(prologue)
        try {
            val metaFrame = readFrame(input) ?: throw Tampered("missing metadata")
            val meta = metaFrom(
                decryptChunk(fileKey, prologue, vaultId, noncePrefix, 0, false, metaFrame),
            ) ?: throw Tampered("bad metadata")
            var index = 1L
            var total = 0L
            while (true) {
                val frame = readFrame(input) ?: throw Tampered("truncated at chunk $index")
                // The last-flag is part of the AAD: try non-last first,
                // then last; exactly one can authenticate.
                val plain = try {
                    decryptChunk(fileKey, prologue, vaultId, noncePrefix, index, false, frame)
                } catch (e: Tampered) {
                    val lastPlain = decryptChunk(fileKey, prologue, vaultId, noncePrefix, index, true, frame)
                    digest?.update(lastPlain)
                    output?.write(lastPlain)
                    total += lastPlain.size
                    if (input.read() != -1) throw Tampered("trailing bytes")
                    if (total != meta.size) throw Tampered("size mismatch: $total != ${meta.size}")
                    output?.flush()
                    return meta to total
                }
                digest?.update(plain)
                output?.write(plain)
                total += plain.size
                index++
                if (index > (meta.size / CHUNK_BYTES) + 2) throw Tampered("too many chunks")
            }
        } finally {
            fileKey.fill(0)
        }
    }

    private fun checkedFileKey(dek: ByteArray, prologue: ByteArray): ByteArray {
        if (!prologue.copyOfRange(0, FILE_MAGIC.size).contentEquals(FILE_MAGIC)) {
            throw Tampered("not a vault file")
        }
        return fileKey(dek, prologue.copyOfRange(FILE_MAGIC.size, FILE_MAGIC.size + 16))
    }

    private fun noncePrefixOf(prologue: ByteArray): ByteArray =
        prologue.copyOfRange(FILE_MAGIC.size + 16, PROLOGUE_BYTES)

    private fun fileKey(dek: ByteArray, fileId: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(dek, "HmacSHA256"))
        mac.update("nazzilha-vault-file-v1".toByteArray(Charsets.US_ASCII))
        return mac.doFinal(fileId)
    }

    private fun chunkAad(prologue: ByteArray, vaultId: ByteArray, index: Long, last: Boolean): ByteArray =
        prologue + vaultId + longBytes(index) + byteArrayOf(if (last) 1 else 0)

    private fun chunkNonce(prefix: ByteArray, index: Long): ByteArray = prefix + longBytes(index)

    private fun encryptChunk(
        fileKey: ByteArray, prologue: ByteArray, vaultId: ByteArray,
        noncePrefix: ByteArray, index: Long, last: Boolean, plain: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"),
            GCMParameterSpec(TAG_BITS, chunkNonce(noncePrefix, index)),
        )
        cipher.updateAAD(chunkAad(prologue, vaultId, index, last))
        return cipher.doFinal(plain)
    }

    private fun decryptChunk(
        fileKey: ByteArray, prologue: ByteArray, vaultId: ByteArray,
        noncePrefix: ByteArray, index: Long, last: Boolean, frame: ByteArray,
    ): ByteArray {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, SecretKeySpec(fileKey, "AES"),
                GCMParameterSpec(TAG_BITS, chunkNonce(noncePrefix, index)),
            )
            cipher.updateAAD(chunkAad(prologue, vaultId, index, last))
            cipher.doFinal(frame)
        } catch (e: Exception) {
            throw Tampered("chunk $index failed authentication")
        }
    }

    private fun metaPlain(meta: Meta): ByteArray {
        val json = JSONObject()
            .put("name", meta.name)
            .put("mime", meta.mime ?: JSONObject.NULL)
            .put("size", meta.size)
            .put("added_at", meta.addedAt)
            .put("download_id", meta.downloadId ?: JSONObject.NULL)
            .put("finished_at", meta.finishedAt ?: JSONObject.NULL)
            .toString().toByteArray(Charsets.UTF_8)
        require(json.size + 4 <= META_PLAIN_BYTES) { "metadata too large" }
        // Fixed size, so the name's length does not leak through the frame.
        return intBytes(json.size) + json + ByteArray(META_PLAIN_BYTES - 4 - json.size)
    }

    private fun metaFrom(plain: ByteArray): Meta? {
        if (plain.size != META_PLAIN_BYTES) return null
        return try {
            val length = intFrom(plain.copyOfRange(0, 4))
            if (length <= 0 || 4 + length > plain.size) return null
            val json = JSONObject(String(plain, 4, length, Charsets.UTF_8))
            Meta(
                name = json.getString("name"),
                mime = json.optString("mime").takeIf { it.isNotBlank() && !json.isNull("mime") },
                size = json.getLong("size"),
                addedAt = json.optLong("added_at"),
                downloadId = if (json.isNull("download_id")) null else json.optLong("download_id"),
                finishedAt = if (json.isNull("finished_at")) null else json.optLong("finished_at"),
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun readChunk(input: InputStream): ByteArray {
        val buffer = ByteArray(CHUNK_BYTES)
        var filled = 0
        while (filled < CHUNK_BYTES) {
            val read = input.read(buffer, filled, CHUNK_BYTES - filled)
            if (read < 0) break
            filled += read
        }
        return if (filled == CHUNK_BYTES) buffer else buffer.copyOf(filled)
    }

    private fun writeFrame(output: OutputStream, frame: ByteArray) {
        output.write(intBytes(frame.size))
        output.write(frame)
    }

    private fun readFrame(input: InputStream): ByteArray? {
        val header = ByteArray(4)
        var filled = 0
        while (filled < 4) {
            val read = input.read(header, filled, 4 - filled)
            if (read < 0) {
                if (filled == 0) return null
                throw Tampered("truncated frame header")
            }
            filled += read
        }
        val length = intFrom(header)
        if (length < TAG_BITS / 8 || length > CHUNK_BYTES + TAG_BITS / 8) {
            throw Tampered("bad frame length $length")
        }
        return readExactly(input, length)
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = input.read(buffer, filled, count - filled)
            if (read < 0) throw EOFException("wanted $count bytes, got $filled")
            filled += read
        }
        return buffer
    }

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(), (value ushr 16).toByte(),
        (value ushr 8).toByte(), value.toByte(),
    )

    private fun longBytes(value: Long): ByteArray =
        ByteArray(8) { i -> (value ushr (56 - 8 * i)).toByte() }

    private fun intFrom(bytes: ByteArray): Int =
        ((bytes[0].toInt() and 0xFF) shl 24) or ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)

    private fun longFrom(bytes: ByteArray): Long {
        var value = 0L
        for (b in bytes) value = (value shl 8) or (b.toLong() and 0xFF)
        return value
    }
}
