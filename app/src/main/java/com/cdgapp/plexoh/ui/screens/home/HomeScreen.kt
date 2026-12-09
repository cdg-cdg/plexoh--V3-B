package com.cdgapp.plexoh.ui.screens.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cdgapp.plexoh.capture.CaptureModeService
import com.cdgapp.plexoh.domain.model.DownloadStatus
import com.cdgapp.plexoh.ui.components.MusicMiniPlayerBar
import com.cdgapp.plexoh.ui.components.MusicHubSheet
import com.cdgapp.plexoh.ui.components.QualitySelectorSheet
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    onOpenBatchDownloads: () -> Unit,
    onOpenMediaSniffer: () -> Unit,
    onOpenShorts: () -> Unit = {},
    onOpenFullMusicPlayer: () -> Unit = {},
    onOpenCaptureQueue: () -> Unit = {},
    onOpenBrowserSearch: (String) -> Unit = {},
    onOpenShieldSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCastPicker: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isAdBlockEnabled by viewModel.isAdBlockEnabled.collectAsStateWithLifecycle()
    val showClipboardCard by viewModel.showClipboardCard.collectAsStateWithLifecycle()
    val shortcuts by viewModel.homeShortcuts.collectAsStateWithLifecycle()
    val allFavorites by viewModel.allFavorites.collectAsStateWithLifecycle()
    val musicPlayback by viewModel.musicPlaybackController.state.collectAsStateWithLifecycle()
    val youtubePlayback by viewModel.youtubeHubPlaybackManager.state.collectAsStateWithLifecycle()
    val youtubeHubSettings by viewModel.youtubeHubSettings.collectAsStateWithLifecycle()
    val playlistNames by viewModel.musicPlaylistNames.collectAsStateWithLifecycle()
    val capturePendingCount by viewModel.capturePendingCount.collectAsStateWithLifecycle()
    val captureModeEnabled by viewModel.captureModeEnabled.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val completedItems by viewModel.completedItems.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val activityCoordinator = LocalActivityCoordinator.current
    LaunchedEffect(youtubePlayback.nowPlaying, youtubeHubSettings.pictureInPicture) {
        activityCoordinator?.setCanEnterPipOnLeave(
            youtubePlayback.nowPlaying != null && youtubeHubSettings.pictureInPicture
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.setCaptureModeEnabled(true)
            CaptureModeService.start(context)
            viewModel.notifyMessage("Modo Captura activo")
        } else {
            viewModel.setCaptureModeEnabled(false)
        }
    }

    fun toggleCaptureMode(enable: Boolean) {
        if (!enable) {
            viewModel.setCaptureModeEnabled(false)
            CaptureModeService.stop(context)
            return
        }
        val needsPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        if (needsPerm) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setCaptureModeEnabled(true)
            CaptureModeService.start(context)
        }
    }

    fun refreshClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
        viewModel.updateClipboardCandidate(text)
    }

    DisposableEffect(lifecycleOwner) {
        refreshClipboard()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshClipboard()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Header y Barra de URL
            HomeHeader(
                isAdBlockEnabled = isAdBlockEnabled,
                onToggleAdBlock = viewModel::toggleAdBlock,
                onOpenShield = onOpenShieldSettings,
                onOpenSettings = onOpenSettings
            )

            LinkInputBar(
                value = uiState.searchInput,
                isAnalyzing = uiState.isAnalyzing,
                capturePendingCount = capturePendingCount,
                onValueChange = viewModel::onSearchInputChange,
                onPasteClick = {
                    refreshClipboard()
                    uiState.clipboardUrl?.let(viewModel::onSearchInputChange)
                },
                onAnalyzeClick = {
                    val trimmed = uiState.searchInput.trim()
                    if (viewModel.isUrlOrDomain(trimmed)) viewModel.analyzeUrl(trimmed)
                    else if (trimmed.isNotBlank()) onOpenBrowserSearch(trimmed)
                },
                onOpenCaptureQueue = onOpenCaptureQueue
            )

            AnimatedVisibility(visible = showClipboardCard && !uiState.clipboardUrl.isNullOrBlank()) {
                ClipboardSmartCard(
                    detectedUrl = uiState.clipboardUrl.orEmpty(),
                    metadata = uiState.clipboardMetadata,
                    maxQualityLabel = uiState.clipboardMaxQualityLabel,
                    isAnalyzingClipboard = uiState.isAnalyzingClipboard,
                    isAnalyzing = uiState.isAnalyzing,
                    onBestDownload = viewModel::downloadClipboardBestNow,
                    onPickQuality = viewModel::openClipboardQualityPicker
                )
            }

            // 2. Sección "Hubs Multimedia"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HubCard(
                    modifier = Modifier.weight(1f),
                    title = "YouTube Hub",
                    subtitle = "Sin anuncios ni sponsors",
                    icon = Icons.Rounded.PlayCircleFilled,
                    color = Color(0xFFFF0000),
                    onClick = onOpenShorts
                )
                HubCard(
                    modifier = Modifier.weight(1f),
                    title = "Music Hub",
                    subtitle = "FLAC / WAV / MP3",
                    icon = Icons.Rounded.MusicNote,
                    color = PlexohColors.ElectricCyan,
                    onClick = { viewModel.openMusicSearch(true) }
                )
            }

            // 3. Carrusel Dinámico 3 en 1
            CarouselSection(
                musicPlayback = musicPlayback,
                playbackController = viewModel.musicPlaybackController,
                youtubePlayback = youtubePlayback,
                youtubePlaybackManager = viewModel.youtubeHubPlaybackManager,
                activeDownloads = activeDownloads,
                completedItems = completedItems,
                systemStatus = uiState.systemStatus,
                onBackToPlayer = onOpenFullMusicPlayer,
                onOpenYouTubeVideo = onOpenShorts,
                onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                allowPictureInPicture = youtubeHubSettings.pictureInPicture
            )

            // 4. Sección "Sitios Favoritos"
            FavoriteSitesSection(
                shortcuts = shortcuts,
                onNavigate = onOpenBrowserSearch,
                onAddClick = { viewModel.openAddShortcutDialog() },
                onManageClick = { viewModel.setFavoritesManagerVisible(true) }
            )

            // 5. Pestaña Desplegable "Herramientas de Sistema"
            ToolsAccordion(
                expanded = uiState.toolsExpanded,
                onToggle = { viewModel.setToolsExpanded(!uiState.toolsExpanded) },
                isScreencastEnabled = viewModel.isScreencastEnabled,
                onOpenBatchDownloads = onOpenBatchDownloads,
                onOpenMediaSniffer = onOpenMediaSniffer,
                onOpenShieldSettings = onOpenShieldSettings,
                onOpenSettings = onOpenSettings,
                onScreencastClick = onOpenCastPicker
            )
        }
    }

    // Sheets y Diálogos existentes (conservados)
    if (uiState.showMusicSearch) {
        MusicHubSheet(
            query = uiState.musicSearchInput,
            results = uiState.musicSearchResults,
            isSearching = uiState.isSearchingMusic,
            isLoadingMore = uiState.isLoadingMoreMusic,
            hasMoreResults = uiState.musicNextPageToken != null,
            history = uiState.musicSearchHistory,
            selectedIds = uiState.selectedMusicIds,
            selectionMode = uiState.musicSelectionMode,
            playbackState = musicPlayback,
            playbackController = viewModel.musicPlaybackController,
            onQueryChange = viewModel::onMusicSearchInputChange,
            onSearch = viewModel::searchMusic,
            onLoadMore = viewModel::loadMoreMusic,
            onSelectSuggestedQuery = viewModel::searchMusicQuery,
            onClearQuery = { viewModel.onMusicSearchInputChange("") },
            onDownload = viewModel::enqueueMusicDownload,
            onToggleSelection = viewModel::toggleMusicSelection,
            onToggleSelectionMode = viewModel::toggleMusicSelectionMode,
            onToggleSelectAll = viewModel::toggleSelectAllMusic,
            onPlayTrack = viewModel.musicPlaybackController::playQueue,
            onTogglePlayback = viewModel.musicPlaybackController::togglePlayback,
            onAddToPlaylist = { viewModel.openMusicPlaylistDialog(listOf(it)) },
            onDownloadSelected = viewModel::downloadSelectedMusic,
            onAddSelectedToPlaylist = {
                val selected = uiState.musicSearchResults.filter { it.sourceUrl in uiState.selectedMusicIds }
                viewModel.openMusicPlaylistDialog(selected)
            },
            onDismiss = { viewModel.openMusicSearch(false) }
        )
    }

    if (uiState.showMusicPlaylistDialog) {
        MusicPlaylistDialog(
            playlistNames = playlistNames,
            onDismiss = viewModel::dismissMusicPlaylistDialog,
            onSelectPlaylist = viewModel::addMusicTracksToPlaylist
        )
    }

    if (uiState.showFavoritesManager) {
        HomeFavoritesSheet(
            favorites = allFavorites,
            onOpenSite = { site ->
                viewModel.setFavoritesManagerVisible(false)
                onOpenBrowserSearch(site.url)
            },
            onTogglePin = viewModel::toggleFavoritePinOnHome,
            onDelete = { site -> viewModel.deleteShortcut(site.id) },
            onAddNew = {
                viewModel.setFavoritesManagerVisible(false)
                viewModel.openAddShortcutDialog()
            },
            onDismiss = { viewModel.setFavoritesManagerVisible(false) }
        )
    }

    if (uiState.showAddShortcutDialog) {
        AddShortcutDialog(
            onDismiss = viewModel::dismissAddShortcutDialog,
            onSave = viewModel::addShortcut
        )
    }

    uiState.extractedMetadata?.let { metadata ->
        key(metadata.sourceUrl) {
            QualitySelectorSheet(
                title = metadata.title,
                subtitle = metadata.sourceUrl,
                audioOptions = emptyList(),
                videoOptions = metadata.videoOptions,
                onSelectOption = { option -> viewModel.enqueueFormat(metadata, option) },
                onDismiss = viewModel::dismissMetadataSheet
            )
        }
    }
}

