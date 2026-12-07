package com.example.media

import com.example.data.MessageType
import java.util.Locale

sealed interface MediaValidationResult {
    data class Valid(
        val mimeType: String,
        val safeFileName: String,
        val fileExtension: String,
    ) : MediaValidationResult

    data class Invalid(val reason: String) : MediaValidationResult
}

object MediaValidator {
    const val MAX_IMAGE_BYTES = 10L * 1024L * 1024L // 10 MB
    const val MAX_VIDEO_BYTES = 50L * 1024L * 1024L // 50 MB
    const val MAX_VOICE_BYTES = 20L * 1024L * 1024L // 20 MB
    const val MAX_VOICE_DURATION_MS = 5L * 60L * 1000L // 5 minutes (300,000 ms)
    const val MIN_VOICE_DURATION_MS = 600L

    val SUPPORTED_IMAGE_MIMES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp",
    )

    val SUPPORTED_VIDEO_MIMES = setOf(
        "video/mp4",
        "video/webm",
    )

    val SUPPORTED_VOICE_MIMES = setOf(
        "audio/webm",
        "audio/mp4",
        "audio/m4a",
        "audio/aac",
        "audio/ogg",
        "audio/3gpp",
    )

    private val EXTENSION_TO_IMAGE_MIME = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
    )

    private val EXTENSION_TO_VIDEO_MIME = mapOf(
        "mp4" to "video/mp4",
        "webm" to "video/webm",
    )

    private val EXTENSION_TO_VOICE_MIME = mapOf(
        "webm" to "audio/webm",
        "m4a" to "audio/mp4",
        "mp4" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "3gp" to "audio/3gpp",
    )

    fun validate(
        kind: MessageType,
        rawMimeType: String?,
        rawFileName: String?,
        fileSizeBytes: Long,
    ): MediaValidationResult {
        if (fileSizeBytes <= 0L) {
            return MediaValidationResult.Invalid("Selected file is empty or unreadable.")
        }

        val ext = rawFileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        val normalizedMime = rawMimeType?.trim()?.lowercase(Locale.US)

        return when (kind) {
            MessageType.IMAGE -> {
                val resolvedMime = when {
                    normalizedMime in SUPPORTED_IMAGE_MIMES -> normalizedMime!!
                    normalizedMime.isNullOrBlank() || normalizedMime == "application/octet-stream" ->
                        EXTENSION_TO_IMAGE_MIME[ext]
                    else -> null
                } ?: return MediaValidationResult.Invalid(
                    "Unsupported image format. Please choose a JPG, PNG, or WebP image."
                )

                if (fileSizeBytes > MAX_IMAGE_BYTES) {
                    return MediaValidationResult.Invalid(
                        "Image exceeds the 10 MB limit (${formatFileSize(fileSizeBytes)})."
                    )
                }

                val safeExt = when (resolvedMime) {
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    else -> "jpg"
                }
                val safeName = sanitizeFileName(rawFileName, fallbackBase = "photo", requiredExt = safeExt)
                MediaValidationResult.Valid(
                    mimeType = if (resolvedMime == "image/jpg") "image/jpeg" else resolvedMime,
                    safeFileName = safeName,
                    fileExtension = safeExt,
                )
            }
            MessageType.VIDEO -> {
                val resolvedMime = when {
                    normalizedMime in SUPPORTED_VIDEO_MIMES -> normalizedMime!!
                    normalizedMime.isNullOrBlank() || normalizedMime == "application/octet-stream" ->
                        EXTENSION_TO_VIDEO_MIME[ext]
                    else -> null
                } ?: return MediaValidationResult.Invalid(
                    "Unsupported video format. Please choose an MP4 or WebM video."
                )

                if (fileSizeBytes > MAX_VIDEO_BYTES) {
                    return MediaValidationResult.Invalid(
                        "Video exceeds the 50 MB limit (${formatFileSize(fileSizeBytes)})."
                    )
                }

                val safeExt = if (resolvedMime == "video/webm") "webm" else "mp4"
                val safeName = sanitizeFileName(rawFileName, fallbackBase = "video", requiredExt = safeExt)
                MediaValidationResult.Valid(
                    mimeType = resolvedMime,
                    safeFileName = safeName,
                    fileExtension = safeExt,
                )
            }
            MessageType.VOICE -> {
                val resolvedMime = when {
                    normalizedMime in SUPPORTED_VOICE_MIMES -> normalizedMime!!
                    normalizedMime.isNullOrBlank() || normalizedMime == "application/octet-stream" ->
                        EXTENSION_TO_VOICE_MIME[ext]
                    else -> null
                } ?: return MediaValidationResult.Invalid(
                    "Unsupported voice audio format."
                )

                if (fileSizeBytes > MAX_VOICE_BYTES) {
                    return MediaValidationResult.Invalid(
                        "Voice recording exceeds the 20 MB limit (${formatFileSize(fileSizeBytes)})."
                    )
                }

                val safeExt = when (resolvedMime) {
                    "audio/webm" -> "webm"
                    "audio/aac" -> "aac"
                    "audio/ogg" -> "ogg"
                    "audio/3gpp" -> "3gp"
                    else -> "m4a"
                }
                val safeName = sanitizeFileName(rawFileName, fallbackBase = "voice", requiredExt = safeExt)
                MediaValidationResult.Valid(
                    mimeType = resolvedMime,
                    safeFileName = safeName,
                    fileExtension = safeExt,
                )
            }
            else -> MediaValidationResult.Invalid("Unsupported attachment type.")
        }
    }

    fun validateVoiceDuration(durationMs: Long): String? {
        return when {
            durationMs < MIN_VOICE_DURATION_MS ->
                "Recording is too short. Hold the microphone or tap once to start recording."
            durationMs > MAX_VOICE_DURATION_MS ->
                "Voice messages cannot exceed 5 minutes."
            else -> null
        }
    }

    fun downsampleAmplitudes(samples: List<Float>, targetBars: Int = 36): List<Float> {
        if (targetBars <= 0) return emptyList()
        if (samples.isEmpty()) return List(targetBars) { 0.25f }
        if (samples.size == targetBars) return samples.map { it.coerceIn(0.12f, 1f) }
        return List(targetBars) { idx ->
            val start = (idx * samples.size) / targetBars
            val end = (((idx + 1) * samples.size) / targetBars).coerceAtLeast(start + 1).coerceAtMost(samples.size)
            var peak = 0f
            for (i in start until end) {
                if (samples[i] > peak) peak = samples[i]
            }
            peak.coerceIn(0.12f, 1f)
        }
    }

    fun deterministicWaveform(seedKey: String, barCount: Int = 36): List<Float> {
        if (barCount <= 0) return emptyList()
        var state = seedKey.hashCode().toLong() and 0xFFFFFFFFL
        if (state == 0L) state = 0x5DEECE66DL
        return List(barCount) { idx ->
            state = (state * 1664525L + 1013904223L) and 0xFFFFFFFFL
            val raw = ((state ushr 16) and 0xFFL).toFloat() / 255f
            val envelope = if (idx < 3 || idx > barCount - 4) 0.55f else 1f
            (0.18f + raw * 0.74f * envelope).coerceIn(0.16f, 0.95f)
        }
    }

    fun sanitizeFileName(
        rawName: String?,
        fallbackBase: String,
        requiredExt: String,
    ): String {
        val baseRaw = rawName
            ?.substringBeforeLast('.', rawName)
            ?.trim()
            ?.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
            ?.replace(Regex("_+"), "_")
            ?.trim('_', '.', '-')
            .orEmpty()
        val safeBase = baseRaw.ifEmpty { fallbackBase }.take(80)
        return "$safeBase.$requiredExt"
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }

    fun formatDurationMs(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
