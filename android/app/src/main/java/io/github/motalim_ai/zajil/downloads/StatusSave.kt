package io.github.motalim_ai.zajil.downloads

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Saved WhatsApp statuses (1.8.4): they live in their own folder under
 * Download/Nazzilha — «حالات واتساب» / «WhatsApp Statuses» by the app's
 * language — never in the type folders, so the recovery scan that
 * brings completed downloads back into the list never re-imports a
 * status as a download, and a status never appears beside downloads,
 * in the activity or in the videos section. Only the WhatsApp section
 * shows them; the files themselves stay in the file manager.
 *
 * Saving the same status twice makes no second copy: the content's
 * SHA-256 is remembered here, and a same name+size file already in the
 * statuses folder counts as saved too (statuses saved before 1.8.4).
 */
object StatusSave {
    /** The statuses folder names, both languages: either is excluded from recovery. */
    val FOLDER_NAMES = listOf("حالات واتساب", "WhatsApp Statuses")

    /** Whether a Download-relative path is inside the statuses folder. */
    fun isStatusPath(relativePath: String): Boolean {
        val parts = relativePath.trim('/').split('/').map { it.trim() }
        return parts.any { part -> FOLDER_NAMES.any { it.equals(part, ignoreCase = true) } }
    }

    /** A file's SHA-256, hex; null when it cannot be read. */
    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Whether this exact content was saved before (remembered on the phone only). */
    fun alreadySaved(context: Context, hash: String): Boolean =
        hash in store(context).getStringSet(KEY, emptySet()).orEmpty()

    /** Remembers a saved status's content hash, so it is never saved twice. */
    fun remember(context: Context, hash: String) {
        val prefs = store(context)
        val kept = prefs.getStringSet(KEY, emptySet()).orEmpty()
        if (hash !in kept) prefs.edit().putStringSet(KEY, kept + hash).apply()
    }

    private fun store(context: Context) =
        context.getSharedPreferences("wa_saved", Context.MODE_PRIVATE)

    private const val KEY = "hashes"
}

/** What saving one status did (1.8.4). */
enum class StatusSaveResult { Saved, AlreadySaved, Failed }

/** Folder names by language (1.8.4): Arabic folders, English folders. */
object FolderNames {
    /** Every type folder name in both languages, for recognising old folders. */
    val ALL_TYPE_FOLDERS = listOf(
        "فيديوهات", "صوت", "صور", "تطبيقات", "ملفات", "أخرى",
        "Videos", "Audio", "Images", "Apps", "Files", "Other",
    )

    /** Whether [name] is a type folder in either language. */
    fun isTypeFolder(name: String): Boolean =
        ALL_TYPE_FOLDERS.any { it.equals(name.trim(), ignoreCase = true) }
}
