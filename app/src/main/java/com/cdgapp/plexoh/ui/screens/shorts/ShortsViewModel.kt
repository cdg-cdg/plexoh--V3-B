package com.cdgapp.plexoh.ui.screens.shorts

import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeAudioTrack
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeCommentsPage
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.local.YouTubeHistoryDao
import com.cdgapp.plexoh.data.local.YouTubeHistoryEntity
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.playback.SponsorBlockRepository
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.preferences.FollowedYouTubeChannel
import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettings
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class ShortsCategory(
    val label: String,
    val query: String
)

data class ShortsUiState(
    val items: List<ShortVideoItem> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val nextPageToken: String? = null,
    val selectedQuery: String = "#trending",
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val activeChannelUrl: String? = null,
    val activeChannelName: String? = null,
    val resolvedSources: Map<String, ShortPlaybackSources> = emptyMap(),
    val resolvingUrls: Set<String> = emptySet(),
    val playbackErrors: Map<String, String> = emptyMap(),
    val sponsorSegments: Map<String, List<SponsorSegment>> = emptyMap(),
    val playlistTarget: ShortVideoItem? = null,
    val downloadTarget: ShortVideoItem? = null,
    val detailsTarget: ShortVideoItem? = null,
    val detailsInitialTab: Int = 2,
    val isLoadingComments: Boolean = false,
    val commentsPage: YouTubeCommentsPage? = null,
    val commentsError: String? = null,
    val selectedVideo: ShortVideoItem? = null,
    val selectedPlaybackVariant: YouTubeVideoVariant? = null,
    val selectedShortVariants: Map<String, YouTubeVideoVariant> = emptyMap(),
    val selectedAudioTracks: Map<String, YouTubeAudioTrack> = emptyMap(),
    val selectedSubtitleLanguages: Map<String, String> = emptyMap(),
    val playbackSpeed: Float = 1f,
    val selectedTab: YouTubeHubTab = YouTubeHubTab.VIDEOS,
    val hubSettings: YouTubeHubSettings = YouTubeHubSettings(),
    val settingsLoaded: Boolean = false,
    val feedbackMessage: String? = null,
    val showSettings: Boolean = false,
    // Settings from preferences
    val useSponsorBlock: Boolean = true,
    val showCategoryChips: Boolean = false,
    val directDownload1080p: Boolean = false
)

