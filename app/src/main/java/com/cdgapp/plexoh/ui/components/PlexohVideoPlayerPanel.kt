package com.cdgapp.plexoh.ui.components

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
internal fun PlexohVideoPlayerPanel(
    items: List<LibraryItem>,
    initialIndex: Int,
    headers: Map<String, String>,
    playbackSpeed: Float,
    isInPipMode: Boolean,
    mediaCache: PlexohMediaCache,
    onActiveItemChanged: (LibraryItem) -> Unit,
    onError: (String) -> Unit,
    resolveUri: (LibraryItem) -> Uri,
    onCodecFallbackToLibVlc: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentIndex by remember(items, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    }
    val currentItem = items.getOrNull(currentIndex) ?: return

    LaunchedEffect(currentItem) { onActiveItemChanged(currentItem) }

    val exoPlayer = remember(headers) {
        // --- OBJETIVO 2: FIX EXYNOS VP9 ---
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredVideoMimeType("video/avc") // Prioridad H.264
                .build()
        }

        val dataSourceFactory = mediaCache.buildCacheDataSourceFactory(headers)
        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val isCodecOrContainerError =
                            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                                hasUnrecognizedInputFormatCause(error)
                        DiagnosticLogger.record("VideoPlayer/Media3", "Error Playback (${error.errorCodeName})", error)
                        if (isCodecOrContainerError) {
                            onCodecFallbackToLibVlc()
                        } else {
                            onError("Error de reproducción: ${error.localizedMessage}")
                        }
                    }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (currentMediaItemIndex < items.size) currentIndex = currentMediaItemIndex
                    }
                })
            }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember { mutableLongStateOf(0L) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var videoBoxSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(exoPlayer) {
        while (true) {
            isPlaying = exoPlayer.isPlaying
            isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
            if (!isUserSeeking) {
                currentTimeMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                totalDurationMs = exoPlayer.duration.coerceAtLeast(0L)
                if (totalDurationMs > 0) seekSliderValue = currentTimeMs.toFloat() / totalDurationMs.toFloat()
            }
            delay(500L)
        }
    }

    LaunchedEffect(items, initialIndex) {
        val mediaItems = items.map { MediaItem.Builder().setUri(resolveUri(it)).setMediaId(it.id).build() }
        exoPlayer.setMediaItems(mediaItems, initialIndex, 0L)
        exoPlayer.prepare()
    }

    LaunchedEffect(playbackSpeed) { exoPlayer.setPlaybackSpeed(playbackSpeed) }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!isInPipMode) exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> if (!isInPipMode) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    val containerModifier = if (isInPipMode) {
        Modifier.fillMaxSize().background(Color.Black)
    } else {
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
            .onSizeChanged { videoBoxSize = it }
            .pointerInput(videoBoxSize) {
                detectTapGestures(onTap = { controlsVisible = !controlsVisible }, onDoubleTap = { offset ->
                    val isRight = offset.x > videoBoxSize.width / 2f
                    val delta = if (isRight) 10_000L else -10_000L
                    val maxDuration = exoPlayer.duration
                    val target = if (maxDuration > 0L) {
                        (exoPlayer.currentPosition + delta).coerceIn(0L, maxDuration)
                    } else {
                        (exoPlayer.currentPosition + delta).coerceAtLeast(0L)
                    }
                    exoPlayer.seekTo(target)
                })
            }
    }

    Box(modifier = containerModifier) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { PlayerView(it).apply { useController = false; player = exoPlayer } })
        if (isBuffering && !isInPipMode) CircularProgressIndicator(color = PlexohColors.ElectricCyan, modifier = Modifier.align(Alignment.Center))

        if (!isInPipMode) {
            AnimatedVisibility(visible = controlsVisible || !isPlaying, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(0.3f), Color.Transparent, Color.Black.copy(0.8f))))) {
                    Row(modifier = Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { exoPlayer.seekToPreviousMediaItem() }, enabled = exoPlayer.hasPreviousMediaItem()) { Icon(Icons.Rounded.SkipPrevious, null, tint = Color.White) }
                        IconButton(onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() }, modifier = Modifier.size(64.dp).background(PlexohColors.ElectricCyan, CircleShape)) {
                            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = PlexohColors.OnCyan, modifier = Modifier.size(36.dp))
                        }
                        IconButton(onClick = { exoPlayer.seekToNextMediaItem() }, enabled = exoPlayer.hasNextMediaItem()) { Icon(Icons.Rounded.SkipNext, null, tint = Color.White) }
                    }
                    Column(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(12.dp)) {
                        Slider(value = seekSliderValue, onValueChange = { seekSliderValue = it; isUserSeeking = true }, onValueChangeFinished = { exoPlayer.seekTo((seekSliderValue * totalDurationMs).toLong()); isUserSeeking = false },
                            colors = SliderDefaults.colors(thumbColor = PlexohColors.ElectricCyan, activeTrackColor = PlexohColors.ElectricCyan))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatPlayerTime(currentTimeMs), style = MaterialTheme.typography.labelSmall, color = Color.White)
                            Text("Media3 • ${formatPlayerTime(totalDurationMs)}", style = MaterialTheme.typography.labelSmall, color = PlexohColors.ElectricCyan)
                        }
                    }
                }
            }
        }
    }
}

private fun hasUnrecognizedInputFormatCause(error: PlaybackException): Boolean {
    var cursor: Throwable? = error.cause
    var depth = 0
    while (cursor != null && depth < 8) {
        if (cursor is androidx.media3.exoplayer.source.UnrecognizedInputFormatException) {
            return true
        }
        cursor = cursor.cause
        depth++
    }
    return false
}

private fun formatPlayerTime(m: Long): String = String.format(Locale.US, "%02d:%02d", (m / 60000), (m % 60000 / 1000))
