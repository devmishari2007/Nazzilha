package io.github.motalim_ai.zajil.downloads

import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FilePagesTest {
    private val megaHost = "mega" + ".nz"
    private val mediaFireHost = "mediafire" + ".com"

    @Test
    fun file_pages_are_recognised_and_plain_files_are_not() {
        assertEquals(FilePages.Kind.MediaFire, FilePages.kindOf("https://www.$mediaFireHost/file/abc123/name.zip/file"))
        assertEquals(FilePages.Kind.Mega, FilePages.kindOf("https://$megaHost/file/AbC123#somekey"))
        assertNull(FilePages.kindOf("https://example.com/file.zip"))
        assertNull(FilePages.kindOf("https://$mediaFireHost.evil.example/file/abc"))
    }

    @Test
    fun mediafire_scrambled_and_plain_direct_links_are_read() {
        val direct = "https://download123.$mediaFireHost/xyz/name.zip"
        val scrambled = Base64.getEncoder().encodeToString(direct.toByteArray())
        assertEquals(direct, FilePages.directLinkIn("""<a data-scrambled-url="$scrambled">Download</a>"""))
        assertEquals(direct, FilePages.directLinkIn("""<a href="$direct">Download</a>"""))
        assertNull(FilePages.directLinkIn("<html>removed</html>"))
    }

    @Test
    fun mediafire_name_and_size_are_read() {
        val html = """<meta property="og:title" content="movie.mkv - MediaFire"><div>1.5 GB</div>"""
        assertEquals("movie.mkv", FilePages.nameIn(html))
        assertEquals((1.5 * (1L shl 30)).toLong(), FilePages.sizeIn(html))
    }

    @Test
    fun mega_links_give_id_and_key_and_folders_are_refused() {
        assertEquals("AbC123" to "the-key", FilePages.megaLink("https://$megaHost/file/AbC123#the-key"))
        assertEquals("AbC123" to "the-key", FilePages.megaLink("https://$megaHost/#!AbC123!the-key"))
        assertThrows(FilePages.Refused::class.java) {
            FilePages.megaLink("https://$megaHost/folder/AbC123#the-key")
        }
    }

    @Test
    fun mega_attributes_and_file_decrypt_with_the_link_key() {
        val key = ByteArray(32) { (it * 7 + 3).toByte() }
        val keyText = Base64.getUrlEncoder().withoutPadding().encodeToString(key)
        assertArrayEquals(key, FilePages.decodeKey(keyText))

        // Attributes as Mega encrypts them: MEGA{"n":"name"}, zero-padded,
        // AES-CBC with the folded key and a zero IV.
        val plain = "MEGA{\"n\":\"song.mp3\"}".toByteArray()
        val padded = plain.copyOf((plain.size + 15) / 16 * 16)
        val cbc = Cipher.getInstance("AES/CBC/NoPadding")
        cbc.init(Cipher.ENCRYPT_MODE, SecretKeySpec(FilePages.foldedKey(key), "AES"), IvParameterSpec(ByteArray(16)))
        val at = Base64.getUrlEncoder().withoutPadding().encodeToString(cbc.doFinal(padded))
        assertEquals("song.mp3", FilePages.attrName(at, key))

        // The file: AES-CTR from the nonce in the key.
        val data = ByteArray(100_000) { (it % 251).toByte() }
        val iv = ByteArray(16)
        key.copyInto(iv, 0, 16, 24)
        val ctr = Cipher.getInstance("AES/CTR/NoPadding")
        ctr.init(Cipher.ENCRYPT_MODE, SecretKeySpec(FilePages.foldedKey(key), "AES"), IvParameterSpec(iv))
        val encrypted = File.createTempFile("mega-enc", ".bin")
        val decrypted = File.createTempFile("mega-dec", ".bin")
        try {
            encrypted.writeBytes(ctr.doFinal(data))
            FilePages.decrypt(encrypted, decrypted, keyText)
            assertArrayEquals(data, decrypted.readBytes())
        } finally {
            encrypted.delete()
            decrypted.delete()
        }
    }

    @Test
    fun a_file_page_download_survives_json() {
        val download = Download(
            id = 3,
            url = "https://$megaHost/file/AbC123#the-key",
            status = Status.Paused,
            page = "https://$megaHost/file/AbC123#the-key",
            filePage = "Mega",
            megaKey = "the-key",
        )
        assertEquals(download, Download.fromJson(org.json.JSONObject(download.toJson().toString())))
    }
}
