package com.cdgapp.plexoh.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.ui.state.ActiveVideoRequest
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import java.io.File

@Composable
fun MediaPlayerDialog(
    item: LibraryItem,
    headers: Map<String, String> = emptyMap(),
    playlist: List<LibraryItem> = emptyList(),
    allowExternalShare: Boolean = true,
    onDismiss: () -> Unit,
    onError: (String) -> Unit,
    onCastClick: ((LibraryItem) -> Unit)? = null
) {
    val coordinator = LocalActivityCoordinator.current ?: return
    val request = remember(item, headers, playlist, allowExternalShare, onCastClick) {
        ActiveVideoRequest(
            item = item,
            headers = headers,
            playlist = playlist,
            allowExternalShare = allowExternalShare,
            onDismiss = onDismiss,
            onError = onError,
            onCastClick = onCastClick
        )
    }

    LaunchedEffect(request) {
        coordinator.showVideoPlayer(request)
    }

    DisposableEffect(item.id) {
        onDispose {
            if (coordinator.activeVideoRequest.value?.item?.id == item.id) {
                coordinator.hideVideoPlayer()
            }
        }
    }
}

@Composable
fun PlexohVideoPlayerOverlay(
    request: ActiveVideoRequest,
    mediaCache: PlexohMediaCache,
    activityCoordinator: PlexohActivityCoordinator
) {
    val context = LocalContext.current
    val isInPipMode by activityCoordinator.isInPipMode.collectAsStateWithLifecycle()

    BackHandler(enabled = !isInPipMode) {
        request.onDismiss()
    }

    val items = remember(request.item, request.playlist) {
        if (request.playlist.isNotEmpty()) request.playlist else listOf(request.item)
    }
    val startIndex = remember(request.item, items) {
        items.indexOfFirst { it.id == request.item.id }.coerceAtLeast(0)
    }
    var activeItem by remember(request.item) { mutableStateOf(request.item) }
    
    // Mejorada detección de audio para soportar Music Hub
    val isAudioOnly = remember(activeItem) {
        val path = activeItem.filePath.lowercase()
        activeItem.category == MediaCategory.AUDIO || 
        path.endsWith(".mp3") || 
        path.endsWith(".m4a") || 
        path.endsWith(".flac") || 
        path.endsWith(".wav") ||
        activeItem.platform.equals("MUSIC_HUB", ignoreCase = true)
    }

    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var forceLibVlcFallback by remember(request.item.id) { mutableStateOf(false) }

    if (isInPipMode && !isAudioOnly) {
        if (forceLibVlcFallback) {
            LibVlcVideoPlayerPanel(
                items = items,
                initialIndex = startIndex,
                headers = request.headers,
                playbackSpeed = playbackSpeed,
                isInPipMode = true,
                onActiveItemChanged = { activeItem = it },
                onError = request.onError,
                resolveUri = ::resolvePlayableUri
            )
        } else {
            PlexohVideoPlayerPanel(
                items = items,
                initialIndex = startIndex,
                headers = request.headers,
                playbackSpeed = playbackSpeed,
                isInPipMode = true,
                mediaCache = mediaCache,
                onActiveItemChanged = { activeItem = it },
                onError = request.onError,
                resolveUri = ::resolvePlayableUri,
                onCodecFallbackToLibVlc = { forceLibVlcFallback = true }
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .statusBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            shape = RoundedCornerShape(20.dp),
            color = PlexohColors.SurfaceCard,
            border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeItem.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = PlexohColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeItem.resolutionOrCodec} • ${activeItem.sizeLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            Surface(
                                onClick = { showSpeedMenu = true },
                                shape = RoundedCornerShape(10.dp),
                                color = PlexohColors.SurfaceElevated,
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                modifier = Modifier.testTag("player_speed_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Speed,
                                        contentDescription = "Velocidad",
                                        tint = PlexohColors.ElectricCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "${playbackSpeed}x",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = PlexohColors.TextPrimary
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showSpeedMenu,
                                onDismissRequest = { showSpeedMenu = false },
                                modifier = Modifier.background(PlexohColors.SurfaceElevated)
                            ) {
                                listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text("${speed}x", color = PlexohColors.TextPrimary) },
                                        onClick = {
                                            playbackSpeed = speed
                                            showSpeedMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        if (!isAudioOnly) {
                            request.onCastClick?.let { onCast ->
                                IconButton(
                                    onClick = { onCast(activeItem) },
                                    modifier = Modifier.testTag("player_cast_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Cast,
                                        contentDescription = "Transmitir a TV",
                                        tint = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                            IconButton(
                                onClick = { activityCoordinator.requestEnterPip() },
                                modifier = Modifier.testTag("player_pip_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "Picture in Picture",
                                    tint = PlexohColors.ElectricCyan
                                )
                            }
                        }
                        IconButton(
                            onClick = request.onDismiss,
                            modifier = Modifier.testTag("player_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cerrar",
                                tint = PlexohColors.TextSecondary
                            )
                        }
                    }
                }

                if (isAudioOnly) {
                    AudioOnlyMedia3Panel(
                        items = items,
                        startIndex = startIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        mediaCache = mediaCache,
                        onError = request.onError
                    )
                } else if (forceLibVlcFallback) {
                    LibVlcVideoPlayerPanel(
                        items = items,
                        initialIndex = startIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        isInPipMode = false,
                        onActiveItemChanged = { activeItem = it },
                        onError = request.onError,
                        resolveUri = ::resolvePlayableUri
                    )
                } else {
                    PlexohVideoPlayerPanel(
                        items = items,
                        initialIndex = startIndex,
                        headers = request.headers,
                        playbackSpeed = playbackSpeed,
                        isInPipMode = false,
                        mediaCache = mediaCache,
                        onActiveItemChanged = { activeItem = it },
                        onError = request.onError,
                        resolveUri = ::resolvePlayableUri,
                        onCodecFallbackToLibVlc = { forceLibVlcFallback = true }
                    )
                }

                if (request.allowExternalShare) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { openExternally(context, activeItem, request.onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.ElectricCyan
                            )
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Abrir externo")
                        }

                        OutlinedButton(
                            onClick = { shareFile(context, activeItem, request.onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Compartir")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun AudioOnlyMedia3Panel(
    items: List<LibraryItem>,
    startIndex: Int,
    headers: Map<String, String>,
    playbackSpeed: Float,
    mediaCache: PlexohMediaCache,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val mediaItems = remember(items) {
        items.map { target ->
            MediaItem.Builder()
                .setUri(resolvePlayableUri(target))
                .setMediaId(target.id)
                .build()
        }
    }

    val exoPlayer = remember(mediaItems, headers) {
        val dataSourceFactory = mediaCache.buildCacheDataSourceFactory(headers)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                setMediaItems(mediaItems, startIndex, 0L)
                prepare()
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        DiagnosticLogger.record("AudioPlayer/Media3", "Error de reproducción", error)
                        onError("Error de audio: ${error.localizedMessage}")
                    }
                })
            }
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .background(PlexohColors.ElectricCyanContainer, CircleShape)
                    .border(BorderStroke(2.dp, PlexohColors.ElectricCyan), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan,
                    modifier = Modifier.size(48.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                        useController = true
                        controllerShowTimeoutMs = 0
                        setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                        // Customize player view colors to match theme if possible via XML or just keep standard
                    }
                },
                update = { view ->
                    if (view.player != exoPlayer) view.player = exoPlayer
                }
            )
        }
    }
}

private fun resolvePlayableUri(item: LibraryItem): Uri {
    val path = item.filePath
    if (path.startsWith("content://", ignoreCase = true) ||
        path.startsWith("http://", ignoreCase = true) ||
        path.startsWith("https://", ignoreCase = true)
    ) {
        return Uri.parse(path)
    }
    val file = File(path)
    return if (path.isNotBlank() && file.exists()) {
        Uri.fromFile(file)
    } else {
        Uri.parse(item.sourceUrl)
    }
}

private fun shareUriForFile(context: Context, item: LibraryItem): Uri? {
    val path = item.filePath
    if (path.startsWith("content://", ignoreCase = true)) {
        return Uri.parse(path)
    }
    val file = File(path)
    if (!file.exists()) return null
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun mimeTypeFor(item: LibraryItem): String = when (item.category) {
    MediaCategory.AUDIO -> "audio/*"
    MediaCategory.VIDEO -> "video/*"
    MediaCategory.BATCH -> "*/*"
}

private fun openExternally(context: Context, item: LibraryItem, onError: (String) -> Unit) {
    val uri = shareUriForFile(context, item) ?: run {
        onError("Archivo local no encontrado en el dispositivo")
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeTypeFor(item))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Abrir con")) }
        .onFailure { onError("No hay una aplicación compatible para abrir el archivo") }
}

private fun shareFile(context: Context, item: LibraryItem, onError: (String) -> Unit) {
    val uri = shareUriForFile(context, item) ?: run {
        onError("Archivo local no encontrado para compartir")
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeTypeFor(item)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Compartir archivo")) }
        .onFailure { onError("No se pudo compartir el archivo") }
}
