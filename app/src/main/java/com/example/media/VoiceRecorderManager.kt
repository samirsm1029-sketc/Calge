package com.example.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

data class RecordedVoiceAttachment(
    val messageId: String,
    val localAudioFile: File,
    val safeFileName: String,
    val fileSize: Long,
    val mimeType: String,
    val durationMs: Long,
    val waveformBars: List<Float>,
    val reachedMaxDuration: Boolean = false,
)

sealed interface VoiceRecordingState {
    data object Idle : VoiceRecordingState
    data class Recording(
        val messageId: String,
        val elapsedMs: Long,
        val isLocked: Boolean,
        val liveAmplitudes: List<Float>,
    ) : VoiceRecordingState
}

private data class AudioFormatCandidate(
    val outputFormat: Int,
    val audioEncoder: Int,
    val mimeType: String,
    val fileExtension: String,
    val samplingRate: Int,
    val bitRate: Int,
)

class VoiceRecorderManager(context: Context) {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<VoiceRecordingState>(VoiceRecordingState.Idle)
    val state: StateFlow<VoiceRecordingState> = _state.asStateFlow()

    private var recorder: MediaRecorder? = null
    private var activeFile: File? = null
    private var activeFormat: AudioFormatCandidate? = null
    private var activeMessageId: String? = null
    private var startElapsedRealtimeMs: Long = 0L
    private var isLockedMode: Boolean = false
    private var tickerJob: Job? = null
    private val capturedAmplitudes = mutableListOf<Float>()
    @Volatile
    private var autoCompletedMessageId: String? = null

