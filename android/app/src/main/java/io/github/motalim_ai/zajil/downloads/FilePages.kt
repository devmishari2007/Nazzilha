package io.github.motalim_ai.zajil.downloads

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * File-hosting pages (0.5.1): a MediaFire or Mega link is a web page, not
 * the file. Downloading it as it is saves a few KB of HTML and calls it
 * done (user report, 2026-12-23). These are read for the file itself:
 * MediaFire's page names its direct address; Mega's public link carries
 * its key, and the file is decrypted on the phone with it. Only public
 * links as the owner shared them; no password is got around.
 */
object FilePages {
    enum class Kind { MediaFire, Mega }

    data class Resolved(
        val directUrl: String,
        val name: String?,
        val size: Long?,
        val megaKey: String? = null,
    )

    class Refused(val reason: Reason) : IOException(reason.name)

    enum class Reason { NoDirectLink, MegaFolder, MegaNoKey, MegaGone }

    private val mediaFireHost = "mediafire" + ".com"
    private val megaHosts = setOf("mega" + ".nz", "mega" + ".co.nz")

    fun kindOf(url: String): Kind? {
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.rawPath.orEmpty()
        return when {
            host == mediaFireHost && (path.startsWith("/file/") || path.startsWith("/download/")) -> Kind.MediaFire
            host in megaHosts &&
                (path.startsWith("/file/") || path.startsWith("/folder/") || path == "/" || path.isEmpty()) -> Kind.Mega
            else -> null
        }
    }

    /** Blocking; call off the main thread. */
    fun resolve(url: String): Resolved = when (kindOf(url)) {
        Kind.MediaFire -> mediaFire(url)
        Kind.Mega -> mega(url)
        null -> throw Refused(Reason.NoDirectLink)
    }

    private fun mediaFire(url: String): Resolved {
        val html = fetchText(url, MAX_PAGE)
        val direct = directLinkIn(html) ?: throw Refused(Reason.NoDirectLink)
        return Resolved(direct, nameIn(html), sizeIn(html))
    }

    internal fun directLinkIn(html: String): String? {
        Regex("""data-scrambled-url="([A-Za-z0-9+/=]+)"""").find(html)?.groupValues?.get(1)?.let { scrambled ->
            runCatching { String(Base64.getDecoder().decode(scrambled)) }.getOrNull()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?.let { return it }
        }
        val pattern = "https?://download[0-9]*\\." + mediaFireHost.replace(".", "\\.") + "/[^\"'\\\\\\s<>]+"
        val plain = Regex(pattern).find(html.replace("\\/", "/"))?.value
        return plain?.replace("&amp;", "&")
    }

    internal fun nameIn(html: String): String? {
        val title = Regex("""<meta[^>]+property="og:title"[^>]+content="([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""<title>([^<]+)</title>""").find(html)?.groupValues?.get(1)
        return title?.replace("&amp;", "&")?.trim()
            ?.removeSuffix(" - MediaFire")?.removeSuffix(" | MediaFire")
            ?.takeIf { it.isNotBlank() }
    }

    internal fun sizeIn(html: String): Long? {
        val m = Regex("""([\d]+(?:[.,]\d+)?)\s*(KB|MB|GB|TB)\b""").find(html) ?: return null
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = when (m.groupValues[2]) {
            "KB" -> 1L shl 10
            "MB" -> 1L shl 20
            "GB" -> 1L shl 30
            else -> 1L shl 40
        }
        return (value * unit).toLong().takeIf { it > 0 }
    }

    /** A Mega link's file id and key: /file/ID#KEY, or the old /#!ID!KEY. */
    internal fun megaLink(url: String): Pair<String, String?>? {
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
        val path = uri.rawPath.orEmpty()
        val fragment = uri.rawFragment.orEmpty()
        if (path.startsWith("/folder/") || fragment.startsWith("F!")) throw Refused(Reason.MegaFolder)
        Regex("^/file/([\\w-]+)").find(path)?.let {
            return it.groupValues[1] to fragment.takeIf { k -> k.isNotBlank() }
        }
        Regex("^!([\\w-]+)!(.+)$").find(fragment)?.let {
            return it.groupValues[1] to it.groupValues[2]
        }
        return null
    }

