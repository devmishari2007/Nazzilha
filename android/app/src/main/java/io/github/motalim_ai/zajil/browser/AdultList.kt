package io.github.motalim_ai.zajil.browser

import java.io.InputStream
import java.security.MessageDigest

/**
 * The adult-sites list (1.8.4), kept only as hashes: the asset
 * `blocklists/adult.hashes` is the sorted first eight bytes of each
 * domain's SHA-256 (374,386 domains merged 2026-12-26 from the public
 * HaGeZi NSFW, ShadowWhisperer Adult and StevenBlack porn lists; see
 * notices.txt). There is no readable list of sites in the app to open,
 * copy or browse — a host is checked by hashing it and every domain it
 * is under, exactly as the lists were normalised (lower case, no
 * trailing dot, «www.» kept when the list kept it, so suffixes matter).
 */
class AdultList private constructor(private val hashes: LongArray) {
    val size get() = hashes.size

    /** Whether [rawHost] or a domain it is under is listed. */
    fun matches(rawHost: String): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (host.isEmpty() || !host.contains('.')) return false
        var at = 0
        while (true) {
            val part = host.substring(at)
            if (hashes.binarySearch(shaPrefix(part)) >= 0) return true
            val dot = host.indexOf('.', at)
            // Never the last label alone («com»).
            if (dot < 0 || host.indexOf('.', dot + 1) < 0) return false
            at = dot + 1
        }
    }

    companion object {
        val EMPTY = AdultList(LongArray(0))

        /** The binary asset: big-endian signed 64-bit prefixes, sorted. */
        fun read(input: InputStream): AdultList {
            val bytes = input.readBytes()
            val count = bytes.size / 8
            val hashes = LongArray(count)
            for (i in 0 until count) {
                var v = 0L
                for (j in 0 until 8) v = (v shl 8) or (bytes[i * 8 + j].toLong() and 0xFF)
                hashes[i] = v
            }
            hashes.sort()
            return AdultList(hashes)
        }

        /** First eight bytes of [domain]'s SHA-256, as the asset stores them. */
        fun shaPrefix(domain: String): Long {
            val digest = MessageDigest.getInstance("SHA-256").digest(domain.toByteArray(Charsets.UTF_8))
            var v = 0L
            for (j in 0 until 8) v = (v shl 8) or (digest[j].toLong() and 0xFF)
            return v
        }
    }
}
