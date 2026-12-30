package io.github.motalim_ai.zajil.downloads

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light, dark, or as the system says (the desktop's «Appearance»). */
enum class Look { System, Light, Dark }

/** The app's colour style (1.4), over light/dark. */
enum class AppStyle { Violet, Beige, Glass, Cartoon }

/** A user-entered browser proxy (1.4); empty host: none. */
enum class ProxyType { Http, Socks5 }

/** The app's settings beyond the queue's ([QueueSettings]). */
data class Prefs(
    val look: Look = Look.System,
    /** Connections per file, as the desktop's default (`zajil-core` segmented.rs). */
    val connections: Int = DEFAULT_CONNECTIONS,
    /** All downloads together, in bytes per second; null: no limit. */
    val speedLimit: Long? = null,
    /**
     * The folder the user chose with Android's folder picker (a document
     * tree URI, its permission kept); null: Download/Zajil.
     */
    val saveTree: String? = null,
    /** A folder for each type, as the desktop's categories ([SaveCategory]). */
    val folderPerType: Boolean = true,
    /** The video quality the video sheet chooses first: the highest at or under it (D5's «الجودة المفضلة»). */
    val videoHeight: Int = DEFAULT_VIDEO_HEIGHT,
    /**
     * A scheduled queue starts by itself at its time (0.5.0), with the exact
     * alarm permission asked when this is turned on; off, the job scheduler
     * and its notification behave as before.
     */
    val exactSchedule: Boolean = false,
    /** Zajil appears when opening video-site links (0.5.0); off by default. */
    val openLinks: Boolean = false,
    /** Offer a copied link on opening the app (1.8.3); Android allows reading the clipboard only while the app is in front. */
    val clipboardOffer: Boolean = true,
    /** The user's gallery photo under the glass style (Nazzilha 1.0); null: the built-in nature gradient. */
    val wallpaper: String? = null,
    val style: AppStyle = AppStyle.Violet,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyType: ProxyType = ProxyType.Http,
    /** First-run language + intro seen (1.8.4); an existing user is never treated as new. */
    val onboardingDone: Boolean = false,
    /** The language chosen at first run / in settings: "ar", "en", or "" for the system's. */
    val appLanguage: String = "",
) {
    val proxyOn get() = proxyHost.isNotBlank() && proxyPort in 1..65535
    companion object {
        const val DEFAULT_CONNECTIONS = 8

        /** As the video sheet chose before it could be set. */
        const val DEFAULT_VIDEO_HEIGHT = 1080

        /** The qualities the screen offers, in lines. */
        val VIDEO_HEIGHTS = listOf(2160, 1440, 1080, 720, 480, 360)

        /** The connections the screen offers. */
        val CONNECTIONS = listOf(1, 2, 4, 8, 16)

        /** The limits the screen offers, in bytes per second. */
        val SPEED_LIMITS: List<Long?> = listOf(null, 256L shl 10, 512L shl 10, 1L shl 20, 2L shl 20, 5L shl 20, 10L shl 20)
    }
}

/** [Prefs] in the app's own preferences, private to it like the download list. */
class AppPrefs(context: Context) {
    private val store = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(read())
    val prefs: StateFlow<Prefs> = _prefs.asStateFlow()

    fun update(how: (Prefs) -> Prefs) {
        synchronized(this) {
            val prefs = how(_prefs.value)
            store.edit()
                .putString(LOOK, prefs.look.name)
                .putInt(CONNECTIONS, prefs.connections)
                .putLong(SPEED_LIMIT, prefs.speedLimit ?: 0)
                .putString(SAVE_TREE, prefs.saveTree)
                .putBoolean(FOLDER_PER_TYPE, prefs.folderPerType)
                .putInt(VIDEO_HEIGHT, prefs.videoHeight)
                .putBoolean(EXACT_SCHEDULE, prefs.exactSchedule)
                .putBoolean(OPEN_LINKS, prefs.openLinks)
                .putBoolean(CLIPBOARD_OFFER, prefs.clipboardOffer)
                .putString(WALLPAPER, prefs.wallpaper)
                .putString(STYLE, prefs.style.name)
                .putString(PROXY_HOST, prefs.proxyHost)
                .putInt(PROXY_PORT, prefs.proxyPort)
                .putString(PROXY_TYPE, prefs.proxyType.name)
                .putBoolean(ONBOARDING_DONE, prefs.onboardingDone)
                .putString(APP_LANGUAGE, prefs.appLanguage)
                .apply()
            _prefs.value = prefs
        }
    }

    private fun read() = Prefs(
        look = Look.entries.firstOrNull { it.name == store.getString(LOOK, null) } ?: Look.System,
        connections = store.getInt(CONNECTIONS, Prefs.DEFAULT_CONNECTIONS).coerceIn(1, 16),
        speedLimit = store.getLong(SPEED_LIMIT, 0).takeIf { it > 0 },
        saveTree = store.getString(SAVE_TREE, null),
        folderPerType = store.getBoolean(FOLDER_PER_TYPE, true),
        videoHeight = store.getInt(VIDEO_HEIGHT, Prefs.DEFAULT_VIDEO_HEIGHT).coerceIn(144, 4320),
        exactSchedule = store.getBoolean(EXACT_SCHEDULE, false),
        openLinks = store.getBoolean(OPEN_LINKS, false),
        clipboardOffer = store.getBoolean(CLIPBOARD_OFFER, true),
        wallpaper = store.getString(WALLPAPER, null),
        style = AppStyle.entries.firstOrNull { it.name == store.getString(STYLE, null) } ?: AppStyle.Violet,
        proxyHost = store.getString(PROXY_HOST, "").orEmpty(),
        proxyPort = store.getInt(PROXY_PORT, 0).coerceIn(0, 65535),
        proxyType = ProxyType.entries.firstOrNull { it.name == store.getString(PROXY_TYPE, null) } ?: ProxyType.Http,
        // Updating from before 1.8.4: settings already exist, so no
        // first-run intro is forced on an existing user.
        onboardingDone = store.getBoolean(
            ONBOARDING_DONE,
            store.contains(LOOK) || store.contains(CONNECTIONS) || store.contains(STYLE),
        ),
        appLanguage = store.getString(APP_LANGUAGE, "").orEmpty(),
    )

    private companion object {
        const val LOOK = "look"
        const val CONNECTIONS = "connections"
        const val SPEED_LIMIT = "speed_limit"
        const val SAVE_TREE = "save_tree"
        const val FOLDER_PER_TYPE = "folder_per_type"
        const val VIDEO_HEIGHT = "video_height"
        const val EXACT_SCHEDULE = "exact_schedule"
        const val OPEN_LINKS = "open_links"
        const val CLIPBOARD_OFFER = "clipboard_offer"
        const val WALLPAPER = "wallpaper"
        const val STYLE = "style"
        const val PROXY_HOST = "proxy_host"
        const val PROXY_PORT = "proxy_port"
        const val PROXY_TYPE = "proxy_type"
        const val ONBOARDING_DONE = "onboarding_done"
        const val APP_LANGUAGE = "app_language"
    }
}
