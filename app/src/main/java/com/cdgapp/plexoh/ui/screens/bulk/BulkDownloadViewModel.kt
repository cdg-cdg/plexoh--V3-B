package com.cdgapp.plexoh.ui.screens.bulk

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkBatchSummary
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BulkDownloadUiState(
    val folderName: String = "MiLote",
    val linksText: String = "",
    val mediaType: BulkBatchMediaType = BulkBatchMediaType.VIDEO,
    val selectedQuality: BulkQualityOption = BulkQualityOption.BEST,
    val selectedAudioFormat: AudioQualityFormat = AudioQualityFormat.MP3,
    val duplicateUrls: Set<String> = emptySet(),
    val isSubmitting: Boolean = false,
    val feedbackMessage: String? = null
) {
    val parsedUrls: List<String>
        get() = SocialUrlNormalizer.extractAllHttpUrls(linksText)
}

@HiltViewModel
class BulkDownloadViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    preferences: PlexohPreferences
) : ViewModel() {

    val bulkBatches: StateFlow<List<BulkBatchSummary>> = libraryRepository.bulkBatches

    private val _uiState = MutableStateFlow(
        BulkDownloadUiState(selectedQuality = preferences.state.value.defaultBulkQuality)
    )
    val uiState: StateFlow<BulkDownloadUiState> = _uiState.asStateFlow()

    fun onFolderNameChange(value: String) {
        _uiState.update { it.copy(folderName = value) }
    }

    fun onLinksTextChange(value: String) {
        _uiState.update { it.copy(linksText = value) }
        refreshDuplicatePreview()
    }

    fun selectQuality(quality: BulkQualityOption) {
        _uiState.update { it.copy(selectedQuality = quality) }
    }

    fun selectMediaType(type: BulkBatchMediaType) {
        _uiState.update { it.copy(mediaType = type) }
    }

    fun selectAudioFormat(format: AudioQualityFormat) {
        _uiState.update { it.copy(selectedAudioFormat = format) }
    }

    fun importTxtUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (content.isNullOrBlank()) {
                _uiState.update { it.copy(feedbackMessage = "El archivo .txt está vacío o no se pudo leer") }
                return@launch
            }
            val current = _uiState.value.linksText.trim()
            val merged = if (current.isBlank()) content.trim() else "$current\n${content.trim()}"
            _uiState.update {
                it.copy(
                    linksText = merged,
                    feedbackMessage = "Enlaces importados desde .txt"
                )
            }
            refreshDuplicatePreview()
        }
    }

    fun startBulkDownload() {
        val snapshot = _uiState.value
        val urls = snapshot.parsedUrls
        if (urls.isEmpty()) {
            _uiState.update { it.copy(feedbackMessage = "Agrega al menos un enlace válido (http/https)") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true) }
            val result = libraryRepository.enqueueBulkBatch(
                folderName = snapshot.folderName,
                rawUrls = urls,
                quality = snapshot.selectedQuality,
                mediaType = snapshot.mediaType,
                audioFormat = snapshot.selectedAudioFormat
            )
            _uiState.update {
                it.copy(
                    isSubmitting = false,
                    linksText = "",
                    duplicateUrls = emptySet(),
                    feedbackMessage = buildString {
                        append("Lote en cola: ${result.newQueuedCount} nuevos")
                        if (result.skippedDuplicateCount > 0) {
                            append(" • ${result.skippedDuplicateCount} ya descargadas (omitidas)")
                        }
                    }
                )
            }
        }
    }

    fun retryBatchFailed(batchId: String) {
        libraryRepository.retryBatchFailed(batchId)
        _uiState.update { it.copy(feedbackMessage = "Reintentando enlaces fallidos del lote") }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun refreshDuplicatePreview() {
        val urls = _uiState.value.parsedUrls
        viewModelScope.launch {
            val dupes = libraryRepository.findAlreadyDownloadedUrls(urls)
            _uiState.update { it.copy(duplicateUrls = dupes) }
        }
    }
}
