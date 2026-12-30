package io.github.motalim_ai.zajil.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import io.github.motalim_ai.zajil.downloads.Prefs
import io.github.motalim_ai.zajil.downloads.ProxyType
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy as JavaProxy
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The user's own browser proxy (1.4): applied to the WebView only, via
 * AndroidX WebKit. No VPN, no servers of ours, and downloads (the engine)
 * do not go through it — the settings say so.
 */
object BrowserProxy {
    fun apply(prefs: Prefs) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
        val controller = ProxyController.getInstance()
        val done = Runnable {}
        if (prefs.proxyOn) {
            val scheme = if (prefs.proxyType == ProxyType.Socks5) "socks5" else "http"
            val config = ProxyConfig.Builder()
                .addProxyRule("$scheme://${prefs.proxyHost.trim()}:${prefs.proxyPort}")
                .addDirect()
                .build()
            controller.setProxyOverride(config, { r -> Handler(Looper.getMainLooper()).post(r) }, done)
        } else {
            controller.clearProxyOverride({ r -> Handler(Looper.getMainLooper()).post(r) }, done)
        }
    }

    /** The visible IP, asked of ipify; through the proxy when one is set, so the answer matches browsing. */
    suspend fun visibleIp(prefs: Prefs): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("https://api.ipify.org?format=json")
            val connection = if (prefs.proxyOn) {
                val type = if (prefs.proxyType == ProxyType.Socks5) JavaProxy.Type.SOCKS else JavaProxy.Type.HTTP
                url.openConnection(JavaProxy(type, InetSocketAddress(prefs.proxyHost.trim(), prefs.proxyPort)))
            } else {
                url.openConnection()
            } as HttpURLConnection
            try {
                connection.connectTimeout = 12_000
                connection.readTimeout = 12_000
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                JSONObject(connection.inputStream.bufferedReader().readText()).optString("ip").ifBlank { null }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }
}
