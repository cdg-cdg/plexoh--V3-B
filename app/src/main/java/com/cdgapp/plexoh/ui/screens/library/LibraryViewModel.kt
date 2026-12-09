package com.cdgapp.plexoh.ui.screens.library

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.domain.model.DownloadProgress
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.LibrarySortOrder
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.PlatformFilter
import com.cdgapp.plexoh.domain.model.StorageSyncResult
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.security.BiometricAuthHelper
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryFilterTab(val label: String, val category: MediaCategory?) {
    ALL("Todo", null),
    VIDEO("Video", MediaCategory.VIDEO),
    MUSIC("Música", MediaCategory.AUDIO),
    BATCHES("Lotes", MediaCategory.BATCH),
    WATCH_LATER("Ver Después", null)
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val watchLaterDao: WatchLaterDao,
    private val preferences: PlexohPreferences,
    private val activityCoordinator: PlexohActivityCoordinator,
    private val biometricAuthHelper: BiometricAuthHelper
) : ViewModel() {

    val activeDownloads: StateFlow<List<DownloadProgress>> = libraryRepository.activeDownloads
    val completedItems: StateFlow<List<LibraryItem>> = libraryRepository.completedItems

    val watchLaterItems: StateFlow<List<WatchLaterItem>> = watchLaterDao.observeAll()
        .map { entities ->
            entities.map { entity ->
                WatchLaterItem(
                    id = entity.id,
                    title = entity.title,
                    streamUrl = entity.streamUrl,
                    pageUrl = entity.pageUrl,
                    headers = HeaderJsonCodec.decode(entity.headersJson),
                    protocol = entity.protocol,
                    resolution = entity.resolution,
                    playlistName = entity.playlistName,
                    addedAtMillis = entity.addedAtMillis,
                    platform = entity.platform,
                    durationSeconds = entity.durationSeconds
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sortOrder: StateFlow<LibrarySortOrder> = preferences.state
        .map { it.librarySortOrder }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibrarySortOrder.RECENT)

    val biometricLockMode: StateFlow<BiometricLockMode> = preferences.state
        .map { it.biometricLockMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BiometricLockMode.OFF)

    val biometricUnlocked: StateFlow<Boolean> = activityCoordinator.biometricUnlocked

    private val _selectedTab = MutableStateFlow(LibraryFilterTab.ALL)
    val selectedTab: StateFlow<LibraryFilterTab> = _selectedTab.asStateFlow()

    private val _selectedPlatform = MutableStateFlow(PlatformFilter.ALL)
    val selectedPlatform: StateFlow<PlatformFilter> = _selectedPlatform.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _storageSyncResult = MutableStateFlow<StorageSyncResult?>(null)
    val storageSyncResult: StateFlow<StorageSyncResult?> = _storageSyncResult.asStateFlow()

    private val _isVerifyingStorage = MutableStateFlow(false)
    val isVerifyingStorage: StateFlow<Boolean> = _isVerifyingStorage.asStateFlow()

    fun selectTab(tab: LibraryFilterTab) {
        _selectedTab.value = tab
    }

    fun selectPlatform(platform: PlatformFilter) {
        _selectedPlatform.value = platform
    }

    fun setSortOrder(order: LibrarySortOrder) {
        preferences.setLibrarySortOrder(order)
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun pauseDownload(downloadId: String) {
        libraryRepository.pauseDownload(downloadId)
    }

    fun retryDownload(downloadId: String) {
        libraryRepository.retryDownload(downloadId)
    }

    fun retryWithAlternateEngine(downloadId: String) {
        libraryRepository.retryDownloadWithAlternateEngine(downloadId)
    }

    fun cancelDownload(downloadId: String) {
        libraryRepository.cancelDownload(downloadId)
    }

    fun verifyStorage(pruneMissing: Boolean = false) {
        if (_isVerifyingStorage.value) return
        viewModelScope.launch {
            _isVerifyingStorage.value = true
            try {
                _storageSyncResult.value = libraryRepository.verifyAndSyncLocalStorage(pruneMissing)
            } finally {
                _isVerifyingStorage.value = false
            }
        }
    }

    fun dismissStorageSyncResult() {
        _storageSyncResult.value = null
    }

    fun unlockWithBiometric(activity: FragmentActivity, onError: (String) -> Unit) {
        if (!biometricAuthHelper.isAuthenticationAvailable()) {
            activityCoordinator.setBiometricUnlocked(true)
            onError("Sin PIN/biometría configurada: acceso concedido")
            return
        }
        biometricAuthHelper.authenticate(
            activity = activity,
            title = "Biblioteca Plexoh",
            subtitle = "Confirma tu identidad para ver tus descargas",
            onSuccess = { activityCoordinator.setBiometricUnlocked(true) },
            onError = onError
        )
    }

    fun downloadWatchLaterItem(item: WatchLaterItem) {
        val isAudio = item.protocol.contains("MP3", true) ||
            item.protocol.contains("M4A", true) ||
            item.protocol.contains("AAC", true)
        val format = MediaFormatOption(
            id = "wl_${item.id}",
            label = item.resolution ?: item.protocol,
            extension = if (isAudio) "mp3" else "mp4",
            category = if (isAudio) MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolution = item.resolution ?: item.protocol,
            estimatedSizeBytes = 0L,
            estimatedSizeLabel = "",
            requiresMuxing = true
        )
        libraryRepository.enqueueDownload(
            sourceUrl = item.streamUrl,
            title = item.title,
            format = format,
            isBatch = false,
            headers = item.headers
        )
    }

    fun deleteWatchLaterItem(id: String) {
        viewModelScope.launch {
            watchLaterDao.deleteById(id)
        }
    }
}
