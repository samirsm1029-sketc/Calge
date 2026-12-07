package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AppLockVaultConfig(
    val appLockEnabled: Boolean = false,
    val pinHash: PinHashRecord? = null,
    val biometricEnabled: Boolean = false,
    val inactivityTimeoutSeconds: Long = AppLockTimeoutOption.ONE_MINUTE.seconds,
    val screenshotProtectionEnabled: Boolean = true,
    val failedAttemptCount: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val deviceSessionId: String = "",
)

object AppLockVaultStorage {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_LENGTH = 12
    private const val PREF_PREFIX = "calc_vault_enc_v1_"
    private const val KEY_PAYLOAD = "vault_blob"

    fun loadVault(context: Context, uid: String): AppLockVaultConfig {
        if (uid.isBlank()) return AppLockVaultConfig()
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        val encodedBlob = prefs.getString(KEY_PAYLOAD, null)
        val decrypted = encodedBlob?.let { decryptBlob(uid, it) }
        val parsed = decrypted?.let(::decodeJson) ?: AppLockVaultConfig()
        if (parsed.deviceSessionId.isBlank()) {
            val withSession = parsed.copy(deviceSessionId = generateDeviceSessionId())
            saveVault(appContext, uid, withSession)
            return withSession
        }
        return parsed
    }

    fun saveVault(context: Context, uid: String, config: AppLockVaultConfig) {
        if (uid.isBlank()) return
        val appContext = context.applicationContext
        val normalized = if (config.deviceSessionId.isBlank()) {
            config.copy(deviceSessionId = generateDeviceSessionId())
        } else {
            config
        }
        val json = encodeJson(normalized)
        val encrypted = encryptBlob(uid, json) ?: return
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        prefs.edit { putString(KEY_PAYLOAD, encrypted) }
    }

    fun getOrCreateDeviceSessionId(context: Context, uid: String): String {
        return loadVault(context, uid).deviceSessionId
    }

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

    private fun generateDeviceSessionId(): String {
        return "sess_${UUID.randomUUID().toString().replace("-", "").take(24)}"
    }

    private fun uidDigest(uid: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(uid.toByteArray(StandardCharsets.UTF_8))
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun prefNameFor(uid: String): String = "$PREF_PREFIX${uidDigest(uid)}"

    private fun keyAliasFor(uid: String): String = "calc_vault_aes_${uidDigest(uid)}"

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

    private fun encodeJson(config: AppLockVaultConfig): String {
        return JSONObject().apply {
            put("appLockEnabled", config.appLockEnabled)
            put("biometricEnabled", config.biometricEnabled)
            put("inactivityTimeoutSeconds", config.inactivityTimeoutSeconds)
            put("screenshotProtectionEnabled", config.screenshotProtectionEnabled)
            put("failedAttemptCount", config.failedAttemptCount)
            put("lockoutUntilEpochMs", config.lockoutUntilEpochMs)
            put("deviceSessionId", config.deviceSessionId)
            config.pinHash?.let { pin ->
                put("pinSalt", pin.saltBase64)
                put("pinHash", pin.hashBase64)
                put("pinIter", pin.iterations)
            }
        }.toString()
    }

    private fun decodeJson(raw: String): AppLockVaultConfig? {
        return runCatching {
            val obj = JSONObject(raw)
            val salt = obj.optString("pinSalt", "")
            val hash = obj.optString("pinHash", "")
            val iter = obj.optInt("pinIter", 0)
            val pinRecord = if (salt.isNotBlank() && hash.isNotBlank() && iter >= 10_000) {
                PinHashRecord(saltBase64 = salt, hashBase64 = hash, iterations = iter)
            } else {
                null
            }
            AppLockVaultConfig(
                appLockEnabled = obj.optBoolean("appLockEnabled", false) && pinRecord != null,
                pinHash = pinRecord,
                biometricEnabled = obj.optBoolean("biometricEnabled", false),
                inactivityTimeoutSeconds = obj.optLong(
                    "inactivityTimeoutSeconds",
                    AppLockTimeoutOption.ONE_MINUTE.seconds,
                ),
                screenshotProtectionEnabled = obj.optBoolean("screenshotProtectionEnabled", true),
                failedAttemptCount = obj.optInt("failedAttemptCount", 0).coerceAtLeast(0),
                lockoutUntilEpochMs = obj.optLong("lockoutUntilEpochMs", 0L).coerceAtLeast(0L),
                deviceSessionId = obj.optString("deviceSessionId", ""),
            )
        }.getOrNull()
    }
}
