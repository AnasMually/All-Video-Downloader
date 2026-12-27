package com.anas_mugally.videodownloader.vault

import android.content.Context
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.download.MediaStoreWriter
import com.anas_mugally.videodownloader.download.SavedMedia
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class VaultItem(
    val id: String,
    val title: String,
    val fileName: String,
    val mimeType: String,
    val kind: DownloadKind,
    val formatLabel: String,
    val sizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val sourceUrl: String? = null,
)

sealed interface PinVerifyResult {
    data object Success : PinVerifyResult
    data class Invalid(val remainingAttempts: Int) : PinVerifyResult
    data class LockedOut(val remainingSeconds: Long) : PinVerifyResult
}

/** PBKDF2-HMAC-SHA256 PIN hashing & verification (never stores plaintext PINs). */
object VaultPinCodec {
    private const val ITERATIONS = 65_536
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    fun isValidPinFormat(pin: String): Boolean = pin.length in 4..6 && pin.all(Char::isDigit)

    fun createSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }

    fun hashPin(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return Base64.getEncoder().encodeToString(derived)
    }

    fun verifyPin(pin: String, saltBase64: String, expectedHashBase64: String): Boolean {
        val salt = runCatching { Base64.getDecoder().decode(saltBase64) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(expectedHashBase64) }.getOrNull() ?: return false
        val actual = runCatching { Base64.getDecoder().decode(hashPin(pin, salt)) }.getOrNull() ?: return false
        return MessageDigest.isEqual(actual, expected)
    }

    fun encodeSalt(salt: ByteArray): String = Base64.getEncoder().encodeToString(salt)
}

