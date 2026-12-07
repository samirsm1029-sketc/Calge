package com.example.backup

import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Base64
import com.google.crypto.tink.subtle.Hkdf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class EncryptedBackupBundle(
    val backupId: String,
    val schemaVersion: Int,
    val wrappedMasterKeyBase64: String,
    val kdfSaltBase64: String,
    val kdfIterations: Int,
    val archiveSha256Base64: String,
    val plaintextJsonBytes: Long,
    val totalEncryptedBytes: Long,
    val chunks: List<EncryptedBackupChunkPayload>,
)

data class EncryptedBackupChunkPayload(
    val chunkId: String,
    val chunkIndex: Int,
    val totalChunks: Int,
    val ciphertextBase64: String,
    val chunkSha256Base64: String,
    val cipherByteLength: Int,
)

data class MasterKeyMaterial(
    val masterKeyBase64: String,
    val wrappedMasterKeyBase64: String,
    val kdfSaltBase64: String,
    val kdfIterations: Int,
)

/**
 * Zero-knowledge client-side backup cryptography built on Tink AesGcmJce + HKDF-SHA256
 * and PBKDF2WithHmacSHA256.
 *
 * - Backup payload JSON (messages, decrypted E2EE text/captions, media URL references & media keys,
 *   reply previews, profile/privacy preferences) is GZIP-compressed, split into bounded slices,
 *   and authenticated-encrypted with AES-256-GCM before upload.
 * - A random 256-bit Backup Master Key (BMK) is wrapped using a passphrase-derived Key Encryption Key (KEK).
 * - Plaintext passphrases and unwrapped BMKs are NEVER uploaded to Firestore.
 */
object BackupCryptoEngine {
    private val secureRandom = SecureRandom()
    private val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun generateRecoveryPassphrase(): String {
        val groups = (0 until 6).map {
            buildString {
                repeat(4) {
                    append(RECOVERY_ALPHABET[secureRandom.nextInt(RECOVERY_ALPHABET.length)])
                }
            }
        }
        return groups.joinToString("-")
    }

    fun validatePassphrase(passphrase: String): String? {
        val trimmed = passphrase.trim()
        if (trimmed.length < BackupConstants.MIN_PASSPHRASE_LENGTH) {
            return "Recovery passphrase must be at least ${BackupConstants.MIN_PASSPHRASE_LENGTH} characters."
        }
        if (trimmed.length > 128) {
            return "Recovery passphrase cannot exceed 128 characters."
        }
        return null
    }

    fun createOrRewrapMasterKey(
        uid: String,
        passphrase: String,
        existingMasterKeyBase64: String? = null,
        iterations: Int = BackupConstants.KDF_ITERATIONS,
    ): Result<MasterKeyMaterial> {
        return runCatching {
            require(uid.isNotBlank()) { "Authenticated user ID required." }
            val err = validatePassphrase(passphrase)
            require(err == null) { err ?: "Invalid passphrase." }

            val masterKeyBytes = if (!existingMasterKeyBase64.isNullOrBlank()) {
                Base64.decode(existingMasterKeyBase64).also {
                    require(it.size == 32) { "Invalid backup master key length." }
                }
            } else {
                ByteArray(32).also { secureRandom.nextBytes(it) }
            }

            val salt = ByteArray(32).also { secureRandom.nextBytes(it) }
            val kek = deriveKek(
                uid = uid,
                passphrase = passphrase.trim(),
                salt = salt,
                iterations = iterations,
            )
            val aad = buildWrapAad(uid, iterations)
            val wrapped = AesGcmJce(kek).encrypt(masterKeyBytes, aad)

            MasterKeyMaterial(
                masterKeyBase64 = Base64.encode(masterKeyBytes),
                wrappedMasterKeyBase64 = Base64.encode(wrapped),
                kdfSaltBase64 = Base64.encode(salt),
                kdfIterations = iterations,
            )
        }
    }

