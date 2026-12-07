package com.example.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.google.gson.Gson
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LocalBackupKeyVaultState(
    val masterKeyBase64: String = "",
    val wrappedMasterKeyBase64: String = "",
    val kdfSaltBase64: String = "",
    val kdfIterations: Int = BackupConstants.KDF_ITERATIONS,
    val autoBackupEnabled: Boolean = false,
    val lastLocalBackupSuccessAtMillis: Long = 0L,
    val lastLocalAttemptAtMillis: Long = 0L,
) {
    fun toMasterKeyMaterial(): MasterKeyMaterial? {
        if (masterKeyBase64.isBlank() || wrappedMasterKeyBase64.isBlank() || kdfSaltBase64.isBlank()) {
            return null
        }
        return MasterKeyMaterial(
            masterKeyBase64 = masterKeyBase64,
            wrappedMasterKeyBase64 = wrappedMasterKeyBase64,
            kdfSaltBase64 = kdfSaltBase64,
            kdfIterations = kdfIterations,
        )
    }
}

interface BackupVaultPersistence {
    fun loadKeyVault(uid: String): LocalBackupKeyVaultState
    fun saveKeyVault(uid: String, state: LocalBackupKeyVaultState)
    fun loadRestoreCheckpoint(uid: String): RestoreCheckpoint?
    fun saveRestoreCheckpoint(uid: String, checkpoint: RestoreCheckpoint?)
    fun loadRestoredArchive(uid: String): BackupArchivePayload?
    fun saveRestoredArchive(uid: String, archive: BackupArchivePayload?)
    fun deleteUserBackupState(uid: String)
}

class InMemoryBackupPersistence : BackupVaultPersistence {
    private val keyVaults = mutableMapOf<String, LocalBackupKeyVaultState>()
    private val checkpoints = mutableMapOf<String, RestoreCheckpoint>()
    private val restoredArchives = mutableMapOf<String, BackupArchivePayload>()

    @Synchronized
    override fun loadKeyVault(uid: String): LocalBackupKeyVaultState =
        keyVaults[uid] ?: LocalBackupKeyVaultState()

    @Synchronized
    override fun saveKeyVault(uid: String, state: LocalBackupKeyVaultState) {
        if (uid.isNotBlank()) keyVaults[uid] = state
    }

    @Synchronized
    override fun loadRestoreCheckpoint(uid: String): RestoreCheckpoint? = checkpoints[uid]

    @Synchronized
    override fun saveRestoreCheckpoint(uid: String, checkpoint: RestoreCheckpoint?) {
        if (uid.isBlank()) return
        if (checkpoint == null) checkpoints.remove(uid) else checkpoints[uid] = checkpoint
    }

    @Synchronized
    override fun loadRestoredArchive(uid: String): BackupArchivePayload? = restoredArchives[uid]

    @Synchronized
    override fun saveRestoredArchive(uid: String, archive: BackupArchivePayload?) {
        if (uid.isBlank()) return
        if (archive == null) restoredArchives.remove(uid) else restoredArchives[uid] = archive
    }

    @Synchronized
    override fun deleteUserBackupState(uid: String) {
        keyVaults.remove(uid)
        checkpoints.remove(uid)
        restoredArchives.remove(uid)
    }
}

/**
 * Stores local backup master key material (for unattended automatic backups), restore
 * checkpoints, and restored message archives encrypted under AndroidKeyStore AES-256-GCM.
 */