@HiltViewModel
@OptIn(UnstableApi::class)
class ShortsViewModel @Inject constructor(
    private val newPipeMediaEngine: NewPipeMediaEngine,
    private val libraryRepository: LibraryRepository,
    private val watchLaterDao: WatchLaterDao,
    private val youtubeHistoryDao: YouTubeHistoryDao,
    private val hubSettingsStore: YouTubeHubSettingsStore,
    private val sponsorBlockRepository: SponsorBlockRepository,
    private val shieldFilterProvider: ShieldFilterProvider,
    private val mediaCache: PlexohMediaCache,
    val youtubeHubPlaybackManager: YouTubeHubPlaybackManager
) : ViewModel() {

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var commentsJob: Job? = null
    private var loadMoreGeneration = 0
    private var loadGeneration = 0

    val categories: List<ShortsCategory> = listOf(
        ShortsCategory("Tendencias", "#trending"),
        ShortsCategory("Música", "music"),
        ShortsCategory("Gaming", "gaming"),
        ShortsCategory("Humor", "comedy"),
        ShortsCategory("Tecnología", "tech")
    )

    val playlistNames: StateFlow<List<String>> = watchLaterDao.observeAll()
        .map { items -> items.map { it.playlistName }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val watchHistory: StateFlow<List<YouTubeHistoryEntity>> = youtubeHistoryDao.observeRecentHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(ShortsUiState())
    val uiState: StateFlow<ShortsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            var firstEmission = true
            hubSettingsStore.settings
                .catch { error ->
                    DiagnosticLogger.record("YouTubeHub/Settings", "No se pudieron leer los ajustes", error)
                    _uiState.update {
                        it.copy(feedbackMessage = "No se pudieron cargar los ajustes de YouTube Hub: ${error.message}")
                    }
                }
                .collect { settings ->
                    val initialTab = if (firstEmission) settings.initialTab else null
                    firstEmission = false
                    _uiState.update { state ->
                        state.copy(
                            hubSettings = settings,
                            useSponsorBlock = settings.useSponsorBlock,
                            showCategoryChips = settings.showCategoryChips,
                            directDownload1080p = settings.directDownload1080p,
                            selectedTab = initialTab ?: state.selectedTab,
                            settingsLoaded = true
                        )
                    }
                    youtubeHubPlaybackManager.setSponsorBlockEnabled(settings.useSponsorBlock)
                    youtubeHubPlaybackManager.setBackgroundPlaybackEnabled(settings.backgroundPlayback)
                    youtubeHubPlaybackManager.setSubtitlesEnabled(
                        settings.subtitlesEnabled,
                        settings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }
                    )
                    if (initialTab != null) {
                        loadCategory(defaultQuery(initialTab))
                    }
                }
        }
    }

    fun setSelectedTab(tab: YouTubeHubTab) {
        if (_uiState.value.selectedTab == tab) return
        val activeUrl = _uiState.value.activeChannelUrl
        val activeName = _uiState.value.activeChannelName
        _uiState.update {
            it.copy(selectedTab = tab, selectedVideo = null, selectedPlaybackVariant = null)
        }
        if (activeUrl != null && activeName != null) {
            loadFollowedChannel(FollowedYouTubeChannel(activeUrl, activeName))
        } else {
            loadCategory(defaultQuery(tab))
        }
    }

    fun setInitialTab(tab: YouTubeHubTab) = persistSetting("No se pudo guardar la pestaña inicial") {
        hubSettingsStore.setInitialTab(tab)
    }

    fun setShowLikesInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Me gusta") {
        hubSettingsStore.setShowLikesInVideos(enabled)
    }

    fun setShowCommentsInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Comentarios") {
        hubSettingsStore.setShowCommentsInVideos(enabled)
    }

    fun setShowShareInVideos(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Compartir") {
        hubSettingsStore.setShowShareInVideos(enabled)
    }

    fun setShowLikesInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Me gusta") {
        hubSettingsStore.setShowLikesInShorts(enabled)
    }

    fun setShowCommentsInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Comentarios") {
        hubSettingsStore.setShowCommentsInShorts(enabled)
    }

    fun setShowShareInShorts(enabled: Boolean) = persistSetting("No se pudo guardar la opción de Compartir") {
        hubSettingsStore.setShowShareInShorts(enabled)
    }

    fun setUseSponsorBlock(enabled: Boolean) = persistSetting("No se pudo guardar SponsorBlock") {
        hubSettingsStore.setUseSponsorBlock(enabled)
        youtubeHubPlaybackManager.setSponsorBlockEnabled(enabled)
        if (!enabled) _uiState.update { it.copy(sponsorSegments = emptyMap()) }
    }

    fun setBlockAdsAndTrackers(enabled: Boolean) = viewModelScope.launch {
        try {
            shieldFilterProvider.setBlockAds(enabled)
            hubSettingsStore.setBlockAdsAndTrackers(enabled)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DiagnosticLogger.record("YouTubeHub/Settings", "No se pudo actualizar el bloqueo", error)
            notifyMessage("No se pudo actualizar el bloqueo de anuncios: ${error.message}")
        }
    }

    fun setBackgroundPlayback(enabled: Boolean) =
        persistSetting("No se pudo guardar la reproducción en segundo plano") {
            youtubeHubPlaybackManager.setBackgroundPlaybackEnabled(enabled)
            hubSettingsStore.setBackgroundPlayback(enabled)
        }

    fun setPictureInPicture(enabled: Boolean) =
        persistSetting("No se pudo guardar Picture-in-Picture") {
            hubSettingsStore.setPictureInPicture(enabled)
        }

    fun setPlayerGestures(enabled: Boolean) =
        persistSetting("No se pudieron guardar los gestos") {
            hubSettingsStore.setPlayerGestures(enabled)
        }

    fun setAutoPlayNextVideo(enabled: Boolean) =
        persistSetting("No se pudo guardar la reproducción automática") {
            hubSettingsStore.setAutoPlayNextVideo(enabled)
        }

    fun setAutoAdvanceShorts(enabled: Boolean) =
        persistSetting("No se pudo guardar el avance automático de Shorts") {
            hubSettingsStore.setAutoAdvanceShorts(enabled)
            if (_uiState.value.selectedTab == YouTubeHubTab.SHORTS) {
                youtubeHubPlaybackManager.setRepeatOne(!enabled)
            }
        }

    fun setSubtitlesEnabled(enabled: Boolean) =
        persistSetting("No se pudieron guardar los subtítulos") {
            hubSettingsStore.setSubtitlesEnabled(enabled)
            val activeUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl
            val lang = activeUrl?.let { _uiState.value.selectedSubtitleLanguages[it] }
                ?: _uiState.value.hubSettings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }
            youtubeHubPlaybackManager.setSubtitlesEnabled(enabled, lang)
        }

    fun selectSubtitleLanguage(videoUrl: String, languageTag: String) {
        _uiState.update { state ->
            state.copy(selectedSubtitleLanguages = state.selectedSubtitleLanguages + (videoUrl to languageTag))
        }
        youtubeHubPlaybackManager.setSubtitlesEnabled(true, languageTag)
        persistSetting("No se pudieron guardar los subtítulos") {
            hubSettingsStore.setSubtitlesEnabled(true)
            hubSettingsStore.setPreferredSubtitleLanguage(languageTag)
        }
    }

    fun setPreferredAudioLanguage(languageTag: String) =
        persistSetting("No se pudo guardar el idioma de audio preferido") {
            val clean = languageTag.trim()
            hubSettingsStore.setPreferredAudioLanguage(clean)
            if (clean.isBlank()) {
                _uiState.update { it.copy(selectedAudioTracks = emptyMap()) }
            }
        }

    fun selectAudioTrack(
        videoUrl: String,
        track: YouTubeAudioTrack,
        persistAsPreferred: Boolean = false
    ) {
        _uiState.update { state ->
            state.copy(selectedAudioTracks = state.selectedAudioTracks + (videoUrl to track))
        }
        if (persistAsPreferred && track.languageTag.isNotBlank()) {
            setPreferredAudioLanguage(track.languageTag)
        }
    }

    fun selectShortVariant(videoUrl: String, variant: YouTubeVideoVariant) {
        _uiState.update { state ->
            state.copy(selectedShortVariants = state.selectedShortVariants + (videoUrl to variant))
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        _uiState.update { it.copy(playbackSpeed = clamped) }
        youtubeHubPlaybackManager.setPlaybackSpeed(clamped)
    }

    fun setTemporarySpeedBoost(boosted: Boolean) {
        val target = if (boosted) 2f else _uiState.value.playbackSpeed
        youtubeHubPlaybackManager.setPlaybackSpeed(target)
    }

    fun toggleMute() {
        youtubeHubPlaybackManager.toggleMute()
    }

    fun setDefaultPlaybackQuality(quality: YouTubeHubQuality) =
        persistSetting("No se pudo guardar la calidad de reproducción") {
            hubSettingsStore.setPlaybackQuality(quality)
        }

    fun setDefaultDownloadQuality(quality: YouTubeHubQuality) =
        persistSetting("No se pudo guardar la calidad de descarga") {
            hubSettingsStore.setDownloadQuality(quality)
        }

    private fun persistSetting(errorPrefix: String, update: suspend () -> Unit) =
        viewModelScope.launch {
            try {
                update()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DiagnosticLogger.record("YouTubeHub/Settings", errorPrefix, error)
                notifyMessage("$errorPrefix: ${error.message}")
            }
        }

    fun toggleSettings() {
        _uiState.update { it.copy(showSettings = !it.showSettings) }
    }

    fun setShowCategoryChips(enabled: Boolean) {
        persistSetting("No se pudo guardar la opción de categorías") {
            hubSettingsStore.setShowCategoryChips(enabled)
        }
    }

    fun setDirectDownload1080p(enabled: Boolean) {
        persistSetting("No se pudo guardar la calidad de descarga") {
            hubSettingsStore.setDirectDownload1080p(enabled)
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun notifyMessage(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun performSearch() {
        val state = _uiState.value
        val query = state.searchQuery.trim()
        if (query.isBlank()) return
        val filterShorts = state.selectedTab == YouTubeHubTab.SHORTS
        val searchQuery = if (filterShorts && !query.contains("#shorts", true)) "$query #shorts" else query
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()

        _uiState.update {
            it.copy(
                isLoading = true,
                isSearching = true,
                activeChannelUrl = null,
                activeChannelName = null,
                errorMessage = null,
                selectedQuery = searchQuery,
                items = emptyList(),
                nextPageToken = null,
                isLoadingMore = false,
                resolvedSources = emptyMap(),
                resolvingUrls = emptySet(),
                playbackErrors = emptyMap()
            )
        }

        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchYouTubeHubCategory(searchQuery, filterShorts = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, state.selectedTab)
                        _uiState.update {
                            it.copy(
                                items = visibleItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (visibleItems.isEmpty()) "No se encontraron resultados" else null
                            )
                        }
                        if (visibleItems.isNotEmpty() && filterShorts) {
                            ensureResolvedForPage(0)
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update {
                            it.copy(errorMessage = err.message ?: "Error en la búsqueda")
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false, isSearching = false) }
                }
            }
        }
    }

    fun loadCategory(query: String) {
        val selectedTab = _uiState.value.selectedTab
        val filterShorts = selectedTab == YouTubeHubTab.SHORTS
        val engineQuery = effectiveCategoryQuery(query, filterShorts)
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()
        _uiState.update {
            it.copy(
                isLoading = true,
                isSearching = false,
                activeChannelUrl = null,
                activeChannelName = null,
                errorMessage = null,
                selectedQuery = query,
                searchQuery = "",
                selectedVideo = null,
                selectedPlaybackVariant = null,
                items = emptyList(),
                nextPageToken = null,
                isLoadingMore = false,
                resolvedSources = emptyMap(),
                resolvingUrls = emptySet(),
                playbackErrors = emptyMap()
            )
        }
        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchYouTubeHubCategory(engineQuery, filterShorts = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, selectedTab)
                        _uiState.update {
                            it.copy(
                                items = visibleItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (visibleItems.isEmpty()) "No hay contenido disponible" else null
                            )
                        }
                        if (visibleItems.isNotEmpty() && filterShorts) {
                            ensureResolvedForPage(0)
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update {
                            it.copy(errorMessage = err.message ?: "No se pudo cargar la categoría")
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun loadFollowedChannel(channel: FollowedYouTubeChannel) {
        val selectedTab = _uiState.value.selectedTab
        val filterShorts = selectedTab == YouTubeHubTab.SHORTS
        val generation = ++loadGeneration
        loadMoreGeneration++
        loadMoreJob?.cancel()
        loadJob?.cancel()
        _uiState.update {
            it.copy(
                isLoading = true,
                isSearching = false,
                activeChannelUrl = channel.url,
                activeChannelName = channel.name,
                searchQuery = "",
                selectedVideo = null,
                selectedPlaybackVariant = null,
                errorMessage = null,
                items = emptyList(),
                nextPageToken = null,
                isLoadingMore = false,
                resolvedSources = emptyMap(),
                resolvingUrls = emptySet(),
                playbackErrors = emptyMap()
            )
        }
        loadJob = viewModelScope.launch {
            try {
                newPipeMediaEngine.fetchChannelFeed(channel.url, shortsOnly = filterShorts)
                    .onSuccess { page ->
                        if (generation != loadGeneration) return@onSuccess
                        val visibleItems = visibleItemsForTab(page.items, selectedTab)
                        _uiState.update {
                            it.copy(
                                items = visibleItems,
                                nextPageToken = page.nextPageToken,
                                errorMessage = if (visibleItems.isEmpty()) {
                                    "Este canal no tiene ${if (filterShorts) "Shorts" else "videos"} recientes"
                                } else {
                                    null
                                }
                            )
                        }
                        if (visibleItems.isNotEmpty() && filterShorts) {
                            ensureResolvedForPage(0)
                        }
                    }
                    .onFailure { err ->
                        if (generation != loadGeneration) return@onFailure
                        _uiState.update {
                            it.copy(errorMessage = err.message ?: "No se pudo cargar el canal")
                        }
                    }
            } finally {
                if (generation == loadGeneration) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun toggleFollowChannel(channelUrl: String?, channelName: String, avatarUrl: String?) {
        val cleanUrl = channelUrl?.trim()?.takeIf { it.isNotBlank() }
        if (cleanUrl == null) {
            notifyMessage("Abre un video o espera a que cargue el canal para seguirlo")
            return
        }
        viewModelScope.launch {
            try {
                val nowFollowing = hubSettingsStore.toggleFollowedChannel(
                    FollowedYouTubeChannel(
                        url = cleanUrl,
                        name = channelName.ifBlank { "Canal" },
                        avatarUrl = avatarUrl
                    )
                )
                notifyMessage(
                    if (nowFollowing) "Siguiendo a $channelName" else "Dejaste de seguir a $channelName"
                )
            } catch (error: Exception) {
                notifyMessage("No se pudo actualizar el canal seguido: ${error.message}")
            }
        }
    }

    fun openDetailsSheet(item: ShortVideoItem, initialTab: Int = 2) {
        _uiState.update {
            it.copy(
                detailsTarget = item,
                detailsInitialTab = initialTab,
                commentsPage = null,
                commentsError = null
            )
        }
        resolveUrl(item.sourceUrl)
        loadComments(item.sourceUrl)
    }

    fun closeDetailsSheet() {
        commentsJob?.cancel()
        _uiState.update {
            it.copy(detailsTarget = null, isLoadingComments = false)
        }
    }

    fun loadComments(videoUrl: String) {
        commentsJob?.cancel()
        _uiState.update { it.copy(isLoadingComments = true, commentsError = null) }
        commentsJob = viewModelScope.launch {
            newPipeMediaEngine.fetchVideoComments(videoUrl)
                .onSuccess { page ->
                    _uiState.update { state ->
                        if (state.detailsTarget?.sourceUrl == videoUrl) {
                            state.copy(isLoadingComments = false, commentsPage = page, commentsError = null)
                        } else {
                            state
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        if (state.detailsTarget?.sourceUrl == videoUrl) {
                            state.copy(
                                isLoadingComments = false,
                                commentsError = err.message ?: "No se pudieron cargar los comentarios"
                            )
                        } else {
                            state
                        }
                    }
                }
        }
    }

    fun ensureResolvedForPage(index: Int) {
        val items = _uiState.value.items
        if (index !in items.indices) return
        resolveUrl(items[index].sourceUrl, prefetch = false)
        items.getOrNull(index + 1)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        items.getOrNull(index + 2)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        items.getOrNull(index + 3)?.let { resolveUrl(it.sourceUrl, prefetch = true) }
        if (index >= items.lastIndex - 4) loadNextPage()
    }

    fun maybeLoadNextVideoPage(index: Int) {
        if (_uiState.value.selectedTab == YouTubeHubTab.VIDEOS &&
            index >= _uiState.value.items.lastIndex - 4
        ) {
            loadNextPage()
        }
    }

    private fun loadNextPage() {
        val state = _uiState.value
        val token = state.nextPageToken ?: return
        if (state.isLoadingMore) return
        val generation = ++loadMoreGeneration
        val filterShorts = state.selectedTab == YouTubeHubTab.SHORTS
        _uiState.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val result = if (state.activeChannelUrl != null) {
                    newPipeMediaEngine.fetchChannelFeed(
                        channelUrl = state.activeChannelUrl,
                        shortsOnly = filterShorts,
                        pageToken = token
                    )
                } else {
                    newPipeMediaEngine.fetchYouTubeHubCategory(
                        categoryQuery = effectiveCategoryQuery(state.selectedQuery, filterShorts),
                        filterShorts = filterShorts,
                        pageToken = token
                    )
                }
                result.onSuccess { page ->
                    if (generation != loadMoreGeneration) return@onSuccess
                    _uiState.update { current ->
                        if (current.selectedQuery != state.selectedQuery ||
                            current.activeChannelUrl != state.activeChannelUrl ||
                            current.nextPageToken != token
                        ) return@update current
                        val existingUrls = current.items.asSequence().map { it.sourceUrl }.toHashSet()
                        val pageItems = visibleItemsForTab(page.items, current.selectedTab)
                        current.copy(
                            items = current.items + pageItems.filter { it.sourceUrl !in existingUrls },
                            nextPageToken = page.nextPageToken
                        )
                    }
                }.onFailure { error ->
                    if (generation == loadMoreGeneration) {
                        _uiState.update { current ->
                            if (current.selectedQuery == state.selectedQuery &&
                                current.activeChannelUrl == state.activeChannelUrl &&
                                current.nextPageToken == token
                            ) {
                                current.copy(feedbackMessage = error.message ?: "No se pudo cargar más contenido")
                            } else {
                                current
                            }
                        }
                    }
                }
            } finally {
                if (generation == loadMoreGeneration) {
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
            }
        }
    }

    fun retryShortPlayback(url: String) {
        _uiState.update { state ->
            state.copy(
                playbackErrors = state.playbackErrors - url,
                resolvedSources = state.resolvedSources - url
            )
        }
        resolveUrl(url)
    }

    private fun resolveUrl(url: String, prefetch: Boolean = false) {
        val current = _uiState.value
        if (url in current.resolvedSources || url in current.resolvingUrls) return
        _uiState.update { it.copy(resolvingUrls = it.resolvingUrls + url) }
        viewModelScope.launch {
            try {
                newPipeMediaEngine.resolveShortPlaybackSources(url)
                    .onSuccess { sources ->
                        _uiState.update {
                            it.copy(
                                resolvedSources = it.resolvedSources + (url to sources),
                                playbackErrors = it.playbackErrors - url
                            )
                        }
                        if (prefetch && _uiState.value.selectedTab == YouTubeHubTab.SHORTS) {
                            launch {
                                val headers = mapOf("Referer" to "https://www.youtube.com/")
                                val activeAudio = resolveActiveAudioTrack(url, sources)
                                mediaCache.prefetchUrl(sources.videoUrl, headers = headers)
                                (activeAudio?.audioUrl ?: sources.audioUrl)?.let { audio ->
                                    mediaCache.prefetchUrl(
                                        url = audio,
                                        maxPrefetchBytes = 512_000L,
                                        headers = headers
                                    )
                                }
                            }
                        }
                        if (_uiState.value.hubSettings.useSponsorBlock) {
                            sponsorBlockRepository.fetchSegments(url)
                                .onSuccess { segments ->
                                    youtubeHubPlaybackManager.setSponsorSegments(url, segments)
                                    _uiState.update {
                                        it.copy(sponsorSegments = it.sponsorSegments + (url to segments))
                                    }
                                }
                                .onFailure { error ->
                                    DiagnosticLogger.record(
                                        "YouTubeHub/SponsorBlock",
                                        "No se pudieron consultar segmentos para $url",
                                        error
                                    )
                                }
                        }
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(playbackErrors = it.playbackErrors + (url to (err.message ?: "Error al cargar stream")))
                        }
                    }
            } finally {
                _uiState.update { it.copy(resolvingUrls = it.resolvingUrls - url) }
            }
        }
    }

    fun selectVideo(item: ShortVideoItem) {
        _uiState.update { it.copy(selectedVideo = item, selectedPlaybackVariant = null) }
        resolveUrl(item.sourceUrl)
    }

    fun playNextRelatedVideo(): Boolean {
        saveCurrentWatchProgress()
        val state = _uiState.value
        val current = state.selectedVideo ?: return false
        val related = state.resolvedSources[current.sourceUrl]?.relatedItems.orEmpty()
        val nextItem = related.firstOrNull { it.sourceUrl != current.sourceUrl }
            ?: run {
                val idx = state.items.indexOfFirst { it.sourceUrl == current.sourceUrl }
                if (idx >= 0) state.items.getOrNull(idx + 1) else null
            }
            ?: return false
        selectVideo(nextItem)
        return true
    }

    fun closeSelectedVideo() {
        saveCurrentWatchProgress()
        _uiState.update { it.copy(selectedVideo = null, selectedPlaybackVariant = null) }
    }

    fun saveCurrentWatchProgress() {
        val currentUrl = youtubeHubPlaybackManager.state.value.nowPlaying?.sourceUrl ?: return
        val pos = youtubeHubPlaybackManager.player.currentPosition.coerceAtLeast(0L)
        viewModelScope.launch {
            runCatching { youtubeHistoryDao.updatePosition(currentUrl, pos) }
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            runCatching { youtubeHistoryDao.clearHistory() }
            notifyMessage("Historial de YouTube Hub limpiado")
        }
    }

    fun selectPlaybackVariant(variant: YouTubeVideoVariant) {
        _uiState.update { it.copy(selectedPlaybackVariant = variant) }
    }

    fun resolveActiveAudioTrack(
        videoUrl: String,
        sources: ShortPlaybackSources,
        state: ShortsUiState = _uiState.value
    ): YouTubeAudioTrack? {
        val tracks = sources.availableAudioTracks
        if (tracks.isEmpty()) return null
        state.selectedAudioTracks[videoUrl]?.let { chosen ->
            tracks.firstOrNull { it.id == chosen.id }?.let { return it }
        }
        val preferredLang = state.hubSettings.preferredAudioLanguage.trim()
        if (preferredLang.isNotBlank()) {
            matchAudioTrackByLanguage(tracks, preferredLang)?.let { return it }
        }
        return tracks.firstOrNull { it.isOriginal } ?: tracks.firstOrNull()
    }

    private fun matchAudioTrackByLanguage(
        tracks: List<YouTubeAudioTrack>,
        languageTag: String
    ): YouTubeAudioTrack? {
        val clean = languageTag.trim()
        tracks.firstOrNull { it.languageTag.equals(clean, ignoreCase = true) }?.let { return it }
        val base = clean.substringBefore('-').lowercase()
        tracks.firstOrNull {
            it.languageTag.substringBefore('-').equals(base, ignoreCase = true)
        }?.let { return it }
        val aliases = when (base) {
            "es" -> listOf("español", "espanol", "spanish", "latino")
            "en" -> listOf("inglés", "ingles", "english")
            "pt" -> listOf("portugués", "portugues", "portuguese", "brasil")
            "fr" -> listOf("francés", "frances", "french")
            "de" -> listOf("alemán", "aleman", "german")
            "ja" -> listOf("japonés", "japones", "japanese")
            "it" -> listOf("italiano", "italian")
            else -> listOf(base)
        }
        return tracks.firstOrNull { track ->
            aliases.any { alias -> track.displayName.contains(alias, ignoreCase = true) }
        }
    }

    fun playHubVideo(
        item: ShortVideoItem,
        sources: ShortPlaybackSources,
        variant: YouTubeVideoVariant? = null,
        positionMillis: Long = 0L,
        preservePositionForSameVideo: Boolean = true
    ) {
        val state = _uiState.value
        val isShortsPlayback = item.isShort || state.selectedTab == YouTubeHubTab.SHORTS
        val savedHistoryPos = if (!isShortsPlayback) {
            watchHistory.value
                .firstOrNull { it.sourceUrl == item.sourceUrl }
                ?.positionMillis
                ?.takeIf { savedMs ->
                    val maxDurationMs = item.durationSeconds * 1000L
                    savedMs > 5_000L && (maxDurationMs <= 0L || savedMs < maxDurationMs - 10_000L)
                } ?: 0L
        } else {
            0L
        }
        val activePlayback = youtubeHubPlaybackManager.state.value
        val resumePosition = if (preservePositionForSameVideo) {
            activePlayback.nowPlaying
                ?.takeIf { it.sourceUrl == item.sourceUrl }
                ?.let { if (positionMillis > 0L) positionMillis else activePlayback.positionMillis }
                ?: savedHistoryPos
        } else {
            positionMillis.coerceAtLeast(0L).takeIf { it > 0L } ?: savedHistoryPos
        }
        val activeAudio = resolveActiveAudioTrack(item.sourceUrl, sources, state)
        val isNonOriginalAudio = activeAudio != null && !activeAudio.isOriginal
        val videoOnlyCandidateUrl = variant?.videoOnlyUrl
            ?: sources.availableVariants.firstOrNull { it.videoOnlyUrl != null }?.videoOnlyUrl
            ?: sources.videoUrl.takeIf { sources.videoOnly }
        val useSeparateVideoOnly = if (isNonOriginalAudio) {
            videoOnlyCandidateUrl != null
        } else {
            variant?.videoOnly ?: sources.videoOnly
        }
        val finalVideoUrl = if (useSeparateVideoOnly) {
            videoOnlyCandidateUrl ?: variant?.videoUrl ?: sources.videoUrl
        } else {
            variant?.videoUrl ?: sources.videoUrl
        }
        val finalAudioUrl = if (useSeparateVideoOnly) {
            activeAudio?.audioUrl ?: sources.audioUrl
        } else {
            null
        }
        val avcFallback = sources.availableVariants
            .firstOrNull { it.isAvc }
            ?.let { avcVar ->
                if (useSeparateVideoOnly) avcVar.videoOnlyUrl ?: avcVar.videoUrl else avcVar.videoUrl
            }
            ?.takeIf { it != finalVideoUrl }
        val repeatOne = isShortsPlayback && !state.hubSettings.autoAdvanceShorts
        val preferredSubtitleTag = state.selectedSubtitleLanguages[item.sourceUrl]
            ?: state.hubSettings.preferredSubtitleLanguage.takeIf { it.isNotBlank() }

        youtubeHubPlaybackManager.play(
            item = item,
            videoUrl = finalVideoUrl,
            audioUrl = finalAudioUrl,
            positionMillis = resumePosition,
            repeatOne = repeatOne,
            subtitles = sources.subtitles,
            enableSubtitles = state.hubSettings.subtitlesEnabled,
            preferredSubtitleLanguage = preferredSubtitleTag,
            activeAudioTrackId = activeAudio?.id,
            activeAudioTrackLabel = activeAudio?.displayName,
            playbackSpeed = state.playbackSpeed,
            fallbackAvcVideoUrl = avcFallback
        )
        viewModelScope.launch {
            runCatching {
                youtubeHistoryDao.upsert(
                    YouTubeHistoryEntity(
                        sourceUrl = item.sourceUrl,
                        title = item.title,
                        author = item.author,
                        thumbnailUrl = item.thumbnailUrl,
                        durationSeconds = item.durationSeconds,
                        isShort = item.isShort,
                        positionMillis = resumePosition,
                        watchedAtMillis = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun restoreActivePlayback() {
        val nowPlaying = youtubeHubPlaybackManager.state.value.nowPlaying ?: return
        val item = ShortVideoItem(
            sourceUrl = nowPlaying.sourceUrl,
            title = nowPlaying.title,
            author = nowPlaying.author,
            thumbnailUrl = nowPlaying.thumbnailUrl,
            durationSeconds = nowPlaying.durationSeconds,
            isShort = nowPlaying.isShort
        )
        _uiState.update { state ->
            if (state.selectedVideo?.sourceUrl == item.sourceUrl ||
                state.items.any { it.sourceUrl == item.sourceUrl }
            ) {
                state
            } else if (item.isShort) {
                state.copy(
                    selectedTab = YouTubeHubTab.SHORTS,
                    items = listOf(item) + state.items.filterNot { it.sourceUrl == item.sourceUrl }
                )
            } else {
                state.copy(
                    selectedTab = YouTubeHubTab.VIDEOS,
                    selectedVideo = item,
                    items = state.items + item
                )
            }
        }
        resolveUrl(item.sourceUrl)
    }

    fun handleDownloadClick(item: ShortVideoItem) {
        if (_uiState.value.directDownload1080p) {
            enqueueDirect1080pDownload(item)
        } else {
            _uiState.update { it.copy(downloadTarget = item) }
        }
    }

    fun openDownloadOptions(item: ShortVideoItem) {
        _uiState.update { it.copy(downloadTarget = item) }
    }

    fun enqueueDirect1080pDownload(item: ShortVideoItem) {
        enqueueHubDownload(
            item = item,
            format = MediaFormatOption(
                id = "youtube_hub_video_1080p",
                label = "1080p MP4",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = "1080p",
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = "1080p",
                requiresMuxing = true
            )
        )
    }

    fun dismissDownloadDialog() {
        _uiState.update { it.copy(downloadTarget = null) }
    }

    fun enqueueHubDownload(item: ShortVideoItem, format: MediaFormatOption) {
        libraryRepository.enqueueDownload(
            sourceUrl = item.sourceUrl,
            title = item.title,
            format = format,
            isBatch = false,
            headers = mapOf("Referer" to "https://www.youtube.com/")
        )
        _uiState.update {
            it.copy(downloadTarget = null, feedbackMessage = "Enviado a descargas: ${item.title}")
        }
    }

    fun openPlaylistDialog(item: ShortVideoItem) {
        _uiState.update { it.copy(playlistTarget = item) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(playlistTarget = null) }
    }

    fun saveToPlaylist(item: ShortVideoItem, playlistName: String) {
        val cleanName = playlistName.trim().ifBlank { "Ver Después" }
        viewModelScope.launch {
            watchLaterDao.upsert(
                WatchLaterEntity(
                    id = UUID.randomUUID().toString(),
                    title = item.title,
                    streamUrl = item.sourceUrl,
                    pageUrl = item.sourceUrl,
                    protocol = "YouTube Hub",
                    resolution = _uiState.value.resolvedSources[item.sourceUrl]?.resolutionLabel ?: "HD",
                    playlistName = cleanName,
                    platform = "YOUTUBE"
                )
            )
            _uiState.update {
                it.copy(
                    playlistTarget = null,
                    feedbackMessage = "Guardado en $cleanName"
                )
            }
        }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun defaultQuery(tab: YouTubeHubTab): String =
        if (tab == YouTubeHubTab.SHORTS) "#trending" else "#trending"

    private fun effectiveCategoryQuery(query: String, filterShorts: Boolean): String = when {
        !filterShorts -> query
        query == "#trending" || query.equals("#shorts", ignoreCase = true) -> "#shorts"
        query.contains("#shorts", ignoreCase = true) -> query
        else -> "$query #shorts"
    }

    private fun visibleItemsForTab(items: List<ShortVideoItem>, tab: YouTubeHubTab) =
        if (tab == YouTubeHubTab.SHORTS) items.filter(ShortVideoItem::isShort)
        else items.filterNot(ShortVideoItem::isShort)
}
