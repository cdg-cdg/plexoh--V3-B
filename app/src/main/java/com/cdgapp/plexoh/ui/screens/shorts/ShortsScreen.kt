package com.cdgapp.plexoh.ui.screens.shorts

import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeAudioTrack
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.data.local.YouTubeHistoryEntity
import com.cdgapp.plexoh.data.preferences.FollowedYouTubeChannel
import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.SponsorSegment
import com.cdgapp.plexoh.ui.state.LocalActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    onBack: () -> Unit,
    viewModel: ShortsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playlistNames by viewModel.playlistNames.collectAsStateWithLifecycle()
    val watchHistory by viewModel.watchHistory.collectAsStateWithLifecycle()
    val hubPlaybackState by viewModel.youtubeHubPlaybackManager.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val snackbarHostState = remember { SnackbarHostState() }
    val activityCoordinator = LocalActivityCoordinator.current
    val isInPipMode by activityCoordinator?.isInPipMode?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }

    var isPausedByUser by remember { mutableStateOf(false) }
    var playbackPositionMs by remember { mutableLongStateOf(0L) }
    var playbackDurationMs by remember { mutableLongStateOf(0L) }
    var isHoldSpeedBoost by remember { mutableStateOf(false) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekValue by remember { mutableFloatStateOf(0f) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var optionsTarget by remember { mutableStateOf<ShortVideoItem?>(null) }
    var onShortEndedAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val exoPlayer = viewModel.youtubeHubPlaybackManager.player

    BackHandler(enabled = uiState.showSettings || uiState.selectedVideo != null || optionsTarget != null) {
        when {
            optionsTarget != null -> optionsTarget = null
            uiState.showSettings -> viewModel.toggleSettings()
            uiState.selectedVideo != null -> viewModel.closeSelectedVideo()
        }
    }

    LaunchedEffect(uiState.settingsLoaded, hubPlaybackState.nowPlaying) {
        if (uiState.settingsLoaded && hubPlaybackState.nowPlaying != null) {
            viewModel.restoreActivePlayback()
        }
    }

    LaunchedEffect(uiState.selectedTab, uiState.selectedVideo) {
        isHoldSpeedBoost = false
        viewModel.setTemporarySpeedBoost(false)
    }

    val backgroundPlaybackEnabled = rememberUpdatedState(uiState.hubSettings.backgroundPlayback)
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isHoldSpeedBoost = false
                    viewModel.setTemporarySpeedBoost(false)
                    viewModel.saveCurrentWatchProgress()
                    if (!backgroundPlaybackEnabled.value) exoPlayer.pause()
                }
                Lifecycle.Event.ON_RESUME -> if (!isPausedByUser) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val autoPlayNextState = rememberUpdatedState(uiState.hubSettings.autoPlayNextVideo)
    val autoAdvanceShortsState = rememberUpdatedState(uiState.hubSettings.autoAdvanceShorts)
    val selectedTabState = rememberUpdatedState(uiState.selectedTab)
    val selectedVideoState = rememberUpdatedState(uiState.selectedVideo)
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (selectedTabState.value == YouTubeHubTab.VIDEOS &&
                        selectedVideoState.value != null &&
                        autoPlayNextState.value
                    ) {
                        viewModel.playNextRelatedVideo()
                    } else if (selectedTabState.value == YouTubeHubTab.SHORTS &&
                        autoAdvanceShortsState.value
                    ) {
                        onShortEndedAction?.invoke()
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    LaunchedEffect(uiState.selectedVideo, uiState.selectedTab, uiState.hubSettings.pictureInPicture) {
        val isShortsMode = uiState.selectedTab == YouTubeHubTab.SHORTS && uiState.selectedVideo == null
        val hasActiveVideo = uiState.selectedVideo != null ||
            (isShortsMode && uiState.items.isNotEmpty())
        activityCoordinator?.setPipAspectRatio(
            width = if (isShortsMode) 9 else 16,
            height = if (isShortsMode) 16 else 9
        )
        activityCoordinator?.setCanEnterPipOnLeave(
            hasActiveVideo && uiState.hubSettings.pictureInPicture
        )
    }

    DisposableEffect(activityCoordinator) {
        onDispose {
            activityCoordinator?.setCanEnterPipOnLeave(false)
            activityCoordinator?.setPipAspectRatio(16, 9)
        }
    }

    LaunchedEffect(exoPlayer, hubPlaybackState.isPlaying, isUserSeeking) {
        playbackPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        playbackDurationMs = exoPlayer.duration.coerceAtLeast(0L)
        if (!isUserSeeking && playbackDurationMs > 0L) {
            seekValue = playbackPositionMs.toFloat() / playbackDurationMs
        }
        if (!hubPlaybackState.isPlaying && !isUserSeeking) return@LaunchedEffect
        while (true) {
            delay(400L)
            playbackPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            playbackDurationMs = exoPlayer.duration.coerceAtLeast(0L)
            if (!isUserSeeking && playbackDurationMs > 0L) {
                seekValue = playbackPositionMs.toFloat() / playbackDurationMs
            }
        }
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    LaunchedEffect(hubPlaybackState.errorMessage) {
        val error = hubPlaybackState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar("Error de reproducción: $error")
        viewModel.youtubeHubPlaybackManager.consumeError()
    }

    val headerPaddingTop = with(density) { headerHeightPx.toDp() }.coerceAtLeast(136.dp)

    Scaffold(
        containerColor = Color.Black,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
                .background(Color.Black)
        ) {
            when {
                uiState.isLoading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                        Text(
                            text = uiState.activeChannelName?.let { "Cargando $it..." }
                                ?: "Abriendo YouTube Hub...",
                            color = Color.White
                        )
                    }
                }

                uiState.items.isEmpty() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = uiState.errorMessage ?: "Sin resultados",
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = {
                                val chUrl = uiState.activeChannelUrl
                                val chName = uiState.activeChannelName
                                if (chUrl != null && chName != null) {
                                    viewModel.loadFollowedChannel(FollowedYouTubeChannel(chUrl, chName))
                                } else {
                                    viewModel.loadCategory(uiState.selectedQuery)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                        ) {
                            Text("Reintentar", color = PlexohColors.OnCyan)
                        }
                    }
                }

                else -> {
                    if (uiState.selectedTab == YouTubeHubTab.VIDEOS) {
                        val selectedVideo = uiState.selectedVideo
                        val selectedSources = selectedVideo?.let {
                            uiState.resolvedSources[it.sourceUrl]
                        }
                        val selectedVariant = selectedSources?.let { sources ->
                            uiState.selectedPlaybackVariant
                                ?: preferredVariant(sources, uiState.hubSettings.playbackQuality)
                        }
                        val activeAudioTrack = selectedVideo?.let { video ->
                            selectedSources?.let { sources ->
                                viewModel.resolveActiveAudioTrack(video.sourceUrl, sources, uiState)
                            }
                        }
                        val activeUrl = selectedVariant?.videoUrl ?: selectedSources?.videoUrl

                        LaunchedEffect(selectedVideo?.sourceUrl, activeUrl, activeAudioTrack?.id) {
                            isPausedByUser = false
                            if (selectedVideo == null || activeUrl == null) {
                                exoPlayer.pause()
                            } else {
                                selectedSources?.let { sources ->
                                    viewModel.playHubVideo(
                                        item = selectedVideo,
                                        sources = sources,
                                        variant = selectedVariant,
                                        positionMillis = playbackPositionMs,
                                        preservePositionForSameVideo = true
                                    )
                                }
                            }
                        }

                        if (selectedVideo == null) {
                            val continueWatching = remember(watchHistory) {
                                watchHistory.filterNot { it.isShort }.take(12)
                            }
                            VideoResultsList(
                                items = uiState.items,
                                continueWatching = continueWatching,
                                topContentPadding = headerPaddingTop,
                                directDownload1080p = uiState.directDownload1080p,
                                showLikes = uiState.hubSettings.showLikesInVideos,
                                showComments = uiState.hubSettings.showCommentsInVideos,
                                showShare = uiState.hubSettings.showShareInVideos,
                                onSelect = viewModel::selectVideo,
                                onSelectHistory = { entry ->
                                    viewModel.selectVideo(
                                        ShortVideoItem(
                                            sourceUrl = entry.sourceUrl,
                                            title = entry.title,
                                            author = entry.author,
                                            thumbnailUrl = entry.thumbnailUrl,
                                            durationSeconds = entry.durationSeconds,
                                            isShort = entry.isShort
                                        )
                                    )
                                },
                                onClearHistory = viewModel::clearWatchHistory,
                                onReachEnd = viewModel::maybeLoadNextVideoPage,
                                onDownload = viewModel::handleDownloadClick,
                                onOpenDownloadOptions = viewModel::openDownloadOptions,
                                onSave = viewModel::openPlaylistDialog,
                                onOpenDetails = { item, tab -> viewModel.openDetailsSheet(item, tab) },
                                onShare = { item -> shareVideo(context, item, viewModel::notifyMessage) }
                            )
                        } else {
                            val isFollowing = selectedSources?.uploaderUrl?.let { chUrl ->
                                uiState.hubSettings.followedChannels.any {
                                    it.url.equals(chUrl, ignoreCase = true)
                                }
                            } ?: false
                            VideoPlaybackContent(
                                item = selectedVideo,
                                sources = selectedSources,
                                selectedVariant = selectedVariant,
                                activeAudioTrack = activeAudioTrack,
                                activeSubtitleLanguage = uiState.selectedSubtitleLanguages[selectedVideo.sourceUrl]
                                    ?: hubPlaybackState.activeSubtitleLanguage,
                                isResolving = selectedVideo.sourceUrl in uiState.resolvingUrls,
                                isBuffering = hubPlaybackState.isBuffering,
                                playbackError = uiState.playbackErrors[selectedVideo.sourceUrl],
                                isSpeedBoostActive = isHoldSpeedBoost,
                                items = uiState.items,
                                player = exoPlayer,
                                positionMs = playbackPositionMs,
                                durationMs = playbackDurationMs,
                                seekValue = seekValue,
                                playbackSpeed = uiState.playbackSpeed,
                                sponsorSegments = uiState.sponsorSegments[selectedVideo.sourceUrl].orEmpty(),
                                subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
                                isMuted = hubPlaybackState.isMuted,
                                isFollowingChannel = isFollowing,
                                directDownload1080p = uiState.directDownload1080p,
                                onSeekChange = {
                                    seekValue = it
                                    isUserSeeking = true
                                },
                                onSeekFinished = {
                                    exoPlayer.seekTo((seekValue * playbackDurationMs).toLong())
                                    isUserSeeking = false
                                },
                                onBack = viewModel::closeSelectedVideo,
                                onRetry = { viewModel.retryShortPlayback(selectedVideo.sourceUrl) },
                                onSelectRelated = viewModel::selectVideo,
                                onSelectVariant = viewModel::selectPlaybackVariant,
                                onSelectAudioTrack = { track ->
                                    viewModel.selectAudioTrack(selectedVideo.sourceUrl, track)
                                },
                                onSelectSubtitleLanguage = { lang ->
                                    viewModel.selectSubtitleLanguage(selectedVideo.sourceUrl, lang)
                                },
                                onSpeedChange = viewModel::setPlaybackSpeed,
                                onHoldSpeedChange = { boosted ->
                                    isHoldSpeedBoost = boosted
                                    viewModel.setTemporarySpeedBoost(boosted)
                                },
                                onToggleSubtitles = {
                                    viewModel.setSubtitlesEnabled(!uiState.hubSettings.subtitlesEnabled)
                                },
                                onToggleMute = viewModel::toggleMute,
                                onOpenOptions = { optionsTarget = selectedVideo },
                                onPlayNext = {
                                    if (!viewModel.playNextRelatedVideo()) {
                                        viewModel.notifyMessage("No hay más videos en la cola")
                                    }
                                },
                                onToggleFollow = {
                                    viewModel.toggleFollowChannel(
                                        channelUrl = selectedSources?.uploaderUrl,
                                        channelName = selectedVideo.author,
                                        avatarUrl = selectedVideo.authorAvatarUrl
                                    )
                                },
                                onOpenDetails = { tab ->
                                    viewModel.openDetailsSheet(selectedVideo, tab)
                                },
                                allowPictureInPicture = uiState.hubSettings.pictureInPicture,
                                gesturesEnabled = uiState.hubSettings.playerGestures,
                                onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                                onDownload = viewModel::handleDownloadClick,
                                onOpenDownloadOptions = viewModel::openDownloadOptions,
                                onSave = viewModel::openPlaylistDialog,
                                onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) },
                                onShare = { item -> shareVideo(context, item, viewModel::notifyMessage) }
                            )
                        }
                    } else {
                        val pagerState = rememberPagerState(pageCount = { uiState.items.size })
                        val coroutineScope = rememberCoroutineScope()
                        val currentItem = uiState.items.getOrNull(pagerState.currentPage)
                        val currentSources = currentItem?.let { uiState.resolvedSources[it.sourceUrl] }
                        val preferredShortVariant = currentItem?.let { item ->
                            currentSources?.let { sources ->
                                uiState.selectedShortVariants[item.sourceUrl]
                                    ?: preferredVariant(sources, uiState.hubSettings.playbackQuality)
                            }
                        }
                        val currentActiveAudio = currentItem?.let { item ->
                            currentSources?.let { sources ->
                                viewModel.resolveActiveAudioTrack(item.sourceUrl, sources, uiState)
                            }
                        }

                        DisposableEffect(pagerState, uiState.items.size) {
                            onShortEndedAction = {
                                val nextPage = pagerState.currentPage + 1
                                if (nextPage < uiState.items.size) {
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(nextPage)
                                    }
                                }
                            }
                            onDispose { onShortEndedAction = null }
                        }

                        LaunchedEffect(pagerState.currentPage, uiState.items.size) {
                            isPausedByUser = false
                            isHoldSpeedBoost = false
                            viewModel.setTemporarySpeedBoost(false)
                            viewModel.ensureResolvedForPage(pagerState.currentPage)
                        }

                        LaunchedEffect(
                            currentItem?.sourceUrl,
                            currentSources,
                            preferredShortVariant?.videoUrl,
                            currentActiveAudio?.id
                        ) {
                            if (currentSources == null) {
                                exoPlayer.stop()
                            } else {
                                currentItem?.let { item ->
                                    viewModel.playHubVideo(
                                        item = item,
                                        sources = currentSources,
                                        variant = preferredShortVariant,
                                        preservePositionForSameVideo = true
                                    )
                                }
                                if (isPausedByUser) exoPlayer.pause()
                            }
                        }

                        VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                            val item = uiState.items[page]
                            val pageSources = uiState.resolvedSources[item.sourceUrl]
                            val pageVariant = pageSources?.let { sources ->
                                uiState.selectedShortVariants[item.sourceUrl]
                                    ?: preferredVariant(sources, uiState.hubSettings.playbackQuality)
                            }
                            val pageAudioTrack = pageSources?.let { sources ->
                                viewModel.resolveActiveAudioTrack(item.sourceUrl, sources, uiState)
                            }
                            val isFollowing = pageSources?.uploaderUrl?.let { chUrl ->
                                uiState.hubSettings.followedChannels.any {
                                    it.url.equals(chUrl, ignoreCase = true)
                                }
                            } ?: false
                            ShortPageContent(
                                item = item,
                                isCurrentPage = page == pagerState.currentPage,
                                isInPipMode = isInPipMode,
                                exoPlayer = exoPlayer,
                                resolvedSources = pageSources,
                                activeVariant = pageVariant,
                                activeAudioTrack = pageAudioTrack,
                                isResolving = item.sourceUrl in uiState.resolvingUrls,
                                isBuffering = hubPlaybackState.isBuffering,
                                playbackError = uiState.playbackErrors[item.sourceUrl],
                                isPaused = isPausedByUser,
                                isMuted = hubPlaybackState.isMuted,
                                subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
                                playbackSpeed = uiState.playbackSpeed,
                                isSpeedBoostActive = isHoldSpeedBoost,
                                isFollowingChannel = isFollowing,
                                positionMs = playbackPositionMs,
                                durationMs = playbackDurationMs,
                                directDownload1080p = uiState.directDownload1080p,
                                gesturesEnabled = uiState.hubSettings.playerGestures,
                                showLikes = uiState.hubSettings.showLikesInShorts,
                                showComments = uiState.hubSettings.showCommentsInShorts,
                                showShare = uiState.hubSettings.showShareInShorts,
                                allowPictureInPicture = uiState.hubSettings.pictureInPicture,
                                onEnterPictureInPicture = { activityCoordinator?.requestEnterPip() },
                                onTogglePause = {
                                    isPausedByUser = !isPausedByUser
                                    if (isPausedByUser) exoPlayer.pause() else exoPlayer.play()
                                },
                                onToggleMute = viewModel::toggleMute,
                                onToggleSubtitles = {
                                    viewModel.setSubtitlesEnabled(!uiState.hubSettings.subtitlesEnabled)
                                },
                                onToggleFollow = {
                                    viewModel.toggleFollowChannel(
                                        channelUrl = pageSources?.uploaderUrl,
                                        channelName = item.author,
                                        avatarUrl = item.authorAvatarUrl
                                    )
                                },
                                onSelectAudioTrack = { track ->
                                    viewModel.selectAudioTrack(item.sourceUrl, track)
                                },
                                onOpenOptions = { optionsTarget = item },
                                onHoldSpeedChange = { boosted ->
                                    isHoldSpeedBoost = boosted
                                    viewModel.setTemporarySpeedBoost(boosted)
                                },
                                onSeekTo = { pos -> exoPlayer.seekTo(pos) },
                                onRetry = { viewModel.retryShortPlayback(item.sourceUrl) },
                                onDownload = { viewModel.handleDownloadClick(item) },
                                onOpenDownloadOptions = { viewModel.openDownloadOptions(item) },
                                onSave = { viewModel.openPlaylistDialog(item) },
                                onOpenDetails = { tab -> viewModel.openDetailsSheet(item, tab) },
                                onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) },
                                onShare = { shareVideo(context, item, viewModel::notifyMessage) }
                            )
                        }
                    }
                }
            }

            // Header Overlay (hidden when inside Video player or PiP so it never overlaps)
            if (!isInPipMode && uiState.selectedVideo == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .onSizeChanged { headerHeightPx = it.height }
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White)
                        }

                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::onSearchQueryChange,
                            modifier = Modifier.weight(1f).height(52.dp),
                            placeholder = { Text("YouTube Hub: Videos y Shorts", fontSize = 14.sp) },
                            leadingIcon = { Icon(Icons.Rounded.Search, null, modifier = Modifier.size(20.dp)) },
                            singleLine = true,
                            shape = RoundedCornerShape(26.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                focusManager.clearFocus()
                                viewModel.performSearch()
                            }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color.White.copy(alpha = 0.15f),
                                unfocusedContainerColor = Color.White.copy(alpha = 0.1f),
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = Color.Transparent,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )

                        IconButton(onClick = viewModel::toggleSettings) {
                            Icon(Icons.Rounded.Settings, "Ajustes Hub", tint = Color.White)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        YouTubeHubTab.entries.forEach { tab ->
                            FilterChip(
                                selected = uiState.selectedTab == tab,
                                onClick = { viewModel.setSelectedTab(tab) },
                                label = { Text(if (tab == YouTubeHubTab.VIDEOS) "Videos" else "Shorts") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = PlexohColors.ElectricCyan,
                                    selectedLabelColor = PlexohColors.OnCyan,
                                    containerColor = Color.White.copy(alpha = 0.1f),
                                    labelColor = Color.White
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (uiState.selectedTab == tab) PlexohColors.ElectricCyan else Color.Transparent
                                )
                            )
                        }
                        uiState.activeChannelName?.let { channelName ->
                            AssistChip(
                                onClick = { viewModel.loadCategory("#trending") },
                                label = { Text(channelName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = {
                                    Icon(Icons.Rounded.Close, contentDescription = "Quitar filtro de canal", modifier = Modifier.size(16.dp))
                                },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = PlexohColors.ElectricCyan.copy(alpha = 0.2f),
                                    labelColor = PlexohColors.ElectricCyan,
                                    trailingIconContentColor = PlexohColors.ElectricCyan
                                )
                            )
                        }
                    }

                    if (uiState.showCategoryChips) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(viewModel.categories) { category ->
                                val selected = uiState.activeChannelUrl == null &&
                                    uiState.selectedQuery == category.query &&
                                    !uiState.isSearching
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.loadCategory(category.query) },
                                    label = { Text(category.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PlexohColors.ElectricCyan,
                                        selectedLabelColor = PlexohColors.OnCyan,
                                        containerColor = Color.White.copy(alpha = 0.1f),
                                        labelColor = Color.White
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) PlexohColors.ElectricCyan else Color.Transparent
                                    )
                                )
                            }
                        }
                    }

                    if (uiState.hubSettings.followedChannels.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                uiState.hubSettings.followedChannels,
                                key = FollowedYouTubeChannel::url
                            ) { channel ->
                                val isActive = uiState.activeChannelUrl.equals(channel.url, ignoreCase = true)
                                FilterChip(
                                    selected = isActive,
                                    onClick = {
                                        if (isActive) {
                                            viewModel.loadCategory("#trending")
                                        } else {
                                            viewModel.loadFollowedChannel(channel)
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.PersonAdd,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = { Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PlexohColors.ElectricCyan,
                                        selectedLabelColor = PlexohColors.OnCyan,
                                        containerColor = Color.White.copy(alpha = 0.1f),
                                        labelColor = Color.White
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isActive) PlexohColors.ElectricCyan else Color.White.copy(alpha = 0.15f)
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Quick Settings Overlay
            AnimatedVisibility(
                visible = uiState.showSettings,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 100.dp, end = 16.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.width(320.dp).heightIn(max = 560.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Ajustes de Hub", style = MaterialTheme.typography.titleSmall, color = PlexohColors.ElectricCyan)
                        Text("Pestaña inicial", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            YouTubeHubTab.entries.forEach { tab ->
                                FilterChip(
                                    selected = uiState.hubSettings.initialTab == tab,
                                    onClick = { viewModel.setInitialTab(tab) },
                                    label = { Text(if (tab == YouTubeHubTab.VIDEOS) "Videos" else "Shorts") }
                                )
                            }
                        }

                        Text("Controles visibles", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                        HubSettingItem("Me gusta en Videos", uiState.hubSettings.showLikesInVideos, viewModel::setShowLikesInVideos)
                        HubSettingItem("Comentarios en Videos", uiState.hubSettings.showCommentsInVideos, viewModel::setShowCommentsInVideos)
                        HubSettingItem("Compartir en Videos", uiState.hubSettings.showShareInVideos, viewModel::setShowShareInVideos)
                        HubSettingItem("Me gusta en Shorts", uiState.hubSettings.showLikesInShorts, viewModel::setShowLikesInShorts)
                        HubSettingItem("Comentarios en Shorts", uiState.hubSettings.showCommentsInShorts, viewModel::setShowCommentsInShorts)
                        HubSettingItem("Compartir en Shorts", uiState.hubSettings.showShareInShorts, viewModel::setShowShareInShorts)

                        Text("Reproducción", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                        HubSettingItem("SponsorBlock", uiState.useSponsorBlock, viewModel::setUseSponsorBlock)
                        HubSettingItem("Bloquear anuncios y rastreadores", uiState.hubSettings.blockAdsAndTrackers, viewModel::setBlockAdsAndTrackers)
                        HubSettingItem("Reproducción en segundo plano", uiState.hubSettings.backgroundPlayback, viewModel::setBackgroundPlayback)
                        HubSettingItem("Picture-in-Picture", uiState.hubSettings.pictureInPicture, viewModel::setPictureInPicture)
                        HubSettingItem("Gestos del reproductor", uiState.hubSettings.playerGestures, viewModel::setPlayerGestures)
                        HubSettingItem("Reproducir siguiente automáticamente", uiState.hubSettings.autoPlayNextVideo, viewModel::setAutoPlayNextVideo)
                        HubSettingItem("Auto-avanzar Shorts al terminar", uiState.hubSettings.autoAdvanceShorts, viewModel::setAutoAdvanceShorts)
                        HubSettingItem("Subtítulos (CC)", uiState.hubSettings.subtitlesEnabled, viewModel::setSubtitlesEnabled)
                        HubAudioLanguageSetting(
                            selected = uiState.hubSettings.preferredAudioLanguage,
                            onSelect = viewModel::setPreferredAudioLanguage
                        )
                        HubQualitySetting(
                            label = "Calidad de reproducción",
                            selected = uiState.hubSettings.playbackQuality,
                            onSelect = viewModel::setDefaultPlaybackQuality
                        )
                        HubQualitySetting(
                            label = "Calidad de descarga",
                            selected = uiState.hubSettings.downloadQuality,
                            onSelect = viewModel::setDefaultDownloadQuality
                        )

                        Text("Interfaz", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                        HubSettingItem("Categorías", uiState.showCategoryChips, viewModel::setShowCategoryChips)
                        HubSettingItem("Forzar descarga 1080p", uiState.directDownload1080p, viewModel::setDirectDownload1080p)
                        Button(onClick = viewModel::toggleSettings, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.SurfaceElevated)) {
                            Text("Cerrar")
                        }
                    }
                }
            }
        }
    }

    uiState.playlistTarget?.let { target ->
        ShortsPlaylistDialog(
            playlistNames = playlistNames,
            onDismiss = viewModel::dismissPlaylistDialog,
            onSelectPlaylist = { name -> viewModel.saveToPlaylist(target, name) }
        )
    }

    uiState.downloadTarget?.let { target ->
        YouTubeHubDownloadDialog(
            item = target,
            defaultQuality = if (uiState.directDownload1080p) {
                YouTubeHubQuality.P1080
            } else {
                uiState.hubSettings.downloadQuality
            },
            onDismiss = viewModel::dismissDownloadDialog,
            onDownload = { format -> viewModel.enqueueHubDownload(target, format) }
        )
    }

    uiState.detailsTarget?.let { target ->
        val targetSources = uiState.resolvedSources[target.sourceUrl]
        val isFollowing = targetSources?.uploaderUrl?.let { chUrl ->
            uiState.hubSettings.followedChannels.any {
                it.url.equals(chUrl, ignoreCase = true)
            }
        } ?: false
        YouTubeHubDetailsSheet(
            item = target,
            sources = targetSources,
            commentsPage = uiState.commentsPage,
            isLoadingComments = uiState.isLoadingComments,
            commentsError = uiState.commentsError,
            isFollowingChannel = isFollowing,
            initialTabIndex = uiState.detailsInitialTab,
            onDismiss = viewModel::closeDetailsSheet,
            onRetryComments = { viewModel.loadComments(target.sourceUrl) },
            onToggleFollow = {
                viewModel.toggleFollowChannel(
                    channelUrl = targetSources?.uploaderUrl,
                    channelName = target.author,
                    avatarUrl = target.authorAvatarUrl
                )
            },
            onSeekToChapter = { pos -> exoPlayer.seekTo(pos) },
            onOpenExternal = { url -> openYouTubeAction(context, url, viewModel::notifyMessage) }
        )
    }

    optionsTarget?.let { target ->
        val targetSources = uiState.resolvedSources[target.sourceUrl]
        val isShortsItem = uiState.selectedTab == YouTubeHubTab.SHORTS
        val currentVariant = if (isShortsItem) {
            uiState.selectedShortVariants[target.sourceUrl]
                ?: targetSources?.let { preferredVariant(it, uiState.hubSettings.playbackQuality) }
        } else {
            uiState.selectedPlaybackVariant
                ?: targetSources?.let { preferredVariant(it, uiState.hubSettings.playbackQuality) }
        }
        val activeAudio = targetSources?.let { viewModel.resolveActiveAudioTrack(target.sourceUrl, it, uiState) }
        YouTubeHubOptionsSheet(
            item = target,
            sources = targetSources,
            activeAudioTrack = activeAudio,
            selectedVariant = currentVariant,
            subtitlesEnabled = uiState.hubSettings.subtitlesEnabled,
            activeSubtitleLanguage = uiState.selectedSubtitleLanguages[target.sourceUrl]
                ?: hubPlaybackState.activeSubtitleLanguage,
            playbackSpeed = uiState.playbackSpeed,
            autoAdvanceShorts = uiState.hubSettings.autoAdvanceShorts,
            isShortsMode = isShortsItem,
            onDismiss = { optionsTarget = null },
            onSelectAudioTrack = { track -> viewModel.selectAudioTrack(target.sourceUrl, track) },
            onSelectVariant = { variant ->
                if (isShortsItem) {
                    viewModel.selectShortVariant(target.sourceUrl, variant)
                } else {
                    viewModel.selectPlaybackVariant(variant)
                }
            },
            onToggleSubtitles = viewModel::setSubtitlesEnabled,
            onSelectSubtitleLanguage = { lang -> viewModel.selectSubtitleLanguage(target.sourceUrl, lang) },
            onSelectSpeed = viewModel::setPlaybackSpeed,
            onSetAutoAdvanceShorts = viewModel::setAutoAdvanceShorts
        )
    }
}

@Composable
private fun HubSettingItem(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = PlexohColors.ElectricCyan)
        )
    }
}