class AndroidKeyStoreBackupPersistence(
    context: Context,
) : BackupVaultPersistence {

    private val appContext = context.applicationContext
    private val gson = Gson()

    override fun loadKeyVault(uid: String): LocalBackupKeyVaultState {
        if (uid.isBlank()) return LocalBackupKeyVaultState()
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        val blob = prefs.getString(KEY_VAULT_BLOB, null) ?: return LocalBackupKeyVaultState()
        val json = decryptString(uid, blob) ?: return LocalBackupKeyVaultState()
        return runCatching { gson.fromJson(json, LocalBackupKeyVaultState::class.java) }
            .getOrNull() ?: LocalBackupKeyVaultState()
    }

    override fun saveKeyVault(uid: String, state: LocalBackupKeyVaultState) {
        if (uid.isBlank()) return
        val encrypted = encryptString(uid, gson.toJson(state)) ?: return
        appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
            .edit { putString(KEY_VAULT_BLOB, encrypted) }
    }

    override fun loadRestoreCheckpoint(uid: String): RestoreCheckpoint? {
        if (uid.isBlank()) return null
        val file = checkpointFileFor(appContext, uid)
        if (!file.exists()) return null
        val plain = decryptFile(uid, file) ?: return null
        return runCatching { gson.fromJson(plain, RestoreCheckpoint::class.java) }.getOrNull()
    }

    override fun saveRestoreCheckpoint(uid: String, checkpoint: RestoreCheckpoint?) {
        if (uid.isBlank()) return
        val file = checkpointFileFor(appContext, uid)
        if (checkpoint == null) {
            runCatching { file.delete() }
            return
        }
        encryptToFile(uid, file, gson.toJson(checkpoint))
    }

    override fun loadRestoredArchive(uid: String): BackupArchivePayload? {
        if (uid.isBlank()) return null
        val file = archiveFileFor(appContext, uid)
        if (!file.exists()) return null
        val plain = decryptFile(uid, file) ?: return null
        return runCatching { gson.fromJson(plain, BackupArchivePayload::class.java) }.getOrNull()
    }

    override fun saveRestoredArchive(uid: String, archive: BackupArchivePayload?) {
        if (uid.isBlank()) return
        val file = archiveFileFor(appContext, uid)
        if (archive == null) {
            runCatching { file.delete() }
            return
        }
        encryptToFile(uid, file, gson.toJson(archive))
    }

    override fun deleteUserBackupState(uid: String) {
        deleteUserBackupStateCompletely(appContext, uid)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_LENGTH = 12
        private const val PREF_PREFIX = "calc_backup_vault_v1_"
        private const val KEY_VAULT_BLOB = "backup_key_vault"
        private const val BACKUP_DIR = "secure_backup_state"

        fun deleteUserBackupStateCompletely(context: Context, uid: String) {
            if (uid.isBlank()) return
            val appContext = context.applicationContext
            appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
                .edit(commit = true) { clear() }
            runCatching { checkpointFileFor(appContext, uid).delete() }
            runCatching { archiveFileFor(appContext, uid).delete() }
            runCatching {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val alias = keyAliasFor(uid)
                if (keyStore.containsAlias(alias)) {
                    keyStore.deleteEntry(alias)
                }
            }
        }

        private fun uidDigest(uid: String): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(uid.toByteArray(StandardCharsets.UTF_8))
            return bytes.take(12).joinToString("") { "%02x".format(it) }
        }

        private fun prefNameFor(uid: String): String = "$PREF_PREFIX${uidDigest(uid)}"
        private fun keyAliasFor(uid: String): String = "calc_backup_aes_${uidDigest(uid)}"

        private fun checkpointFileFor(context: Context, uid: String): File {
            val dir = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }
            return File(dir, "ckpt_${uidDigest(uid)}.enc")
        }

        private fun archiveFileFor(context: Context, uid: String): File {
            val dir = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }
            return File(dir, "restored_${uidDigest(uid)}.enc")
        }

        private fun getOrCreateKey(uid: String): SecretKey? {
            return runCatching {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val alias = keyAliasFor(uid)
                val existing = keyStore.getKey(alias, null) as? SecretKey
                if (existing != null) return@runCatching existing

                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }.getOrNull()
        }

        private fun encryptBytes(uid: String, plain: ByteArray): ByteArray? {
            return runCatching {
                val key = getOrCreateKey(uid) ?: return null
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val ciphertext = cipher.doFinal(plain)
                ByteArray(iv.size + ciphertext.size).also { combined ->
                    System.arraycopy(iv, 0, combined, 0, iv.size)
                    System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
                }
            }.getOrNull()
        }

        private fun decryptBytes(uid: String, combined: ByteArray): ByteArray? {
            return runCatching {
                val key = getOrCreateKey(uid) ?: return null
                if (combined.size <= GCM_IV_LENGTH) return null
                val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
                val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(ciphertext)
            }.getOrNull()
        }

        private fun encryptString(uid: String, plaintext: String): String? {
            val bytes = encryptBytes(uid, plaintext.toByteArray(StandardCharsets.UTF_8)) ?: return null
            return Base64.encodeToString(bytes, Base64.NO_WRAP)
        }

        private fun decryptString(uid: String, encoded: String): String? {
            val raw = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return null
            val plain = decryptBytes(uid, raw) ?: return null
            return String(plain, StandardCharsets.UTF_8)
        }

        private fun encryptToFile(uid: String, target: File, plaintext: String) {
            val bytes = encryptBytes(uid, plaintext.toByteArray(StandardCharsets.UTF_8)) ?: return
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            runCatching {
                tmp.writeBytes(bytes)
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        }

        private fun decryptFile(uid: String, source: File): String? {
            val bytes = runCatching { source.readBytes() }.getOrNull() ?: return null
            val plain = decryptBytes(uid, bytes) ?: return null
            return String(plain, StandardCharsets.UTF_8)
        }
    }
}