object VaultIndexCodec {
    fun encode(items: List<VaultItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            val obj = JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("fileName", item.fileName)
                .put("mimeType", item.mimeType)
                .put("kind", item.kind.name)
                .put("formatLabel", item.formatLabel)
                .put("sizeBytes", item.sizeBytes)
                .put("createdAt", item.createdAt)
            item.sourceUrl?.takeIf(String::isNotBlank)?.let { obj.put("sourceUrl", it) }
            array.put(obj)
        }
        return array.toString()
    }

    fun decode(raw: String?): List<VaultItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf(String::isNotBlank) ?: continue
                    val fileName = obj.optString("fileName").takeIf(String::isNotBlank) ?: continue
                    val kind = runCatching { DownloadKind.valueOf(obj.optString("kind")) }
                        .getOrDefault(DownloadKind.VIDEO)
                    add(
                        VaultItem(
                            id = id,
                            title = obj.optString("title", "Private media"),
                            fileName = fileName,
                            mimeType = obj.optString("mimeType", if (kind == DownloadKind.AUDIO) "audio/mp4" else "video/mp4"),
                            kind = kind,
                            formatLabel = obj.optString("formatLabel", ""),
                            sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            sourceUrl = obj.optString("sourceUrl").takeIf(String::isNotBlank),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Stores private downloaded media inside app-private internal storage ([vaultDir]) with a `.nomedia`
 * marker so files never appear in system Gallery or MediaStore, protected by a salted PBKDF2 PIN
 * and optional Biometric/Device lock.
 */
class PrivateVaultManager(
    private val vaultDir: File,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, VAULT_DIR_NAME))

    private val lock = Any()
    private val indexFile = File(vaultDir, INDEX_FILE_NAME)
    private val pinFile = File(vaultDir, PIN_FILE_NAME)
    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    private val _pinConfigured = MutableStateFlow(false)

    val items = _items.asStateFlow()
    val pinConfigured = _pinConfigured.asStateFlow()

    init {
        synchronized(lock) {
            ensureVaultDir()
            _pinConfigured.value = readPinRecord() != null
            _items.value = loadAndPruneItemsLocked()
        }
    }

    fun refresh() {
        synchronized(lock) {
            ensureVaultDir()
            _pinConfigured.value = readPinRecord() != null
            _items.value = loadAndPruneItemsLocked()
        }
    }

    fun isPinConfigured(): Boolean = synchronized(lock) { readPinRecord() != null }

    fun setPin(pin: String) {
        require(VaultPinCodec.isValidPinFormat(pin)) { "PIN must be 4 to 6 digits" }
        synchronized(lock) {
            ensureVaultDir()
            val salt = VaultPinCodec.createSalt()
            val hash = VaultPinCodec.hashPin(pin, salt)
            writePinRecord(
                PinRecord(
                    salt = VaultPinCodec.encodeSalt(salt),
                    hash = hash,
                    failedAttempts = 0,
                    lockedUntilMs = 0L,
                ),
            )
            _pinConfigured.value = true
        }
    }

    fun verifyPin(pin: String): PinVerifyResult = synchronized(lock) {
        val record = readPinRecord() ?: return PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS)
        val now = clockMs()
        if (record.lockedUntilMs > now) {
            val remainingSec = ((record.lockedUntilMs - now) + 999L) / 1_000L
            return PinVerifyResult.LockedOut(remainingSec.coerceAtLeast(1L))
        }
        val ok = VaultPinCodec.verifyPin(pin, record.salt, record.hash)
        if (ok) {
            if (record.failedAttempts > 0 || record.lockedUntilMs > 0L) {
                writePinRecord(record.copy(failedAttempts = 0, lockedUntilMs = 0L))
            }
            return PinVerifyResult.Success
        }
        val nextFailures = record.failedAttempts + 1
        return if (nextFailures >= MAX_FAILED_ATTEMPTS) {
            val lockedUntil = now + LOCKOUT_DURATION_MS
            writePinRecord(record.copy(failedAttempts = 0, lockedUntilMs = lockedUntil))
            PinVerifyResult.LockedOut(LOCKOUT_DURATION_MS / 1_000L)
        } else {
            writePinRecord(record.copy(failedAttempts = nextFailures, lockedUntilMs = 0L))
            PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS - nextFailures)
        }
    }

    fun importFile(
        source: File,
        title: String,
        kind: DownloadKind,
        formatLabel: String,
        mimeType: String,
        sourceUrl: String? = null,
    ): VaultItem {
        require(source.isFile && source.length() > 0L) { "Vault import source is empty" }
        val ext = source.extension.lowercase().filter(Char::isLetterOrDigit)
            .ifBlank { if (kind == DownloadKind.AUDIO) "m4a" else "mp4" }
        val id = UUID.randomUUID().toString()
        val storedFileName = "vault-$id.$ext"

        return synchronized(lock) {
            ensureVaultDir()
            val destination = File(vaultDir, storedFileName)
            source.copyTo(destination, overwrite = true)
            require(destination.isFile && destination.length() > 0L) { "Vault file write failed" }

            val item = VaultItem(
                id = id,
                title = title.trim().ifBlank { "Private media" },
                fileName = storedFileName,
                mimeType = mimeType,
                kind = kind,
                formatLabel = formatLabel,
                sizeBytes = destination.length(),
                createdAt = clockMs(),
                sourceUrl = sourceUrl?.trim()?.takeIf(String::isNotBlank),
            )
            val updated = listOf(item) + loadAndPruneItemsLocked().filterNot { it.id == id }
            saveItemsLocked(updated)
            _items.value = updated
            item
        }
    }

    fun fileFor(item: VaultItem): File = File(vaultDir, item.fileName)

    fun itemById(id: String): VaultItem? = _items.value.firstOrNull { it.id == id }

    fun deleteItem(itemId: String): Boolean = synchronized(lock) {
        val current = loadAndPruneItemsLocked()
        val target = current.firstOrNull { it.id == itemId } ?: return false
        File(vaultDir, target.fileName).delete()
        val remaining = current.filterNot { it.id == itemId }
        saveItemsLocked(remaining)
        _items.value = remaining
        true
    }

    fun exportToGallery(context: Context, itemId: String, folderName: String): SavedMedia? {
        val item = synchronized(lock) { loadAndPruneItemsLocked().firstOrNull { it.id == itemId } }
            ?: return null
        val file = fileFor(item)
        if (!file.isFile || file.length() <= 0L) return null
        val ext = file.extension.ifBlank { if (item.kind == DownloadKind.AUDIO) "m4a" else "mp4" }
        val safeTitle = item.title.replace(Regex("""[\\/:*?"<>|\p{Cc}]"""), " ").trim().take(120).ifBlank { "media" }
        val staged = File(context.cacheDir, "$safeTitle.$ext")
        return try {
            file.copyTo(staged, overwrite = true)
            MediaStoreWriter.save(
                context = context,
                source = staged,
                audioOnly = item.kind == DownloadKind.AUDIO,
                folderName = folderName,
            )
        } finally {
            staged.delete()
        }
    }

    private fun ensureVaultDir() {
        if (!vaultDir.exists()) vaultDir.mkdirs()
        val nomedia = File(vaultDir, ".nomedia")
        if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
    }

    private fun loadAndPruneItemsLocked(): List<VaultItem> {
        if (!indexFile.isFile) return emptyList()
        val decoded = VaultIndexCodec.decode(runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull())
        val valid = decoded.filter { File(vaultDir, it.fileName).isFile }
            .sortedByDescending(VaultItem::createdAt)
        if (valid.size != decoded.size) saveItemsLocked(valid)
        return valid
    }

    private fun saveItemsLocked(items: List<VaultItem>) {
        val tmp = File(vaultDir, "$INDEX_FILE_NAME.tmp")
        tmp.writeText(VaultIndexCodec.encode(items), Charsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }

    private data class PinRecord(
        val salt: String,
        val hash: String,
        val failedAttempts: Int,
        val lockedUntilMs: Long,
    )

    private fun readPinRecord(): PinRecord? {
        if (!pinFile.isFile) return null
        return runCatching {
            val obj = JSONObject(pinFile.readText(Charsets.UTF_8))
            val salt = obj.optString("salt").takeIf(String::isNotBlank) ?: return null
            val hash = obj.optString("hash").takeIf(String::isNotBlank) ?: return null
            PinRecord(
                salt = salt,
                hash = hash,
                failedAttempts = obj.optInt("failedAttempts", 0).coerceAtLeast(0),
                lockedUntilMs = obj.optLong("lockedUntilMs", 0L).coerceAtLeast(0L),
            )
        }.getOrNull()
    }

    private fun writePinRecord(record: PinRecord) {
        val json = JSONObject()
            .put("salt", record.salt)
            .put("hash", record.hash)
            .put("failedAttempts", record.failedAttempts)
            .put("lockedUntilMs", record.lockedUntilMs)
            .toString()
        val tmp = File(vaultDir, "$PIN_FILE_NAME.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(pinFile)) {
            tmp.copyTo(pinFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val VAULT_DIR_NAME = "private_vault"
        private const val INDEX_FILE_NAME = "vault_index.json"
        private const val PIN_FILE_NAME = ".vault_lock.json"
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCKOUT_DURATION_MS = 30_000L
    }
}
