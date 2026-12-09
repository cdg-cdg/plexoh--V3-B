package com.cdgapp.plexoh.domain.model

enum class MediaCategory {
    VIDEO,
    AUDIO,
    BATCH
}

data class SponsorSegment(
    val startMillis: Long,
    val endMillis: Long
)

enum class AudioQualityFormat(val label: String, val extension: String, val bitrateHint: String) {
    FLAC("FLAC", "flac", "Lossless"),
    WAV("WAV", "wav", "PCM 16-bit"),
    MP3("MP3", "mp3", "320 kbps"),
    M4A("M4A", "m4a", "256 kbps"),
    AAC("AAC", "aac", "256 kbps")
}

enum class VideoQualityOption(val label: String, val height: Int, val container: String) {
    P1080("1080p", 1080, "mp4"),
    P840("840p", 840, "mp4"),
    P720("720p", 720, "mp4")
}

data class MediaFormatOption(
    val id: String,
    val label: String,
    val extension: String,
    val category: MediaCategory,
    val resolution: String?,
    val estimatedSizeBytes: Long,
    val estimatedSizeLabel: String,
    val requiresMuxing: Boolean = false
)

data class MediaMetadata(
    val sourceUrl: String,
    val title: String,
    val authorOrSite: String,
    val durationSeconds: Long,
    val thumbnailUrl: String? = null,
    val audioOptions: List<MediaFormatOption> = emptyList(),
    val videoOptions: List<MediaFormatOption> = emptyList()
)

data class MediaSearchPage(
    val items: List<MediaMetadata>,
    val nextPageToken: String?
)

enum class YouTubeEnginePreference(val label: String) {
    NEWPIPE("NewPipeExtractor (Recomendado)"),
    YTDLP("yt-dlp"),
    AUTO("Automático"),
    YOUTUBE_DL_PHANTOM("YouTube-DL Phantom")
}

data class MediaDownloadRequest(
    val id: String,
    val sourceUrl: String,
    val title: String,
    val selectedFormat: MediaFormatOption,
    val isBatchItem: Boolean = false,
    val outputDirectory: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val secondarySourceUrl: String? = null,
    val engineOverride: YouTubeEnginePreference? = null,
    val downloadSubtitles: Boolean = false,
    val subtitleLanguage: String = "es,en",
    val embedMetadata: Boolean = true,
    val turboThreads: Int = 6,
    val thumbnailUrl: String? = null,
    val authorOrSite: String? = null
)

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PROCESSING,
    COMPLETED,
    FAILED,
    PAUSED
}

data class DownloadProgress(
    val downloadId: String,
    val title: String,
    val sourceUrl: String,
    val category: MediaCategory,
    val resolutionOrCodec: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val progress: Float,
    val status: DownloadStatus,
    val speedLabel: String? = null,
    val errorMessage: String? = null,
    val outputFilePath: String? = null,
    val enginePreference: String? = null,
    val platform: String = "WEB"
)

data class LibraryItem(
    val id: String,
    val title: String,
    val category: MediaCategory,
    val resolutionOrCodec: String,
    val sizeLabel: String,
    val sizeBytes: Long,
    val filePath: String,
    val createdAtMillis: Long,
    val sourceUrl: String,
    val isBatchItem: Boolean = false,
    val platform: String = "WEB",
    val durationSeconds: Long = 0L,
    val subtitlePath: String? = null,
    val thumbnailPath: String? = null,
    val isFileAvailable: Boolean = true
)

data class StorageSyncResult(
    val verifiedCount: Int,
    val missingItemsCount: Int,
    val prunedCount: Int,
    val isLowSpaceWarning: Boolean = false,
    val freeSpaceBytes: Long = -1L
)

enum class BulkQualityOption(val label: String, val tag: String, val height: Int?) {
    BEST("Mejor disponible", "BEST", null),
    P1080("Full HD (1080p)", "1080p", 1080),
    P720("Alta calidad (720p)", "720p", 720)
}

data class BulkBatchSummary(
    val id: String,
    val folderName: String,
    val quality: BulkQualityOption,
    val totalLinks: Int,
    val downloadedCount: Int,
    val skippedDuplicateCount: Int,
    val failedCount: Int,
    val createdAtMillis: Long
)

data class BulkEnqueueResult(
    val batchId: String,
    val newQueuedCount: Int,
    val skippedDuplicateCount: Int
)

data class EngineStatus(
    val name: String,
    val version: String,
    val lastUpdatedLabel: String,
    val isUpdating: Boolean = false,
    val lastResultMessage: String? = null
)

data class MediaProcessOutput(
    val exitCode: Int,
    val outputPath: String,
    val logs: String
)
