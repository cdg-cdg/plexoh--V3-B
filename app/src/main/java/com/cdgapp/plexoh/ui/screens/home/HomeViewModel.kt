package com.cdgapp.plexoh.ui.screens.home

import android.os.Environment
import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.capture.CaptureQueueRepository
import com.cdgapp.plexoh.data.local.FavoriteSiteDao
import com.cdgapp.plexoh.data.local.FavoriteSiteEntity
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.YouTubeHubPlaybackManager
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettings
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job

data class SystemStatusInfo(
    val freeStorageGb: Double = 0.0,
    val ytdlpStatus: EngineStatus = EngineStatus("yt-dlp", "Cargando", "Desconocido"),
    val newPipeStatus: EngineStatus = EngineStatus("NewPipe", "Cargando", "Nativo"),
    val blockedCount: Int = 0
)

data class HomeUiState(
    val searchInput: String = "",
    val clipboardUrl: String? = null,
    val clipboardMetadata: MediaMetadata? = null,
    val isAnalyzingClipboard: Boolean = false,
    val clipboardMaxQualityLabel: String? = null,
    val isAnalyzing: Boolean = false,
    val extractedMetadata: MediaMetadata? = null,
    val showAddShortcutDialog: Boolean = false,
    val showFavoritesManager: Boolean = false,
    val feedbackMessage: String? = null,
    val toolsExpanded: Boolean = false,
    val lastItemInLibrary: LibraryItem? = null,
    // Music hub states
    val musicSearchInput: String = "",
    val isSearchingMusic: Boolean = false,
    val musicSearchResults: List<MediaMetadata> = emptyList(),
    val musicNextPageToken: String? = null,
    val isLoadingMoreMusic: Boolean = false,
    val showMusicSearch: Boolean = false,
    val isMusicFlow: Boolean = false,
    val musicSearchHistory: List<String> = emptyList(),
    val selectedMusicIds: Set<String> = emptySet(),
    val musicSelectionMode: Boolean = false,
    val musicPlaylistTarget: List<MediaMetadata> = emptyList(),
    val showMusicPlaylistDialog: Boolean = false,
    val systemStatus: SystemStatusInfo = SystemStatusInfo()
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val shieldFilterProvider: ShieldFilterProvider,
    private val mediaExtractorEngine: MediaExtractorEngine,
    private val libraryRepository: LibraryRepository,
    private val screencastProvider: ScreencastProvider,
    private val preferences: PlexohPreferences,
    private val favoriteSiteDao: FavoriteSiteDao,
    private val watchLaterDao: WatchLaterDao,
    private val captureQueueRepository: CaptureQueueRepository,
    val musicPlaybackController: MusicPlaybackController,
    val youtubeHubPlaybackManager: YouTubeHubPlaybackManager,
    youtubeHubSettingsStore: YouTubeHubSettingsStore
) : ViewModel() {

    private var musicSearchJob: Job? = null
    private var musicLoadMoreJob: Job? = null
    private var metadataExtractionJob: Job? = null
    private var clipboardAnalysisJob: Job? = null
    private var lastAnalyzedClipboardUrl: String? = null

    val activeDownloads: StateFlow<List<DownloadProgress>> = libraryRepository.activeDownloads
    val completedItems: StateFlow<List<LibraryItem>> = libraryRepository.completedItems
    val youtubeHubSettings: StateFlow<YouTubeHubSettings> = youtubeHubSettingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), YouTubeHubSettings())

    val musicPlaylistNames: StateFlow<List<String>> = watchLaterDao.observeAll()
        .map { items -> items.map { it.playlistName }.distinct().sorted() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isAdBlockEnabled: StateFlow<Boolean> = shieldFilterProvider.shieldConfig
        .map { it.blockAds }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val showClipboardCard: StateFlow<Boolean> = preferences.state
        .map { it.showClipboardCardOnHome }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val showShortcuts: StateFlow<Boolean> = preferences.state
        .map { it.showShortcutsOnHome }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val capturePendingCount: StateFlow<Int> = captureQueueRepository.pendingCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val captureModeEnabled: StateFlow<Boolean> = preferences.state
        .map { it.captureModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setCaptureModeEnabled(enabled: Boolean) {
        preferences.setCaptureModeEnabled(enabled)
    }

    val homeShortcuts: StateFlow<List<FavoriteSite>> = favoriteSiteDao.observeHomeShortcuts()
        .map { list ->
            list.map {
                FavoriteSite(it.id, it.title, it.url, it.showOnHome, it.createdAtMillis)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allFavorites: StateFlow<List<FavoriteSite>> = favoriteSiteDao.observeAllFavorites()
        .map { list ->
            list.map {
                FavoriteSite(it.id, it.title, it.url, it.showOnHome, it.createdAtMillis)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isScreencastEnabled: Boolean = screencastProvider.isScreencastEnabled

    private val _uiState = MutableStateFlow(
        HomeUiState(musicSearchHistory = preferences.getMusicSearchHistory())
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                mediaExtractorEngine.engineStatus,
                shieldFilterProvider.blockedCount,
                libraryRepository.completedItems
            ) { status, blocked, completed ->
                Triple(status, blocked, completed.firstOrNull())
            }.collect { (status, blocked, lastItem) ->
                _uiState.update { it.copy(
                    systemStatus = SystemStatusInfo(
                        freeStorageGb = getFreeStorageGb(),
                        ytdlpStatus = status,
                        blockedCount = blocked
                    ),
                    lastItemInLibrary = lastItem
                ) }
            }
        }
    }

    private fun getFreeStorageGb(): Double {
        return try {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            (stat.blockSizeLong * stat.availableBlocksLong).toDouble() / (1024.0 * 1024.0 * 1024.0)
        } catch (e: Exception) { 0.0 }
    }

    fun onSearchInputChange(value: String) = _uiState.update { it.copy(searchInput = value) }

    fun setToolsExpanded(expanded: Boolean) = _uiState.update { it.copy(toolsExpanded = expanded) }

    fun onMusicSearchInputChange(value: String) {
        _uiState.update { it.copy(musicSearchInput = value) }
        musicSearchJob?.cancel()
        if (value.isNotBlank()) {
            musicSearchJob = viewModelScope.launch {
                delay(400)
                runMusicSearch(value.trim(), recordHistory = false)
            }
        } else {
            musicLoadMoreJob?.cancel()
            _uiState.update {
                it.copy(
                    musicSearchResults = emptyList(),
                    musicNextPageToken = null,
                    isSearchingMusic = false,
                    isLoadingMoreMusic = false
                )
            }
        }
    }

    fun toggleAdBlock(enabled: Boolean) = viewModelScope.launch { shieldFilterProvider.setMasterShieldEnabled(enabled) }

    fun updateClipboardCandidate(rawText: String?) {
        val detectedUrl = extractHttpUrl(rawText)
        if (detectedUrl == null) {
            clipboardAnalysisJob?.cancel()
            lastAnalyzedClipboardUrl = null
            _uiState.update {
                it.copy(
                    clipboardUrl = null,
                    clipboardMetadata = null,
                    clipboardMaxQualityLabel = null,
                    isAnalyzingClipboard = false
                )
            }
            return
        }
        _uiState.update { it.copy(clipboardUrl = detectedUrl) }
        if (detectedUrl == lastAnalyzedClipboardUrl && _uiState.value.clipboardMetadata != null) {
            return
        }
        lastAnalyzedClipboardUrl = detectedUrl
        clipboardAnalysisJob?.cancel()
        clipboardAnalysisJob = viewModelScope.launch {
            delay(250L)
            _uiState.update {
                it.copy(
                    isAnalyzingClipboard = true,
                    clipboardMetadata = null,
                    clipboardMaxQualityLabel = null
                )
            }
            mediaExtractorEngine.extractMetadata(detectedUrl)
                .onSuccess { meta ->
                    val maxQ = meta.videoOptions.maxByOrNull { opt ->
                        Regex("""\d+""").find(opt.resolution ?: opt.label)?.value?.toIntOrNull() ?: 0
                    }?.let { best -> best.resolution ?: best.label }
                    _uiState.update {
                        if (it.clipboardUrl == detectedUrl) {
                            it.copy(
                                isAnalyzingClipboard = false,
                                clipboardMetadata = meta,
                                clipboardMaxQualityLabel = maxQ
                            )
                        } else {
                            it
                        }
                    }
                }
                .onFailure {
                    _uiState.update {
                        if (it.clipboardUrl == detectedUrl) it.copy(isAnalyzingClipboard = false) else it
                    }
                }
        }
    }

    fun openClipboardQualityPicker() {
        val cached = _uiState.value.clipboardMetadata
        val url = _uiState.value.clipboardUrl.orEmpty()
        if (cached != null) {
            _uiState.update { it.copy(extractedMetadata = cached, isAnalyzing = false, isMusicFlow = false) }
        } else if (url.isNotBlank()) {
            analyzeUrl(url)
        }
    }

    fun downloadClipboardBestNow() {
        val url = _uiState.value.clipboardUrl.orEmpty()
        if (url.isBlank()) return
        val cached = _uiState.value.clipboardMetadata
        if (cached != null) {
            val bestOption = cached.videoOptions.maxByOrNull { opt ->
                Regex("""\d+""").find(opt.resolution ?: opt.label)?.value?.toIntOrNull() ?: 0
            } ?: MediaFormatOption(
                id = "clipboard_best",
                label = "Mejor disponible (MP4)",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = "BEST",
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = "Máxima",
                requiresMuxing = true
            )
            libraryRepository.enqueueDownload(cached.sourceUrl, cached.title, bestOption)
            _uiState.update { it.copy(feedbackMessage = "Descargando ${cached.title} (${bestOption.label})") }
        } else {
            val quickBest = MediaFormatOption(
                id = "clipboard_best",
                label = "Mejor disponible (MP4)",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = "BEST",
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = "Máxima",
                requiresMuxing = true
            )
            libraryRepository.enqueueDownload(url, "Video del portapapeles", quickBest)
            _uiState.update { it.copy(feedbackMessage = "Iniciando descarga en calidad máxima") }
        }
    }

    fun analyzeUrl(url: String, fromMusicHub: Boolean = false) {
        val candidate = normalizeCandidateUrl(url)
        if (candidate.isBlank()) {
            _uiState.update { it.copy(feedbackMessage = "Ingresa o pega un enlace") }
            return
        }
        metadataExtractionJob?.cancel()
        _uiState.update { it.copy(isAnalyzing = true, extractedMetadata = null, feedbackMessage = null, isMusicFlow = fromMusicHub) }
        metadataExtractionJob = viewModelScope.launch {
            try {
                mediaExtractorEngine.extractMetadata(candidate).fold(
                    onSuccess = { metadata -> _uiState.update { it.copy(extractedMetadata = metadata) } },
                    onFailure = { err -> 
                        if (err !is kotlinx.coroutines.CancellationException) {
                            _uiState.update { it.copy(feedbackMessage = err.message ?: "Error al analizar") }
                        }
                    }
                )
            } finally {
                _uiState.update { it.copy(isAnalyzing = false) }
            }
        }
    }

    fun searchMusic() {
        val query = _uiState.value.musicSearchInput.trim()
        musicSearchJob?.cancel()
        musicSearchJob = viewModelScope.launch { runMusicSearch(query, recordHistory = true) }
    }

    fun searchMusicQuery(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        _uiState.update { it.copy(musicSearchInput = clean) }
        musicSearchJob?.cancel()
        musicSearchJob = viewModelScope.launch { runMusicSearch(clean, recordHistory = true) }
    }

    private suspend fun runMusicSearch(query: String, recordHistory: Boolean) {
        if (query.isBlank()) return
        musicLoadMoreJob?.cancel()
        _uiState.update {
            it.copy(
                isSearchingMusic = true,
                musicSearchResults = emptyList(),
                musicNextPageToken = null,
                isLoadingMoreMusic = false
            )
        }
        try {
            mediaExtractorEngine.searchPage(query, filterAudioOnly = true).onSuccess { page ->
                if (recordHistory) preferences.addMusicSearchHistory(query)
                _uiState.update {
                    it.copy(
                        musicSearchResults = page.items,
                        musicNextPageToken = page.nextPageToken,
                        musicSearchHistory = preferences.getMusicSearchHistory()
                    )
                }
            }.onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    _uiState.update { it.copy(feedbackMessage = "Error: ${err.message}") }
                }
            }
        } finally {
            _uiState.update { it.copy(isSearchingMusic = false) }
        }
    }

    fun loadMoreMusic() {
        val state = _uiState.value
        val token = state.musicNextPageToken ?: return
        val query = state.musicSearchInput.trim()
        if (query.isBlank() || state.isSearchingMusic || state.isLoadingMoreMusic) return
        musicLoadMoreJob?.cancel()
        _uiState.update { it.copy(isLoadingMoreMusic = true) }
        musicLoadMoreJob = viewModelScope.launch {
            try {
                mediaExtractorEngine.searchPage(query, filterAudioOnly = true, pageToken = token)
                    .onSuccess { page ->
                        _uiState.update { current ->
                            if (current.musicSearchInput.trim() != query ||
                                current.musicNextPageToken != token
                            ) {
                                current
                            } else {
                                val knownUrls = current.musicSearchResults.mapTo(HashSet()) { it.sourceUrl }
                                current.copy(
                                    musicSearchResults = current.musicSearchResults +
                                        page.items.filter { it.sourceUrl !in knownUrls },
                                    musicNextPageToken = page.nextPageToken
                                )
                            }
                        }
                    }
                    .onFailure { error ->
                        if (error !is kotlinx.coroutines.CancellationException) {
                            _uiState.update { it.copy(feedbackMessage = "No se pudo cargar más música: ${error.message}") }
                        }
                    }
            } finally {
                _uiState.update { it.copy(isLoadingMoreMusic = false) }
            }
        }
    }

    fun openMusicSearch(open: Boolean) {
        musicSearchJob?.cancel()
        musicLoadMoreJob?.cancel()
        _uiState.update {
            it.copy(
                showMusicSearch = open,
                musicSearchInput = "",
                musicSearchResults = emptyList(),
                musicNextPageToken = null,
                isSearchingMusic = false,
                isLoadingMoreMusic = false,
                selectedMusicIds = emptySet(),
                musicSelectionMode = false,
                musicSearchHistory = preferences.getMusicSearchHistory()
            )
        }
    }

    fun openAddShortcutDialog() = _uiState.update { it.copy(showAddShortcutDialog = true) }

    fun dismissAddShortcutDialog() = _uiState.update { it.copy(showAddShortcutDialog = false) }

    fun setFavoritesManagerVisible(visible: Boolean) = _uiState.update { it.copy(showFavoritesManager = visible) }

    fun toggleFavoritePinOnHome(site: FavoriteSite) = viewModelScope.launch {
        favoriteSiteDao.upsert(FavoriteSiteEntity(site.id, site.title, site.url, !site.showOnHome, site.createdAtMillis))
    }

    fun addShortcut(title: String, rawUrl: String) {
        val normalized = normalizeCandidateUrl(rawUrl)
        if (normalized.isBlank()) return
        viewModelScope.launch {
            favoriteSiteDao.upsert(FavoriteSiteEntity(UUID.randomUUID().toString(), title.trim().ifBlank { normalized.removePrefix("https://").substringBefore('/') }, normalized, true))
            _uiState.update { it.copy(showAddShortcutDialog = false, feedbackMessage = "Guardado") }
        }
    }

    fun deleteShortcut(id: String) = viewModelScope.launch { favoriteSiteDao.deleteById(id) }

    fun dismissMetadataSheet() {
        metadataExtractionJob?.cancel()
        _uiState.update { it.copy(extractedMetadata = null, isAnalyzing = false, isMusicFlow = false) }
    }

    fun enqueueFormat(metadata: MediaMetadata, option: MediaFormatOption) {
        metadataExtractionJob?.cancel()
        libraryRepository.enqueueDownload(metadata.sourceUrl, metadata.title, option)
        _uiState.update { it.copy(extractedMetadata = null, isAnalyzing = false, feedbackMessage = "Iniciado: ${option.label}") }
    }

    fun enqueueMusicDownload(metadata: MediaMetadata, quality: AudioQualityFormat? = null) {
        val format = quality ?: preferences.state.value.defaultMusicAudioFormat
        libraryRepository.enqueueDownload(
            sourceUrl = metadata.sourceUrl,
            title = metadata.title,
            format = MediaFormatOption(
                id = "music_${format.name.lowercase()}",
                label = "${format.label} (${format.bitrateHint})",
                extension = format.extension,
                category = MediaCategory.AUDIO,
                resolution = format.bitrateHint,
                estimatedSizeBytes = 0L,
                estimatedSizeLabel = "Audio"
            )
        )
        _uiState.update { it.copy(feedbackMessage = "Descargando ${metadata.title} en ${format.label}") }
    }

    fun toggleMusicSelection(metadata: MediaMetadata) {
        _uiState.update { state ->
            val selected = state.selectedMusicIds.toMutableSet()
            if (!selected.add(metadata.sourceUrl)) selected.remove(metadata.sourceUrl)
            state.copy(selectedMusicIds = selected, musicSelectionMode = state.musicSelectionMode || selected.isNotEmpty())
        }
    }

    fun toggleMusicSelectionMode() {
        _uiState.update { it.copy(
            musicSelectionMode = !it.musicSelectionMode, 
            selectedMusicIds = if (it.musicSelectionMode) emptySet() else it.selectedMusicIds
        ) }
    }

    fun toggleSelectAllMusic() {
        _uiState.update { state ->
            val allIds = state.musicSearchResults.map { it.sourceUrl }.toSet()
            if (allIds.isEmpty()) return@update state
            val allSelected = state.selectedMusicIds.containsAll(allIds)
            state.copy(selectedMusicIds = if (allSelected) emptySet() else allIds)
        }
    }

    fun downloadSelectedMusic(format: AudioQualityFormat) {
        val state = _uiState.value
        val selected = state.musicSearchResults.filter { it.sourceUrl in state.selectedMusicIds }
        selected.forEach { enqueueMusicDownload(it, format) }
        _uiState.update { it.copy(selectedMusicIds = emptySet(), musicSelectionMode = false, feedbackMessage = "Iniciadas ${selected.size} descargas") }
    }

    fun openMusicPlaylistDialog(tracks: List<MediaMetadata>) {
        if (tracks.isEmpty()) return
        _uiState.update { it.copy(musicPlaylistTarget = tracks, showMusicPlaylistDialog = true) }
    }

    fun dismissMusicPlaylistDialog() = _uiState.update { it.copy(showMusicPlaylistDialog = false) }

    fun addMusicTracksToPlaylist(playlistName: String) {
        val targets = _uiState.value.musicPlaylistTarget
        if (targets.isEmpty() || playlistName.isBlank()) return
        viewModelScope.launch {
            watchLaterDao.upsertAll(targets.map { track ->
                WatchLaterEntity(UUID.randomUUID().toString(), track.title, track.sourceUrl, track.sourceUrl, null, "YouTube Music", null, playlistName)
            })
            _uiState.update { it.copy(showMusicPlaylistDialog = false, selectedMusicIds = emptySet(), feedbackMessage = "Añadidas a $playlistName") }
        }
    }

    fun notifyMessage(message: String) = _uiState.update { it.copy(feedbackMessage = message) }

    fun consumeFeedback() = _uiState.update { it.copy(feedbackMessage = null) }

    fun isUrlOrDomain(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return false
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return true
        return !trimmed.contains(' ') && trimmed.contains('.') && !trimmed.startsWith('.') && !trimmed.endsWith('.')
    }

    private fun normalizeCandidateUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isBlank()) "" else if (trimmed.startsWith("http", true)) trimmed else "https://$trimmed"
    }

    private fun extractHttpUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        return com.cdgapp.plexoh.data.url.SocialUrlNormalizer.extractAllHttpUrls(rawText).firstOrNull()
    }
}
