package com.example.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface E2eeVaultPersistence {
    fun loadJson(uid: String): String?
    fun saveJson(uid: String, json: String)
    fun deleteUserVault(uid: String)
}

class InMemoryE2eePersistence : E2eeVaultPersistence {
    private val map = mutableMapOf<String, String>()

    @Synchronized
    override fun loadJson(uid: String): String? = map[uid]

    @Synchronized
    override fun saveJson(uid: String, json: String) {
        if (uid.isNotBlank()) {
            map[uid] = json
        }
    }

    @Synchronized
    override fun deleteUserVault(uid: String) {
        map.remove(uid)
    }
}

/**
 * Hardware/AndroidKeyStore-backed local vault storing private X25519/Ed25519 keys,
 * Double Ratchet chain keys, trusted peer key pins, and decrypted local message cache.
 * Private keys never leave the device and are never serialized to Firestore or Storage.
 */
class AndroidKeyStoreE2eePersistence(
    context: Context,
) : E2eeVaultPersistence {

    private val appContext = context.applicationContext

    override fun loadJson(uid: String): String? {
        if (uid.isBlank()) return null
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        val encoded = prefs.getString(KEY_VAULT_BLOB, null) ?: return null
        return decryptBlob(uid, encoded)
    }

    override fun saveJson(uid: String, json: String) {
        if (uid.isBlank()) return
        val encrypted = encryptBlob(uid, json) ?: return
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        prefs.edit { putString(KEY_VAULT_BLOB, encrypted) }
    }

    override fun deleteUserVault(uid: String) {
        deleteUserVaultCompletely(appContext, uid)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_LENGTH = 12
        private const val PREF_PREFIX = "calc_e2ee_vault_v1_"
        private const val KEY_VAULT_BLOB = "e2ee_blob"

        fun deleteUserVaultCompletely(context: Context, uid: String) {
            if (uid.isBlank()) return
            val appContext = context.applicationContext
            appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
                .edit(commit = true) { clear() }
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

        private fun keyAliasFor(uid: String): String = "calc_e2ee_aes_${uidDigest(uid)}"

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

        private fun encryptBlob(uid: String, plaintext: String): String? {
            return runCatching {
                val key = getOrCreateKey(uid) ?: return null
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
                val combined = ByteArray(iv.size + ciphertext.size)
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
                Base64.encodeToString(combined, Base64.NO_WRAP)
            }.getOrNull()
        }

        private fun decryptBlob(uid: String, encoded: String): String? {
            return runCatching {
                val key = getOrCreateKey(uid) ?: return null
                val combined = Base64.decode(encoded, Base64.NO_WRAP)
                if (combined.size <= GCM_IV_LENGTH) return null
                val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
                val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            }.getOrNull()
        }
    }
}
