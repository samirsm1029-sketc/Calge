package com.example.data

import java.net.URI
import java.util.ArrayDeque

object SecurityValidator {

    const val MAX_MESSAGE_LENGTH = 4000
    const val MAX_PREVIEW_LENGTH = 200
    const val MAX_URL_LENGTH = 2000
    const val MAX_PHOTO_URL_LENGTH = 1000

    private val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")
    private val SAFE_CONVERSATION_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{3,260}$")

    fun sanitizeMessageText(raw: String, maxLength: Int = MAX_MESSAGE_LENGTH): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                val code = ch.code
                val isSafeWhitespace = ch == '\n' || ch == '\t'
                val isControlChar = (code in 0x00..0x1F && !isSafeWhitespace) || code == 0x7F
                if (!isControlChar) {
                    append(ch)
                }
            }
        }
        return cleaned.trim().take(maxLength)
    }

    fun isValidId(id: String?): Boolean = !id.isNullOrBlank() && SAFE_ID_REGEX.matches(id)

    fun isValidConversationIdForUser(conversationId: String?, currentUserId: String?): Boolean {
        if (conversationId.isNullOrBlank() || currentUserId.isNullOrBlank()) return false
        if (!SAFE_CONVERSATION_ID_REGEX.matches(conversationId)) return false
        return conversationId.startsWith("${currentUserId}_") ||
            conversationId.endsWith("_$currentUserId")
    }

    fun isValidPhotoUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty() || url.length > MAX_PHOTO_URL_LENGTH) return false
        if (url in AvatarPresets.tokens) return true
        if (url.any { it.isWhitespace() || it.code < 0x20 }) return false
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            scheme == "https" && !host.isNullOrBlank() && uri.userInfo.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isValidFirebaseStorageDownloadUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return false
        if (url.any { it.isWhitespace() || it.code < 0x20 }) return false
        val hasTrustedPrefix = url.startsWith("https://firebasestorage.googleapis.com/") ||
            url.startsWith("https://storage.googleapis.com/")
        if (!hasTrustedPrefix) return false
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase()
            uri.scheme?.lowercase() == "https" &&
                (host == "firebasestorage.googleapis.com" || host == "storage.googleapis.com") &&
                uri.userInfo.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun toSafeUiErrorMessage(throwable: Throwable?, fallback: String): String {
        val raw = throwable?.localizedMessage?.trim().orEmpty()
        if (raw.isEmpty()) return fallback
        val lower = raw.lowercase()
        return when {
            "permission_denied" in lower || "permission denied" in lower ->
                "You do not have permission to perform this action."
            "unauthenticated" in lower ->
                "Please sign in again to continue."
            "deadline_exceeded" in lower || "timed out" in lower || "timeout" in lower ->
                "Request timed out. Please check your connection and try again."
            "unavailable" in lower || "network" in lower ->
                "Network connection unavailable. Please try again."
            "users/" in lower ||
                "conversations/" in lower ||
                "exception" in lower ||
                "com.google." in lower ||
                "java." in lower ||
                "android." in lower ||
                "kotlin." in lower ->
                fallback
            else -> raw.take(220)
        }
    }
}

class MessageSendRateLimiter(
    private val maxSendsPerWindow: Int = 15,
    private val windowMillis: Long = 10_000L,
) {
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val cutoff = nowMillis - windowMillis
        while (true) {
            val head = timestamps.peekFirst() ?: break
            if (head < cutoff) {
                timestamps.pollFirst()
            } else {
                break
            }
        }
        if (timestamps.size >= maxSendsPerWindow) {
            return false
        }
        timestamps.addLast(nowMillis)
        return true
    }

    @Synchronized
    fun reset() {
        timestamps.clear()
    }
}
