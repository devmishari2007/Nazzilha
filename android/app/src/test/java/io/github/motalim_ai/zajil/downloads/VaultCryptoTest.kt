package io.github.motalim_ai.zajil.downloads

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The encrypted vault's cryptography (1.8), pure JVM: header wrap and
 * unwrap, chunked file encryption, tamper evidence, and credential
 * change by re-wrap alone. Small iteration counts keep the tests
 * fast; the production count is asserted separately.
 */
class VaultCryptoTest {
    private val random = SecureRandom(byteArrayOf(1, 2, 3, 4))
    private val dek = ByteArray(32) { (it * 7 + 1).toByte() }
    private val vaultId = ByteArray(16) { (it * 3 + 5).toByte() }

    private fun meta(size: Long) = VaultCrypto.Meta(
        name = "سرّي-جدًا.mp4",
        mime = "video/mp4",
        size = size,
        addedAt = 1_700_000_000_000L,
        downloadId = 42L,
        finishedAt = 1_699_000_000_000L,
    )

    private fun encrypt(plain: ByteArray, meta: VaultCrypto.Meta = meta(plain.size.toLong())): ByteArray {
        val out = ByteArrayOutputStream()
        val written = VaultCrypto.encrypt(
            dek, vaultId, meta, ByteArrayInputStream(plain), out, random = SecureRandom(),
        )
        assertEquals(plain.size.toLong(), written)
        return out.toByteArray()
    }

    private fun decrypt(blob: ByteArray): Pair<VaultCrypto.Meta, ByteArray> {
        val out = ByteArrayOutputStream()
        val (meta, total) = VaultCrypto.decrypt(dek, vaultId, ByteArrayInputStream(blob), out)
        assertEquals(out.size().toLong(), total)
        return meta to out.toByteArray()
    }

    private fun assertTampered(blob: ByteArray) {
        try {
            decrypt(blob)
            fail("tampered blob decrypted")
        } catch (expected: VaultCrypto.Tampered) {
            // The point.
        } catch (expected: java.io.EOFException) {
            // Truncation surfaces this way too; both mean refusal.
        }
    }

    @Test
    fun productionIterationsAreStrong() {
        assertTrue(VaultCrypto.ITERATIONS >= 300_000)
    }

    @Test
    fun headerWrapsAndUnwrapsWithTheRightCredential() {
        val header = VaultCrypto.wrapHeader(
            dek, vaultId, "كلمة-سر-قوية-123", Vault.CredentialKind.Password,
            generation = 1, random = random, iterations = 100_000,
        )
        val parsed = VaultCrypto.parseHeader(header)
        assertNotNull(parsed)
        assertEquals(Vault.CredentialKind.Password, parsed!!.kind)
        assertEquals(1L, parsed.generation)
        assertArrayEquals(vaultId, parsed.vaultId)
        val unwrapped = VaultCrypto.unwrapHeader(header, "كلمة-سر-قوية-123")
        assertNotNull(unwrapped)
        assertArrayEquals(dek, unwrapped)
        assertTrue(VaultCrypto.verifierOk(unwrapped!!, parsed))
    }

    @Test
    fun wrongCredentialFailsUnwrap() {
        val header = VaultCrypto.wrapHeader(
            dek, vaultId, "123456", Vault.CredentialKind.Pin,
            generation = 1, random = random, iterations = 100_000,
        )
        assertNull(VaultCrypto.unwrapHeader(header, "123457"))
        assertNull(VaultCrypto.unwrapHeader(header, ""))
        assertNull(VaultCrypto.unwrapHeader(header, "1234567"))
    }

    @Test
    fun tamperedHeaderFails() {
        val header = VaultCrypto.wrapHeader(
            dek, vaultId, "password-123", Vault.CredentialKind.Password,
            generation = 3, random = random, iterations = 100_000,
        )
        // Flip a byte in the wrapped DEK (near the end, before the verifier).
        val flipped = header.copyOf()
        flipped[flipped.size - 60] = (flipped[flipped.size - 60].toInt() xor 1).toByte()
        assertNull(VaultCrypto.unwrapHeader(flipped, "password-123"))
        // A lowered iteration count is refused at parse time.
        val weakened = header.copyOf()
        // iterations int32 sits after magic(6)+kind(1)+generation(8)+vaultId(16).
        weakened[31] = 0; weakened[32] = 0; weakened[33] = 0; weakened[34] = 1
        assertNull(VaultCrypto.parseHeader(weakened))
        // Truncation and garbage are not headers.
        assertNull(VaultCrypto.parseHeader(header.copyOf(header.size - 1)))
        assertNull(VaultCrypto.parseHeader(ByteArray(64)))
        assertNull(VaultCrypto.parseHeader(ByteArray(0)))
    }

    @Test
    fun credentialChangeRewrapsWithoutTouchingFiles() {
        val plain = "محتوى سري".toByteArray(Charsets.UTF_8)
        val blob = encrypt(plain)
        val oldHeader = VaultCrypto.wrapHeader(
            dek, vaultId, "old-password", Vault.CredentialKind.Password,
            generation = 1, random = random, iterations = 100_000,
        )
        // The change: same DEK, new credential, next generation.
        val newHeader = VaultCrypto.wrapHeader(
            dek, vaultId, "987654", Vault.CredentialKind.Pin,
            generation = 2, random = random, iterations = 100_000,
        )
        assertNull(VaultCrypto.unwrapHeader(newHeader, "old-password"))
        val unwrapped = VaultCrypto.unwrapHeader(newHeader, "987654")
        assertNotNull(unwrapped)
        assertArrayEquals(dek, unwrapped)
        // The file blob was never re-encrypted and still opens.
        val out = ByteArrayOutputStream()
        VaultCrypto.decrypt(unwrapped!!, vaultId, ByteArrayInputStream(blob), out)
        assertArrayEquals(plain, out.toByteArray())
        // The old header still unwraps with the old credential — which
        // is exactly why Vault deletes the old slot after a change.
        assertNotNull(VaultCrypto.unwrapHeader(oldHeader, "old-password"))
    }

