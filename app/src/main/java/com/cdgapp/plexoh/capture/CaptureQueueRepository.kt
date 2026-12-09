package com.cdgapp.plexoh.capture

import com.cdgapp.plexoh.data.local.CapturedLinkDao
import com.cdgapp.plexoh.data.local.CapturedLinkEntity
import com.cdgapp.plexoh.data.local.DownloadDao
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import com.cdgapp.plexoh.domain.model.CapturedLinkItem
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class CaptureInsertResult(
    val addedCount: Int,
    val duplicateCount: Int,
    val totalPendingCount: Int,
    val firstDetectedSocialMetadata: MediaMetadata? = null
)

@Singleton
class CaptureQueueRepository @Inject constructor(
    private val capturedLinkDao: CapturedLinkDao,
    private val downloadDao: DownloadDao,
    private val watchLaterDao: WatchLaterDao,
    private val libraryRepository: LibraryRepository,
    private val mediaExtractorEngine: MediaExtractorEngine,
    private val preferences: PlexohPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val analysisSemaphore = Semaphore(2)
    private val socialExtractionMutex = Mutex()
    @Volatile
    private var lastSocialExtractionAtMillis = 0L

    private val _socialDetectionEvents = MutableSharedFlow<MediaMetadata>()
    val socialDetectionEvents: SharedFlow<MediaMetadata> = _socialDetectionEvents.asSharedFlow()

    val items: StateFlow<List<CapturedLinkItem>> = combine(
        capturedLinkDao.observeAll(),
        downloadDao.observeCompletedDownloads()
    ) { captured, completed ->
        val completedUrls = completed.map { SocialUrlNormalizer.normalize(it.sourceUrl) }.toSet()
        captured.map { entity ->
            CapturedLinkItem(
                id = entity.id,
                rawUrl = entity.rawUrl,
                normalizedUrl = entity.normalizedUrl,
                platform = entity.platform,
                titleHint = entity.titleHint,
                source = entity.source,
                status = entity.status,
                capturedAtMillis = entity.capturedAtMillis,
                isDuplicateInLibrary = entity.normalizedUrl in completedUrls,
                thumbnailUrl = entity.thumbnailUrl,
                author = entity.author,
                durationSeconds = entity.durationSeconds,
                maxQualityLabel = entity.maxQualityLabel,
                availableQualities = decodeQualitiesJson(entity.availableQualitiesJson),
                analysisStatus = entity.analysisStatus,
                analysisError = entity.analysisError
            )
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingCount: StateFlow<Int> = capturedLinkDao.observePendingCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    suspend fun captureFromText(
        rawText: String,
        source: String,
        titleHint: String? = null,
        analyzeSocial: Boolean = true
    ): CaptureInsertResult = withContext(Dispatchers.IO) {
        val urls = SocialUrlNormalizer.extractAllHttpUrls(rawText)
        if (urls.isEmpty()) {
            return@withContext CaptureInsertResult(
                addedCount = 0,
                duplicateCount = 0,
                totalPendingCount = capturedLinkDao.countPending()
            )
        }

        var added = 0
        var dupes = 0
        val cleanHint = titleHint?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("http", true) }

        urls.forEach { normalized ->
            val platform = SocialUrlNormalizer.detectPlatform(normalized)
            val entity = CapturedLinkEntity(
                id = UUID.randomUUID().toString(),
                rawUrl = rawText.trim(),
                normalizedUrl = normalized,
                platform = platform,
                titleHint = cleanHint,
                source = source,
                status = "PENDING",
                analysisStatus = if (analyzeSocial) "ANALYZING" else "PENDING"
            )
            val rowId = capturedLinkDao.insertIgnore(entity)
            if (rowId != -1L) {
                added += 1
                if (analyzeSocial) {
                    launchLinkAnalysis(entity.id, normalized, platform)
                }
            } else {
                dupes += 1
                val existing = capturedLinkDao.findByNormalizedUrl(normalized)
                if (existing != null && (existing.analysisStatus == "PENDING" || existing.analysisStatus == "FAILED")) {
                    launchLinkAnalysis(existing.id, existing.normalizedUrl, existing.platform)
                }
            }
        }

        CaptureInsertResult(
            addedCount = added,
            duplicateCount = dupes,
            totalPendingCount = capturedLinkDao.countPending(),
            firstDetectedSocialMetadata = null
        )
    }

    fun reanalyzeItem(id: String) {
        scope.launch {
            val entity = capturedLinkDao.getById(id) ?: return@launch
            launchLinkAnalysis(entity.id, entity.normalizedUrl, entity.platform)
        }
    }

    private fun launchLinkAnalysis(id: String, normalizedUrl: String, platform: String) {
        scope.launch {
            analysisSemaphore.withPermit {
                capturedLinkDao.markAnalyzing(id)
                val runExtract: suspend () -> Result<MediaMetadata> = {
                    withTimeoutOrNull(25_000L) {
                        mediaExtractorEngine.extractMetadata(normalizedUrl)
                    } ?: Result.failure(IllegalStateException("Tiempo de espera agotado al analizar"))
                }
                val result = if (platform == "YOUTUBE" || platform == "WEB") {
                    runExtract()
                } else {
                    socialExtractionMutex.withLock {
                        val elapsed = System.currentTimeMillis() - lastSocialExtractionAtMillis
                        val waitMs = META_EXTRACTION_COOLDOWN_MS - elapsed
                        if (lastSocialExtractionAtMillis > 0L && waitMs > 0L) {
                            delay(waitMs)
                        }
                        try {
                            runExtract()
                        } finally {
                            lastSocialExtractionAtMillis = System.currentTimeMillis()
                        }
                    }
                }
                result.onSuccess { metadata ->
                    val maxQuality = resolveMaxQualityLabel(metadata)
                    val encodedOptions = encodeQualitiesJson(metadata.videoOptions)
                    capturedLinkDao.updateAnalysisResult(
                        id = id,
                        title = metadata.title.takeIf { it.isNotBlank() } ?: "$platform Video",
                        thumbnailUrl = metadata.thumbnailUrl,
                        author = metadata.authorOrSite.takeIf { it.isNotBlank() },
                        durationSeconds = metadata.durationSeconds.coerceAtLeast(0L),
                        maxQualityLabel = maxQuality,
                        availableQualitiesJson = encodedOptions
                    )
                    _socialDetectionEvents.emit(metadata)
                }.onFailure { err ->
                    capturedLinkDao.updateAnalysisFailure(
                        id = id,
                        error = err.message ?: "No se pudieron obtener metadatos"
                    )
                }
            }
        }
    }

    suspend fun enqueueSingleItem(
        id: String,
        audioOnly: Boolean,
        selectedFormat: MediaFormatOption? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val single = capturedLinkDao.getById(id) ?: return@withContext false
        val option = selectedFormat ?: buildDefaultFormatOption(
            audioOnly = audioOnly,
            quality = preferences.state.value.defaultBulkQuality
        )
        libraryRepository.enqueueDownload(
            sourceUrl = single.normalizedUrl,
            title = single.titleHint?.takeIf { it.isNotBlank() } ?: "${single.platform} Video",
            format = option,
            isBatch = false
        )
        capturedLinkDao.updateStatusForIds(listOf(single.id), "QUEUED")
        true
    }

    suspend fun enqueueSelectedForDownload(
        ids: List<String>,
        audioOnly: Boolean,
        quality: BulkQualityOption = preferences.state.value.defaultBulkQuality
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val snapshot = capturedLinkDao.getAllSnapshot().filter { it.id in ids }
        if (snapshot.isEmpty()) return@withContext 0

        if (snapshot.size == 1) {
            val single = snapshot.first()
            val option = buildDefaultFormatOption(audioOnly = audioOnly, quality = quality)
            libraryRepository.enqueueDownload(
                sourceUrl = single.normalizedUrl,
                title = single.titleHint?.takeIf { it.isNotBlank() } ?: "${single.platform} Video",
                format = option,
                isBatch = false
            )
            capturedLinkDao.updateStatusForIds(listOf(single.id), "QUEUED")
            1
        } else {
            val titlesMap = snapshot.associate { link ->
                link.normalizedUrl to (link.titleHint?.takeIf { it.isNotBlank() } ?: "${link.platform} Video")
            }
            val thumbsMap = snapshot.associate { link ->
                link.normalizedUrl to link.thumbnailUrl
            }
            val result = libraryRepository.enqueueBulkBatch(
                folderName = "Cola_Captura",
                rawUrls = snapshot.map { it.normalizedUrl },
                quality = quality,
                mediaType = if (audioOnly) BulkBatchMediaType.AUDIO else BulkBatchMediaType.VIDEO,
                audioFormat = preferences.state.value.defaultMusicAudioFormat,
                itemTitles = titlesMap,
                itemThumbnails = thumbsMap
            )
            capturedLinkDao.updateStatusForIds(snapshot.map { it.id }, "QUEUED")
            result.newQueuedCount
        }
    }

    private fun buildDefaultFormatOption(audioOnly: Boolean, quality: BulkQualityOption): MediaFormatOption {
        val audioFmt = preferences.state.value.defaultMusicAudioFormat
        return if (audioOnly) {
            MediaFormatOption(
                id = "cap_audio_${audioFmt.extension}",
                label = audioFmt.label,
                extension = audioFmt.extension,
                category = MediaCategory.AUDIO,
                resolution = audioFmt.bitrateHint,
                estimatedSizeBytes = 6_000_000L,
                estimatedSizeLabel = "~6.0 MB",
                requiresMuxing = true
            )
        } else {
            val resolvedRes = when (quality) {
                BulkQualityOption.BEST -> "BEST"
                BulkQualityOption.P1080 -> "1080p"
                BulkQualityOption.P720 -> "720p"
            }
            MediaFormatOption(
                id = "cap_video_${quality.tag}",
                label = if (quality == BulkQualityOption.BEST) "Máxima calidad MP4" else "${quality.tag} MP4",
                extension = "mp4",
                category = MediaCategory.VIDEO,
                resolution = resolvedRes,
                estimatedSizeBytes = 25_000_000L,
                estimatedSizeLabel = "~25.0 MB",
                requiresMuxing = true
            )
        }
    }

    suspend fun saveSelectedToWatchLater(
        ids: List<String>,
        playlistName: String = "Ver Después"
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val snapshot = capturedLinkDao.getAllSnapshot().filter { it.id in ids }
        if (snapshot.isEmpty()) return@withContext 0
        val cleanPlaylist = playlistName.trim().ifBlank { "Ver Después" }
        val entities = snapshot.map { link ->
            WatchLaterEntity(
                id = UUID.randomUUID().toString(),
                title = link.titleHint?.takeIf { it.isNotBlank() }
                    ?: "${link.platform} • ${link.normalizedUrl.substringAfterLast('/').take(28)}",
                streamUrl = link.normalizedUrl,
                pageUrl = link.normalizedUrl,
                protocol = "URL",
                resolution = link.maxQualityLabel,
                playlistName = cleanPlaylist,
                platform = link.platform,
                durationSeconds = link.durationSeconds
            )
        }
        watchLaterDao.upsertAll(entities)
        capturedLinkDao.updateStatusForIds(snapshot.map { it.id }, "SAVED")
        entities.size
    }

    suspend fun buildTxtExport(ids: List<String>): String = withContext(Dispatchers.IO) {
        val snapshot = capturedLinkDao.getAllSnapshot()
        val chosen = if (ids.isEmpty()) snapshot else snapshot.filter { it.id in ids }
        chosen.joinToString("\n") { it.normalizedUrl }
    }

    suspend fun removeIds(ids: List<String>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) {
            capturedLinkDao.deleteByIds(ids)
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        capturedLinkDao.clearAll()
    }

    private fun resolveMaxQualityLabel(metadata: MediaMetadata): String? {
        val maxHeight = metadata.videoOptions.mapNotNull { opt ->
            Regex("""\d+""").find(opt.resolution ?: opt.label)?.value?.toIntOrNull()
        }.maxOrNull()
        return when {
            maxHeight == null -> metadata.videoOptions.firstOrNull()?.label
            maxHeight >= 2160 -> "4K (${maxHeight}p)"
            else -> "${maxHeight}p"
        }
    }

    private fun encodeQualitiesJson(options: List<MediaFormatOption>): String? {
        if (options.isEmpty()) return null
        val arr = JSONArray()
        options.take(8).forEach { opt ->
            arr.put(
                JSONObject().apply {
                    put("id", opt.id)
                    put("label", opt.label)
                    put("extension", opt.extension)
                    put("category", opt.category.name)
                    put("resolution", opt.resolution ?: opt.label)
                    put("estimatedSizeBytes", opt.estimatedSizeBytes)
                    put("estimatedSizeLabel", opt.estimatedSizeLabel)
                    put("requiresMuxing", opt.requiresMuxing)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeQualitiesJson(raw: String?): List<MediaFormatOption> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val cat = runCatching {
                    MediaCategory.valueOf(obj.optString("category", MediaCategory.VIDEO.name))
                }.getOrDefault(MediaCategory.VIDEO)
                MediaFormatOption(
                    id = obj.optString("id"),
                    label = obj.optString("label"),
                    extension = obj.optString("extension", "mp4"),
                    category = cat,
                    resolution = obj.optString("resolution").takeIf { it.isNotBlank() },
                    estimatedSizeBytes = obj.optLong("estimatedSizeBytes", 0L),
                    estimatedSizeLabel = obj.optString("estimatedSizeLabel"),
                    requiresMuxing = obj.optBoolean("requiresMuxing", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val META_EXTRACTION_COOLDOWN_MS = 1_200L
    }
}