    private fun mega(url: String): Resolved {
        val (id, key) = megaLink(url) ?: throw Refused(Reason.MegaGone)
        if (key.isNullOrBlank()) throw Refused(Reason.MegaNoKey)
        val keyBytes = decodeKey(key)
        // Mega's public API for a shared file: where its encrypted bytes
        // are, how many, and its encrypted name. The key never leaves
        // the phone; decryption is here.
        val api = "https://g.api." + "mega" + ".co.nz/cs?id=" + (System.currentTimeMillis() % 1_000_000_000)
        val answer = postJson(
            api,
            JSONArray().put(JSONObject().put("a", "g").put("g", 1).put("p", id)).toString(),
        )
        val first = runCatching { JSONArray(answer).get(0) }.getOrNull()
        val info = first as? JSONObject ?: throw Refused(Reason.MegaGone)
        val direct = info.optString("g").takeIf { it.startsWith("https://") } ?: throw Refused(Reason.MegaGone)
        val name = info.optString("at").takeIf { it.isNotBlank() }
            ?.let { runCatching { attrName(it, keyBytes) }.getOrNull() }
        return Resolved(direct, name, info.optLong("s").takeIf { it > 0 }, megaKey = key)
    }

    /** The link key as bytes: base64url, 32 bytes for a file. */
    internal fun decodeKey(key: String): ByteArray {
        val padded = key.replace('-', '+').replace('_', '/').let {
            it + "=".repeat((4 - it.length % 4) % 4)
        }
        val bytes = runCatching { Base64.getDecoder().decode(padded) }.getOrElse { throw Refused(Reason.MegaNoKey) }
        if (bytes.size != 32) throw Refused(Reason.MegaNoKey)
        return bytes
    }

    /** The AES key: the link key's two halves folded together (Mega's way). */
    internal fun foldedKey(key: ByteArray): ByteArray =
        ByteArray(16) { i -> (key[i].toInt() xor key[i + 16].toInt()).toByte() }

    /** The file's name from its encrypted attributes. */
    internal fun attrName(at: String, key: ByteArray): String? {
        val padded = at.replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(foldedKey(key), "AES"),
            IvParameterSpec(ByteArray(16)),
        )
        val plain = String(cipher.doFinal(Base64.getDecoder().decode(padded))).trimEnd('\u0000')
        if (!plain.startsWith("MEGA")) return null
        return JSONObject(plain.removePrefix("MEGA")).optString("n").takeIf { it.isNotBlank() }
    }

    /**
     * Decrypts a downloaded Mega file into [output]: AES-128 in counter
     * mode, the counter starting from the key's nonce (bytes 16-23) and
     * zeroes, as Mega encrypts it. Streaming, so a big file is fine.
     */
    fun decrypt(input: File, output: File, key: String) {
        val keyBytes = decodeKey(key)
        val iv = ByteArray(16)
        keyBytes.copyInto(iv, 0, 16, 24)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(foldedKey(keyBytes), "AES"), IvParameterSpec(iv))
        input.inputStream().use { source ->
            output.outputStream().use { sink ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    cipher.update(buffer, 0, n)?.let(sink::write)
                }
                cipher.doFinal()?.let(sink::write)
            }
        }
    }

    private const val MAX_PAGE = 2 shl 20
    private const val AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    private fun fetchText(url: String, max: Int): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", AGENT)
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val bytes = connection.inputStream.use { it.readNBytes(max + 1) }
            if (bytes.size > max) throw IOException("the page is too large")
            return String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun postJson(url: String, body: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", AGENT)
            connection.outputStream.use { it.write(body.toByteArray()) }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            return String(connection.inputStream.use { it.readNBytes(MAX_PAGE) }, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
