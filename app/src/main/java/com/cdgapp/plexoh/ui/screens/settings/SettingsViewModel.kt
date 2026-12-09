package com.cdgapp.plexoh.ui.screens.settings

import android.content.Context
import android.net.Uri
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.cdgapp.plexoh.data.backup.PlexohBackupManager
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.engines.LibraryUpdateManager
import com.cdgapp.plexoh.data.playback.PlexohMediaCache
import com.cdgapp.plexoh.data.preferences.DefaultSearchEngine
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.preferences.PlexohSettingsState
import com.cdgapp.plexoh.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val feedbackMessage: String? = null,
    val showPasteCookiesDialog: Boolean = false,
    val cacheUsageLabel: String = "Calculando...",
    val isClearingCache: Boolean = false
)

@HiltViewModel
@OptIn(UnstableApi::class)
class SettingsViewModel @Inject constructor(
    private val preferences: PlexohPreferences,
    private val libraryUpdateManager: LibraryUpdateManager,
    private val cookieManager: PlexohCookieManager,
    private val diagnosticLogger: DiagnosticLogger,
    private val backupManager: PlexohBackupManager,
    private val mediaCache: PlexohMediaCache
) : ViewModel() {

    val settings: StateFlow<PlexohSettingsState> = preferences.state
    val libraryComponents: StateFlow<List<LibraryComponentInfo>> = libraryUpdateManager.components
    val isCheckingUpdates: StateFlow<Boolean> = libraryUpdateManager.isCheckingAll
    val diagnosticLogs: StateFlow<String> = diagnosticLogger.logs

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        libraryUpdateManager.refreshSnapshot()
        refreshCacheUsage()
    }

    fun refreshCacheUsage() {
        viewModelScope.launch {
            val bytes = mediaCache.getCacheUsageBytes()
            _uiState.update { it.copy(cacheUsageLabel = formatCacheSize(bytes)) }
        }
    }

    fun clearMultimediaCache() {
        viewModelScope.launch {
            _uiState.update { it.copy(isClearingCache = true) }
            val freed = runCatching { mediaCache.clearAllCache() }.getOrDefault(0L)
            val remaining = mediaCache.getCacheUsageBytes()
            _uiState.update {
                it.copy(
                    isClearingCache = false,
                    cacheUsageLabel = formatCacheSize(remaining),
                    feedbackMessage = "Caché liberada (${formatCacheSize(freed)})"
                )
            }
        }
    }

    private fun formatCacheSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }

    fun setBrowserHomeUrl(url: String) = preferences.setBrowserHomeUrl(url)
    fun setSearchEngine(engine: DefaultSearchEngine) = preferences.setSearchEngine(engine)
    fun setUserAgentMode(mode: UserAgentMode) = preferences.setUserAgentMode(mode)

    fun setSnifferMediaType(type: SnifferMediaTypeFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(mediaType = type))
    }

    fun setSnifferMinQuality(quality: SnifferQualityFilter) {
        val current = preferences.state.value.snifferFilter
        preferences.setSnifferFilter(current.copy(minQuality = quality))
    }

    fun setDefaultBulkQuality(quality: BulkQualityOption) =
        preferences.setDefaultBulkQuality(quality)
    fun setDefaultMusicAudioFormat(format: AudioQualityFormat) =
        preferences.setDefaultMusicAudioFormat(format)
    fun setDownloadSubfolder(folder: String) = preferences.setDownloadSubfolder(folder)
    fun setMaxConcurrentDownloads(limit: Int) = preferences.setMaxConcurrentDownloads(limit)
    fun setThemeAccent(accent: ThemeAccentOption) = preferences.setThemeAccent(accent)
    fun setWifiOnlyDownloads(enabled: Boolean) = preferences.setWifiOnlyDownloads(enabled)
    fun setYouTubeEngine(pref: YouTubeEnginePreference) = preferences.setYouTubeEngine(pref)
    fun setVideoPlayerEngine(engine: VideoPlayerEngine) = preferences.setVideoPlayerEngine(engine)
    fun setYtdlpChannel(channel: String) = preferences.setYtdlpChannel(channel)
    fun setShowClipboardCardOnHome(show: Boolean) = preferences.setShowClipboardCardOnHome(show)
    fun setShowShortcutsOnHome(show: Boolean) = preferences.setShowShortcutsOnHome(show)
    fun setTurboThreadsPerDownload(threads: Int) = preferences.setTurboThreadsPerDownload(threads)
    fun setDownloadSubtitles(enabled: Boolean) = preferences.setDownloadSubtitles(enabled)
    fun setSubtitleLanguage(lang: String) = preferences.setSubtitleLanguage(lang)
    fun setEmbedMediaTags(enabled: Boolean) = preferences.setEmbedMediaTags(enabled)
    fun setCaptureModeEnabled(enabled: Boolean) = preferences.setCaptureModeEnabled(enabled)
    fun setBiometricLockMode(mode: BiometricLockMode) = preferences.setBiometricLockMode(mode)
    fun setSimpleCacheMaxMb(maxMb: Int) = preferences.setSimpleCacheMaxMb(maxMb)
    fun setPreferAvcCompatibility(enabled: Boolean) = preferences.setPreferAvcCompatibility(enabled)

    fun exportBackupJson(uri: Uri) {
        viewModelScope.launch {
            val result = backupManager.exportBackupJson(uri)
            _uiState.update {
                it.copy(
                    feedbackMessage = result.getOrElse { err ->
                        err.message ?: "Error al exportar respaldo JSON"
                    }
                )
            }
        }
    }

    fun importBackupJson(uri: Uri) {
        viewModelScope.launch {
            val result = backupManager.importBackupJson(uri)
            _uiState.update {
                it.copy(
                    feedbackMessage = result.getOrElse { err ->
                        err.message ?: "Error al importar respaldo JSON"
                    }
                )
            }
        }
    }

    fun setUpdateInterval(interval: UpdateCheckInterval) {
        libraryUpdateManager.applyScheduleInterval(interval)
        _uiState.update { it.copy(feedbackMessage = "Frecuencia de verificación: ${interval.label}") }
    }

    fun checkLibraryUpdates() {
        viewModelScope.launch {
            val list = libraryUpdateManager.checkAllUpdates(promptUserIfAvailable = true)
            val updatesCount = list.count { it.hasUpdateAvailable }
            _uiState.update {
                it.copy(
                    feedbackMessage = if (updatesCount > 0) {
                        "Se encontraron $updatesCount actualizaciones disponibles"
                    } else {
                        "Todas las librerías están al día"
                    }
                )
            }
        }
    }

    fun updateSingleLibrary(id: LibraryComponentId) {
        viewModelScope.launch {
            val result = libraryUpdateManager.updateComponent(id)
            _uiState.update {
                it.copy(
                    feedbackMessage = result.getOrElse { err ->
                        err.message ?: "Error al actualizar librería"
                    }
                )
            }
        }
    }

    fun importCookiesFromUri(uri: Uri) {
        viewModelScope.launch {
            val result = cookieManager.importFromUri(uri)
            _uiState.update {
                it.copy(
                    feedbackMessage = result.fold(
                        onSuccess = { summary -> summary.message },
                        onFailure = { err -> err.message ?: "Error al importar cookies" }
                    )
                )
            }
        }
    }

    fun openPasteCookiesDialog() {
        _uiState.update { it.copy(showPasteCookiesDialog = true) }
    }

    fun dismissPasteCookiesDialog() {
        _uiState.update { it.copy(showPasteCookiesDialog = false) }
    }

    fun importRawCookies(rawText: String, domain: String) {
        viewModelScope.launch {
            val result = cookieManager.importRawCookies(rawText, domain)
            _uiState.update {
                it.copy(
                    showPasteCookiesDialog = false,
                    feedbackMessage = result.fold(
                        onSuccess = { summary -> summary.message },
                        onFailure = { err -> err.message ?: "Formato de cookies inválido" }
                    )
                )
            }
        }
    }

    fun clearCookies() {
        viewModelScope.launch {
            runCatching { cookieManager.clearAllCookies() }
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Cookies eliminadas") }
                }
                .onFailure { error ->
                    diagnosticLogger.log("Privacidad", "Falló la limpieza de cookies", error)
                    _uiState.update {
                        it.copy(feedbackMessage = error.message ?: "No se pudieron eliminar las cookies")
                    }
                }
        }
    }

    fun exportCookiesToUri(uri: Uri) {
        viewModelScope.launch {
            val res = cookieManager.exportToUri(uri)
            _uiState.update {
                it.copy(
                    feedbackMessage = res.getOrElse { err ->
                        err.message ?: "No se pudieron exportar las cookies"
                    }
                )
            }
        }
    }

    fun clearBrowserCache(context: Context) {
        val result = runCatching {
            WebView(context).apply {
                clearCache(true)
                clearHistory()
                destroy()
            }
            WebStorage.getInstance().deleteAllData()
        }
        _uiState.update {
            it.copy(feedbackMessage = result.fold(
                onSuccess = { "Caché e historial del navegador limpiados" },
                onFailure = { error ->
                    diagnosticLogger.log("WebView", "Falló la limpieza de datos web", error)
                    error.message ?: "No se pudieron limpiar los datos del navegador"
                }
            ))
        }
    }

    fun clearSessions(context: Context) {
        viewModelScope.launch {
            runCatching {
                WebView(context).apply {
                    clearCache(true)
                    clearHistory()
                    destroy()
                }
                WebStorage.getInstance().deleteAllData()
                cookieManager.clearAllCookies()
            }.onSuccess {
                _uiState.update { it.copy(feedbackMessage = "Sesiones, cookies y datos web eliminados") }
            }.onFailure { error ->
                diagnosticLogger.log("Privacidad", "Falló la limpieza total de sesiones", error)
                _uiState.update {
                    it.copy(feedbackMessage = error.message ?: "No se pudieron limpiar las sesiones")
                }
            }
        }
    }

    fun exportDiagnosticLog(context: Context, uri: Uri) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { diagnosticLogger.exportTo(context, uri) }
            }.onSuccess {
                _uiState.update { it.copy(feedbackMessage = "Log de diagnóstico exportado") }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(feedbackMessage = error.message ?: "No se pudo exportar el log")
                }
            }
        }
    }

    fun clearDiagnosticLog() {
        runCatching { diagnosticLogger.clear() }
            .onSuccess {
                _uiState.update { it.copy(feedbackMessage = "Historial de diagnóstico eliminado") }
            }
            .onFailure { error ->
                _uiState.update {
                    it.copy(feedbackMessage = error.message ?: "No se pudo limpiar el historial")
                }
            }
    }

    fun notifyFeedback(message: String) {
            _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
