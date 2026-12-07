package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface OutboxPersistence {
    fun loadJson(uid: String): String?
    fun saveJson(uid: String, json: String)
    fun deleteUserOutbox(uid: String)
}

class InMemoryOutboxPersistence : OutboxPersistence {
    private val map = mutableMapOf<String, String>()

    @Synchronized
    override fun loadJson(uid: String): String? = map[uid]

    @Synchronized
    override fun saveJson(uid: String, json: String) {
        if (uid.isNotBlank()) map[uid] = json
    }

    @Synchronized
    override fun deleteUserOutbox(uid: String) {
        map.remove(uid)
    }
}

class AndroidKeyStoreOutboxPersistence(
    context: Context,
) : OutboxPersistence {

    private val appContext = context.applicationContext

    override fun loadJson(uid: String): String? {
        if (uid.isBlank()) return null
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        val encoded = prefs.getString(KEY_OUTBOX_BLOB, null) ?: return null
        return decryptBlob(uid, encoded)
    }

    override fun saveJson(uid: String, json: String) {
        if (uid.isBlank()) return
        val encrypted = encryptBlob(uid, json) ?: return
        val prefs = appContext.getSharedPreferences(prefNameFor(uid), Context.MODE_PRIVATE)
        prefs.edit { putString(KEY_OUTBOX_BLOB, encrypted) }
    }

    override fun deleteUserOutbox(uid: String) {
        deleteUserOutboxCompletely(appContext, uid)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_LENGTH = 12
        private const val PREF_PREFIX = "calc_offline_outbox_v1_"
        private const val KEY_OUTBOX_BLOB = "outbox_blob"

        fun deleteUserOutboxCompletely(context: Context, uid: String) {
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

        private fun keyAliasFor(uid: String): String = "calc_outbox_aes_${uidDigest(uid)}"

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

data class OutboxMediaMetadata(
    val localMediaPath: String? = null,
    val localThumbnailPath: String? = null,
    val localAudioPath: String? = null,
    val safeFileName: String = "",
    val mimeType: String = "",
    val fileSize: Long = 0L,
    val durationMs: Long = 0L,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val waveformBars: List<Float> = emptyList(),
)

data class QueuedOutgoingMessage(
    val messageId: String,
    val conversationId: String,
    val participants: List<String>,
    val messageType: MessageType,
    val text: String,
    val createdAtMillis: Long,
    val status: MessageStatus,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val replyTo: ReplyMetadata? = null,
    val mediaMetadata: OutboxMediaMetadata? = null,
    val uploadedArtifacts: MessengerRepository.UploadedEncryptedMediaArtifacts? = null,
)

/**
 * Durable encrypted offline message outbox preserving queued messages across app restarts,
 * preventing duplicates via messageId idempotency, and maintaining chronological ordering.
 */
class OfflineMessageOutbox(
    private val localUid: String,
    private val persistence: OutboxPersistence,
) {
    private val lock = Any()
    private val entriesById = linkedMapOf<String, QueuedOutgoingMessage>()
    private var loaded = false

    fun getQueuedForConversation(conversationId: String): List<QueuedOutgoingMessage> = synchronized(lock) {
        ensureLoadedLocked()
        entriesById.values
            .filter { it.conversationId == conversationId }
            .sortedWith(
                compareBy<QueuedOutgoingMessage> { it.createdAtMillis }
                    .thenByDescending { it.messageId },
            )
    }

    fun getAllQueued(): List<QueuedOutgoingMessage> = synchronized(lock) {
        ensureLoadedLocked()
        entriesById.values
            .sortedWith(
                compareBy<QueuedOutgoingMessage> { it.createdAtMillis }
                    .thenByDescending { it.messageId },
            )
    }

    fun enqueueOrUpdate(entry: QueuedOutgoingMessage) = synchronized(lock) {
        ensureLoadedLocked()
        if (entry.messageId.isBlank()) return@synchronized
        entriesById[entry.messageId] = entry
        persistLocked()
    }

    fun markFailed(messageId: String, errorMessage: String?, incrementRetry: Boolean = true) = synchronized(lock) {
        ensureLoadedLocked()
        val existing = entriesById[messageId] ?: return@synchronized
        entriesById[messageId] = existing.copy(
            status = MessageStatus.FAILED,
            errorMessage = errorMessage,
            retryCount = if (incrementRetry) existing.retryCount + 1 else existing.retryCount,
        )
        persistLocked()
    }

    fun markPendingForRetry(messageId: String) = synchronized(lock) {
        ensureLoadedLocked()
        val existing = entriesById[messageId] ?: return@synchronized
        entriesById[messageId] = existing.copy(
            status = MessageStatus.PENDING,
            errorMessage = null,
        )
        persistLocked()
    }

    fun updateUploadedArtifacts(
        messageId: String,
        artifacts: MessengerRepository.UploadedEncryptedMediaArtifacts,
    ) = synchronized(lock) {
        ensureLoadedLocked()
        val existing = entriesById[messageId] ?: return@synchronized
        entriesById[messageId] = existing.copy(uploadedArtifacts = artifacts)
        persistLocked()
    }

    fun removeConfirmed(messageId: String) = synchronized(lock) {
        ensureLoadedLocked()
        if (entriesById.remove(messageId) != null) {
            persistLocked()
        }
    }

    fun removeConfirmedBatch(messageIds: Collection<String>) = synchronized(lock) {
        ensureLoadedLocked()
        var dirty = false
        for (id in messageIds) {
            if (entriesById.remove(id) != null) {
                dirty = true
            }
        }
        if (dirty) persistLocked()
    }

    fun clearAll() = synchronized(lock) {
        entriesById.clear()
        loaded = true
        persistence.deleteUserOutbox(localUid)
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        val raw = persistence.loadJson(localUid)
        if (!raw.isNullOrBlank()) {
            decodeJson(raw).forEach { entry ->
                entriesById[entry.messageId] = entry
            }
        }
        loaded = true
    }

    private fun persistLocked() {
        if (entriesById.isEmpty()) {
            persistence.deleteUserOutbox(localUid)
        } else {
            persistence.saveJson(localUid, encodeJson(entriesById.values.toList()))
        }
    }

    private fun encodeJson(items: List<QueuedOutgoingMessage>): String {
        val arr = JsonArray()
        items.forEach { item ->
            arr.add(
                JsonObject().apply {
                    addProperty("messageId", item.messageId)
                    addProperty("conversationId", item.conversationId)
                    add(
                        "participants",
                        JsonArray().apply { item.participants.forEach { add(it) } },
                    )
                    addProperty("messageType", item.messageType.wireValue)
                    addProperty("text", item.text)
                    addProperty("createdAtMillis", item.createdAtMillis)
                    addProperty("status", item.status.wireValue)
                    item.errorMessage?.let { addProperty("errorMessage", it) }
                    addProperty("retryCount", item.retryCount)
                    item.replyTo?.let { reply ->
                        add(
                            "replyTo",
                            JsonObject().apply {
                                addProperty("replyToMessageId", reply.replyToMessageId)
                                addProperty("replyToSenderId", reply.replyToSenderId)
                                addProperty("replyToMessageType", reply.replyToMessageType)
                                addProperty("replyToPreview", reply.replyToPreview)
                            },
                        )
                    }
                    item.mediaMetadata?.let { mm ->
                        add(
                            "mediaMetadata",
                            JsonObject().apply {
                                mm.localMediaPath?.let { addProperty("localMediaPath", it) }
                                mm.localThumbnailPath?.let { addProperty("localThumbnailPath", it) }
                                mm.localAudioPath?.let { addProperty("localAudioPath", it) }
                                addProperty("safeFileName", mm.safeFileName)
                                addProperty("mimeType", mm.mimeType)
                                addProperty("fileSize", mm.fileSize)
                                addProperty("durationMs", mm.durationMs)
                                addProperty("widthPx", mm.widthPx)
                                addProperty("heightPx", mm.heightPx)
                                add(
                                    "waveformBars",
                                    JsonArray().apply { mm.waveformBars.forEach { add(it) } },
                                )
                            },
                        )
                    }
                    item.uploadedArtifacts?.let { art ->
                        add(
                            "uploadedArtifacts",
                            JsonObject().apply {
                                addProperty("mediaUrl", art.mediaUrl)
                                addProperty("mediaKeyBase64", art.mediaKeyBase64)
                                addProperty("mediaSha256Base64", art.mediaSha256Base64)
                                addProperty("encryptedMediaSizeBytes", art.encryptedMediaSizeBytes)
                                art.thumbnailUrl?.let { addProperty("thumbnailUrl", it) }
                                art.thumbKeyBase64?.let { addProperty("thumbKeyBase64", it) }
                                art.thumbSha256Base64?.let { addProperty("thumbSha256Base64", it) }
                            },
                        )
                    }
                },
            )
        }
        return JsonObject().apply { add("entries", arr) }.toString()
    }

    private fun decodeJson(raw: String): List<QueuedOutgoingMessage> {
        return runCatching {
            val root = JsonParser.parseString(raw).asJsonObject
            val arr = root.getAsJsonArray("entries") ?: return emptyList()
            arr.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val obj = el.asJsonObject
                val messageId = obj.optString("messageId")
                val conversationId = obj.optString("conversationId")
                if (messageId.isBlank() || conversationId.isBlank()) return@mapNotNull null
                val participants = obj.getAsJsonArray("participants")
                    ?.mapNotNull { p -> runCatching { p.asString }.getOrNull() }
                    ?: emptyList()
                val replyObj = obj.get("replyTo")?.takeIf { it.isJsonObject }?.asJsonObject
                val replyTo = replyObj?.let {
                    ReplyMetadata(
                        replyToMessageId = it.optString("replyToMessageId"),
                        replyToSenderId = it.optString("replyToSenderId"),
                        replyToMessageType = it.optString("replyToMessageType"),
                        replyToPreview = it.optString("replyToPreview"),
                    )
                }
                val mmObj = obj.get("mediaMetadata")?.takeIf { it.isJsonObject }?.asJsonObject
                val mediaMeta = mmObj?.let {
                    val bars = it.getAsJsonArray("waveformBars")
                        ?.mapNotNull { b -> runCatching { b.asFloat }.getOrNull() }
                        ?: emptyList()
                    OutboxMediaMetadata(
                        localMediaPath = it.optStringOrNull("localMediaPath"),
                        localThumbnailPath = it.optStringOrNull("localThumbnailPath"),
                        localAudioPath = it.optStringOrNull("localAudioPath"),
                        safeFileName = it.optString("safeFileName"),
                        mimeType = it.optString("mimeType"),
                        fileSize = it.optLong("fileSize"),
                        durationMs = it.optLong("durationMs"),
                        widthPx = it.optInt("widthPx"),
                        heightPx = it.optInt("heightPx"),
                        waveformBars = bars,
                    )
                }
                val artObj = obj.get("uploadedArtifacts")?.takeIf { it.isJsonObject }?.asJsonObject
                val artifacts = artObj?.let {
                    MessengerRepository.UploadedEncryptedMediaArtifacts(
                        mediaUrl = it.optString("mediaUrl"),
                        mediaKeyBase64 = it.optString("mediaKeyBase64"),
                        mediaSha256Base64 = it.optString("mediaSha256Base64"),
                        encryptedMediaSizeBytes = it.optLong("encryptedMediaSizeBytes"),
                        thumbnailUrl = it.optStringOrNull("thumbnailUrl"),
                        thumbKeyBase64 = it.optStringOrNull("thumbKeyBase64"),
                        thumbSha256Base64 = it.optStringOrNull("thumbSha256Base64"),
                    )
                }
                QueuedOutgoingMessage(
                    messageId = messageId,
                    conversationId = conversationId,
                    participants = participants,
                    messageType = MessageType.fromWireValue(obj.optString("messageType")),
                    text = obj.optString("text"),
                    createdAtMillis = obj.optLong("createdAtMillis"),
                    status = MessageStatus.fromWireValue(obj.optString("status")).let {
                        if (it == MessageStatus.FAILED) MessageStatus.FAILED else MessageStatus.PENDING
                    },
                    errorMessage = obj.optStringOrNull("errorMessage"),
                    retryCount = obj.optInt("retryCount"),
                    replyTo = replyTo,
                    mediaMetadata = mediaMeta,
                    uploadedArtifacts = artifacts,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun JsonObject.optString(key: String, default: String = ""): String {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asString }.getOrDefault(default)
    }

    private fun JsonObject.optStringOrNull(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.optLong(key: String, default: Long = 0L): Long {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asLong }.getOrDefault(default)
    }

    private fun JsonObject.optInt(key: String, default: Int = 0): Int {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asInt }.getOrDefault(default)
    }
}