@Composable
private fun HomeHeader(
    isAdBlockEnabled: Boolean,
    onToggleAdBlock: (Boolean) -> Unit,
    onOpenShield: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Plexoh",
            style = MaterialTheme.typography.headlineMedium,
            color = PlexohColors.TextPrimary,
            fontWeight = FontWeight.Black
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = CircleShape,
                color = if (isAdBlockEnabled) PlexohColors.ElectricCyanContainer else PlexohColors.SurfaceCard,
                border = BorderStroke(1.dp, if (isAdBlockEnabled) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle),
                modifier = Modifier.clickable(onClick = onOpenShield)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.Shield, null,
                        tint = if (isAdBlockEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        if (isAdBlockEnabled) "ADBLOCK ON" else "ADBLOCK OFF",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isAdBlockEnabled) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                    )
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, "Ajustes", tint = PlexohColors.ElectricCyan)
            }
        }
    }
}

@Composable
private fun LinkInputBar(
    value: String,
    isAnalyzing: Boolean,
    capturePendingCount: Int,
    onValueChange: (String) -> Unit,
    onPasteClick: () -> Unit,
    onAnalyzeClick: () -> Unit,
    onOpenCaptureQueue: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PlexohColors.SurfaceCard,
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Buscar o pegar enlace...", color = PlexohColors.TextSecondary, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = PlexohColors.ElectricCyan) },
                trailingIcon = {
                    IconButton(onClick = onPasteClick) {
                        Icon(Icons.Rounded.ContentPaste, "Pegar", tint = PlexohColors.TextSecondary)
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onAnalyzeClick() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = PlexohColors.TextPrimary,
                    unfocusedTextColor = PlexohColors.TextPrimary
                )
            )

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onOpenCaptureQueue) {
                    BadgedBox(badge = {
                        if (capturePendingCount > 0) Badge(containerColor = PlexohColors.ElectricCyan) { Text(capturePendingCount.toString()) }
                    }) {
                        Icon(Icons.Rounded.NotificationsActive, "Cola", tint = if (capturePendingCount > 0) PlexohColors.ElectricCyan else PlexohColors.TextSecondary)
                    }
                }

                Button(
                    onClick = onAnalyzeClick,
                    enabled = !isAnalyzing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan, contentColor = PlexohColors.OnCyan),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    if (isAnalyzing) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = PlexohColors.OnCyan)
                    else Text("Analizar", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HubCard(
    modifier: Modifier,
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.height(100.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, color.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.height(4.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
        }
    }
}

@Composable
private fun CarouselSection(
    musicPlayback: com.cdgapp.plexoh.data.playback.MusicPlaybackState,
    playbackController: com.cdgapp.plexoh.data.playback.MusicPlaybackController,
    youtubePlayback: com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackState,
    youtubePlaybackManager: com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager,
    activeDownloads: List<com.cdgapp.plexoh.domain.model.DownloadProgress>,
    completedItems: List<com.cdgapp.plexoh.domain.model.LibraryItem>,
    systemStatus: SystemStatusInfo,
    onBackToPlayer: () -> Unit,
    onOpenYouTubeVideo: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    allowPictureInPicture: Boolean
) {
    val pagerState = rememberPagerState(pageCount = { 3 })
    
    // Auto-switch to playback if starts
    LaunchedEffect(musicPlayback.isPlaying) {
        if (musicPlayback.isPlaying) pagerState.animateScrollToPage(0)
    }
    LaunchedEffect(youtubePlayback.nowPlaying) {
        if (youtubePlayback.nowPlaying != null) pagerState.animateScrollToPage(0)
    }
    // Auto-switch to downloads if starts
    LaunchedEffect(activeDownloads.isNotEmpty()) {
        if (activeDownloads.isNotEmpty()) pagerState.animateScrollToPage(1)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(140.dp)
        ) { page ->
            Card(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
            ) {
                when (page) {
                    0 -> PlayerPage(
                        state = musicPlayback,
                        playbackController = playbackController,
                        youtubePlayback = youtubePlayback,
                        youtubePlaybackManager = youtubePlaybackManager,
                        onBackToMusic = onBackToPlayer,
                        onOpenYouTubeVideo = onOpenYouTubeVideo,
                        onEnterPictureInPicture = onEnterPictureInPicture,
                        allowPictureInPicture = allowPictureInPicture
                    )
                    1 -> DownloadsPage(activeDownloads, completedItems)
                    2 -> SystemPage(systemStatus)
                }
            }
        }
        
        Row(
            Modifier.fillMaxWidth().height(8.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            repeat(3) { iteration ->
                val color = if (pagerState.currentPage == iteration) PlexohColors.ElectricCyan else PlexohColors.TextSecondary.copy(alpha = 0.3f)
                Box(modifier = Modifier.padding(horizontal = 4.dp).size(6.dp).background(color, CircleShape))
            }
        }
    }
}

@UnstableApi
@Composable
private fun PlayerPage(
    state: com.cdgapp.plexoh.data.playback.MusicPlaybackState,
    playbackController: com.cdgapp.plexoh.data.playback.MusicPlaybackController,
    youtubePlayback: com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackState,
    youtubePlaybackManager: com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager,
    onBackToMusic: () -> Unit,
    onOpenYouTubeVideo: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    allowPictureInPicture: Boolean
) {
    val video = youtubePlayback.nowPlaying
    if (video != null) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        player = youtubePlaybackManager.player
                    }
                },
                update = { it.player = youtubePlaybackManager.player }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            video.title,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(video.author, color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(onClick = youtubePlaybackManager::togglePlayback) {
                        Icon(
                            if (youtubePlayback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            "Reproducir o pausar",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                    IconButton(onClick = { youtubePlaybackManager.player.seekTo((youtubePlaybackManager.player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                        Icon(Icons.Rounded.Replay10, "Retroceder 10 segundos", tint = Color.White)
                    }
                    IconButton(onClick = {
                        val duration = youtubePlaybackManager.player.duration
                        val target = youtubePlaybackManager.player.currentPosition + 10_000L
                        youtubePlaybackManager.player.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
                    }) {
                        Icon(Icons.Rounded.Forward10, "Avanzar 10 segundos", tint = Color.White)
                    }
                    IconButton(onClick = onOpenYouTubeVideo) {
                        Icon(Icons.Rounded.OpenInFull, "Volver al video", tint = Color.White)
                    }
                    if (allowPictureInPicture) {
                        IconButton(onClick = onEnterPictureInPicture) {
                            Icon(Icons.Rounded.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White)
                        }
                    }
                }
            }
            if (youtubePlayback.durationMillis > 0L) {
                LinearProgressIndicator(
                    progress = {
                        (youtubePlayback.positionMillis.toFloat() /
                            youtubePlayback.durationMillis).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
                    color = PlexohColors.ElectricCyan,
                    trackColor = Color.Transparent
                )
            }
        }
        return
    }

    val track = state.currentTrack
    if (track == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nada en reproducción", color = PlexohColors.TextSecondary)
        }
    } else {
        MusicMiniPlayerBar(
            state = state,
            controller = playbackController,
            onExpand = onBackToMusic
        )
    }
}

@Composable
private fun DownloadsPage(active: List<com.cdgapp.plexoh.domain.model.DownloadProgress>, completed: List<com.cdgapp.plexoh.domain.model.LibraryItem>) {
    val current = active.firstOrNull() ?: completed.firstOrNull()
    if (current == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No hay descargas recientes", color = PlexohColors.TextSecondary)
        }
    } else {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
            Text(if (active.isNotEmpty()) "Descarga en curso" else "Última descarga", style = MaterialTheme.typography.labelSmall, color = PlexohColors.ElectricCyan)
            val title = if (current is com.cdgapp.plexoh.domain.model.DownloadProgress) current.title else (current as com.cdgapp.plexoh.domain.model.LibraryItem).title
            Text(title, style = MaterialTheme.typography.titleSmall, color = PlexohColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            
            if (current is com.cdgapp.plexoh.domain.model.DownloadProgress) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { current.progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = PlexohColors.ElectricCyan,
                    trackColor = PlexohColors.SurfaceElevated
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${(current.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                    Text(current.speedLabel ?: "", style = MaterialTheme.typography.labelSmall, color = PlexohColors.ElectricCyan)
                }
            } else {
                Text("Completado", style = MaterialTheme.typography.labelSmall, color = PlexohColors.Success)
            }
        }
    }
}

@Composable
private fun SystemPage(status: SystemStatusInfo) {
    Row(modifier = Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SystemStatItem("Almacenamiento", String.format("%.1f GB Libres", status.freeStorageGb), Icons.Rounded.Storage)
            SystemStatItem("AdBlock", "${status.blockedCount} bloqueos", Icons.Rounded.Shield)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SystemStatItem("yt-dlp", status.ytdlpStatus.version, Icons.Rounded.Bolt)
            SystemStatItem("NewPipe", "Listo (v0.27.0)", Icons.Rounded.History)
        }
    }
}

@Composable
private fun SystemStatItem(label: String, value: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(14.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary, fontSize = 10.sp)
            Text(value, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun FavoriteSitesSection(
    shortcuts: List<com.cdgapp.plexoh.domain.model.FavoriteSite>,
    onNavigate: (String) -> Unit,
    onAddClick: () -> Unit,
    onManageClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Sitios Favoritos", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
            TextButton(onClick = onManageClick) { Text("Gestionar", color = PlexohColors.ElectricCyan, style = MaterialTheme.typography.labelMedium) }
        }
        
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "fav_facebook") { CircleSiteButton("Facebook", "https://m.facebook.com", Color(0xFF1877F2), Icons.Rounded.Facebook, onNavigate) }
            item(key = "fav_instagram") { CircleSiteButton("Instagram", "https://www.instagram.com", Color(0xFFE4405F), Icons.Rounded.CameraAlt, onNavigate) }
            item(key = "fav_tiktok") { CircleSiteButton("TikTok", "https://www.tiktok.com", Color(0xFF000000), Icons.Rounded.PlayArrow, onNavigate) }

            items(shortcuts, key = { "shortcut_${it.id}" }) { site ->
                CircleSiteButton(site.title, site.url, PlexohColors.ElectricCyan, Icons.Rounded.Language, onNavigate)
            }

            item(key = "fav_add") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(onClick = onAddClick, shape = CircleShape, color = PlexohColors.SurfaceCard, border = BorderStroke(1.dp, PlexohColors.BorderSubtle), modifier = Modifier.size(56.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = PlexohColors.ElectricCyan) }
                    }
                    Text("Agregar", style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun CircleSiteButton(label: String, url: String, color: Color, icon: ImageVector, onClick: (String) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            onClick = { onClick(url) },
            shape = CircleShape,
            color = color.copy(alpha = 0.1f),
            border = BorderStroke(1.5.dp, color.copy(alpha = 0.4f)),
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(60.dp), textAlign = TextAlign.Center)
    }
}