    fun unwrapMasterKey(
        uid: String,
        passphrase: String,
        wrappedMasterKeyBase64: String,
        kdfSaltBase64: String,
        kdfIterations: Int,
    ): Result<String> {
        return runCatching {
            require(uid.isNotBlank()) { "Authenticated user ID required." }
            require(passphrase.trim().isNotEmpty()) { "Enter your backup recovery passphrase." }
            require(kdfIterations in 100_000..1_000_000) { "Invalid KDF iteration count." }

            val salt = Base64.decode(kdfSaltBase64)
            val wrapped = Base64.decode(wrappedMasterKeyBase64)
            val kek = deriveKek(
                uid = uid,
                passphrase = passphrase.trim(),
                salt = salt,
                iterations = kdfIterations,
            )
            val aad = buildWrapAad(uid, kdfIterations)
            val masterKeyBytes = AesGcmJce(kek).decrypt(wrapped, aad)
            require(masterKeyBytes.size == 32) { "Recovered key size is invalid." }
            Base64.encode(masterKeyBytes)
        }
    }

    fun encryptArchive(
        archive: BackupArchivePayload,
        masterKeyMaterial: MasterKeyMaterial,
        chunkSizeBytes: Int = BackupConstants.MAX_CHUNK_RAW_BYTES,
    ): Result<EncryptedBackupBundle> {
        return runCatching {
            require(archive.ownerUid.isNotBlank()) { "Owner UID required." }
            require(archive.backupId.isNotBlank()) { "Backup ID required." }
            require(chunkSizeBytes in 1024..BackupConstants.MAX_CHUNK_RAW_BYTES) { "Invalid chunk size." }

            val masterKeyBytes = Base64.decode(masterKeyMaterial.masterKeyBase64)
            require(masterKeyBytes.size == 32) { "Invalid master key size." }

            val json = BackupSchemaMigrator.serialize(archive)
            val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
            val compressed = gzipCompress(jsonBytes)
            val archiveSha256 = sha256Base64(compressed)

            val slices = splitBytes(compressed, chunkSizeBytes)
            require(slices.size <= BackupConstants.MAX_ALLOWED_CHUNKS) {
                "Backup exceeds maximum supported chunk count (${BackupConstants.MAX_ALLOWED_CHUNKS})."
            }

            val aead = AesGcmJce(masterKeyBytes)
            val totalChunks = slices.size
            var totalEncrypted = 0L

            val encryptedChunks = slices.mapIndexed { index, slice ->
                val aad = buildChunkAad(
                    uid = archive.ownerUid,
                    backupId = archive.backupId,
                    schemaVersion = archive.schemaVersion,
                    chunkIndex = index,
                    totalChunks = totalChunks,
                )
                val cipherBytes = aead.encrypt(slice, aad)
                totalEncrypted += cipherBytes.size.toLong()
                EncryptedBackupChunkPayload(
                    chunkId = "chunk_${index.toString().padStart(4, '0')}",
                    chunkIndex = index,
                    totalChunks = totalChunks,
                    ciphertextBase64 = Base64.encode(cipherBytes),
                    chunkSha256Base64 = sha256Base64(cipherBytes),
                    cipherByteLength = cipherBytes.size,
                )
            }

            EncryptedBackupBundle(
                backupId = archive.backupId,
                schemaVersion = archive.schemaVersion,
                wrappedMasterKeyBase64 = masterKeyMaterial.wrappedMasterKeyBase64,
                kdfSaltBase64 = masterKeyMaterial.kdfSaltBase64,
                kdfIterations = masterKeyMaterial.kdfIterations,
                archiveSha256Base64 = archiveSha256,
                plaintextJsonBytes = jsonBytes.size.toLong(),
                totalEncryptedBytes = totalEncrypted,
                chunks = encryptedChunks,
            )
        }
    }

