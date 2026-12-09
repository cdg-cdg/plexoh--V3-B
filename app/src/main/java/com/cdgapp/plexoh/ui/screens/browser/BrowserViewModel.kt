package com.cdgapp.plexoh.ui.screens.browser

import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.data.local.BrowserTabDao
import com.cdgapp.plexoh.data.local.BrowserTabEntity
import com.cdgapp.plexoh.data.local.FavoriteSiteDao
import com.cdgapp.plexoh.data.local.FavoriteSiteEntity
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.DefaultSearchEngine
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.shield.DomainUtils
import com.cdgapp.plexoh.data.sniffer.RealStreamSnifferEngine
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.DetectedStream
import com.cdgapp.plexoh.domain.model.FavoriteSite
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.SnifferQualityFilter
import com.cdgapp.plexoh.domain.model.UserAgentMode
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URLEncoder
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BlockedNotice(
    val reason: BlockReason,
    val targetUrl: String,
    val message: String
)

data class BrowserTabUiState(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Nueva pestaña",
    val url: String = "",
    val loadNonce: Int = 0,
    val isIncognito: Boolean = false,
    val savedState: Bundle? = null
)

data class BrowserUiState(
    val tabs: List<BrowserTabUiState> = listOf(BrowserTabUiState()),
    val activeTabId: String = "",
    val urlInput: String = "",
    val activeUrl: String = "",
    val pageTitle: String = "",
    val loadNonce: Int = 0,
    val loadProgress: Int = 0,
    val isSheetVisible: Boolean = false,
    val isSnifferFilterVisible: Boolean = false,
    val isFavoritesSheetVisible: Boolean = false,
    val isTabsSheetVisible: Boolean = false,
    val previewStream: DetectedStream? = null,
    val selectedStream: DetectedStream? = null,
    val blockedNotice: BlockedNotice? = null,
    val authPromptPlatform: String? = null,
    val statusMessage: String? = null,
    val extractedMetadata: MediaMetadata? = null,
    val isDeepExtracting: Boolean = false
) {
    val activeTab: BrowserTabUiState
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()

    val isSmartDownloadAvailable: Boolean
        get() = extractedMetadata != null
}