@Composable
private fun ToolsAccordion(
    expanded: Boolean,
    onToggle: () -> Unit,
    isScreencastEnabled: Boolean,
    onOpenBatchDownloads: () -> Unit,
    onOpenMediaSniffer: () -> Unit,
    onOpenShieldSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onScreencastClick: () -> Unit
) {
    val rotation by animateFloatAsState(if (expanded) 90f else 0f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.Build, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(20.dp))
                    Text("Herramientas de Sistema", style = MaterialTheme.typography.titleMedium)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PlexohColors.TextSecondary, modifier = Modifier.rotate(rotation))
            }
            
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolItem("Descarga Masiva", "Lotes, listas y .txt", Icons.Rounded.DownloadForOffline, onOpenBatchDownloads)
                    ToolItem("Escudo y Filtros", "AdBlock y Anti-Popup", Icons.Rounded.Shield, onOpenShieldSettings)
                    ToolItem("Transmitir a TV", "Chromecast y Smart TV (DLNA)", Icons.Rounded.Cast, onScreencastClick, enabled = isScreencastEnabled)
                    ToolItem("Ajustes y Librerías", "Motores y Cookies", Icons.Rounded.Settings, onOpenSettings)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun ToolItem(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(shape = RoundedCornerShape(8.dp), color = PlexohColors.SurfaceElevated, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(20.dp)) }
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = PlexohColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
        }
    }
}

