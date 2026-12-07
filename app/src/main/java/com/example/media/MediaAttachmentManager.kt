package com.example.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.data.MessageType
import com.example.data.SecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

data class StagedMediaAttachment(
    val messageId: String,
    val messageType: MessageType,
    val localMediaFile: File,
    val localThumbnailFile: File?,
    val safeFileName: String,
    val fileSize: Long,
    val mimeType: String,
    val durationMs: Long = 0L,
)

object MediaAttachmentManager {

    private const val UPLOAD_DIR_NAME = "pending_uploads"
    private const val THUMB_MAX_DIM_PX = 560

    suspend fun stageFromUri(
        context: Context,
        kind: MessageType,
        uri: Uri,
        messageId: String,
    ): Result<StagedMediaAttachment> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri)
            var rawName: String? = null
            var reportedSize = -1L

            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) rawName = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) reportedSize = cursor.getLong(sizeIdx)
                    }
                }

            val maxAllowed = if (kind == MessageType.IMAGE) {
                MediaValidator.MAX_IMAGE_BYTES
            } else {
                MediaValidator.MAX_VIDEO_BYTES
            }

            if (reportedSize > maxAllowed) {
                val limitLabel = if (kind == MessageType.IMAGE) "10 MB" else "50 MB"
                return@withContext Result.failure(
                    IllegalArgumentException(
                        "File exceeds the $limitLabel limit (${MediaValidator.formatFileSize(reportedSize)})."
                    )
                )
            }

            val preValidation = MediaValidator.validate(
                kind = kind,
                rawMimeType = rawMime,
                rawFileName = rawName,
                fileSizeBytes = if (reportedSize > 0) reportedSize else 1L,
            )
            val validSpec = when (preValidation) {
                is MediaValidationResult.Invalid -> return@withContext Result.failure(
                    IllegalArgumentException(preValidation.reason)
                )
                is MediaValidationResult.Valid -> preValidation
            }

            val stagingDir = File(context.cacheDir, UPLOAD_DIR_NAME).apply { mkdirs() }
            val mediaFile = File(stagingDir, "${messageId}_${validSpec.safeFileName}")
            var copiedBytes = 0L

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(mediaFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        copiedBytes += read
                        if (copiedBytes > maxAllowed) {
                            mediaFile.delete()
                            val limitLabel = if (kind == MessageType.IMAGE) "10 MB" else "50 MB"
                            return@withContext Result.failure(
                                IllegalArgumentException("Selected file exceeds the $limitLabel limit.")
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: return@withContext Result.failure(IOException("Unable to read the selected file."))

            val finalValidation = MediaValidator.validate(
                kind = kind,
                rawMimeType = rawMime,
                rawFileName = rawName,
                fileSizeBytes = copiedBytes,
            )
            if (finalValidation is MediaValidationResult.Invalid) {
                mediaFile.delete()
                return@withContext Result.failure(IllegalArgumentException(finalValidation.reason))
            }

            if (kind == MessageType.IMAGE) {
                val thumbFile = createImageThumbnail(
                    sourceFile = mediaFile,
                    destFile = File(stagingDir, "${messageId}_thumb.jpg"),
                )
                if (thumbFile == null) {
                    mediaFile.delete()
                    return@withContext Result.failure(
                        IllegalArgumentException("The selected file is not a valid image.")
                    )
                }
                Result.success(
                    StagedMediaAttachment(
                        messageId = messageId,
                        messageType = MessageType.IMAGE,
                        localMediaFile = mediaFile,
                        localThumbnailFile = thumbFile,
                        safeFileName = validSpec.safeFileName,
                        fileSize = copiedBytes,
                        mimeType = validSpec.mimeType,
                    )
                )
            } else {
                val (durationMs, thumbFile) = extractVideoMetadataAndThumbnail(
                    sourceFile = mediaFile,
                    destThumb = File(stagingDir, "${messageId}_vthumb.jpg"),
                )
                Result.success(
                    StagedMediaAttachment(
                        messageId = messageId,
                        messageType = MessageType.VIDEO,
                        localMediaFile = mediaFile,
                        localThumbnailFile = thumbFile,
                        safeFileName = validSpec.safeFileName,
                        fileSize = copiedBytes,
                        mimeType = validSpec.mimeType,
                        durationMs = durationMs,
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun cleanupStaged(staged: StagedMediaAttachment) {
        runCatching { staged.localMediaFile.delete() }
        runCatching { staged.localThumbnailFile?.delete() }
    }

    fun clearTemporaryMediaCaches(context: Context) {
        runCatching { File(context.cacheDir, UPLOAD_DIR_NAME).deleteRecursively() }
        runCatching { File(context.cacheDir, "pending_voice").deleteRecursively() }
        runCatching { File(context.cacheDir, "voice_notes").deleteRecursively() }
        runCatching { File(context.cacheDir, E2EE_DECRYPTED_DIR_NAME).deleteRecursively() }
        runCatching { File(context.cacheDir, E2EE_UPLOAD_ENC_DIR_NAME).deleteRecursively() }
    }

    suspend fun pruneStaleCaches(
        context: Context,
        maxAgeMs: Long = 24L * 60L * 60L * 1000L,
    ) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        listOf(
            UPLOAD_DIR_NAME,
            "pending_voice",
            "voice_notes",
            E2EE_DECRYPTED_DIR_NAME,
            E2EE_UPLOAD_ENC_DIR_NAME,
        ).forEach { dirName ->
            val dir = File(context.cacheDir, dirName)
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    if (child.lastModified() in 1L until cutoff) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }
    }

    suspend fun saveLocalFileToMediaStore(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String?,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                return@withContext Result.failure(IOException("Decrypted media file is unavailable."))
            }
            val resolvedMime = if (mimeType in MediaValidator.SUPPORTED_IMAGE_MIMES) {
                if (mimeType == "image/jpg") "image/jpeg" else mimeType!!
            } else {
                "image/jpeg"
            }
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, resolvedMime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Calculator")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val targetUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IOException("Could not create MediaStore entry."))

            try {
                resolver.openOutputStream(targetUri)?.use { output ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output, bufferSize = 16 * 1024)
                    }
                } ?: throw IOException("Unable to open MediaStore output stream.")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val publish = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(targetUri, publish, null, null)
                }
                Result.success(fileName)
            } catch (e: Exception) {
                runCatching { resolver.delete(targetUri, null, null) }
                Result.failure(e)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun copyLocalFileToUri(
        context: Context,
        sourceFile: File,
        destinationUri: Uri,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                return@withContext Result.failure(IOException("Decrypted media file is unavailable."))
            }
            context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: return@withContext Result.failure(IOException("Unable to open destination output stream."))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveImageToMediaStore(
        context: Context,
        sourceUrl: String,
        fileName: String,
        mimeType: String?,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val resolvedMime = if (mimeType in MediaValidator.SUPPORTED_IMAGE_MIMES) {
                if (mimeType == "image/jpg") "image/jpeg" else mimeType!!
            } else {
                "image/jpeg"
            }
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, resolvedMime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Calculator")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val targetUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IOException("Could not create MediaStore entry."))

            try {
                streamRemoteUrlToUri(context, sourceUrl, targetUri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val publish = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(targetUri, publish, null, null)
                }
                Result.success(fileName)
            } catch (e: Exception) {
                runCatching { resolver.delete(targetUri, null, null) }
                Result.failure(e)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun writeRemoteUrlToUri(
        context: Context,
        sourceUrl: String,
        destinationUri: Uri,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            streamRemoteUrlToUri(context, sourceUrl, destinationUri)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private const val E2EE_DECRYPTED_DIR_NAME = "e2ee_decrypted_media"
    private const val E2EE_UPLOAD_ENC_DIR_NAME = "e2ee_upload_enc"

    private fun streamRemoteUrlToUri(
        context: Context,
        sourceUrl: String,
        destinationUri: Uri,
    ) {
        require(SecurityValidator.isValidFirebaseStorageDownloadUrl(sourceUrl)) {
            "Refusing download from untrusted or non-HTTPS media URL."
        }
        val connection = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            doInput = true
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IOException("Download failed with HTTP ${connection.responseCode}")
            }
            context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                connection.inputStream.use { input ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: throw IOException("Unable to open destination output stream.")
        } finally {
            connection.disconnect()
        }
    }

    private fun createImageThumbnail(sourceFile: File, destFile: File): File? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > THUMB_MAX_DIM_PX * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOpts) ?: return null
        val scaled = scaleDownBitmap(decoded, THUMB_MAX_DIM_PX)
        if (scaled !== decoded) decoded.recycle()

        FileOutputStream(destFile).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        scaled.recycle()
        return destFile
    }

    private fun extractVideoMetadataAndThumbnail(
        sourceFile: File,
        destThumb: File,
    ): Pair<Long, File?> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(sourceFile.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L

            val frame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
            val thumbFile = if (frame != null) {
                val scaled = scaleDownBitmap(frame, THUMB_MAX_DIM_PX)
                if (scaled !== frame) frame.recycle()
                FileOutputStream(destThumb).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                }
                scaled.recycle()
                destThumb
            } else {
                null
            }
            durationMs to thumbFile
        } catch (_: Exception) {
            0L to null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDownBitmap(bitmap: Bitmap, maxDimPx: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimPx && height <= maxDimPx) return bitmap
        val ratio = maxDimPx.toFloat() / max(width, height).toFloat()
        val targetW = (width * ratio).toInt().coerceAtLeast(1)
        val targetH = (height * ratio).toInt().coerceAtLeast(1)
        return bitmap.scale(targetW, targetH)
    }
}
