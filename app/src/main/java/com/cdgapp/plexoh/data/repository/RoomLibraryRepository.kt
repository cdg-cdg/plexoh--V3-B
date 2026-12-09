package com.cdgapp.plexoh.data.repository

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.room.withTransaction
import androidx.work.*
import com.cdgapp.plexoh.data.local.*
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.data.worker.MediaDownloadWorker
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.model.*
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@Singleton
class RoomLibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: PlexohDatabase,
    private val downloadDao: DownloadDao,
    private val bulkBatchDao: BulkBatchDao,
    private val preferences: PlexohPreferences
) : LibraryRepository {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workManager = WorkManager.getInstance(context)

    private val missingLocalIds = MutableStateFlow<Set<String>>(emptySet())

    override val activeDownloads: StateFlow<List<DownloadProgress>> =
        downloadDao.observeActiveDownloads()
            .distinctUntilChanged()
            .map { entities ->
                entities
                    .map(::entityToProgress)
                    .distinctBy { it.downloadId }
            }
            .stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override val completedItems: StateFlow<List<LibraryItem>> =
        combine(
            downloadDao.observeCompletedDownloads().distinctUntilChanged(),
            missingLocalIds
        ) { entities, missingIds ->
            entities
                .map { entity -> entityToLibraryItem(entity, isAvailable = entity.id !in missingIds && !entity.localFilePath.isNullOrBlank()) }
                .distinctBy { it.id }
        }.stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override val bulkBatches: StateFlow<List<BulkBatchSummary>> =
        bulkBatchDao.observeAllBatches()
            .map { list -> list.map(::entityToBatchSummary).distinctBy { it.id } }
            .stateIn(repoScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override fun enqueueDownload(
        sourceUrl: String,
        title: String,
        format: MediaFormatOption,
        isBatch: Boolean,
        headers: Map<String, String>,
        secondarySourceUrl: String?
    ) {
        val id = UUID.randomUUID().toString()
        val baseDir = resolvePlexohBaseDir()
        val entity = DownloadItemEntity(
            id = id,
            sourceUrl = SocialUrlNormalizer.normalize(sourceUrl),
            title = title,
            localFilePath = null,
            format = format.extension,
            resolution = format.resolution ?: format.extension.uppercase(),
            sizeBytes = format.estimatedSizeBytes,
            category = if (format.category == MediaCategory.AUDIO) "MUSIC" else "VIDEO",
            status = MediaDownloadWorker.STATUS_QUEUED,
            progress = 0,
            batchId = if (isBatch) "manual_batch" else null,
            outputDirectory = baseDir.absolutePath,
            headersJson = HeaderJsonCodec.encode(headers),
            secondarySourceUrl = secondarySourceUrl,
            platform = SocialUrlNormalizer.detectPlatform(sourceUrl)
        )
        repoScope.launch {
            downloadDao.upsert(entity)
            enqueueWork(id)
        }
    }

    override suspend fun findAlreadyDownloadedUrls(urls: List<String>): Set<String> =
        urls.chunked(500).flatMap { downloadDao.findExistingOrQueuedUrls(it) }.toSet()

    override suspend fun enqueueBulkBatch(
        folderName: String,
        rawUrls: List<String>,
        quality: BulkQualityOption,
        mediaType: BulkBatchMediaType,
        audioFormat: AudioQualityFormat,
        itemTitles: Map<String, String>,
        itemThumbnails: Map<String, String?>
    ): BulkEnqueueResult = database.withTransaction {
        val normalizedUrls = rawUrls.map { SocialUrlNormalizer.normalize(it) }.filter { it.isNotBlank() }.distinct()
        val existingCompleted = findAlreadyDownloadedUrls(normalizedUrls)
        val newUrls = normalizedUrls.filterNot { it in existingCompleted }

        val safeFolder = folderName.trim().replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "Lote_${System.currentTimeMillis() / 1000}" }
        val batchDir = File(resolvePlexohBaseDir(), "Bulk/$safeFolder").apply { mkdirs() }
        val batchId = UUID.randomUUID().toString()
        
        val batchEntity = BulkBatchEntity(
            id = batchId,
            folderName = safeFolder,
            quality = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.label else quality.tag,
            totalLinks = normalizedUrls.size,
            downloadedCount = 0,
            skippedDuplicateCount = existingCompleted.size,
            failedCount = 0
        )
        bulkBatchDao.upsert(batchEntity)

        if (newUrls.isNotEmpty()) {
            val items = newUrls.mapIndexed { index, url ->
                val resolvedTitle = itemTitles[url]?.takeIf { it.isNotBlank() }
                    ?: "$safeFolder #${index + 1}"
                val resolvedThumb = itemThumbnails[url]?.takeIf { it.isNotBlank() }
                DownloadItemEntity(
                    id = UUID.randomUUID().toString(),
                    sourceUrl = url,
                    title = resolvedTitle,
                    localFilePath = null,
                    format = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.extension else "mp4",
                    resolution = if (mediaType == BulkBatchMediaType.AUDIO) audioFormat.bitrateHint else quality.tag,
                    sizeBytes = 0L,
                    category = if (mediaType == BulkBatchMediaType.AUDIO) "MUSIC" else "VIDEO",
                    status = MediaDownloadWorker.STATUS_QUEUED,
                    progress = 0,
                    batchId = batchId,
                    outputDirectory = batchDir.absolutePath,
                    platform = SocialUrlNormalizer.detectPlatform(url),
                    thumbnailPath = resolvedThumb
                )
            }
            downloadDao.upsertAll(items)
            items.forEach { enqueueWork(it.id, isBulk = true) }
        }
        BulkEnqueueResult(batchId, newUrls.size, existingCompleted.size)
    }

    override fun retryBatchFailed(batchId: String) {
        repoScope.launch {
            val failed = downloadDao.getFailedItemsForBatch(batchId)
            failed.forEach { item ->
                downloadDao.updateStatus(item.id, MediaDownloadWorker.STATUS_QUEUED)
                enqueueWork(item.id, isBulk = true)
            }
        }
    }

    override fun pauseDownload(downloadId: String) {
        repoScope.launch {
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_PAUSED, "Pausado")
            workManager.cancelAllWorkByTag("plexoh_dl_$downloadId")
            runCatching { YoutubeDL.getInstance().destroyProcessById(downloadId) }
        }
    }

    override fun retryDownload(downloadId: String) {
        repoScope.launch {
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_QUEUED, null)
            enqueueWork(downloadId)
        }
    }

    override fun retryDownloadWithAlternateEngine(downloadId: String) {
        repoScope.launch {
            val existing = downloadDao.getById(downloadId) ?: return@launch
            val nextEngine = if (existing.enginePreference == YouTubeEnginePreference.NEWPIPE.name) 
                YouTubeEnginePreference.YTDLP.name else YouTubeEnginePreference.NEWPIPE.name
            downloadDao.updateEnginePreference(downloadId, nextEngine)
            downloadDao.updateStatus(downloadId, MediaDownloadWorker.STATUS_QUEUED)
            enqueueWork(downloadId)
        }
    }

    override fun cancelDownload(downloadId: String) {
        repoScope.launch {
            downloadDao.deleteById(downloadId)
            workManager.cancelAllWorkByTag("plexoh_dl_$downloadId")
            runCatching { YoutubeDL.getInstance().destroyProcessById(downloadId) }
        }
    }

    override suspend fun verifyAndSyncLocalStorage(pruneMissing: Boolean): StorageSyncResult = withContext(Dispatchers.IO) {
        val completed = downloadDao.getCompletedDownloadsSnapshot()
        val missingIds = mutableListOf<String>()
        var missingCount = 0
        
        completed.forEach { entity ->
            if (!checkLocalFileExists(entity.localFilePath)) {
                missingCount++
                missingIds.add(entity.id)
            }
        }
        
        if (pruneMissing && missingIds.isNotEmpty()) {
            database.withTransaction {
                missingIds.chunked(100).forEach { chunk ->
                    downloadDao.deleteByIds(chunk)
                }
            }
            missingLocalIds.value = emptySet()
        } else {
            missingLocalIds.value = missingIds.toSet()
        }
        
        val freeSpaceBytes = runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(-1L)
        
        val isLowSpace = freeSpaceBytes in 0..(500 * 1024 * 1024L) // < 500MB
        
        StorageSyncResult(
            verifiedCount = completed.size - missingCount,
            missingItemsCount = missingCount,
            prunedCount = if (pruneMissing) missingCount else 0,
            isLowSpaceWarning = isLowSpace,
            freeSpaceBytes = freeSpaceBytes
        )
    }

    private fun checkLocalFileExists(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return if (path.startsWith("content://")) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(path), "r")?.use { true } ?: false
            }.getOrDefault(false)
        } else {
            val f = File(path.removePrefix("file://"))
            f.exists() && f.length() > 0L
        }
    }

    private fun enqueueWork(downloadId: String, isBulk: Boolean = false) {
        val networkType = if (preferences.state.value.wifiOnlyDownloads) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }
        val request = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
            .setInputData(workDataOf(MediaDownloadWorker.KEY_DOWNLOAD_ID to downloadId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(networkType).build())
            .addTag("plexoh_dl_$downloadId")
            .addTag(if (isBulk) "plexoh_bulk_lane" else "plexoh_priority_lane")
            .build()

        workManager.enqueueUniqueWork(
            "plexoh_dl_$downloadId",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun resolvePlexohBaseDir(): File {
        val appDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        return File(appDownloads ?: context.filesDir, preferences.state.value.downloadSubfolder.ifBlank { "Plexoh" }).apply { mkdirs() }
    }

    private fun entityToProgress(entity: DownloadItemEntity): DownloadProgress {
        val status = when (entity.status) {
            MediaDownloadWorker.STATUS_QUEUED -> DownloadStatus.QUEUED
            MediaDownloadWorker.STATUS_DOWNLOADING -> DownloadStatus.DOWNLOADING
            MediaDownloadWorker.STATUS_PROCESSING -> DownloadStatus.PROCESSING
            MediaDownloadWorker.STATUS_PAUSED -> DownloadStatus.PAUSED
            MediaDownloadWorker.STATUS_COMPLETED -> DownloadStatus.COMPLETED
            MediaDownloadWorker.STATUS_FAILED -> DownloadStatus.FAILED
            else -> DownloadStatus.QUEUED
        }
        return DownloadProgress(
            downloadId = entity.id,
            title = entity.title,
            sourceUrl = entity.sourceUrl,
            category = if (entity.category == "MUSIC") MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolutionOrCodec = entity.resolution,
            totalBytes = entity.sizeBytes,
            downloadedBytes = entity.downloadedBytes,
            progress = entity.progress / 100f,
            status = status,
            speedLabel = entity.speedLabel,
            errorMessage = entity.errorMessage,
            outputFilePath = entity.localFilePath,
            platform = entity.platform
        )
    }

    private fun entityToLibraryItem(entity: DownloadItemEntity, isAvailable: Boolean): LibraryItem {
        return LibraryItem(
            id = entity.id,
            title = entity.title,
            category = if (entity.category == "MUSIC") MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolutionOrCodec = entity.resolution,
            sizeLabel = "${String.format(Locale.US, "%.1f", entity.sizeBytes / 1048576.0)} MB",
            sizeBytes = entity.sizeBytes,
            filePath = entity.localFilePath ?: "",
            createdAtMillis = entity.createdAtMillis,
            sourceUrl = entity.sourceUrl,
            isBatchItem = entity.batchId != null,
            platform = entity.platform,
            durationSeconds = entity.durationSeconds,
            subtitlePath = entity.subtitlePath,
            thumbnailPath = entity.thumbnailPath,
            isFileAvailable = isAvailable
        )
    }

    private fun entityToBatchSummary(entity: BulkBatchEntity): BulkBatchSummary {
        val resolvedQuality = BulkQualityOption.entries.firstOrNull {
            it.tag.equals(entity.quality, ignoreCase = true) ||
                it.label.equals(entity.quality, ignoreCase = true)
        } ?: BulkQualityOption.BEST
        return BulkBatchSummary(
            id = entity.id,
            folderName = entity.folderName,
            quality = resolvedQuality,
            totalLinks = entity.totalLinks,
            downloadedCount = entity.downloadedCount,
            skippedDuplicateCount = entity.skippedDuplicateCount,
            failedCount = entity.failedCount,
            createdAtMillis = entity.createdAtMillis
        )
    }
}