// Re-usando componentes de diálogo para no perder funcionalidad
@Composable
private fun ClipboardSmartCard(
    detectedUrl: String,
    metadata: com.cdgapp.plexoh.domain.model.MediaMetadata?,
    maxQualityLabel: String?,
    isAnalyzingClipboard: Boolean,
    isAnalyzing: Boolean,
    onBestDownload: () -> Unit,
    onPickQuality: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!metadata?.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = metadata?.thumbnailUrl,
                        contentDescription = metadata?.title ?: "Miniatura",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 76.dp, height = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(PlexohColors.SurfaceElevated)
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = PlexohColors.SurfaceElevated,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isAnalyzingClipboard) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = PlexohColors.ElectricCyan
                                )
                            } else {
                                Icon(Icons.Rounded.Link, null, tint = PlexohColors.ElectricCyan)
                            }
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (isAnalyzingClipboard) "Analizando enlace…" else "Portapapeles listo",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold
                        )
                        if (!maxQualityLabel.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = PlexohColors.ElectricCyanContainer
                            ) {
                                Text(
                                    text = "Máx $maxQualityLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PlexohColors.ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = metadata?.title?.takeIf { it.isNotBlank() } ?: detectedUrl,
                        style = MaterialTheme.typography.titleSmall,
                        color = PlexohColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleText = metadata?.let { meta ->
                        val dur = if (meta.durationSeconds > 0L) {
                            String.format(java.util.Locale.US, " • %d:%02d", meta.durationSeconds / 60L, meta.durationSeconds % 60L)
                        } else ""
                        "${meta.authorOrSite}$dur"
                    } ?: detectedUrl
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onBestDownload,
                    enabled = !isAnalyzing,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlexohColors.ElectricCyan,
                        contentColor = PlexohColors.OnCyan
                    ),
                    modifier = Modifier.weight(1f).testTag("clipboard_download_best_btn")
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (!maxQualityLabel.isNullOrBlank()) "Bajar $maxQualityLabel" else "Bajar Máx.",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = onPickQuality,
                    enabled = !isAnalyzing,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                    modifier = Modifier.testTag("clipboard_pick_quality_btn")
                ) {
                    Text("Calidades", color = PlexohColors.TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun MusicPlaylistDialog(playlistNames: List<String>, onDismiss: () -> Unit, onSelectPlaylist: (String) -> Unit) {
    var createMode by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = PlexohColors.SurfaceCard,
        title = { Text("Agregar a playlist", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { createMode = !createMode }) { Text("+ Crear nueva playlist", color = PlexohColors.ElectricCyan) }
                if (createMode) OutlinedTextField(value = playlistName, onValueChange = { playlistName = it }, singleLine = true, label = { Text("Nombre") }, modifier = Modifier.fillMaxWidth())
                playlistNames.forEach { name -> TextButton(onClick = { onSelectPlaylist(name) }, modifier = Modifier.fillMaxWidth()) { Text(name, color = PlexohColors.TextPrimary) } }
            }
        },
        confirmButton = { if (createMode) Button(onClick = { onSelectPlaylist(playlistName) }, enabled = playlistName.isNotBlank()) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeFavoritesSheet(
    favorites: List<com.cdgapp.plexoh.domain.model.FavoriteSite>,
    onOpenSite: (com.cdgapp.plexoh.domain.model.FavoriteSite) -> Unit,
    onTogglePin: (com.cdgapp.plexoh.domain.model.FavoriteSite) -> Unit,
    onDelete: (com.cdgapp.plexoh.domain.model.FavoriteSite) -> Unit,
    onAddNew: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = PlexohColors.SurfaceCard) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Sitios Favoritos", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onAddNew) { Icon(Icons.Rounded.Add, null, tint = PlexohColors.ElectricCyan) }
            }
            favorites.forEach { site ->
                Row(modifier = Modifier.fillMaxWidth().clickable { onOpenSite(site) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Star, null, tint = if (site.showOnHome) PlexohColors.ElectricCyan else PlexohColors.TextSecondary, modifier = Modifier.clickable { onTogglePin(site) })
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(site.title, style = MaterialTheme.typography.titleSmall)
                        Text(site.url, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary, maxLines = 1)
                    }
                    IconButton(onClick = { onDelete(site) }) { Icon(Icons.Rounded.Close, null, modifier = Modifier.size(16.dp)) }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun AddShortcutDialog(onDismiss: () -> Unit, onSave: (title: String, url: String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = PlexohColors.SurfaceCard,
        title = { Text("Nuevo Favorito") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Nombre") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button(onClick = { onSave(title, url) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
