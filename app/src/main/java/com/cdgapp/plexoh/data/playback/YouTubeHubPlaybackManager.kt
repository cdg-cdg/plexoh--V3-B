package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.core.content.ContextCompat
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeSubtitleTrack
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import com.cdgapp.plexoh.domain.model.SponsorSegment
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class YouTubeHubNowPlaying(
    val sourceUrl: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val isShort: Boolean
)

data class YouTubeHubPlaybackState(
    val nowPlaying: YouTubeHubNowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMillis: Long = 0L,
    val durationMillis: Long = 0L,
    val errorMessage: String? = null,
    val isMuted: Boolean = false,
    val subtitlesEnabled: Boolean = false,
    val activeAudioTrackId: String? = null,
    val activeAudioTrackLabel: String? = null,
    val activeSubtitleLanguage: String? = null,
    val playbackSpeed: Float = 1f
)

@Singleton
@UnstableApi
class YouTubeHubPlaybackManager @Inject constructor(
    @ApplicationContext private val context: Context,
    mediaCache: PlexohMediaCache,
    private val coordinationBus: PlaybackCoordinationBus
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mediaSourceFactory = DefaultMediaSourceFactory(
        mediaCache.buildCacheDataSourceFactory(mapOf("Referer" to "https://www.youtube.com/"))
    )
    private val trackSelector = DefaultTrackSelector(context).apply {
        parameters = buildUponParameters()
            .setPreferredVideoMimeType("video/avc")
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }
    private val _state = MutableStateFlow(YouTubeHubPlaybackState())
    val state: StateFlow<YouTubeHubPlaybackState> = _state.asStateFlow()
    private val sponsorSegments = ConcurrentHashMap<String, List<SponsorSegment>>()
    private val playerLock = Any()

    @Volatile
    private var playerInstance: ExoPlayer? = null

    @Volatile
    private var lastPlaybackItem: ShortVideoItem? = null

    @Volatile
    private var lastAudioUrl: String? = null

    @Volatile
    private var lastSubtitles: List<YouTubeSubtitleTrack> = emptyList()

    @Volatile
    private var lastAudioTrackId: String? = null

    @Volatile
    private var lastAudioTrackLabel: String? = null

    @Volatile
    private var fallbackAvcUrl: String? = null

    @Volatile
    private var attemptedAvcFallbackForUrl: String? = null

    val player: ExoPlayer
        get() = synchronized(playerLock) {
            playerInstance ?: createPlayer().also { playerInstance = it }
        }

    @Volatile
    private var sponsorBlockEnabled = true

    @Volatile
    private var backgroundPlaybackEnabled = false

    private fun createPlayer(): ExoPlayer = ExoPlayer.Builder(
        context,
        DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    )
        .setTrackSelector(trackSelector)
        .setMediaSourceFactory(mediaSourceFactory)
        .build()
        .apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(isPlaying = isPlaying) }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    _state.update {
                        it.copy(
                            isBuffering = playbackState == Player.STATE_BUFFERING
                        )
                    }
                    updateDuration()
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    updateDuration()
                }

                override fun onPlayerError(error: PlaybackException) {
                    val isCodecError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                    val item = lastPlaybackItem
                    val fallbackUrl = fallbackAvcUrl
                    if (isCodecError && item != null && !fallbackUrl.isNullOrBlank() &&
                        attemptedAvcFallbackForUrl != item.sourceUrl
                    ) {
                        attemptedAvcFallbackForUrl = item.sourceUrl
                        DiagnosticLogger.record(
                            "YouTubeHub/Media3",
                            "Fallo de decodificador (${error.errorCodeName}); cambiando automáticamente a H.264/AVC",
                            error
                        )
                        val resumeMs = player.currentPosition.coerceAtLeast(0L)
                        play(
                            item = item,
                            videoUrl = fallbackUrl,
                            audioUrl = lastAudioUrl,
                            positionMillis = resumeMs,
                            repeatOne = player.repeatMode == Player.REPEAT_MODE_ONE,
                            subtitles = lastSubtitles,
                            enableSubtitles = _state.value.subtitlesEnabled,
                            preferredSubtitleLanguage = _state.value.activeSubtitleLanguage,
                            activeAudioTrackId = lastAudioTrackId,
                            activeAudioTrackLabel = lastAudioTrackLabel,
                            playbackSpeed = _state.value.playbackSpeed,
                            fallbackAvcVideoUrl = null
                        )
                        return
                    }
                    DiagnosticLogger.record("YouTubeHub/Media3", "Error de reproducción", error)
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            errorMessage = error.localizedMessage ?: "Error al reproducir el video"
                        )
                    }
                }
            })
        }

    init {
        coordinationBus.registerYouTubePauser {
            scope.launch {
                playerInstance?.pause()
            }
        }
        scope.launch {
            _state
                .map { it.isPlaying || it.isBuffering }
                .distinctUntilChanged()
                .collectLatest { isActive ->
                    if (!isActive) return@collectLatest
                    while (true) {
                        val activePlayer = playerInstance ?: break
                        val pos = activePlayer.currentPosition.coerceAtLeast(0L)
                        val dur = activePlayer.duration.takeIf { it > 0L }
                        _state.update {
                            it.copy(
                                isPlaying = activePlayer.isPlaying,
                                isBuffering = activePlayer.playbackState == Player.STATE_BUFFERING,
                                positionMillis = pos,
                                durationMillis = dur ?: it.durationMillis
                            )
                        }
                        if (sponsorBlockEnabled && activePlayer.isPlaying) {
                            val url = _state.value.nowPlaying?.sourceUrl
                            sponsorSegments[url]
                                ?.firstOrNull { pos in it.startMillis..it.endMillis }
                                ?.let { activePlayer.seekTo(it.endMillis + 100L) }
                        }
                        delay(400L)
                    }
                }
        }
    }

    fun play(
        item: ShortVideoItem,
        videoUrl: String,
        audioUrl: String?,
        positionMillis: Long = 0L,
        repeatOne: Boolean = false,
        subtitles: List<YouTubeSubtitleTrack> = emptyList(),
        enableSubtitles: Boolean = _state.value.subtitlesEnabled,
        preferredSubtitleLanguage: String? = _state.value.activeSubtitleLanguage,
        activeAudioTrackId: String? = _state.value.activeAudioTrackId,
        activeAudioTrackLabel: String? = _state.value.activeAudioTrackLabel,
        playbackSpeed: Float = _state.value.playbackSpeed,
        fallbackAvcVideoUrl: String? = null
    ): Result<Unit> = try {
        coordinationBus.onYouTubePlaybackStarted()
        if (lastPlaybackItem?.sourceUrl != item.sourceUrl) {
            attemptedAvcFallbackForUrl = null
        }
        lastPlaybackItem = item
        lastAudioUrl = audioUrl
        lastSubtitles = subtitles
        lastAudioTrackId = activeAudioTrackId
        lastAudioTrackLabel = activeAudioTrackLabel
        fallbackAvcUrl = fallbackAvcVideoUrl
        val clampedSpeed = playbackSpeed.coerceIn(0.25f, 3f)
        val metadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.author)
            .apply {
                item.thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                    setArtworkUri(Uri.parse(it))
                }
            }
            .build()
        val resolvedSubLang = resolvePreferredSubtitleTag(subtitles, preferredSubtitleLanguage)
        val subtitleConfigs = subtitles
            .filter { it.url.startsWith("http://", ignoreCase = true) || it.url.startsWith("https://", ignoreCase = true) }
            .map { track ->
                val mimeType = when (track.mimeType?.lowercase()) {
                    MimeTypes.APPLICATION_TTML, "application/ttml+xml" -> MimeTypes.APPLICATION_TTML
                    MimeTypes.APPLICATION_SUBRIP, "application/x-subrip" -> MimeTypes.APPLICATION_SUBRIP
                    else -> MimeTypes.TEXT_VTT
                }
                val isSelectedSub = enableSubtitles && resolvedSubLang != null &&
                    track.languageTag.equals(resolvedSubLang, ignoreCase = true)
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                    .setMimeType(mimeType)
                    .setLanguage(track.languageTag.takeIf { it.isNotBlank() })
                    .setLabel(track.displayName.takeIf { it.isNotBlank() })
                    .setSelectionFlags(if (isSelectedSub) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            }
        val itemForSession = MediaItem.Builder()
            .setMediaId(item.sourceUrl)
            .setUri(videoUrl)
            .setMediaMetadata(metadata)
            .apply {
                if (subtitleConfigs.isNotEmpty()) {
                    setSubtitleConfigurations(subtitleConfigs)
                }
            }
            .build()
        val videoSource = mediaSourceFactory.createMediaSource(itemForSession)
        val source = if (audioUrl.isNullOrBlank()) {
            videoSource
        } else {
            MergingMediaSource(
                videoSource,
                mediaSourceFactory.createMediaSource(MediaItem.fromUri(audioUrl))
            )
        }

        _state.update {
            it.copy(
                nowPlaying = YouTubeHubNowPlaying(
                    sourceUrl = item.sourceUrl,
                    title = item.title,
                    author = item.author,
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    isShort = item.isShort
                ),
                isBuffering = true,
                positionMillis = positionMillis.coerceAtLeast(0L),
                durationMillis = item.durationSeconds.coerceAtLeast(0L) * 1000L,
                errorMessage = null,
                activeAudioTrackId = activeAudioTrackId,
                activeAudioTrackLabel = activeAudioTrackLabel,
                activeSubtitleLanguage = resolvedSubLang ?: preferredSubtitleLanguage?.takeIf { it.isNotBlank() },
                playbackSpeed = clampedSpeed
            )
        }
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        setSubtitlesEnabled(enableSubtitles, resolvedSubLang ?: preferredSubtitleLanguage)
        player.volume = if (_state.value.isMuted) 0f else 1f
        player.setPlaybackSpeed(clampedSpeed)
        player.setMediaSource(source, positionMillis.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
        if (backgroundPlaybackEnabled) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, YouTubeHubPlaybackService::class.java)
            )
        }
        Result.success(Unit)
    } catch (error: Exception) {
        DiagnosticLogger.record("YouTubeHub/Media3", "No se pudo iniciar la reproducción", error)
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                errorMessage = error.message ?: "No se pudo iniciar el video"
            )
        }
        Result.failure(error)
    }

    fun togglePlayback() {
        if (player.isPlaying) {
            player.pause()
        } else {
            coordinationBus.onYouTubePlaybackStarted()
            player.play()
        }
    }

    fun toggleMute(): Boolean {
        val nextMuted = !_state.value.isMuted
        player.volume = if (nextMuted) 0f else 1f
        _state.update { it.copy(isMuted = nextMuted) }
        return nextMuted
    }

    fun setSubtitlesEnabled(enabled: Boolean, preferredLanguageTag: String? = _state.value.activeSubtitleLanguage) {
        val cleanLang = preferredLanguageTag?.trim()?.takeIf { it.isNotBlank() }
        val resolvedTag = if (enabled) {
            resolvePreferredSubtitleTag(lastSubtitles, cleanLang) ?: cleanLang
        } else {
            cleanLang
        }
        val paramsBuilder = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .setSelectUndeterminedTextLanguage(enabled)
        if (enabled) {
            val preferredLanguages = listOfNotNull(resolvedTag, "es", "en").distinct()
            paramsBuilder.setPreferredTextLanguages(*preferredLanguages.toTypedArray())
        } else {
            paramsBuilder.setPreferredTextLanguage(null)
        }
        trackSelector.setParameters(paramsBuilder)
        _state.update {
            it.copy(
                subtitlesEnabled = enabled,
                activeSubtitleLanguage = resolvedTag ?: it.activeSubtitleLanguage
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        player.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun setRepeatOne(repeatOne: Boolean) {
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    private fun resolvePreferredSubtitleTag(
        subtitles: List<YouTubeSubtitleTrack>,
        preferredTag: String?
    ): String? {
        if (subtitles.isEmpty()) return preferredTag?.takeIf { it.isNotBlank() }
        val clean = preferredTag?.trim()?.takeIf { it.isNotBlank() }
        if (clean != null) {
            subtitles.firstOrNull { it.languageTag.equals(clean, ignoreCase = true) }?.let { return it.languageTag }
            val base = clean.substringBefore('-').lowercase()
            subtitles.firstOrNull {
                it.languageTag.substringBefore('-').equals(base, ignoreCase = true)
            }?.let { return it.languageTag }
        }
        return subtitles.firstOrNull { !it.isAutoGenerated && it.languageTag.startsWith("es", ignoreCase = true) }?.languageTag
            ?: subtitles.firstOrNull { it.languageTag.startsWith("es", ignoreCase = true) }?.languageTag
            ?: subtitles.firstOrNull { !it.isAutoGenerated }?.languageTag
            ?: subtitles.firstOrNull()?.languageTag
    }

    fun pause() {
        player.pause()
    }

    fun seekTo(positionMillis: Long) {
        player.seekTo(positionMillis.coerceAtLeast(0L))
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        sponsorBlockEnabled = enabled
    }

    fun setBackgroundPlaybackEnabled(enabled: Boolean) {
        backgroundPlaybackEnabled = enabled
        if (!enabled) {
            runCatching {
                context.stopService(Intent(context, YouTubeHubPlaybackService::class.java))
            }
        } else if (playerInstance?.isPlaying == true) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, YouTubeHubPlaybackService::class.java)
                )
            }
        }
    }

    fun setSponsorSegments(url: String, segments: List<SponsorSegment>) {
        sponsorSegments[url] = segments
    }

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun clearNowPlaying() {
        player.pause()
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.volume = 1f
        player.clearMediaItems()
        lastPlaybackItem = null
        fallbackAvcUrl = null
        _state.value = YouTubeHubPlaybackState()
    }

    private fun updateDuration() {
        val duration = player.duration.takeIf { it > 0L } ?: return
        _state.update { it.copy(durationMillis = duration) }
    }

    fun release() {
        val releasedPlayer = synchronized(playerLock) {
            playerInstance.also { playerInstance = null }
        }
        releasedPlayer?.release()
        _state.update { it.copy(isPlaying = false) }
    }
}