    @Test
    fun fileRoundTripsAcrossChunkBoundaries() {
        for (size in listOf(0, 1, 100, VaultCrypto.CHUNK_BYTES - 1, VaultCrypto.CHUNK_BYTES, VaultCrypto.CHUNK_BYTES + 5)) {
            val plain = ByteArray(size) { (it % 251).toByte() }
            val blob = encrypt(plain)
            assertEquals(VaultCrypto.storedSize(size.toLong()), blob.size.toLong())
            val (meta, back) = decrypt(blob)
            assertArrayEquals(plain, back)
            assertEquals("سرّي-جدًا.mp4", meta.name)
            assertEquals("video/mp4", meta.mime)
            assertEquals(size.toLong(), meta.size)
            assertEquals(42L, meta.downloadId)
        }
    }

    @Test
    fun metadataIsNotVisibleInTheBlob() {
        val plain = ByteArray(2048) { 0x55 }
        val blob = encrypt(plain)
        val asText = String(blob, Charsets.ISO_8859_1)
        assertFalse(asText.contains("mp4"))
        assertFalse(blob.toList().windowed(4).any { it == listOf<Byte>(0x55, 0x55, 0x55, 0x55) })
        // readMeta alone (what list() does) recovers it.
        val meta = VaultCrypto.readMeta(dek, vaultId, ByteArrayInputStream(blob))
        assertNotNull(meta)
        assertEquals("سرّي-جدًا.mp4", meta!!.name)
        // A different vault's key cannot read even the metadata.
        val otherDek = ByteArray(32) { 9 }
        assertNull(VaultCrypto.readMeta(otherDek, vaultId, ByteArrayInputStream(blob)))
        assertNull(VaultCrypto.readMeta(dek, ByteArray(16) { 3 }, ByteArrayInputStream(blob)))
    }

    @Test
    fun anyFlippedByteFails() {
        val plain = ByteArray(VaultCrypto.CHUNK_BYTES + 1000) { (it % 253).toByte() }
        val blob = encrypt(plain)
        // Prologue, metadata frame, first data chunk, last chunk, tag.
        for (at in listOf(0, 10, 40, 200, 5000, blob.size / 2, blob.size - 1)) {
            val flipped = blob.copyOf()
            flipped[at] = (flipped[at].toInt() xor 0x40).toByte()
            assertTampered(flipped)
        }
    }

    @Test
    fun truncationAndTrailingBytesFail() {
        val blob = encrypt(ByteArray(5000) { it.toByte() })
        assertTampered(blob.copyOf(blob.size - 1))
        assertTampered(blob.copyOf(blob.size / 2))
        assertTampered(blob.copyOf(30))
        assertTampered(blob + byteArrayOf(0))
        assertTampered(ByteArray(0))
    }

    @Test
    fun reorderedChunksFail() {
        val plain = ByteArray(VaultCrypto.CHUNK_BYTES * 2) { (it % 241).toByte() }
        val blob = encrypt(plain)
        // Swap the two data frames (each: 4-byte length + chunk + tag).
        val metaFrameEnd = 25 + 4 + VaultCrypto.META_PLAIN_BYTES + 16
        val frameSize = 4 + VaultCrypto.CHUNK_BYTES + 16
        val swapped = blob.copyOf()
        System.arraycopy(blob, metaFrameEnd, swapped, metaFrameEnd + frameSize, frameSize)
        System.arraycopy(blob, metaFrameEnd + frameSize, swapped, metaFrameEnd, frameSize)
        assertTampered(swapped)
    }

    @Test
    fun sizeMismatchIsRefused() {
        val plain = ByteArray(100)
        try {
            encrypt(plain, meta(99))
            fail("short metadata size accepted")
        } catch (expected: VaultCrypto.Tampered) {
            // The point.
        }
        try {
            encrypt(plain, meta(101))
            fail("long metadata size accepted")
        } catch (expected: VaultCrypto.Tampered) {
            // The point.
        }
    }

    @Test
    fun digestCoversPlaintextForMigrationChecks() {
        val plain = "بيانات للترحيل".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        val digest = MessageDigest.getInstance("SHA-256")
        VaultCrypto.encrypt(
            dek, vaultId, meta(plain.size.toLong()),
            ByteArrayInputStream(plain), out, digest, SecureRandom(),
        )
        val encryptHash = digest.digest()
        val verifyDigest = MessageDigest.getInstance("SHA-256")
        VaultCrypto.decrypt(dek, vaultId, ByteArrayInputStream(out.toByteArray()), null, verifyDigest)
        assertArrayEquals(encryptHash, verifyDigest.digest())
        assertArrayEquals(
            MessageDigest.getInstance("SHA-256").digest(plain), encryptHash,
        )
    }

    @Test
    fun sameFileEncryptsDifferentlyEveryTime() {
        val plain = ByteArray(4096) { 7 }
        val first = encrypt(plain)
        val second = encrypt(plain)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plain, decrypt(first).second)
        assertArrayEquals(plain, decrypt(second).second)
    }
}
