package com.cdgapp.plexoh.domain.model

data class ShieldConfig(
    val blockAds: Boolean = true,
    val blockPopups: Boolean = true,
    val blockBackgroundTabs: Boolean = true,
    val blockClickRedirects: Boolean = true
) {
    val isAnyShieldActive: Boolean
        get() = blockAds || blockPopups || blockBackgroundTabs || blockClickRedirects
}

data class FilterStats(
    val loadedHostRules: Int = 0,
    val loadedRedirectPatterns: Int = 0,
    val activeSourceLabel: String = "Sin listas externas cargadas",
    val lastUpdatedLabel: String = "Pendiente",
    val isUpdating: Boolean = false
)

data class FilterUpdateResult(
    val rulesLoaded: Int,
    val redirectPatternsLoaded: Int,
    val source: String,
    val summaryMessage: String
)

enum class BlockReason {
    ALLOWED,
    AD_HOST,
    TRACKER,
    POPUP,
    BACKGROUND_TAB,
    CLICK_REDIRECT
}

data class ShieldEvaluation(
    val shouldBlock: Boolean,
    val reason: BlockReason = BlockReason.ALLOWED,
    val matchedRule: String? = null
)

enum class StreamProtocol(val extension: String, val displayBadge: String) {
    HLS("m3u8", "HLS .m3u8"),
    DASH("mpd", "DASH .mpd"),
    MP4("mp4", "MP4"),
    WEBM("webm", "WebM"),
    MKV("mkv", "MKV"),
    MP3("mp3", "MP3"),
    M4A("m4a", "M4A"),
    AAC("aac", "AAC")
}

data class DetectedStream(
    val id: String,
    val url: String,
    val title: String,
    val protocol: StreamProtocol,
    val mimeType: String?,
    val resolutionHint: String? = null,
    val availableHeights: List<Int> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val isAudioOnly: Boolean = false,
    val audioOptions: List<MediaFormatOption>,
    val videoOptions: List<MediaFormatOption>,
    val preferredDownloadUrl: String? = null,
    val pairedAudioUrl: String? = null,
    val isMetaSocial: Boolean = false,
    val isYouTubeShort: Boolean = false,
    val isPageSource: Boolean = false,
    val authorOrSite: String? = null,
    val durationSeconds: Long? = null,
    val estimatedBytes: Long? = null,
    val detectedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Representa un grupo de flujos detectados que pertenecen al mismo video/audio base.
 * Permite que la UI colapse múltiples resoluciones en una sola tarjeta.
 */
data class SnifferResourceGroup(
    val id: String,
    val mainTitle: String,
    val bestResolution: String,
    val protocol: StreamProtocol,
    val variants: List<DetectedStream>,
    val primaryUrl: String,
    val detectedAtMillis: Long = System.currentTimeMillis()
) {
    val isMultiQuality: Boolean get() = variants.size > 1
    val isYouTubeShort: Boolean get() = variants.any { it.isYouTubeShort }
}

sealed interface ScreencastState {
    data object Disabled : ScreencastState
    data object Idle : ScreencastState
    data object Discovering : ScreencastState
    data class Connected(val deviceName: String) : ScreencastState
    data class Error(val message: String) : ScreencastState
}