@Composable
private fun HubQualitySetting(
    label: String,
    selected: YouTubeHubQuality,
    onSelect: (YouTubeHubQuality) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(selected.label, color = PlexohColors.ElectricCyan)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                YouTubeHubQuality.entries.forEach { quality ->
                    DropdownMenuItem(
                        text = { Text(quality.label) },
                        onClick = {
                            onSelect(quality)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HubAudioLanguageSetting(
    selected: String,
    onSelect: (String) -> Unit
) {
    val options = remember {
        listOf(
            "" to "Original / Auto",
            "es" to "Español",
            "en" to "Inglés",
            "pt" to "Portugués",
            "fr" to "Francés",
            "de" to "Alemán",
            "ja" to "Japonés"
        )
    }
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first.equals(selected, ignoreCase = true) }?.second
        ?: selected.uppercase().ifBlank { "Original / Auto" }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            "Idioma de audio preferido",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(selectedLabel, color = PlexohColors.ElectricCyan)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (tag, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            onSelect(tag)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoResultsList(
    items: List<ShortVideoItem>,
    continueWatching: List<YouTubeHistoryEntity>,
    topContentPadding: Dp,
    directDownload1080p: Boolean,
    showLikes: Boolean,
    showComments: Boolean,
    showShare: Boolean,
    onSelect: (ShortVideoItem) -> Unit,
    onSelectHistory: (YouTubeHistoryEntity) -> Unit,
    onClearHistory: () -> Unit,
    onReachEnd: (Int) -> Unit,
    onDownload: (ShortVideoItem) -> Unit,
    onOpenDownloadOptions: (ShortVideoItem) -> Unit,
    onSave: (ShortVideoItem) -> Unit,
    onOpenDetails: (ShortVideoItem, Int) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    val uniqueItems = remember(items) { items.distinctBy { it.sourceUrl } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = topContentPadding + 8.dp,
            start = 16.dp,
            end = 16.dp,
            bottom = 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (continueWatching.isNotEmpty()) {
            item(key = "continue_watching_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Continuar viendo",
                            style = MaterialTheme.typography.titleSmall,
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = onClearHistory,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Limpiar",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.TextSecondary
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(continueWatching, key = { "hist_${it.sourceUrl}" }) { entry ->
                            val durationMs = (entry.durationSeconds * 1000L).coerceAtLeast(1L)
                            val progress = if (entry.durationSeconds > 0L) {
                                (entry.positionMillis.toFloat() / durationMs).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            Card(
                                modifier = Modifier.width(172.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                                onClick = { onSelectHistory(entry) }
                            ) {
                                Column {
                                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                                        AsyncImage(
                                            model = entry.thumbnailUrl,
                                            contentDescription = entry.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (progress > 0.02f) {
                                            LinearProgressIndicator(
                                                progress = { progress },
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                                    .height(3.dp),
                                                color = PlexohColors.ElectricCyan,
                                                trackColor = Color.Black.copy(alpha = 0.55f)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(
                                            text = entry.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.author,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = PlexohColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        itemsIndexed(uniqueItems, key = { _, item -> item.sourceUrl }) { index, item ->
            if (index >= uniqueItems.lastIndex - 4) {
                LaunchedEffect(uniqueItems.size, index) { onReachEnd(index) }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                onClick = { onSelect(item) }
            ) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Surface(
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            color = Color.Black.copy(alpha = 0.8f),
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = formatDuration(item.durationSeconds),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!item.authorAvatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = item.authorAvatarUrl,
                                contentDescription = "Avatar de ${item.author}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(40.dp).clip(CircleShape)
                            )
                        } else {
                            Surface(shape = CircleShape, color = PlexohColors.ElectricCyan.copy(alpha = 0.2f)) {
                                Text(
                                    text = item.author.take(1).uppercase(),
                                    modifier = Modifier.padding(10.dp),
                                    color = PlexohColors.ElectricCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                buildString {
                                    append(item.author)
                                    item.viewCount?.let {
                                        append(" · ")
                                        append(formatViewCount(it))
                                        append(" vistas")
                                    }
                                    item.uploadDate?.let {
                                        append(" · ")
                                        append(it)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = PlexohColors.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = { onDownload(item) },
                                    onLongClick = { onOpenDownloadOptions(item) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.DownloadForOffline,
                                contentDescription = if (directDownload1080p) "Descargar 1080p (mantén para opciones)" else "Descargar",
                                tint = if (directDownload1080p) PlexohColors.ElectricCyan else Color.White
                            )
                        }
                        IconButton(onClick = { onSave(item) }) {
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
                        }
                        if (showLikes) {
                            IconButton(onClick = { onOpenDetails(item, 1) }) {
                                Icon(Icons.Rounded.ThumbUp, "Detalles y estadísticas", tint = Color.White)
                            }
                        }
                        if (showComments) {
                            IconButton(onClick = { onOpenDetails(item, 2) }) {
                                Icon(Icons.Rounded.ChatBubbleOutline, "Comentarios", tint = Color.White)
                            }
                        }
                        if (showShare) {
                            IconButton(onClick = { onShare(item) }) {
                                Icon(Icons.Rounded.Share, "Compartir", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@OptIn(UnstableApi::class)
@Composable
private fun VideoPlaybackContent(
    item: ShortVideoItem,
    sources: ShortPlaybackSources?,
    selectedVariant: YouTubeVideoVariant?,
    activeAudioTrack: YouTubeAudioTrack?,
    activeSubtitleLanguage: String?,
    isResolving: Boolean,
    isBuffering: Boolean,
    playbackError: String?,
    isSpeedBoostActive: Boolean,
    items: List<ShortVideoItem>,
    player: ExoPlayer,
    positionMs: Long,
    durationMs: Long,
    seekValue: Float,
    playbackSpeed: Float,
    sponsorSegments: List<SponsorSegment>,
    subtitlesEnabled: Boolean,
    isMuted: Boolean,
    isFollowingChannel: Boolean,
    directDownload1080p: Boolean,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectRelated: (ShortVideoItem) -> Unit,
    onSelectVariant: (YouTubeVideoVariant) -> Unit,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onSelectSubtitleLanguage: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onHoldSpeedChange: (Boolean) -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenOptions: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFollow: () -> Unit,
    onOpenDetails: (Int) -> Unit,
    allowPictureInPicture: Boolean,
    gesturesEnabled: Boolean,
    onEnterPictureInPicture: () -> Unit,
    onDownload: (ShortVideoItem) -> Unit,
    onOpenDownloadOptions: (ShortVideoItem) -> Unit,
    onSave: (ShortVideoItem) -> Unit,
    onOpenExternal: (String) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    var qualityMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var speedMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var audioMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    var subtitleMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }
    val related = remember(items, item, sources) {
        val fromStream = sources?.relatedItems.orEmpty()
            .filterNot { it.sourceUrl == item.sourceUrl }
        val base = if (fromStream.isNotEmpty()) fromStream else items.filterNot { it.sourceUrl == item.sourceUrl }
        base.distinctBy { it.sourceUrl }
    }
    var fullscreen by remember(item.sourceUrl) { mutableStateOf(false) }
    var showFullscreenControls by remember(item.sourceUrl) { mutableStateOf(true) }

    if (fullscreen) {
        BackHandler { fullscreen = false }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                }
            )
            PlayerGestureOverlay(
                modifier = Modifier.matchParentSize(),
                player = player,
                enabled = gesturesEnabled,
                onTap = { showFullscreenControls = !showFullscreenControls },
                onHoldSpeedChange = onHoldSpeedChange
            )
            if (isBuffering && sources != null) {
                CircularProgressIndicator(
                    color = PlexohColors.ElectricCyan,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            if (isSpeedBoostActive) {
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 14.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "2.0x >>",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = PlexohColors.ElectricCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            AnimatedVisibility(
                visible = showFullscreenControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onOpenOptions) {
                            Icon(Icons.Rounded.Tune, "Opciones de reproducción", tint = Color.White)
                        }
                        IconButton(onClick = { fullscreen = false }) {
                            Icon(Icons.Rounded.FullscreenExit, "Salir de pantalla completa", tint = Color.White)
                        }
                    }
                    IconButton(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            "Reproducir o pausar",
                            tint = Color.White,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Slider(
                            value = seekValue.coerceIn(0f, 1f),
                            onValueChange = onSeekChange,
                            onValueChangeFinished = onSeekFinished,
                            enabled = durationMs > 0L,
                            colors = SliderDefaults.colors(
                                thumbColor = PlexohColors.ElectricCyan,
                                activeTrackColor = PlexohColors.ElectricCyan
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(durationMs)}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!sources?.availableAudioTracks.isNullOrEmpty()) {
                                    TextButton(onClick = onOpenOptions) {
                                        Icon(Icons.Rounded.Translate, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(activeAudioTrack?.displayName ?: "Audio", color = PlexohColors.ElectricCyan)
                                    }
                                }
                                TextButton(onClick = onOpenOptions) {
                                    Text("${playbackSpeed}x", color = PlexohColors.ElectricCyan)
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver a Videos", tint = Color.White)
            }
            Text(
                text = item.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(onClick = onOpenOptions) {
                Icon(Icons.Rounded.Tune, "Opciones", tint = PlexohColors.ElectricCyan)
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                }
            )
            PlayerGestureOverlay(
                modifier = Modifier.matchParentSize(),
                player = player,
                enabled = gesturesEnabled,
                onHoldSpeedChange = onHoldSpeedChange
            )
            if (isSpeedBoostActive) {
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.72f)
                ) {
                    Text(
                        text = "2.0x >>",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = PlexohColors.ElectricCyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            IconButton(
                onClick = { fullscreen = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
            ) {
                Icon(Icons.Rounded.Fullscreen, "Pantalla completa", tint = Color.White)
            }
            if ((sources == null && isResolving) || (sources != null && isBuffering)) {
                CircularProgressIndicator(color = PlexohColors.ElectricCyan)
            } else if (sources == null && playbackError != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = PlexohColors.SurfaceCard.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = playbackError,
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PlexohColors.OnCyan)
                            Spacer(Modifier.width(6.dp))
                            Text("Reintentar", color = PlexohColors.OnCyan)
                        }
                    }
                }
            }
        }

        Text(
            item.title,
            modifier = Modifier
                .padding(top = 10.dp)
                .clickable { onOpenDetails(1) },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = buildString {
                    append(item.author)
                    (sources?.viewCount ?: item.viewCount)?.let {
                        append(" · ")
                        append(formatViewCount(it))
                        append(" vistas")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = PlexohColors.TextSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (sources?.uploaderUrl != null) {
                FilterChip(
                    selected = isFollowingChannel,
                    onClick = onToggleFollow,
                    label = { Text(if (isFollowingChannel) "Siguiendo" else "Seguir", fontSize = 11.sp) },
                    leadingIcon = {
                        Icon(
                            if (isFollowingChannel) Icons.Rounded.Check else Icons.Rounded.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PlexohColors.ElectricCyan,
                        selectedLabelColor = PlexohColors.OnCyan,
                        containerColor = PlexohColors.SurfaceCard,
                        labelColor = Color.White
                    )
                )
            }
            if (sources?.chapters?.isNotEmpty() == true) {
                AssistChip(
                    onClick = { onOpenDetails(0) },
                    label = { Text("${sources.chapters.size} cap.", fontSize = 11.sp) }
                )
            }
        }

        Slider(
            value = seekValue.coerceIn(0f, 1f),
            onValueChange = onSeekChange,
            onValueChangeFinished = onSeekFinished,
            enabled = durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = PlexohColors.ElectricCyan,
                activeTrackColor = PlexohColors.ElectricCyan
            )
        )
        if (durationMs > 0L && sponsorSegments.isNotEmpty()) {
            val sponsorMarkerColor = PlexohColors.Success
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .padding(horizontal = 8.dp)
            ) {
                drawRect(color = Color.White.copy(alpha = 0.14f))
                sponsorSegments.forEach { seg ->
                    val startFraction = (seg.startMillis.toFloat() / durationMs).coerceIn(0f, 1f)
                    val endFraction = (seg.endMillis.toFloat() / durationMs).coerceIn(startFraction, 1f)
                    val width = ((endFraction - startFraction) * size.width).coerceAtLeast(3.dp.toPx())
                    drawRect(
                        color = sponsorMarkerColor,
                        topLeft = Offset(startFraction * size.width, 0f),
                        size = Size(width, size.height)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatPlaybackTime(positionMs), color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                    Icon(Icons.Rounded.Replay10, "Retroceder 10 segundos", tint = Color.White)
                }
                IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                    Icon(
                        if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        "Reproducir o pausar",
                        tint = PlexohColors.ElectricCyan
                    )
                }
                IconButton(onClick = {
                    val end = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                    player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end))
                }) {
                    Icon(Icons.Rounded.Forward10, "Avanzar 10 segundos", tint = Color.White)
                }
                IconButton(onClick = onPlayNext, enabled = related.isNotEmpty()) {
                    Icon(Icons.Rounded.SkipNext, "Siguiente video", tint = Color.White)
                }
            }
            Text(formatPlaybackTime(durationMs), color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { qualityMenuExpanded = true }, enabled = sources != null) {
                    Text(selectedVariant?.resolutionLabel ?: sources?.resolutionLabel ?: "Calidad", color = PlexohColors.ElectricCyan)
                }
                DropdownMenu(expanded = qualityMenuExpanded, onDismissRequest = { qualityMenuExpanded = false }) {
                    sources?.availableVariants.orEmpty().forEach { variant ->
                        DropdownMenuItem(
                            text = { Text(variant.resolutionLabel) },
                            onClick = {
                                onSelectVariant(variant)
                                qualityMenuExpanded = false
                            }
                        )
                    }
                }
            }
            if ((sources?.availableAudioTracks?.size ?: 0) > 1) {
                Box {
                    TextButton(onClick = { audioMenuExpanded = true }) {
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = "Idioma de audio",
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = activeAudioTrack?.displayName ?: "Audio",
                            color = PlexohColors.ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(expanded = audioMenuExpanded, onDismissRequest = { audioMenuExpanded = false }) {
                        sources?.availableAudioTracks.orEmpty().forEach { track ->
                            val selected = activeAudioTrack?.id == track.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        buildString {
                                            append(track.displayName)
                                            track.trackTypeLabel?.let { append(" ($it)") }
                                        },
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) PlexohColors.ElectricCyan else Color.Unspecified
                                    )
                                },
                                trailingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                                } else null,
                                onClick = {
                                    onSelectAudioTrack(track)
                                    audioMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
            Box {
                TextButton(onClick = { speedMenuExpanded = true }) {
                    Text("${playbackSpeed}x", color = PlexohColors.ElectricCyan)
                }
                DropdownMenu(expanded = speedMenuExpanded, onDismissRequest = { speedMenuExpanded = false }) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        DropdownMenuItem(
                            text = { Text("${speed}x") },
                            onClick = {
                                onSpeedChange(speed)
                                speedMenuExpanded = false
                            }
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = {
                    if ((sources?.subtitles?.size ?: 0) > 1 && subtitlesEnabled) {
                        subtitleMenuExpanded = true
                    } else {
                        onToggleSubtitles()
                    }
                }) {
                    Icon(
                        Icons.Rounded.ClosedCaption,
                        "Subtítulos",
                        tint = if (subtitlesEnabled) PlexohColors.ElectricCyan else Color.White
                    )
                }
                DropdownMenu(expanded = subtitleMenuExpanded, onDismissRequest = { subtitleMenuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Desactivar subtítulos") },
                        onClick = {
                            if (subtitlesEnabled) onToggleSubtitles()
                            subtitleMenuExpanded = false
                        }
                    )
                    sources?.subtitles.orEmpty().forEach { sub ->
                        val selected = subtitlesEnabled && activeSubtitleLanguage.equals(sub.languageTag, ignoreCase = true)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (sub.isAutoGenerated) "${sub.displayName} (auto)" else sub.displayName,
                                    color = if (selected) PlexohColors.ElectricCyan else Color.Unspecified
                                )
                            },
                            onClick = {
                                onSelectSubtitleLanguage(sub.languageTag)
                                subtitleMenuExpanded = false
                            }
                        )
                    }
                }
            }
            IconButton(onClick = onToggleMute) {
                Icon(
                    if (isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    if (isMuted) "Activar sonido" else "Silenciar",
                    tint = if (isMuted) PlexohColors.Warning else Color.White
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onClick = { onDownload(item) },
                        onLongClick = { onOpenDownloadOptions(item) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.DownloadForOffline,
                    contentDescription = if (directDownload1080p) "Descargar 1080p (mantén para opciones)" else "Descargar",
                    tint = if (directDownload1080p) PlexohColors.ElectricCyan else Color.White
                )
            }
            IconButton(onClick = { onSave(item) }) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
            }
            IconButton(onClick = { onOpenDetails(2) }) {
                Icon(Icons.Rounded.ChatBubbleOutline, "Comentarios y detalles", tint = Color.White)
            }
            IconButton(onClick = { onOpenExternal(item.sourceUrl) }) {
                Icon(Icons.Rounded.OpenInNew, "Abrir en YouTube", tint = Color.White)
            }
            if (allowPictureInPicture) {
                IconButton(onClick = onEnterPictureInPicture) {
                    Icon(Icons.Rounded.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White)
                }
            }
            IconButton(onClick = { onShare(item) }) {
                Icon(Icons.Rounded.Share, "Compartir", tint = Color.White)
            }
        }

        Text("Videos relacionados", color = PlexohColors.ElectricCyan, style = MaterialTheme.typography.titleSmall)
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(related, key = ShortVideoItem::sourceUrl) { relatedItem ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectRelated(relatedItem) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = relatedItem.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(relatedItem.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(relatedItem.author, color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(onClick = { onDownload(relatedItem) }) {
                        Icon(Icons.Rounded.DownloadForOffline, "Descargar", tint = Color.White)
                    }
                    IconButton(onClick = { onSave(relatedItem) }) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Agregar a playlist", tint = Color.White)
                    }
                }
            }
        }
    }
}

private fun preferredVariant(
    sources: ShortPlaybackSources,
    quality: YouTubeHubQuality
): YouTubeVideoVariant? {
    val variants = sources.availableVariants
    if (variants.isEmpty()) return null
    val maximumHeight = quality.height ?: 1080
    return variants.filter { it.height <= maximumHeight }.maxByOrNull { it.height }
        ?: variants.minByOrNull { it.height }
}

private fun formatDuration(durationSeconds: Long): String {
    val seconds = durationSeconds.coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private fun formatViewCount(views: Long): String = when {
    views >= 1_000_000 -> "%.1f M".format(views / 1_000_000.0)
    views >= 1_000 -> "%.1f mil".format(views / 1_000.0)
    else -> views.toString()
}

private fun formatPlaybackTime(positionMillis: Long): String {
    val totalSeconds = (positionMillis.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

private fun openYouTubeAction(
    context: android.content.Context,
    url: String,
    onError: (String) -> Unit
) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (error: android.content.ActivityNotFoundException) {
        onError("No hay una aplicación disponible para abrir YouTube: ${error.message}")
    }
}

private fun shareVideo(
    context: android.content.Context,
    item: ShortVideoItem,
    onError: (String) -> Unit
) {
    try {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.sourceUrl}")
        }
        context.startActivity(Intent.createChooser(shareIntent, "Compartir video"))
    } catch (error: android.content.ActivityNotFoundException) {
        onError("No se pudo abrir el menú para compartir: ${error.message}")
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortPageContent(
    item: ShortVideoItem,
    isCurrentPage: Boolean,
    isInPipMode: Boolean,
    exoPlayer: ExoPlayer,
    resolvedSources: ShortPlaybackSources?,
    activeVariant: YouTubeVideoVariant?,
    activeAudioTrack: YouTubeAudioTrack?,
    isResolving: Boolean,
    isBuffering: Boolean,
    playbackError: String?,
    isPaused: Boolean,
    isMuted: Boolean,
    subtitlesEnabled: Boolean,
    playbackSpeed: Float,
    isSpeedBoostActive: Boolean,
    isFollowingChannel: Boolean,
    positionMs: Long,
    durationMs: Long,
    directDownload1080p: Boolean,
    gesturesEnabled: Boolean,
    showLikes: Boolean,
    showComments: Boolean,
    showShare: Boolean,
    allowPictureInPicture: Boolean,
    onEnterPictureInPicture: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleFollow: () -> Unit,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onOpenOptions: () -> Unit,
    onHoldSpeedChange: (Boolean) -> Unit,
    onSeekTo: (Long) -> Unit,
    onRetry: () -> Unit,
    onDownload: () -> Unit,
    onOpenDownloadOptions: () -> Unit,
    onSave: () -> Unit,
    onOpenDetails: (Int) -> Unit,
    onOpenExternal: (String) -> Unit,
    onShare: (ShortVideoItem) -> Unit
) {
    var audioMenuExpanded by remember(item.sourceUrl) { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isCurrentPage && resolvedSources != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        player = exoPlayer
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) view.player = exoPlayer
                }
            )
        } else {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        PlayerGestureOverlay(
            modifier = Modifier.matchParentSize(),
            player = exoPlayer,
            enabled = gesturesEnabled,
            volumeGesturesEnabled = false,
            onTap = onTogglePause,
            onHoldSpeedChange = onHoldSpeedChange
        )

        if (isCurrentPage && isSpeedBoostActive && !isInPipMode) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 128.dp),
                shape = RoundedCornerShape(18.dp),
                color = Color.Black.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "2.0x Velocidad >>",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = PlexohColors.ElectricCyan,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (isCurrentPage && (isResolving || (resolvedSources != null && isBuffering))) {
            CircularProgressIndicator(
                color = PlexohColors.ElectricCyan,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        if (isCurrentPage && playbackError != null && resolvedSources == null && !isResolving) {
            Card(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard.copy(alpha = 0.92f)),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = PlexohColors.Error)
                    Text(
                        text = playbackError,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PlexohColors.OnCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Reintentar", color = PlexohColors.OnCyan)
                    }
                }
            }
        }

        if (isCurrentPage && isPaused && playbackError == null && !isBuffering) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "Reproducir",
                tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.Center).size(80.dp)
            )
        }

        if (!isInPipMode) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                            .clickable { onOpenDetails(1) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = item.author,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (resolvedSources?.uploaderUrl != null) {
                                Surface(
                                    onClick = onToggleFollow,
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isFollowingChannel) {
                                        PlexohColors.ElectricCyan
                                    } else {
                                        Color.White.copy(alpha = 0.2f)
                                    }
                                ) {
                                    Text(
                                        text = if (isFollowingChannel) "Siguiendo" else "Seguir",
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isFollowingChannel) PlexohColors.OnCyan else Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val qualityBadge = activeVariant?.resolutionLabel ?: resolvedSources?.resolutionLabel
                        val speedBadge = if (playbackSpeed != 1f) "${playbackSpeed}x" else null
                        val viewsBadge = (resolvedSources?.viewCount ?: item.viewCount)?.let {
                            "${formatViewCount(it)} vistas"
                        }
                        if (qualityBadge != null || viewsBadge != null || speedBadge != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = listOfNotNull(qualityBadge, speedBadge, viewsBadge).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan
                            )
                        }
                        if ((resolvedSources?.availableAudioTracks?.size ?: 0) > 1) {
                            Spacer(Modifier.height(6.dp))
                            Box {
                                Surface(
                                    onClick = { audioMenuExpanded = true },
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.Black.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Translate,
                                            contentDescription = "Idioma de audio",
                                            tint = PlexohColors.ElectricCyan,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Audio: ${activeAudioTrack?.displayName ?: "Original"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            Icons.Rounded.ArrowDropDown,
                                            contentDescription = null,
                                            tint = PlexohColors.ElectricCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = audioMenuExpanded,
                                    onDismissRequest = { audioMenuExpanded = false }
                                ) {
                                    resolvedSources?.availableAudioTracks.orEmpty().forEach { track ->
                                        val selected = activeAudioTrack?.id == track.id
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    buildString {
                                                        append(track.displayName)
                                                        track.trackTypeLabel?.let { append(" ($it)") }
                                                    },
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (selected) PlexohColors.ElectricCyan else Color.Unspecified
                                                )
                                            },
                                            trailingIcon = if (selected) {
                                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = PlexohColors.ElectricCyan) }
                                            } else null,
                                            onClick = {
                                                onSelectAudioTrack(track)
                                                audioMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShortActionButton(
                            icon = Icons.Rounded.Tune,
                            label = "Opciones",
                            onClick = onOpenOptions,
                            highlighted = (resolvedSources?.availableAudioTracks?.size ?: 0) > 1
                        )
                        if (allowPictureInPicture) {
                            ShortActionButton(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                label = "PiP",
                                onClick = onEnterPictureInPicture
                            )
                        }
                        ShortActionButton(
                            icon = if (isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                            label = if (isMuted) "Mudo" else "Audio",
                            onClick = onToggleMute,
                            highlighted = isMuted
                        )
                        ShortActionButton(
                            icon = Icons.Rounded.ClosedCaption,
                            label = "CC",
                            onClick = onToggleSubtitles,
                            highlighted = subtitlesEnabled
                        )
                        ShortActionButton(icon = Icons.Rounded.BookmarkAdd, label = "Guardar", onClick = onSave)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ShortActionButton(
                                icon = Icons.Rounded.Download,
                                label = "Turbo",
                                onClick = onDownload,
                                onLongClick = onOpenDownloadOptions,
                                highlighted = true
                            )
                            Text(
                                if (directDownload1080p) "(1080p)" else "(Calidad)",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexohColors.ElectricCyan,
                                fontSize = 9.sp
                            )
                        }
                        if (showLikes) {
                            ShortActionButton(
                                icon = Icons.Rounded.ThumbUp,
                                label = "Me gusta",
                                onClick = { onOpenExternal(item.sourceUrl) }
                            )
                        }
                        if (showComments) {
                            ShortActionButton(
                                icon = Icons.Rounded.ChatBubbleOutline,
                                label = "Comentarios",
                                onClick = { onOpenDetails(2) }
                            )
                        }
                        if (showShare) {
                            ShortActionButton(
                                icon = Icons.Rounded.Share,
                                label = "Compartir",
                                onClick = { onShare(item) }
                            )
                        }
                    }
                }

                if (isCurrentPage && durationMs > 0L) {
                    Spacer(Modifier.height(6.dp))
                    val progress = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Slider(
                            value = progress,
                            onValueChange = { fraction -> onSeekTo((fraction * durationMs).toLong()) },
                            colors = SliderDefaults.colors(
                                thumbColor = PlexohColors.ElectricCyan,
                                activeTrackColor = PlexohColors.ElectricCyan,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.weight(1f).height(22.dp)
                        )
                        Text(
                            text = "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerGestureOverlay(
    modifier: Modifier,
    player: Player,
    enabled: Boolean,
    volumeGesturesEnabled: Boolean = true,
    onTap: (() -> Unit)? = null,
    onHoldSpeedChange: ((Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldSpeedChange by rememberUpdatedState(onHoldSpeedChange)
    val hasHoldSpeed = onHoldSpeedChange != null
    var seekHudSide by remember { mutableStateOf<Int?>(null) }
    var seekHudCounter by remember { mutableIntStateOf(0) }

    LaunchedEffect(seekHudCounter) {
        if (seekHudCounter > 0) {
            delay(650L)
            seekHudSide = null
        }
    }

    val gestureModifier = if (enabled) {
        Modifier
            .pointerInput(player, hasHoldSpeed) {
                var pressActive = false
                var longPressTriggered = false
                detectTapGestures(
                    onPress = {
                        pressActive = true
                        longPressTriggered = false
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressActive = false
                            if (longPressTriggered) {
                                longPressTriggered = false
                                currentOnHoldSpeedChange?.invoke(false)
                            }
                        }
                    },
                    onLongPress = {
                        if (pressActive && hasHoldSpeed) {
                            longPressTriggered = true
                            currentOnHoldSpeedChange?.invoke(true)
                        }
                    },
                    onTap = { currentOnTap?.invoke() },
                    onDoubleTap = { offset ->
                        val isRewind = offset.x < size.width / 2f
                        val delta = if (isRewind) -10_000L else 10_000L
                        val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                        player.seekTo((player.currentPosition + delta).coerceIn(0L, duration))
                        seekHudSide = if (isRewind) -1 else 1
                        seekHudCounter++
                    }
                )
            }
            .then(
                if (volumeGesturesEnabled) {
                    Modifier.pointerInput(player, audioManager) {
                        var dragStartX = 0f
                        detectDragGestures(
                            onDragStart = { dragStartX = it.x },
                            onDrag = { change, dragAmount ->
                                if (dragStartX >= size.width / 2f) {
                                    val height = size.height.coerceAtLeast(1).toFloat()
                                    val adjustment = (-dragAmount.y / height).coerceIn(-0.15f, 0.15f)
                                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    val nextVolume = (currentVolume + (adjustment * maxVolume).toInt())
                                        .coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVolume, 0)
                                    change.consume()
                                }
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    } else {
        Modifier
    }

    Box(modifier = modifier.then(gestureModifier)) {
        AnimatedVisibility(
            visible = seekHudSide == -1,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    Text("-10s", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        AnimatedVisibility(
            visible = seekHudSide == 1,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                    Text("+10s", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (highlighted) PlexohColors.ElectricCyan else Color.White.copy(alpha = 0.2f))
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (highlighted) PlexohColors.OnCyan else Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

@Composable
private fun ShortsPlaylistDialog(playlistNames: List<String>, onDismiss: () -> Unit, onSelectPlaylist: (String) -> Unit) {
    var createMode by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Guardar en Playlist", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!createMode) {
                    (listOf("Playlist (YouTube Hub)", "Playlist (Music Hub)") + playlistNames)
                        .distinct()
                        .forEach { name ->
                            TextButton(onClick = { onSelectPlaylist(name) }, modifier = Modifier.fillMaxWidth()) {
                                Text(name, color = PlexohColors.TextPrimary)
                            }
                        }
                    TextButton(onClick = { createMode = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("+ Crear playlist", color = PlexohColors.ElectricCyan)
                    }
                } else {
                    OutlinedTextField(
                        value = playlistName,
                        onValueChange = { playlistName = it },
                        singleLine = true,
                        label = { Text("Nombre de la playlist") }
                    )
                    Button(
                        onClick = { onSelectPlaylist(playlistName.trim()) },
                        enabled = playlistName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Guardar")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar", color = PlexohColors.TextSecondary) } }
    )
}

@Composable
private fun YouTubeHubDownloadDialog(
    item: ShortVideoItem,
    defaultQuality: YouTubeHubQuality,
    onDismiss: () -> Unit,
    onDownload: (MediaFormatOption) -> Unit
) {
    var category by remember(item.sourceUrl) { mutableStateOf(MediaCategory.VIDEO) }
    var quality by remember(item.sourceUrl, defaultQuality) { mutableStateOf(defaultQuality) }
    var audioFormat by remember(item.sourceUrl) { mutableStateOf(AudioQualityFormat.MP3) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text("Descargar video", color = PlexohColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(item.title, color = PlexohColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = category == MediaCategory.VIDEO,
                        onClick = { category = MediaCategory.VIDEO },
                        label = { Text("Video MP4") }
                    )
                    FilterChip(
                        selected = category == MediaCategory.AUDIO,
                        onClick = { category = MediaCategory.AUDIO },
                        label = { Text("Audio") }
                    )
                }
                if (category == MediaCategory.VIDEO) {
                    Text("Calidad", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                    Column {
                        YouTubeHubQuality.entries.forEach { option ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { quality = option },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = quality == option,
                                    onClick = { quality = option },
                                    colors = RadioButtonDefaults.colors(selectedColor = PlexohColors.ElectricCyan)
                                )
                                Text(option.label, color = PlexohColors.TextPrimary)
                            }
                        }
                    }
                } else {
                    Text("Formato de audio", color = PlexohColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(AudioQualityFormat.MP3, AudioQualityFormat.M4A).forEach { option ->
                            FilterChip(
                                selected = audioFormat == option,
                                onClick = { audioFormat = option },
                                label = { Text(option.label) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val format = if (category == MediaCategory.VIDEO) {
                        val height = quality.height ?: 4320
                        val label = if (quality == YouTubeHubQuality.AUTO) "Mejor disponible" else quality.label
                        MediaFormatOption(
                            id = "youtube_hub_video_${height}p",
                            label = "$label MP4",
                            extension = "mp4",
                            category = MediaCategory.VIDEO,
                            resolution = "${height}p",
                            estimatedSizeBytes = 0L,
                            estimatedSizeLabel = label,
                            requiresMuxing = true
                        )
                    } else {
                        MediaFormatOption(
                            id = "youtube_hub_audio_${audioFormat.extension}",
                            label = audioFormat.label,
                            extension = audioFormat.extension,
                            category = MediaCategory.AUDIO,
                            resolution = audioFormat.bitrateHint,
                            estimatedSizeBytes = 0L,
                            estimatedSizeLabel = "Tamaño variable",
                            requiresMuxing = true
                        )
                    }
                    onDownload(format)
                },
                colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
            ) {
                Text("Encolar descarga", color = PlexohColors.OnCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar", color = PlexohColors.TextSecondary) }
        }
    )
}
