package com.cdgapp.plexoh.data.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as Media3Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Singleton
@UnstableApi
class MusicPlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val newPipeMediaEngine: NewPipeMediaEngine,
    private val mediaCache: PlexohMediaCache,
    private val coordinationBus: PlaybackCoordinationBus
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state: MutableStateFlow<MusicPlaybackState> = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var pendingTrackStartIndex: Int? = null
    private var sleepTimerJob: Job? = null
    private var resolveJob: Job? = null
    private var preloadJob: Job? = null

    init {
        coordinationBus.registerMusicPauser {
            scope.launch {
                mediaController?.pause()
            }
        }
        connectController()
        scope.launch {
            _state
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collectLatest { playing ->
                    if (!playing) return@collectLatest
                    while (true) {
                        val player = mediaController ?: break
                        if (player.isPlaying) {
                            _state.update { it: MusicPlaybackState ->
                                it.copy(
                                    positionMillis = player.currentPosition.coerceAtLeast(0L),
                                    durationMillis = player.duration.takeIf { d -> d > 0 } ?: it.durationMillis
                                )
                            }
                        }
                        delay(500)
                    }
                }
        }
    }

    private fun connectController() {
        val token = SessionToken(context, ComponentName(context, PlexohPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { controller ->
                        mediaController = controller
                        attachPlayerListener(controller)
                        val pendingIdx = pendingTrackStartIndex
                        pendingTrackStartIndex = null
                        if (pendingIdx != null) {
                            playAt(pendingIdx)
                        }
                    }
                    .onFailure { err ->
                        DiagnosticLogger.record("MusicController", "Error conectando MediaSession", err)
                    }
            },
            MoreExecutors.directExecutor()
        )
    }

    private fun attachPlayerListener(player: Player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it: MusicPlaybackState -> it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
                _state.update { it: MusicPlaybackState ->
                    it.copy(durationMillis = player.duration.takeIf { d -> d > 0 } ?: it.durationMillis)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                DiagnosticLogger.record("MusicPlayer/Media3", "Error de reproducción", error)
                _state.update { it: MusicPlaybackState -> 
                    it.copy(isPlaying = false, errorMessage = error.localizedMessage) 
                }
            }
        })
    }

    private fun handleTrackEnded() {
        val cur = _state.value
        when (cur.repeatMode) {
            PlexohRepeatMode.ONE -> playAt(cur.currentIndex)
            PlexohRepeatMode.ALL -> {
                if (cur.queue.isEmpty()) return
                val nextIndex = if (cur.shuffleEnabled && cur.queue.size > 1) {
                    pickRandomNextIndex(cur.queue.size, cur.currentIndex)
                } else {
                    (cur.currentIndex + 1) % cur.queue.size
                }
                playAt(nextIndex)
            }
            PlexohRepeatMode.OFF -> {
                val nextIndex = if (cur.shuffleEnabled && cur.queue.size > 1) {
                    pickRandomNextIndex(cur.queue.size, cur.currentIndex)
                } else {
                    cur.currentIndex + 1
                }
                if (nextIndex in cur.queue.indices) {
                    playAt(nextIndex)
                } else {
                    _state.update { it: MusicPlaybackState -> it.copy(isPlaying = false) }
                }
            }
        }
    }

    fun playQueue(tracks: List<MediaMetadata>, index: Int) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        _state.update { it: MusicPlaybackState ->
            it.copy(
                queue = tracks,
                currentIndex = index,
                positionMillis = 0L,
                errorMessage = null
            )
        }
        playAt(index)
    }

    fun playIndexFromQueue(index: Int) {
        if (index in _state.value.queue.indices) {
            playAt(index)
        }
    }

    fun togglePlayback() {
        val player = mediaController?.takeIf { it.isConnected }
        if (player == null) {
            mediaController = null
            connectController()
            val cur = _state.value
            if (cur.currentTrack != null) {
                pendingTrackStartIndex = cur.currentIndex
            }
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else if (player.mediaItemCount > 0) {
            coordinationBus.onMusicPlaybackStarted()
            player.play()
        } else {
            val current = _state.value
            if (current.currentTrack != null) playAt(current.currentIndex)
        }
    }

    fun stopAndClear() {
        sleepTimerJob?.cancel()
        resolveJob?.cancel()
        preloadJob?.cancel()
        mediaController?.stop()
        mediaController?.clearMediaItems()
        _state.value = MusicPlaybackState()
    }

    fun playNext() {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val next = when {
            cur.shuffleEnabled && cur.queue.size > 1 -> pickRandomNextIndex(cur.queue.size, cur.currentIndex)
            cur.currentIndex + 1 < cur.queue.size -> cur.currentIndex + 1
            cur.repeatMode == PlexohRepeatMode.ALL -> 0
            else -> return
        }
        playAt(next)
    }

    fun playPrevious() {
        val cur = _state.value
        val player = mediaController
        if (player != null && player.currentPosition > 4_000L) {
            seekTo(0L)
            return
        }
        if (cur.queue.isEmpty()) return
        val prev = when {
            cur.currentIndex > 0 -> cur.currentIndex - 1
            cur.repeatMode == PlexohRepeatMode.ALL -> cur.queue.lastIndex
            else -> 0
        }
        playAt(prev)
    }

    fun toggleShuffle() {
        _state.update { it: MusicPlaybackState -> it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun cycleRepeatMode() {
        _state.update { it: MusicPlaybackState ->
            val next = when (it.repeatMode) {
                PlexohRepeatMode.OFF -> PlexohRepeatMode.ALL
                PlexohRepeatMode.ALL -> PlexohRepeatMode.ONE
                PlexohRepeatMode.ONE -> PlexohRepeatMode.OFF
            }
            it.copy(repeatMode = next)
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        _state.update { cur: MusicPlaybackState ->
            val queue: List<MediaMetadata> = cur.queue
            if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
                return@update cur
            }
            val mutable: MutableList<MediaMetadata> = queue.toMutableList()
            val moved: MediaMetadata = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            val newCurrentIndex = when (cur.currentIndex) {
                fromIndex -> toIndex
                in (minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex)) -> {
                    if (fromIndex < toIndex) cur.currentIndex - 1 else cur.currentIndex + 1
                }
                else -> cur.currentIndex
            }
            cur.copy(queue = mutable.toList(), currentIndex = newCurrentIndex)
        }
    }

    fun removeFromQueue(index: Int) {
        _state.update { cur: MusicPlaybackState ->
            val queue: List<MediaMetadata> = cur.queue
            if (index !in queue.indices) return@update cur
            
            val wasCurrent = index == cur.currentIndex
            val updated: MutableList<MediaMetadata> = queue.toMutableList()
            updated.removeAt(index)
            
            if (updated.isEmpty()) {
                mediaController?.stop()
                return@update cur.copy(queue = emptyList(), currentIndex = -1, isPlaying = false, positionMillis = 0L)
            }
            
            val nextIndex = when {
                index < cur.currentIndex -> cur.currentIndex - 1
                index == cur.currentIndex -> index.coerceAtMost(updated.lastIndex)
                else -> cur.currentIndex
            }
            
            if (wasCurrent) {
                scope.launch { playAt(nextIndex) }
            }
            
            cur.copy(queue = updated.toList(), currentIndex = nextIndex)
        }
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = null) }
            return
        }
        var remaining = minutes * 60L
        _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = remaining) }
        sleepTimerJob = scope.launch {
            while (remaining > 0L) {
                delay(1_000L)
                remaining -= 1L
                _state.update { it: MusicPlaybackState -> it.copy(sleepTimerRemainingSeconds = remaining) }
            }
            mediaController?.pause()
            _state.update { it: MusicPlaybackState -> it.copy(isPlaying = false, sleepTimerRemainingSeconds = null) }
        }
    }

    fun seekTo(positionMillis: Long) {
        val player = mediaController ?: return
        player.seekTo(positionMillis.coerceIn(0L, _state.value.durationMillis.coerceAtLeast(positionMillis)))
        _state.update { it: MusicPlaybackState -> it.copy(positionMillis = player.currentPosition) }
    }

    private fun playAt(index: Int) {
        val snapshot = _state.value
        val track = snapshot.queue.getOrNull(index) ?: return
        val player = mediaController?.takeIf { it.isConnected }
        if (player == null) {
            mediaController = null
            pendingTrackStartIndex = index
            connectController()
            return
        }

        resolveJob?.cancel()
        resolveJob = scope.launch {
            _state.update { it: MusicPlaybackState -> it.copy(currentIndex = index, isPlaying = false, errorMessage = null) }
            newPipeMediaEngine.resolveAudioUrl(track.sourceUrl)
                .onSuccess { audioUrl: String ->
                    val media3Meta = Media3Metadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.authorOrSite)
                        .apply {
                            track.thumbnailUrl?.takeIf { it.startsWith("http") }?.let { thumb ->
                                setArtworkUri(Uri.parse(thumb))
                            }
                        }
                        .build()
                    val mediaItem = MediaItem.Builder()
                        .setUri(Uri.parse(audioUrl))
                        .setMediaId(track.sourceUrl)
                        .setMediaMetadata(media3Meta)
                        .build()

                    coordinationBus.onMusicPlaybackStarted()
                    player.setMediaItem(mediaItem)
                    player.prepare()
                    player.play()
                    _state.update { it: MusicPlaybackState ->
                        it.copy(
                            currentIndex = index,
                            positionMillis = 0L,
                            isPlaying = true,
                            durationMillis = track.durationSeconds.coerceAtLeast(0L) * 1000L
                        )
                    }
                    preloadNextTrack(index)
                }
                .onFailure { error: Throwable ->
                    DiagnosticLogger.record("MusicPlayer/NewPipe", "No se pudo resolver el audio", error)
                    _state.update { it: MusicPlaybackState ->
                        it.copy(isPlaying = false, errorMessage = error.message ?: "No se pudo reproducir")
                    }
                }
        }
    }

    private fun preloadNextTrack(currentIndex: Int) {
        val nextTrack = _state.value.queue.getOrNull(currentIndex + 1) ?: return
        preloadJob?.cancel()
        preloadJob = scope.launch(Dispatchers.IO) {
            newPipeMediaEngine.resolveAudioUrl(nextTrack.sourceUrl)
                .onSuccess { audioUrl: String ->
                    mediaCache.prefetchUrl(audioUrl, maxPrefetchBytes = 768_000L)
                }
        }
    }

    private fun pickRandomNextIndex(size: Int, current: Int): Int {
        if (size <= 1) return 0
        var candidate = Random.nextInt(size)
        if (candidate == current) {
            candidate = (current + 1) % size
        }
        return candidate
    }

    fun release() {
        sleepTimerJob?.cancel()
        resolveJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        scope.cancel()
    }
}
