package com.cdgapp.plexoh.ui.components

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.playback.LibVlcVideoSupport
import com.cdgapp.plexoh.data.playback.LocalStreamHeaderProxy
import com.cdgapp.plexoh.data.playback.PreparedLibVlcMedia
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

@Composable
internal fun LibVlcVideoPlayerPanel(
    items: List<LibraryItem>,
    initialIndex: Int,
    headers: Map<String, String>,
    playbackSpeed: Float,
    isInPipMode: Boolean,
    onActiveItemChanged: (LibraryItem) -> Unit,
    onError: (String) -> Unit,
    resolveUri: (LibraryItem) -> Uri
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val currentIndexState = remember(items, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    }
    var currentIndex by currentIndexState
    val currentItem = items.getOrNull(currentIndex) ?: return

    LaunchedEffect(currentItem) {
        onActiveItemChanged(currentItem)
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember { mutableLongStateOf(0L) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }
    var controlsVisible by remember { mutableStateOf(true) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var gestureHudIcon by remember { mutableStateOf<String?>(null) }
    var videoBoxSize by remember { mutableStateOf(IntSize.Zero) }

    val hwDecoderState = remember(currentItem.id) { mutableStateOf(true) }
    val reloadAttemptState = remember(currentItem.id) { mutableIntStateOf(0) }

    val latestItems by rememberUpdatedState(items)
    val latestCurrentItem by rememberUpdatedState(currentItem)
    val latestOnError by rememberUpdatedState(onError)
    val latestCurrentIndexState by rememberUpdatedState(currentIndexState)
    val latestHwDecoderState by rememberUpdatedState(hwDecoderState)
    val latestReloadAttemptState by rememberUpdatedState(reloadAttemptState)

    val needsProxy = remember(headers) {
        headers.keys.any { key ->
            key.equals("Cookie", ignoreCase = true) ||
                key.equals("Authorization", ignoreCase = true) ||
                key.equals("Origin", ignoreCase = true)
        }
    }
    val headerProxy = remember(headers, needsProxy) {
        if (needsProxy) LocalStreamHeaderProxy(headers) else null
    }
    val libVLC = remember(context) { LibVlcVideoSupport.createLibVlc(context) }
    val mediaPlayer = remember(libVLC) { MediaPlayer(libVLC) }
    val activePreparedRef = remember { AtomicReference<PreparedLibVlcMedia?>(null) }
    var attachedLayout by remember { mutableStateOf<VLCVideoLayout?>(null) }

    LaunchedEffect(gestureHudText) {
        if (gestureHudText != null) {
            delay(1_000L)
            gestureHudText = null
            gestureHudIcon = null
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, isInPipMode) {
        if (controlsVisible && isPlaying && !isInPipMode) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    DisposableEffect(lifecycleOwner, mediaPlayer, libVLC, headerProxy) {
        mediaPlayer.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    mainHandler.post {
                        isPlaying = true
                        isBuffering = false
                        val len = mediaPlayer.length
                        if (len > 0L) totalDurationMs = len
                    }
                }
                MediaPlayer.Event.Paused -> {
                    mainHandler.post { isPlaying = false }
                }
                MediaPlayer.Event.Buffering -> {
                    val pct = event.buffering
                    mainHandler.post { isBuffering = pct < 99.5f && !mediaPlayer.isPlaying }
                }
                MediaPlayer.Event.TimeChanged -> {
                    val time = event.timeChanged.coerceAtLeast(0L)
                    mainHandler.post {
                        currentTimeMs = time
                        val len = mediaPlayer.length
                        if (len > 0L) totalDurationMs = len
                        if (!isUserSeeking && totalDurationMs > 0L) {
                            seekSliderValue = (time.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                        }
                    }
                }
                MediaPlayer.Event.LengthChanged -> {
                    val len = event.lengthChanged.coerceAtLeast(0L)
                    mainHandler.post { totalDurationMs = len }
                }
                MediaPlayer.Event.EndReached -> {
                    mainHandler.post {
                        isPlaying = false
                        val idxState = latestCurrentIndexState
                        if (idxState.intValue + 1 < latestItems.size) {
                            idxState.intValue += 1
                        }
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    mainHandler.post {
                        val hwState = latestHwDecoderState
                        if (hwState.value) {
                            hwState.value = false
                            latestReloadAttemptState.intValue += 1
                            isBuffering = true
                            DiagnosticLogger.record(
                                "VideoPlayer/LibVLC",
                                "Codec HW falló para ${latestCurrentItem.title}; reintentando en software"
                            )
                        } else {
                            isBuffering = false
                            isPlaying = false
                            DiagnosticLogger.record(
                                "VideoPlayer/LibVLC",
                                "Error reproduciendo ${latestCurrentItem.title}"
                            )
                            latestOnError("No se pudo reproducir el video con LibVLC")
                        }
                    }
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (!isInPipMode) {
                        runCatching { mediaPlayer.pause() }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mediaPlayer.setEventListener(null)
            runCatching { mediaPlayer.stop() }
            activePreparedRef.getAndSet(null)?.releaseResources()
            runCatching {
                if (attachedLayout != null) {
                    mediaPlayer.detachViews()
                    attachedLayout = null
                }
            }
            runCatching { mediaPlayer.release() }
            runCatching { libVLC.release() }
            runCatching { headerProxy?.close() }
        }
    }

    LaunchedEffect(playbackSpeed) {
        runCatching { mediaPlayer.rate = playbackSpeed }
    }

    LaunchedEffect(
        currentItem.id,
        currentItem.filePath,
        currentItem.sourceUrl,
        headers,
        reloadAttemptState.intValue
    ) {
        isBuffering = true
        currentTimeMs = 0L
        totalDurationMs = 0L
        seekSliderValue = 0f

        runCatching {
            mediaPlayer.stop()
            activePreparedRef.getAndSet(null)?.releaseResources()
            val uri = resolveUri(currentItem)
            val prepared = LibVlcVideoSupport.prepareMedia(
                context = context,
                libVLC = libVLC,
                uri = uri,
                headers = headers,
                proxy = headerProxy,
                loopForever = false,
                hwDecoderEnabled = hwDecoderState.value
            )
            activePreparedRef.set(prepared)
            mediaPlayer.media = prepared.media

            currentItem.subtitlePath?.takeIf { it.isNotBlank() }?.let { subPath ->
                val subUri = if (subPath.startsWith("content://", true)) {
                    Uri.parse(subPath)
                } else {
                    Uri.fromFile(File(subPath))
                }
                mediaPlayer.addSlave(IMedia.Slave.Type.Subtitle, subUri, true)
            }

            mediaPlayer.rate = playbackSpeed
            mediaPlayer.play()
        }.onFailure { err ->
            isBuffering = false
            DiagnosticLogger.record("VideoPlayer/LibVLC", "Error preparando video", err)
            onError("Error al iniciar video: ${err.localizedMessage ?: "desconocido"}")
        }
    }

    val containerModifier = if (isInPipMode) {
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .onSizeChanged { videoBoxSize = it }
            .pointerInput(videoBoxSize) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        val isRight = offset.x > videoBoxSize.width / 2f
                        val delta = if (isRight) 10_000L else -10_000L
                        val maxLen = totalDurationMs.coerceAtLeast(mediaPlayer.length).coerceAtLeast(0L)
                        val baseTime = mediaPlayer.time.coerceAtLeast(currentTimeMs)
                        val nextPos = if (maxLen > 0L) {
                            (baseTime + delta).coerceIn(0L, maxLen)
                        } else {
                            (baseTime + delta).coerceAtLeast(0L)
                        }
                        runCatching { mediaPlayer.time = nextPos }
                        currentTimeMs = nextPos
                        gestureHudIcon = if (isRight) "FWD" else "REW"
                        gestureHudText = if (isRight) "+10s" else "-10s"
                    }
                )
            }
            .pointerInput(videoBoxSize) {
                var dragAccumY = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragAccumY = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumY += dragAmount
                        val width = videoBoxSize.width.coerceAtLeast(1)
                        val height = videoBoxSize.height.coerceAtLeast(1)
                        val isLeft = change.position.x < width * 0.45f
                        val isRight = change.position.x > width * 0.55f
                        if (isLeft && activity != null) {
                            val lp = activity.window.attributes
                            val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                            val delta = -dragAmount / height.toFloat()
                            val next = (current + delta).coerceIn(0.05f, 1.0f)
                            lp.screenBrightness = next
                            activity.window.attributes = lp
                            gestureHudIcon = "BRIGHTNESS"
                            gestureHudText = "Brillo ${(next * 100).toInt()}%"
                        } else if (isRight && audioManager != null) {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val stepPx = height / (maxVol.toFloat() * 1.4f)
                            if (kotlin.math.abs(dragAccumY) >= stepPx) {
                                val step = if (dragAccumY < 0f) 1 else -1
                                dragAccumY = 0f
                                val nextVol = (curVol + step).coerceIn(0, maxVol)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                val pct = ((nextVol * 100f) / maxVol).toInt()
                                gestureHudIcon = "VOLUME"
                                gestureHudText = "Volumen $pct%"
                            }
                        }
                    }
                )
            }
    }

    Box(modifier = containerModifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VLCVideoLayout(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    if (attachedLayout !== this) {
                        if (attachedLayout != null) runCatching { mediaPlayer.detachViews() }
                        runCatching {
                            mediaPlayer.attachViews(this, null, true, false)
                            attachedLayout = this
                        }
                    }
                }
            },
            update = { view ->
                if (attachedLayout !== view) {
                    if (attachedLayout != null) runCatching { mediaPlayer.detachViews() }
                    runCatching {
                        mediaPlayer.attachViews(view, null, true, false)
                        attachedLayout = view
                    }
                }
            },
            onRelease = { view ->
                if (attachedLayout === view) {
                    runCatching { mediaPlayer.detachViews() }
                    attachedLayout = null
                }
            }
        )

        if (isBuffering && !isInPipMode) {
            CircularProgressIndicator(
                color = PlexohColors.ElectricCyan,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        if (!isInPipMode) {
            AnimatedVisibility(
                visible = controlsVisible || !isPlaying,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.25f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.78f)
                                )
                            )
                        )
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (items.size > 1) {
                            IconButton(
                                onClick = {
                                    if (currentIndex > 0) currentIndex -= 1
                                },
                                enabled = currentIndex > 0,
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                            ) {
                                Icon(
                                    Icons.Rounded.SkipPrevious,
                                    contentDescription = "Anterior",
                                    tint = if (currentIndex > 0) Color.White else Color.White.copy(alpha = 0.35f)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                runCatching {
                                    if (mediaPlayer.isPlaying) {
                                        mediaPlayer.pause()
                                        isPlaying = false
                                    } else {
                                        mediaPlayer.play()
                                        isPlaying = true
                                    }
                                }
                            },
                            modifier = Modifier
                                .size(56.dp)
                                .background(PlexohColors.ElectricCyan, CircleShape)
                                .testTag("vlc_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                tint = PlexohColors.OnCyan,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        if (items.size > 1) {
                            IconButton(
                                onClick = {
                                    if (currentIndex + 1 < items.size) currentIndex += 1
                                },
                                enabled = currentIndex + 1 < items.size,
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                            ) {
                                Icon(
                                    Icons.Rounded.SkipNext,
                                    contentDescription = "Siguiente",
                                    tint = if (currentIndex + 1 < items.size) Color.White else Color.White.copy(alpha = 0.35f)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Slider(
                            value = seekSliderValue,
                            onValueChange = { frac ->
                                isUserSeeking = true
                                seekSliderValue = frac
                            },
                            onValueChangeFinished = {
                                val targetMs = (seekSliderValue * totalDurationMs).toLong().coerceAtLeast(0L)
                                runCatching { mediaPlayer.time = targetMs }
                                currentTimeMs = targetMs
                                isUserSeeking = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = PlexohColors.ElectricCyan,
                                activeTrackColor = PlexohColors.ElectricCyan,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                            )
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatPlayerTime(currentTimeMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                            Text(
                                text = "LibVLC • ${formatPlayerTime(totalDurationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                    }
                }
            }

            gestureHudText?.let { hud ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val icon = when (gestureHudIcon) {
                            "BRIGHTNESS" -> Icons.Rounded.Brightness6
                            "VOLUME" -> Icons.Rounded.VolumeUp
                            "FWD" -> Icons.Rounded.FastForward
                            else -> Icons.Rounded.FastRewind
                        }
                        Icon(icon, contentDescription = null, tint = PlexohColors.ElectricCyan)
                        Text(hud, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private fun formatPlayerTime(millis: Long): String {
    if (millis <= 0L) return "00:00"
    val totalSeconds = millis / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
