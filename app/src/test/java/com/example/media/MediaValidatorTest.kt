package com.example.media

import com.example.data.MessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaValidatorTest {

    @Test
    fun `accepts supported image formats within 10 MB limit`() {
        val formats = listOf(
            Triple("image/jpeg", "photo.jpg", "image/jpeg"),
            Triple("image/jpg", "IMG_1024.JPG", "image/jpeg"),
            Triple("image/png", "screenshot.png", "image/png"),
            Triple("image/webp", "sticker.webp", "image/webp"),
        )
        for ((mime, name, expectedMime) in formats) {
            val result = MediaValidator.validate(
                kind = MessageType.IMAGE,
                rawMimeType = mime,
                rawFileName = name,
                fileSizeBytes = 2L * 1024L * 1024L,
            )
            assertTrue("Expected Valid for $mime", result is MediaValidationResult.Valid)
            val valid = result as MediaValidationResult.Valid
            assertEquals(expectedMime, valid.mimeType)
        }
    }

    @Test
    fun `rejects oversized or unsupported image formats`() {
        val overLimit = MediaValidator.validate(
            kind = MessageType.IMAGE,
            rawMimeType = "image/jpeg",
            rawFileName = "huge.jpg",
            fileSizeBytes = MediaValidator.MAX_IMAGE_BYTES + 1L,
        )
        assertTrue(overLimit is MediaValidationResult.Invalid)

        val unsupportedGif = MediaValidator.validate(
            kind = MessageType.IMAGE,
            rawMimeType = "image/gif",
            rawFileName = "animated.gif",
            fileSizeBytes = 500_000L,
        )
        assertTrue(unsupportedGif is MediaValidationResult.Invalid)

        val emptyFile = MediaValidator.validate(
            kind = MessageType.IMAGE,
            rawMimeType = "image/png",
            rawFileName = "empty.png",
            fileSizeBytes = 0L,
        )
        assertTrue(emptyFile is MediaValidationResult.Invalid)
    }

    @Test
    fun `accepts mp4 and webm videos within 50 MB limit and rejects others`() {
        val mp4 = MediaValidator.validate(
            kind = MessageType.VIDEO,
            rawMimeType = "video/mp4",
            rawFileName = "clip.mp4",
            fileSizeBytes = 15L * 1024L * 1024L,
        )
        assertTrue(mp4 is MediaValidationResult.Valid)

        val webm = MediaValidator.validate(
            kind = MessageType.VIDEO,
            rawMimeType = "video/webm",
            rawFileName = "screen.webm",
            fileSizeBytes = MediaValidator.MAX_VIDEO_BYTES,
        )
        assertTrue(webm is MediaValidationResult.Valid)

        val overLimit = MediaValidator.validate(
            kind = MessageType.VIDEO,
            rawMimeType = "video/mp4",
            rawFileName = "movie.mp4",
            fileSizeBytes = MediaValidator.MAX_VIDEO_BYTES + 1L,
        )
        assertTrue(overLimit is MediaValidationResult.Invalid)

        val avi = MediaValidator.validate(
            kind = MessageType.VIDEO,
            rawMimeType = "video/x-msvideo",
            rawFileName = "old.avi",
            fileSizeBytes = 1024L * 1024L,
        )
        assertTrue(avi is MediaValidationResult.Invalid)
    }

    @Test
    fun `infers mime from extension when content resolver reports octet stream`() {
        val inferred = MediaValidator.validate(
            kind = MessageType.IMAGE,
            rawMimeType = "application/octet-stream",
            rawFileName = "sunset..photo.webp",
            fileSizeBytes = 1024L,
        )
        assertTrue(inferred is MediaValidationResult.Valid)
        val valid = inferred as MediaValidationResult.Valid
        assertEquals("image/webp", valid.mimeType)
        assertEquals("sunset..photo.webp", valid.safeFileName)
    }

    @Test
    fun `sanitizes unsafe filename characters and formats sizes and durations`() {
        val safe = MediaValidator.sanitizeFileName("../my photo (1)?.png", "photo", "png")
        assertEquals("my_photo_1.png", safe)

        assertEquals("512 B", MediaValidator.formatFileSize(512L))
        assertEquals("256 KB", MediaValidator.formatFileSize(256L * 1024L))
        assertEquals("1.5 MB", MediaValidator.formatFileSize(1_572_864L))

        assertEquals("0:00", MediaValidator.formatDurationMs(0L))
        assertEquals("0:09", MediaValidator.formatDurationMs(9_200L))
        assertEquals("2:05", MediaValidator.formatDurationMs(125_000L))
    }

    @Test
    fun `accepts supported voice audio formats within 20 MB and rejects invalid formats or oversized audio`() {
        val validFormats = listOf(
            "audio/mp4" to "voice.m4a",
            "audio/webm" to "voice.webm",
            "audio/m4a" to "voice.m4a",
            "audio/aac" to "voice.aac",
            "audio/ogg" to "voice.ogg",
            "audio/3gpp" to "voice.3gp",
        )
        for ((mime, name) in validFormats) {
            val res = MediaValidator.validate(
                kind = MessageType.VOICE,
                rawMimeType = mime,
                rawFileName = name,
                fileSizeBytes = 350_000L,
            )
            assertTrue("Expected Valid for $mime", res is MediaValidationResult.Valid)
        }

        val wavRejected = MediaValidator.validate(
            kind = MessageType.VOICE,
            rawMimeType = "audio/wav",
            rawFileName = "voice.wav",
            fileSizeBytes = 100_000L,
        )
        assertTrue(wavRejected is MediaValidationResult.Invalid)

        val tooLarge = MediaValidator.validate(
            kind = MessageType.VOICE,
            rawMimeType = "audio/mp4",
            rawFileName = "long.m4a",
            fileSizeBytes = MediaValidator.MAX_VOICE_BYTES + 1L,
        )
        assertTrue(tooLarge is MediaValidationResult.Invalid)
    }

    @Test
    fun `validates voice duration boundaries and waveform generation`() {
        assertTrue(MediaValidator.validateVoiceDuration(200L) != null)
        assertTrue(MediaValidator.validateVoiceDuration(600L) == null)
        assertTrue(MediaValidator.validateVoiceDuration(MediaValidator.MAX_VOICE_DURATION_MS) == null)
        assertTrue(MediaValidator.validateVoiceDuration(MediaValidator.MAX_VOICE_DURATION_MS + 1L) != null)

        val downsampled = MediaValidator.downsampleAmplitudes(listOf(0.1f, 0.9f, 0.3f, 0.5f), targetBars = 2)
        assertEquals(2, downsampled.size)
        assertEquals(0.9f, downsampled[0], 0.001f)
        assertEquals(0.5f, downsampled[1], 0.001f)

        val waveA = MediaValidator.deterministicWaveform("00_msg_alpha", barCount = 36)
        val waveB = MediaValidator.deterministicWaveform("00_msg_alpha", barCount = 36)
        assertEquals(36, waveA.size)
        assertEquals(waveA, waveB)
        assertTrue(waveA.all { it in 0.1f..1f })
    }
}