    fun decryptArchive(
        uid: String,
        manifest: CloudBackupManifest,
        chunks: List<CloudBackupChunk>,
        masterKeyBase64: String,
    ): Result<BackupArchivePayload> {
        return runCatching {
            require(uid.isNotBlank() && manifest.ownerUid == uid) {
                "Unauthorized backup access: backup owner does not match signed-in account."
            }
            require(manifest.isCompleteAndValid()) {
                "Backup is incomplete or interrupted and cannot be restored."
            }
            require(chunks.size == manifest.expectedChunks) {
                "Backup integrity check failed: expected ${manifest.expectedChunks} chunks, got ${chunks.size}."
            }

            val masterKeyBytes = Base64.decode(masterKeyBase64)
            require(masterKeyBytes.size == 32) { "Invalid backup master key." }
            val aead = AesGcmJce(masterKeyBytes)

            val sortedChunks = chunks.sortedBy { it.chunkIndex }
            val reassembled = ByteArrayOutputStream()
            for (expectedIndex in 0 until manifest.expectedChunks) {
                val chunk = sortedChunks[expectedIndex]
                require(chunk.chunkIndex == expectedIndex) {
                    "Backup integrity check failed: missing chunk $expectedIndex."
                }
                require(chunk.ownerUid == uid && chunk.backupId == manifest.resolvedBackupId) {
                    "Backup chunk ownership or ID mismatch."
                }
                val cipherBytes = Base64.decode(chunk.ciphertextBase64)
                val actualChunkSha = Base64.decode(sha256Base64(cipherBytes))
                val expectedChunkSha = Base64.decode(chunk.chunkSha256Base64)
                require(MessageDigest.isEqual(actualChunkSha, expectedChunkSha)) {
                    "Backup integrity check failed on chunk $expectedIndex."
                }

                val aad = buildChunkAad(
                    uid = uid,
                    backupId = manifest.resolvedBackupId,
                    schemaVersion = manifest.schemaVersion,
                    chunkIndex = expectedIndex,
                    totalChunks = manifest.expectedChunks,
                )
                val plainSlice = aead.decrypt(cipherBytes, aad)
                reassembled.write(plainSlice)
            }

            val compressedBytes = reassembled.toByteArray()
            val actualArchiveSha = Base64.decode(sha256Base64(compressedBytes))
            val expectedArchiveSha = Base64.decode(manifest.archiveSha256Base64)
            require(MessageDigest.isEqual(actualArchiveSha, expectedArchiveSha)) {
                "Backup archive checksum mismatch — data may be corrupted or tampered."
            }

            val rawJson = String(gzipDecompress(compressedBytes), StandardCharsets.UTF_8)
            val migrated = BackupSchemaMigrator.deserializeAndMigrate(rawJson).getOrThrow()
            require(migrated.ownerUid == uid) {
                "Restored archive owner mismatch."
            }
            migrated
        }
    }

    private fun deriveKek(
        uid: String,
        passphrase: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val rawPbkdf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
        return Hkdf.computeHkdf(
            "HmacSha256",
            rawPbkdf,
            salt,
            "CalcBackupKEK_v1|$uid".toByteArray(StandardCharsets.UTF_8),
            32,
        )
    }

    private fun buildWrapAad(uid: String, iterations: Int): ByteArray {
        return "CalcBackupWrap_v1|$uid|$iterations".toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildChunkAad(
        uid: String,
        backupId: String,
        schemaVersion: Int,
        chunkIndex: Int,
        totalChunks: Int,
    ): ByteArray {
        return "CalcBackupChunk_v1|$uid|$backupId|$schemaVersion|$chunkIndex|$totalChunks"
            .toByteArray(StandardCharsets.UTF_8)
    }

    private fun splitBytes(data: ByteArray, sliceSize: Int): List<ByteArray> {
        if (data.isEmpty()) return listOf(ByteArray(0))
        val out = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + sliceSize, data.size)
            out.add(data.copyOfRange(offset, end))
            offset = end
        }
        return out
    }

    private fun gzipCompress(input: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gzip ->
            gzip.write(input)
        }
        return baos.toByteArray()
    }

    private fun gzipDecompress(compressed: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gzip ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = gzip.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }

    fun sha256Base64(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Base64.encode(digest)
    }
}