    private fun buildCandidates(): List<AudioFormatCandidate> {
        val list = mutableListOf<AudioFormatCandidate>()
        // Prefer MP4/AAC across Android hardware, with WebM (Opus/Vorbis) and 3GPP fallbacks
        list += AudioFormatCandidate(
            outputFormat = MediaRecorder.OutputFormat.MPEG_4,
            audioEncoder = MediaRecorder.AudioEncoder.AAC,
            mimeType = "audio/mp4",
            fileExtension = "m4a",
            samplingRate = 44100,
            bitRate = 96_000,
        )
        val webmEncoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaRecorder.AudioEncoder.OPUS
        } else {
            MediaRecorder.AudioEncoder.VORBIS
        }
        list += AudioFormatCandidate(
            outputFormat = MediaRecorder.OutputFormat.WEBM,
            audioEncoder = webmEncoder,
            mimeType = "audio/webm",
            fileExtension = "webm",
            samplingRate = 48000,
            bitRate = 64_000,
        )
        list += AudioFormatCandidate(
            outputFormat = MediaRecorder.OutputFormat.THREE_GPP,
            audioEncoder = MediaRecorder.AudioEncoder.AMR_WB,
            mimeType = "audio/3gpp",
            fileExtension = "3gp",
            samplingRate = 16000,
            bitRate = 23_850,
        )
        return list
    }

    fun startRecording(
        messageId: String,
        scope: CoroutineScope,
        initiallyLocked: Boolean = false,
        onAutoMaxDurationReached: (Result<RecordedVoiceAttachment>) -> Unit,
        onError: (String) -> Unit,
    ): Boolean {
        cancelRecording()

        val stagingDir = File(appContext.cacheDir, VOICE_CACHE_DIR).apply { mkdirs() }
        var startedRecorder: MediaRecorder? = null
        var chosenFile: File? = null
        var chosenCandidate: AudioFormatCandidate? = null
        var lastError: Throwable? = null

        for (candidate in buildCandidates()) {
            val outFile = File(stagingDir, "${messageId}_voice.${candidate.fileExtension}")
            runCatching { outFile.delete() }
            val instance = createMediaRecorder()
            try {
                instance.setAudioSource(MediaRecorder.AudioSource.MIC)
                instance.setOutputFormat(candidate.outputFormat)
                instance.setAudioEncoder(candidate.audioEncoder)
                instance.setAudioSamplingRate(candidate.samplingRate)
                instance.setAudioEncodingBitRate(candidate.bitRate)
                instance.setMaxDuration(MediaValidator.MAX_VOICE_DURATION_MS.toInt())
                instance.setMaxFileSize(MediaValidator.MAX_VOICE_BYTES)
                instance.setOutputFile(outFile.absolutePath)
                instance.setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                        what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                    ) {
                        scope.launch {
                            triggerAutoMaxDurationOnce(messageId, onAutoMaxDurationReached)
                        }
                    }
                }
                instance.prepare()
                instance.start()
                startedRecorder = instance
                chosenFile = outFile
                chosenCandidate = candidate
                break
            } catch (t: Throwable) {
                lastError = t
                runCatching { instance.reset() }
                runCatching { instance.release() }
                runCatching { outFile.delete() }
            }
        }

        if (startedRecorder == null || chosenFile == null || chosenCandidate == null) {
            _state.value = VoiceRecordingState.Idle
            val reason = lastError?.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Microphone or supported audio recording format is unavailable on this device."
            onError(reason)
            return false
        }

        recorder = startedRecorder
        activeFile = chosenFile
        activeFormat = chosenCandidate
        activeMessageId = messageId
        isLockedMode = initiallyLocked
        startElapsedRealtimeMs = SystemClock.elapsedRealtime()
        capturedAmplitudes.clear()
        autoCompletedMessageId = null
        _state.value = VoiceRecordingState.Recording(
            messageId = messageId,
            elapsedMs = 0L,
            isLocked = initiallyLocked,
            liveAmplitudes = emptyList(),
        )

        tickerJob = scope.launch {
            while (isActive && recorder != null) {
                val elapsed = (SystemClock.elapsedRealtime() - startElapsedRealtimeMs).coerceAtLeast(0L)
                val normalizedAmp = runCatching {
                    val rawAmp = recorder?.maxAmplitude ?: 0
                    val linear = (rawAmp.toFloat() / 32767f).coerceIn(0f, 1f)
                    sqrt(linear).coerceIn(0.08f, 1f)
                }.getOrDefault(0.12f)
                capturedAmplitudes += normalizedAmp
                val tail = if (capturedAmplitudes.size > LIVE_WAVEFORM_BARS) {
                    capturedAmplitudes.takeLast(LIVE_WAVEFORM_BARS)
                } else {
                    capturedAmplitudes.toList()
                }
                _state.value = VoiceRecordingState.Recording(
                    messageId = messageId,
                    elapsedMs = elapsed,
                    isLocked = isLockedMode,
                    liveAmplitudes = tail,
                )

                if (elapsed >= MediaValidator.MAX_VOICE_DURATION_MS) {
                    triggerAutoMaxDurationOnce(messageId, onAutoMaxDurationReached)
                    break
                }
                delay(SAMPLE_INTERVAL_MS)
            }
        }
        return true
    }

    private fun triggerAutoMaxDurationOnce(
        messageId: String,
        onAutoMaxDurationReached: (Result<RecordedVoiceAttachment>) -> Unit,
    ) {
        synchronized(this) {
            if (autoCompletedMessageId == messageId || recorder == null || activeMessageId != messageId) {
                return
            }
            autoCompletedMessageId = messageId
        }
        val result = stopRecordingInternal(reachedMaxDuration = true)
        onAutoMaxDurationReached(result)
    }

    fun lockRecording() {
        isLockedMode = true
        val current = _state.value
        if (current is VoiceRecordingState.Recording && !current.isLocked) {
            _state.value = current.copy(isLocked = true)
        }
    }

    fun stopRecording(): Result<RecordedVoiceAttachment> {
        return stopRecordingInternal(reachedMaxDuration = false)
    }

    private fun stopRecordingInternal(reachedMaxDuration: Boolean): Result<RecordedVoiceAttachment> {
        val currentRecorder = recorder ?: return Result.failure(IllegalStateException("No active recording."))
        val file = activeFile
        val format = activeFormat
        val messageId = activeMessageId

        tickerJob?.cancel()
        tickerJob = null
        recorder = null
        activeFile = null
        activeFormat = null
        activeMessageId = null
        _state.value = VoiceRecordingState.Idle

        val elapsedMs = (SystemClock.elapsedRealtime() - startElapsedRealtimeMs).coerceAtLeast(0L)
        val stopResult = runCatching { currentRecorder.stop() }
        runCatching { currentRecorder.reset() }
        runCatching { currentRecorder.release() }

        if (file == null || format == null || messageId == null) {
            return Result.failure(IllegalStateException("Voice recording state was lost."))
        }

        if (stopResult.isFailure || elapsedMs < MediaValidator.MIN_VOICE_DURATION_MS || !file.exists() || file.length() <= 0L) {
            runCatching { file.delete() }
            capturedAmplitudes.clear()
            return Result.failure(
                IllegalArgumentException("Recording was too short or empty. Hold to record or tap once to start.")
            )
        }

        val measuredDurationMs = extractDurationMs(file) ?: elapsedMs
        val clampedDurationMs = measuredDurationMs
            .coerceAtLeast(elapsedMs.coerceAtMost(MediaValidator.MAX_VOICE_DURATION_MS))
            .coerceIn(1L, MediaValidator.MAX_VOICE_DURATION_MS)

        val validation = MediaValidator.validate(
            kind = com.example.data.MessageType.VOICE,
            rawMimeType = format.mimeType,
            rawFileName = file.name,
            fileSizeBytes = file.length(),
        )
        if (validation is MediaValidationResult.Invalid) {
            runCatching { file.delete() }
            capturedAmplitudes.clear()
            return Result.failure(IllegalArgumentException(validation.reason))
        }
        val valid = validation as MediaValidationResult.Valid

        val bars = MediaValidator.downsampleAmplitudes(capturedAmplitudes, targetBars = FINAL_WAVEFORM_BARS)
        capturedAmplitudes.clear()

        return Result.success(
            RecordedVoiceAttachment(
                messageId = messageId,
                localAudioFile = file,
                safeFileName = valid.safeFileName,
                fileSize = file.length(),
                mimeType = valid.mimeType,
                durationMs = clampedDurationMs,
                waveformBars = bars,
                reachedMaxDuration = reachedMaxDuration,
            )
        )
    }

    fun cancelRecording() {
        tickerJob?.cancel()
        tickerJob = null
        val currentRecorder = recorder
        recorder = null
        if (currentRecorder != null) {
            runCatching { currentRecorder.stop() }
            runCatching { currentRecorder.reset() }
            runCatching { currentRecorder.release() }
        }
        val file = activeFile
        activeFile = null
        activeFormat = null
        activeMessageId = null
        isLockedMode = false
        capturedAmplitudes.clear()
        if (file != null) {
            runCatching { file.delete() }
        }
        _state.value = VoiceRecordingState.Idle
    }

    fun cleanupRecordedFile(attachment: RecordedVoiceAttachment?) {
        if (attachment != null) {
            runCatching { attachment.localAudioFile.delete() }
        }
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            MediaRecorder()
        }
    }

    private fun extractDurationMs(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val VOICE_CACHE_DIR = "pending_voice"
        const val SAMPLE_INTERVAL_MS = 65L
        const val LIVE_WAVEFORM_BARS = 32
        const val FINAL_WAVEFORM_BARS = 36
    }
}
