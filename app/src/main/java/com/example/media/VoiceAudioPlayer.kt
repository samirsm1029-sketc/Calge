package com.example.media

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.data.SecurityValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class VoicePlaybackState(
    val activeId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorAudioId: String? = null,
    val errorMessage: String? = null,
)

class VoiceAudioPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var currentSourceUri: String? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            val activeId = _state.value.activeId ?: return
            val resolvedDuration = player.duration.takeIf { it > 0L } ?: _state.value.durationMs

            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _state.value = _state.value.copy(
                        isBuffering = true,
                        durationMs = resolvedDuration,
                    )
                }
                Player.STATE_READY -> {
                    _state.value = _state.value.copy(
                        isBuffering = false,
                        durationMs = resolvedDuration,
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        isPlaying = player.isPlaying,
                        errorAudioId = null,
                        errorMessage = null,
                    )
                }
                Player.STATE_ENDED -> {
                    stopProgressTicker()
                    player.playWhenReady = false
                    player.seekTo(0L)
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isBuffering = false,
                        positionMs = 0L,
                        durationMs = resolvedDuration,
                    )
                }
                Player.STATE_IDLE -> {
                    if (_state.value.activeId == activeId) {
                        _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = exoPlayer ?: return
            _state.value = _state.value.copy(
                isPlaying = isPlaying,
                positionMs = player.currentPosition.coerceAtLeast(0L),
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            stopProgressTicker()
            val activeId = _state.value.activeId
            _state.value = _state.value.copy(
                isPlaying = false,
                isBuffering = false,
                errorAudioId = activeId,
                errorMessage = SecurityValidator.toSafeUiErrorMessage(
                    error,
                    "Unable to play voice message.",
                ),
            )
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        val existing = exoPlayer
        if (existing != null) return existing
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        return ExoPlayer.Builder(appContext)
            .setAudioAttributes(audioAttributes, true)
            .build()
            .apply {
                addListener(playerListener)
                exoPlayer = this
            }
    }

    fun togglePlayPause(
        audioId: String,
        sourceUri: String,
        fallbackDurationMs: Long,
        scope: CoroutineScope,
    ) {
        val player = ensurePlayer()
        val current = _state.value

        if (current.activeId == audioId && current.errorAudioId != audioId && currentSourceUri == sourceUri) {
            if (player.isPlaying) {
                player.pause()
                stopProgressTicker()
                _state.value = current.copy(
                    isPlaying = false,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                )
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                }
                player.playWhenReady = true
                player.play()
                _state.value = current.copy(
                    isPlaying = true,
                    errorAudioId = null,
                    errorMessage = null,
                )
                startProgressTicker(scope)
            }
            return
        }

        // Switching to a different voice message stops previous playback cleanly
        stopProgressTicker()
        player.stop()
        player.clearMediaItems()
        currentSourceUri = sourceUri

        _state.value = VoicePlaybackState(
            activeId = audioId,
            isPlaying = true,
            isBuffering = true,
            positionMs = 0L,
            durationMs = fallbackDurationMs.coerceAtLeast(0L),
            errorAudioId = null,
            errorMessage = null,
        )

        player.setMediaItem(MediaItem.fromUri(sourceUri))
        player.playWhenReady = true
        player.prepare()
        startProgressTicker(scope)
    }

    fun seekToFraction(
        audioId: String,
        fraction: Float,
        sourceUri: String,
        fallbackDurationMs: Long,
        scope: CoroutineScope,
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        val player = ensurePlayer()
        val current = _state.value

        if (current.activeId == audioId && currentSourceUri == sourceUri) {
            val total = player.duration.takeIf { it > 0L }
                ?: current.durationMs.takeIf { it > 0L }
                ?: fallbackDurationMs
            if (total <= 0L) return
            val targetMs = (total * clamped).toLong().coerceIn(0L, total)
            player.seekTo(targetMs)
            _state.value = _state.value.copy(positionMs = targetMs, durationMs = total)
        } else {
            // Prepare paused at the chosen position without autoplaying
            stopProgressTicker()
            player.stop()
            player.clearMediaItems()
            currentSourceUri = sourceUri
            val total = fallbackDurationMs.coerceAtLeast(0L)
            val targetMs = (total * clamped).toLong().coerceIn(0L, total)
            _state.value = VoicePlaybackState(
                activeId = audioId,
                isPlaying = false,
                isBuffering = true,
                positionMs = targetMs,
                durationMs = total,
            )
            player.setMediaItem(MediaItem.fromUri(sourceUri))
            player.playWhenReady = false
            player.prepare()
            if (targetMs > 0L) {
                player.seekTo(targetMs)
            }
            scope.launch {
                val p = exoPlayer ?: return@launch
                if (_state.value.activeId == audioId && !p.isPlaying) {
                    _state.value = _state.value.copy(isBuffering = false)
                }
            }
        }
    }

    fun pause() {
        stopProgressTicker()
        exoPlayer?.let { player ->
            if (player.isPlaying) {
                player.pause()
            }
            _state.value = _state.value.copy(
                isPlaying = false,
                isBuffering = false,
                positionMs = player.currentPosition.coerceAtLeast(0L),
            )
        }
    }

    fun stopIfMatches(audioId: String) {
        if (_state.value.activeId != audioId) return
        stop()
    }

    fun stop() {
        stopProgressTicker()
        currentSourceUri = null
        exoPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.clearMediaItems() }
        }
        _state.value = VoicePlaybackState()
    }

    fun release() {
        stopProgressTicker()
        currentSourceUri = null
        exoPlayer?.let { player ->
            runCatching { player.removeListener(playerListener) }
            runCatching { player.release() }
        }
        exoPlayer = null
        _state.value = VoicePlaybackState()
    }

    private fun startProgressTicker(scope: CoroutineScope) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = exoPlayer
                if (player != null && _state.value.activeId != null) {
                    val dur = player.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    _state.value = _state.value.copy(
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = player.isPlaying,
                    )
                }
                delay(PROGRESS_TICK_MS)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private companion object {
        const val PROGRESS_TICK_MS = 80L
    }
}
