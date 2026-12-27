package com.anas_mugally.videodownloader.vault

import com.anas_mugally.videodownloader.domain.DownloadKind
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateVaultManagerTest {
    @Test
    fun pinSetupVerifyLockoutAndRecovery() {
        val dir = Files.createTempDirectory("vault-pin-test").toFile()
        try {
            val nowMs = AtomicLong(1_000_000L)
            val vault = PrivateVaultManager(dir) { nowMs.get() }
            assertFalse(vault.isPinConfigured())
            assertTrue(File(dir, ".nomedia").isFile)

            vault.setPin("2580")
            assertTrue(vault.isPinConfigured())

            // Plaintext PIN must never be written to disk.
            val lockRaw = File(dir, ".vault_lock.json").readText(Charsets.UTF_8)
            assertFalse("Plaintext PIN leaked in lock file", lockRaw.contains("2580"))

            assertEquals(PinVerifyResult.Success, vault.verifyPin("2580"))

            // 4 wrong attempts decrement remaining counter; 5th locks out for 30s.
            assertEquals(PinVerifyResult.Invalid(4), vault.verifyPin("0000"))
            assertEquals(PinVerifyResult.Invalid(3), vault.verifyPin("1111"))
            assertEquals(PinVerifyResult.Invalid(2), vault.verifyPin("2222"))
            assertEquals(PinVerifyResult.Invalid(1), vault.verifyPin("3333"))
            val locked = vault.verifyPin("4444")
            assertTrue(locked is PinVerifyResult.LockedOut && locked.remainingSeconds == 30L)

            // Even the right PIN fails during active lockout.
            val stillLocked = vault.verifyPin("2580")
            assertTrue(stillLocked is PinVerifyResult.LockedOut)

            // After 31 seconds the right PIN unlocks again.
            nowMs.addAndGet(31_000L)
            assertEquals(PinVerifyResult.Success, vault.verifyPin("2580"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun importPersistPruneAndDeleteItems() {
        val root = Files.createTempDirectory("vault-items-test").toFile()
        val vaultDir = File(root, "private_vault")
        val source = File(root, "sample.mp4").apply { writeBytes(ByteArray(2048) { 7 }) }
        try {
            val vault = PrivateVaultManager(vaultDir) { 5_000L }
            val imported = vault.importFile(
                source = source,
                title = "Secret Clip",
                kind = DownloadKind.VIDEO,
                formatLabel = "1080p",
                mimeType = "video/mp4",
                sourceUrl = "https://example.com/watch?v=123",
            )
            assertTrue(vault.fileFor(imported).isFile)
            assertEquals(1, vault.items.value.size)
            assertEquals("https://example.com/watch?v=123", imported.sourceUrl)

            // Re-opening manager restores persisted index including sourceUrl.
            val reloaded = PrivateVaultManager(vaultDir) { 6_000L }
            assertEquals(1, reloaded.items.value.size)
            assertEquals("Secret Clip", reloaded.items.value.first().title)
            assertEquals("https://example.com/watch?v=123", reloaded.items.value.first().sourceUrl)

            // Deleting item removes both index entry and underlying file.
            assertTrue(reloaded.deleteItem(imported.id))
            assertFalse(reloaded.fileFor(imported).exists())
            assertTrue(reloaded.items.value.isEmpty())

            // Stale index entries whose backing files disappeared are pruned on load.
            val orphan = reloaded.importFile(source, "Orphan", DownloadKind.AUDIO, "MP3", "audio/mpeg")
            reloaded.fileFor(orphan).delete()
            val pruned = PrivateVaultManager(vaultDir) { 7_000L }
            assertTrue(pruned.items.value.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyVaultIndexDefaultsSourceUrlToNull() {
        val legacyJson = """
            [{"id":"v1","title":"Old Clip","fileName":"vault-v1.mp4","mimeType":"video/mp4","kind":"VIDEO","formatLabel":"720p","sizeBytes":1024,"createdAt":100}]
        """.trimIndent()
        val decoded = VaultIndexCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals(null, decoded.first().sourceUrl)
    }
}