@HiltViewModel
class BrowserViewModel @Inject constructor(
    val shieldFilterProvider: ShieldFilterProvider,
    val streamSnifferEngine: StreamSnifferEngine,
    private val mediaExtractorEngine: MediaExtractorEngine,
    private val libraryRepository: LibraryRepository,
    private val preferences: PlexohPreferences,
    private val favoriteSiteDao: FavoriteSiteDao,
    private val watchLaterDao: WatchLaterDao,
    private val browserTabDao: BrowserTabDao
) : ViewModel() {

    private var deepExtractionJob: Job? = null
    private var persistTabsJob: Job? = null

    val blockedCount: StateFlow<Int> = shieldFilterProvider.blockedCount
    val shieldConfig = shieldFilterProvider.shieldConfig
    val allowlistedHosts = shieldFilterProvider.allowlistedHosts

    val searchEngine: StateFlow<DefaultSearchEngine> = preferences.state
        .map { it.searchEngine }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DefaultSearchEngine.DUCKDUCKGO)

    val userAgentMode: StateFlow<UserAgentMode> = preferences.state
        .map { it.userAgentMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserAgentMode.MOBILE)

    val snifferFilter: StateFlow<SnifferFilterConfig> = preferences.state
        .map { it.snifferFilter }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SnifferFilterConfig())

    val filteredStreams: StateFlow<List<DetectedStream>> = combine(
        streamSnifferEngine.detectedStreams,
        snifferFilter
    ) { streams, filter ->
        RealStreamSnifferEngine.filterStreams(streams, filter)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favorites: StateFlow<List<FavoriteSite>> = favoriteSiteDao.observeAllFavorites()
        .map { list ->
            list.map {
                FavoriteSite(
                    id = it.id,
                    title = it.title,
                    url = it.url,
                    showOnHome = it.showOnHome,
                    createdAtMillis = it.createdAtMillis
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val initialTab = BrowserTabUiState()
    private val _uiState = MutableStateFlow(
        BrowserUiState(
            tabs = listOf(initialTab),
            activeTabId = initialTab.id
        )
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    val isCurrentUrlFavorite: StateFlow<Boolean> = combine(_uiState, favorites) { state, favs ->
        val active = state.activeUrl.trim()
        active.isNotBlank() && favs.any { it.url == active }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val isCurrentSiteAllowlisted: StateFlow<Boolean> = combine(_uiState, allowlistedHosts) { state, _ ->
        val url = state.activeUrl
        url.isNotBlank() && shieldFilterProvider.isHostAllowlisted(url)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        restorePersistedTabs()
    }

    private fun restorePersistedTabs() {
        viewModelScope.launch {
            val saved = browserTabDao.getAllSnapshot()
            if (saved.isEmpty()) return@launch
            val restored = saved.map {
                BrowserTabUiState(
                    id = it.id,
                    title = it.title.ifBlank { "Nueva pestaña" },
                    url = it.url,
                    loadNonce = if (it.url.isNotBlank()) 1 else 0,
                    isIncognito = false
                )
            }
            val activeEntity = saved.firstOrNull { it.isActive } ?: saved.first()
            _uiState.update { state ->
                // Preserve if user already navigated before restore finished
                if (state.activeUrl.isNotBlank()) return@update state
                val active = restored.first { it.id == activeEntity.id }
                state.copy(
                    tabs = restored,
                    activeTabId = active.id,
                    urlInput = active.url,
                    activeUrl = active.url,
                    pageTitle = active.title,
                    loadNonce = active.loadNonce
                )
            }
        }
    }

    fun onUrlInputChange(value: String) {
        _uiState.update { it.copy(urlInput = value) }
    }

    fun selectSearchEngine(engine: DefaultSearchEngine) {
        preferences.setSearchEngine(engine)
    }

    fun navigateTo(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return
        deepExtractionJob?.cancel()
        val resolvedUrl = resolveUrlOrSearch(trimmed, preferences.state.value.searchEngine)

        _uiState.update { state ->
            val currentTab = state.activeTab
            val nextNonce = state.loadNonce + 1
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == currentTab.id) {
                    tab.copy(
                        url = resolvedUrl,
                        loadNonce = nextNonce,
                        savedState = null
                    )
                } else tab
            }
            state.copy(
                tabs = updatedTabs,
                urlInput = resolvedUrl,
                activeUrl = resolvedUrl,
                loadNonce = nextNonce,
                blockedNotice = null,
                authPromptPlatform = detectAuthWallPlatform(resolvedUrl),
                isFavoritesSheetVisible = false,
                isTabsSheetVisible = false,
                extractedMetadata = null,
                isDeepExtracting = false
            )
        }
        persistNormalTabsDebounced()
    }

    fun saveTabWebViewState(tabId: String, bundle: Bundle) {
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId && !tab.isIncognito) tab.copy(savedState = bundle) else tab
            }
            state.copy(tabs = updatedTabs)
        }
    }

    fun createNewTab(incognito: Boolean = false) {
        deepExtractionJob?.cancel()
        val newTab = BrowserTabUiState(
            id = UUID.randomUUID().toString(),
            title = if (incognito) "Incógnito" else "Nueva pestaña",
            isIncognito = incognito
        )
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs + newTab,
                activeTabId = newTab.id,
                urlInput = "",
                activeUrl = "",
                pageTitle = newTab.title,
                loadNonce = 0,
                loadProgress = 0,
                blockedNotice = null,
                authPromptPlatform = null,
                extractedMetadata = null,
                isDeepExtracting = false,
                isTabsSheetVisible = false
            )
        }
        persistNormalTabsDebounced()
    }

    fun selectTab(tabId: String) {
        deepExtractionJob?.cancel()
        _uiState.update { state ->
            val target = state.tabs.firstOrNull { it.id == tabId } ?: return@update state
            val nextNonce = if (target.url.isNotBlank() && target.savedState == null && target.loadNonce == 0) {
                state.loadNonce + 1
            } else {
                target.loadNonce
            }
            state.copy(
                activeTabId = target.id,
                urlInput = target.url,
                activeUrl = target.url,
                pageTitle = target.title,
                loadNonce = nextNonce,
                loadProgress = 0,
                blockedNotice = null,
                authPromptPlatform = detectAuthWallPlatform(target.url),
                extractedMetadata = null,
                isDeepExtracting = false,
                isTabsSheetVisible = false
            )
        }
        persistNormalTabsDebounced()
    }

    fun closeTab(tabId: String, controller: PlexohWebViewController) {
        deepExtractionJob?.cancel()
        _uiState.update { state ->
            val target = state.tabs.firstOrNull { it.id == tabId }
            val remaining = state.tabs.filterNot { it.id == tabId }
            val finalTabs = remaining.ifEmpty { listOf(BrowserTabUiState()) }
            val nextActive = if (state.activeTabId == tabId) {
                if (remaining.isEmpty()) controller.closeCurrentPage()
                finalTabs.last()
            } else {
                state.activeTab
            }
            val incognitoMsg = if (target?.isIncognito == true) {
                "Pestaña incógnito cerrada y sesión limpiada"
            } else null
            state.copy(
                tabs = finalTabs,
                activeTabId = nextActive.id,
                urlInput = nextActive.url,
                activeUrl = nextActive.url,
                pageTitle = nextActive.title,
                loadNonce = nextActive.loadNonce,
                loadProgress = 0,
                blockedNotice = null,
                authPromptPlatform = detectAuthWallPlatform(nextActive.url),
                statusMessage = incognitoMsg ?: state.statusMessage,
                extractedMetadata = null,
                isDeepExtracting = false
            )
        }
        persistNormalTabsDebounced()
    }

    fun setTabsSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isTabsSheetVisible = visible) }
    }

    fun toggleCurrentSiteAllowlist() {
        val url = _uiState.value.activeUrl.trim()
        val host = DomainUtils.extractHost(url) ?: return
        viewModelScope.launch {
            if (shieldFilterProvider.isHostAllowlisted(host)) {
                shieldFilterProvider.removeFromAllowlist(host)
                _uiState.update { it.copy(statusMessage = "Escudo reactivado en $host") }
            } else {
                shieldFilterProvider.addToAllowlist(host)
                _uiState.update { it.copy(statusMessage = "Anuncios permitidos en $host") }
            }
        }
    }

    fun onHttpErrorReceived(statusCode: Int, url: String) {
        if (statusCode == 401 || statusCode == 403) {
            val platform = SocialUrlNormalizer.detectPlatform(url)
            if (platform == "INSTAGRAM" || platform == "FACEBOOK") {
                val label = if (platform == "INSTAGRAM") "Instagram" else "Facebook"
                _uiState.update { it.copy(authPromptPlatform = label) }
            }
        }
    }

    fun openLoginForAuthPrompt() {
        val platform = _uiState.value.authPromptPlatform ?: return
        val loginUrl = when (platform) {
            "Instagram" -> "https://www.instagram.com/accounts/login/"
            else -> "https://m.facebook.com/login/"
        }
        _uiState.update { it.copy(authPromptPlatform = null) }
        navigateTo(loginUrl)
    }

    fun dismissAuthPrompt() {
        _uiState.update { it.copy(authPromptPlatform = null) }
    }

    fun goHome(controller: PlexohWebViewController) {
        val customHome = preferences.state.value.browserHomeUrl.trim()
        if (customHome.isNotBlank()) {
            navigateTo(customHome)
        } else {
            closePage(controller)
        }
    }

    fun closePage(controller: PlexohWebViewController) {
        deepExtractionJob?.cancel()
        controller.closeCurrentPage()
        _uiState.update { state ->
            val currentId = state.activeTabId
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == currentId) {
                    tab.copy(
                        url = "",
                        title = if (tab.isIncognito) "Incógnito" else "Nueva pestaña",
                        loadNonce = 0,
                        savedState = null
                    )
                } else tab
            }
            state.copy(
                tabs = updatedTabs,
                urlInput = "",
                activeUrl = "",
                pageTitle = "",
                loadNonce = 0,
                loadProgress = 0,
                blockedNotice = null,
                authPromptPlatform = null,
                extractedMetadata = null,
                isDeepExtracting = false
            )
        }
        persistNormalTabsDebounced()
    }

    fun toggleCurrentFavorite() {
        val url = _uiState.value.activeUrl.trim()
        if (url.isBlank()) return
        val title = _uiState.value.pageTitle.ifBlank { url }
        viewModelScope.launch {
            val existing = favoriteSiteDao.findByUrl(url)
            if (existing != null) {
                favoriteSiteDao.deleteById(existing.id)
                _uiState.update { it.copy(statusMessage = "Eliminado de Sitios Favoritos") }
            } else {
                favoriteSiteDao.upsert(
                    FavoriteSiteEntity(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        url = url,
                        showOnHome = true
                    )
                )
                _uiState.update { it.copy(statusMessage = "Guardado en Sitios Favoritos") }
            }
        }
    }

    fun deleteFavorite(id: String) {
        viewModelScope.launch {
            favoriteSiteDao.deleteById(id)
        }
    }

    fun setFavoritesSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isFavoritesSheetVisible = visible) }
    }

    fun onWebViewUrlChanged(url: String) {
        val oldUrl = _uiState.value.activeUrl
        if (url == oldUrl) return

        if (isSignificantUrlChange(oldUrl, url)) {
            triggerDeepExtraction(url)
        }

        _uiState.update { state ->
            val currentId = state.activeTabId
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == currentId) tab.copy(url = url) else tab
            }
            state.copy(
                tabs = updatedTabs,
                urlInput = url,
                activeUrl = url,
                authPromptPlatform = detectAuthWallPlatform(url) ?: state.authPromptPlatform
            )
        }
        persistNormalTabsDebounced()
    }

    private fun detectAuthWallPlatform(url: String): String? {
        val lower = url.lowercase()
        return when {
            lower.contains("instagram.com/accounts/login") -> "Instagram"
            lower.contains("facebook.com/login") || lower.contains("facebook.com/checkpoint") -> "Facebook"
            else -> null
        }
    }

    private fun persistNormalTabsDebounced() {
        persistTabsJob?.cancel()
        persistTabsJob = viewModelScope.launch {
            delay(350)
            val snapshot = _uiState.value
            val entities = snapshot.tabs
                .filterNot { it.isIncognito }
                .mapIndexed { index, tab ->
                    BrowserTabEntity(
                        id = tab.id,
                        title = tab.title.ifBlank { tab.url.ifBlank { "Nueva pestaña" } },
                        url = tab.url,
                        sortOrder = index,
                        isActive = tab.id == snapshot.activeTabId
                    )
                }
            browserTabDao.clearAll()
            if (entities.isNotEmpty()) {
                browserTabDao.replaceAll(entities)
            }
        }
    }

    private fun isSignificantUrlChange(old: String, new: String): Boolean {
        if (old.isBlank() || new.isBlank()) return true
        val oldBase = old.substringBefore('?').substringBefore('#')
        val newBase = new.substringBefore('?').substringBefore('#')
        if (oldBase != newBase) return true
        val oldUri = runCatching { java.net.URI(old) }.getOrNull() ?: return false
        val newUri = runCatching { java.net.URI(new) }.getOrNull() ?: return false
        val oldHost = oldUri.host?.lowercase().orEmpty()
        val newHost = newUri.host?.lowercase().orEmpty()
        if (oldHost != newHost) return true
        val isWatchPage = (oldHost == "youtube.com" || oldHost.endsWith(".youtube.com") ||
            oldHost == "facebook.com" || oldHost.endsWith(".facebook.com")) &&
            oldUri.path.orEmpty().trimEnd('/').equals("/watch", ignoreCase = true)
        if (!isWatchPage) return false
        val oldVideoId = oldUri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.startsWith("v=") }?.substringAfter('=')
        val newVideoId = newUri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.startsWith("v=") }?.substringAfter('=')
        return oldVideoId != newVideoId && (oldVideoId != null || newVideoId != null)
    }

    private fun triggerDeepExtraction(url: String) {
        deepExtractionJob?.cancel()

        val isSocialVideo = SocialUrlNormalizer.isSupportedSocialPostUrl(url)

        _uiState.update {
            it.copy(
                extractedMetadata = null,
                isDeepExtracting = isSocialVideo
            )
        }
        if (!isSocialVideo) return

        deepExtractionJob = viewModelScope.launch {
            delay(1500)
            if (_uiState.value.activeUrl != url) return@launch
            val result = mediaExtractorEngine.extractMetadata(url)
            result.onSuccess { metadata ->
                _uiState.update {
                    if (it.activeUrl == url) it.copy(extractedMetadata = metadata, isDeepExtracting = false)
                    else it
                }
            }.onFailure {
                _uiState.update {
                    if (it.activeUrl == url) it.copy(isDeepExtracting = false)
                    else it
                }
            }
        }
    }

    fun quickDownloadBest() {
        val metadata = _uiState.value.extractedMetadata ?: return
        val bestFormat = metadata.videoOptions.firstOrNull() ?: metadata.audioOptions.firstOrNull()
        if (bestFormat != null) {
            libraryRepository.enqueueDownload(
                sourceUrl = metadata.sourceUrl,
                title = metadata.title,
                format = bestFormat
            )
            _uiState.update { it.copy(statusMessage = "Iniciada descarga rápida: ${metadata.title}") }
        }
    }

    fun onWebViewTitleChanged(title: String) {
        _uiState.update { state ->
            val currentId = state.activeTabId
            val clean = title.ifBlank { state.activeTab.title }
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == currentId) tab.copy(title = clean) else tab
            }
            state.copy(tabs = updatedTabs, pageTitle = title)
        }
        persistNormalTabsDebounced()
    }

    fun onWebViewProgressChanged(progress: Int) {
        _uiState.update { it.copy(loadProgress = progress) }
    }

    fun onShieldBlockedNotice(reason: BlockReason, blockedUrl: String) {
        val message = when (reason) {
            BlockReason.POPUP -> "Popup emergente bloqueado"
            BlockReason.BACKGROUND_TAB -> "Pestaña oculta bloqueada"
            BlockReason.CLICK_REDIRECT -> "Redirección bloqueada: $blockedUrl"
            else -> "Elemento bloqueado"
        }
        _uiState.update {
            it.copy(blockedNotice = BlockedNotice(reason = reason, targetUrl = blockedUrl, message = message))
        }
    }

    fun allowBlockedRedirectAndOpen() {
        val notice = _uiState.value.blockedNotice ?: return
        val url = notice.targetUrl
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            shieldFilterProvider.allowTemporaryRedirect(url)
            _uiState.update { state ->
                val nextNonce = state.loadNonce + 1
                state.copy(
                    blockedNotice = null,
                    urlInput = url,
                    activeUrl = url,
                    loadNonce = nextNonce
                )
            }
        } else {
            _uiState.update { it.copy(blockedNotice = null) }
        }
    }

    fun dismissBlockedNotice() {
        _uiState.update { it.copy(blockedNotice = null) }
    }

    fun openStreamsSheet() {
        val streams = filteredStreams.value
        _uiState.update {
            it.copy(
                isSheetVisible = true,
                selectedStream = streams.firstOrNull()
            )
        }
    }

    fun selectStream(stream: DetectedStream) {
        _uiState.update { it.copy(selectedStream = stream) }
    }

    fun closeStreamsSheet() {
        _uiState.update { it.copy(isSheetVisible = false) }
    }

    fun setSnifferFilterVisible(visible: Boolean) {
        _uiState.update { it.copy(isSnifferFilterVisible = visible) }
    }

    fun setSnifferMediaType(type: SnifferMediaTypeFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(mediaType = type))
    }

    fun setSnifferMinQuality(quality: SnifferQualityFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(minQuality = quality))
    }

    fun openStreamPreview(stream: DetectedStream) {
        _uiState.update { it.copy(isSheetVisible = false, previewStream = stream) }
    }

    fun closeStreamPreview() {
        _uiState.update { it.copy(previewStream = null) }
    }

    fun saveStreamToWatchLater(stream: DetectedStream) {
        viewModelScope.launch {
            watchLaterDao.upsert(
                WatchLaterEntity(
                    id = UUID.randomUUID().toString(),
                    title = stream.title,
                    streamUrl = stream.url,
                    pageUrl = _uiState.value.activeUrl,
                    headersJson = HeaderJsonCodec.encode(stream.headers),
                    protocol = stream.protocol.displayBadge,
                    resolution = stream.resolutionHint,
                    platform = SocialUrlNormalizer.detectPlatform(stream.url),
                    durationSeconds = stream.durationSeconds ?: 0L
                )
            )
            _uiState.update {
                it.copy(
                    isSheetVisible = false,
                    statusMessage = "Guardado en Biblioteca → Ver Después"
                )
            }
        }
    }

    fun downloadStreamOption(stream: DetectedStream, option: MediaFormatOption) {
        libraryRepository.enqueueDownload(
            sourceUrl = stream.preferredDownloadUrl ?: stream.url,
            title = stream.title,
            format = option,
            isBatch = false,
            headers = stream.headers,
            secondarySourceUrl = stream.pairedAudioUrl
        )
        _uiState.update {
            it.copy(
                isSheetVisible = false,
                statusMessage = "Añadido a Biblioteca: ${stream.title} (${option.label})"
            )
        }
    }

    fun notifyMessage(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun resolveUrlOrSearch(input: String, engine: DefaultSearchEngine): String {
        if (input.startsWith("http://", ignoreCase = true) ||
            input.startsWith("https://", ignoreCase = true)
        ) {
            return input
        }
        val looksLikeDomain = !input.contains(' ') &&
            input.contains('.') &&
            !input.startsWith('.') &&
            !input.endsWith('.')
        if (looksLikeDomain) {
            return "https://$input"
        }
        val encoded = URLEncoder.encode(input, "UTF-8")
        return "${engine.queryPrefix}$encoded"
    }
}
