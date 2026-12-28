package com.nuvio.tv.ui.screens.livetv

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.nuvio.tv.data.repository.LiveStream
import com.nuvio.tv.ui.screens.player.ClearKeyDrmSessionManager
import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface LivePlayback {
    data object Idle : LivePlayback
    data object Starting : LivePlayback
    data class Playing(val buffering: Boolean) : LivePlayback
    data object Failed : LivePlayback
}

/** A stream to try, and the container to open it as when its address does not say. */
internal data class LiveAttempt(val streamIndex: Int, val mimeType: String?)

/**
 * Many live addresses carry no file extension. Such a stream is first left to the player to
 * recognise, then opened as HLS, the usual format for live TV.
 */
internal fun liveAttempts(mimeTypes: List<String?>): List<LiveAttempt> =
    mimeTypes.flatMapIndexed { index, mimeType ->
        if (mimeType != null) {
            listOf(LiveAttempt(index, mimeType))
        } else {
            listOf(LiveAttempt(index, null), LiveAttempt(index, MimeTypes.APPLICATION_M3U8))
        }
    }

/**
 * The one player behind the preview and the full screen, so going between them does not restart the
 * channel. It works through a channel's streams until one plays. Main thread only.
 */
@OptIn(UnstableApi::class)
internal class LiveTvPlayer(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    private val _playback = MutableStateFlow<LivePlayback>(LivePlayback.Idle)
    val playback: StateFlow<LivePlayback> = _playback.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var streams: List<LiveStream> = emptyList()
    private var attempts: List<LiveAttempt> = emptyList()
    private var attemptIndex = 0
    @Volatile
    private var hasPlayed = false
    private var restarts = 0
    private var playingSinceMs = 0L
    private var watchdog: Job? = null
    private var restartJob: Job? = null

    /** The stream now open, if any. */
    val currentStream: LiveStream?
        get() = attempts.getOrNull(attemptIndex)?.let { streams.getOrNull(it.streamIndex) }

    val streamCount: Int get() = streams.size

    /** Blanks the picture while the next channel's streams are looked up. */
    fun tuning() {
        cancelTimers()
        streams = emptyList()
        attempts = emptyList()
        exoPlayer?.run {
            stop()
            clearMediaItems()
        }
        _playback.value = LivePlayback.Starting
    }

    fun play(newStreams: List<LiveStream>) {
        streams = newStreams
        attempts = liveAttempts(
            newStreams.map {
                PlayerMediaSourceFactory.inferMimeType(
                    url = it.url,
                    filename = it.filename,
                    declaredType = it.declaredType
                )
            }
        )
        startAttempt(0)
    }

    /** Moves on to the channel's next stream, going round to the first after the last. */
    fun playNextStream() {
        if (attempts.isEmpty()) return
        val current = attempts.getOrNull(attemptIndex)?.streamIndex ?: -1
        val next = attempts.indexOfFirst { it.streamIndex > current }.coerceAtLeast(0)
        startAttempt(next)
    }

    fun release() {
        cancelTimers()
        _player.value = null
        exoPlayer?.release()
        exoPlayer = null
        streams = emptyList()
        attempts = emptyList()
        _playback.value = LivePlayback.Idle
    }

    private fun startAttempt(index: Int) {
        cancelTimers()
        val attempt = attempts.getOrNull(index)
        if (attempt == null) {
            exoPlayer?.stop()
            // Keep the last attempt's place so "try another stream" still knows where it is.
            _playback.value = LivePlayback.Failed
            return
        }
        attemptIndex = index
        hasPlayed = false
        restarts = 0
        _playback.value = LivePlayback.Starting
        val stream = streams[attempt.streamIndex]
        val source = runCatching { createMediaSource(stream, attempt.mimeType) }.getOrElse { error ->
            Log.w(TAG, "Cannot open live stream: ${error.javaClass.simpleName}")
            startAttempt(index + 1)
            return
        }
        val player = exoPlayer ?: createPlayer().also {
            exoPlayer = it
            _player.value = it
        }
        player.setMediaSource(source)
        player.playWhenReady = true
        player.prepare()
        startWatchdog()
    }

    private fun createMediaSource(stream: LiveStream, mimeType: String?): MediaSource {
        val request = PlayerMediaSourceFactory.normalizePlaybackRequest(stream.url, stream.headers)
        // HTTP only on purpose: a playlist from an add-on must not be able to name a local file.
        val dataSourceFactory = PlayerPlaybackNetworking.createHttpDataSourceFactory(request.headers)
        val item = MediaItem.Builder().setUri(request.url).apply { mimeType?.let(::setMimeType) }.build()
        return DefaultMediaSourceFactory(dataSourceFactory).apply {
            setLoadErrorHandlingPolicy(loadErrorPolicy)
            stream.clearKeys?.let { keys ->
                val drm = ClearKeyDrmSessionManager(keys)
                setDrmSessionManagerProvider { drm }
            }
        }.createMediaSource(item)
    }

    /** Asking again for an address the server refuses only delays trying the channel's next stream. */
    private val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val status = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            return if (!hasPlayed && status != null && status in 400..499) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
        }
    }

    private fun createPlayer(): ExoPlayer =
        ExoPlayer.Builder(
            context,
            DefaultRenderersFactory(context)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true)
        )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply { addListener(listener) }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (attempts.isEmpty() || _playback.value == LivePlayback.Failed) return
            when (playbackState) {
                Player.STATE_READY -> {
                    watchdog?.cancel()
                    if (!hasPlayed || _playback.value != LivePlayback.Playing(false)) {
                        playingSinceMs = SystemClock.elapsedRealtime()
                    }
                    hasPlayed = true
                    _playback.value = LivePlayback.Playing(buffering = false)
                }
                Player.STATE_BUFFERING -> {
                    if (hasPlayed) _playback.value = LivePlayback.Playing(buffering = true)
                    startWatchdog()
                }
                // A live channel has no end: the server closed the stream, so open it again.
                Player.STATE_ENDED -> recover()
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (attempts.isEmpty()) return
            Log.w(TAG, "Live playback error: ${error.errorCodeName}")
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exoPlayer?.run {
                    seekToDefaultPosition()
                    prepare()
                }
            } else {
                recover()
            }
        }
    }

    /** Reopens a stream that was playing; gives up on one that never did or keeps dropping. */
    private fun recover() {
        watchdog?.cancel()
        if (!hasPlayed) {
            startAttempt(attemptIndex + 1)
            return
        }
        if (SystemClock.elapsedRealtime() - playingSinceMs > STABLE_AFTER_MS) restarts = 0
        if (restarts >= MAX_RESTARTS) {
            startAttempt(attemptIndex + 1)
            return
        }
        restarts++
        _playback.value = LivePlayback.Playing(buffering = true)
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(RESTART_DELAY_MS)
            exoPlayer?.run {
                seekToDefaultPosition()
                prepare()
            }
            startWatchdog()
        }
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(STALL_TIMEOUT_MS)
            exoPlayer?.stop()
            recover()
        }
    }

    private fun cancelTimers() {
        watchdog?.cancel()
        restartJob?.cancel()
    }

    private companion object {
        const val TAG = "LiveTvPlayer"
        const val STALL_TIMEOUT_MS = 20_000L
        const val RESTART_DELAY_MS = 1_000L
        const val STABLE_AFTER_MS = 60_000L
        const val MAX_RESTARTS = 3
    }
}
