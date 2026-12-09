package com.cdgapp.plexoh.domain.model

data class FavoriteSite(
    val id: String,
    val title: String,
    val url: String,
    val showOnHome: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class WatchLaterItem(
    val id: String,
    val title: String,
    val streamUrl: String,
    val pageUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val protocol: String = "MP4",
    val resolution: String? = null,
    val playlistName: String = "Ver Después",
    val addedAtMillis: Long = System.currentTimeMillis(),
    val platform: String = "WEB",
    val durationSeconds: Long = 0L
)

enum class SnifferMediaTypeFilter(val label: String) {
    ALL("Todos"),
    VIDEO_ONLY("Solo Video"),
    AUDIO_ONLY("Solo Audio")
}

enum class SnifferQualityFilter(val label: String, val minHeight: Int?) {
    ALL("Todas", null),
    P480("480p+", 480),
    P720("720p+", 720),
    P1080("1080p+", 1080)
}

data class SnifferFilterConfig(
    val mediaType: SnifferMediaTypeFilter = SnifferMediaTypeFilter.ALL,
    val minQuality: SnifferQualityFilter = SnifferQualityFilter.ALL
)

enum class UserAgentMode(val label: String) {
    MOBILE("Móvil"),
    DESKTOP("Escritorio")
}

enum class ThemeAccentOption(val label: String, val colorHex: Long) {
    CYAN("Cian Eléctrico", 0xFF00E5FF),
    EMERALD("Esmeralda", 0xFF00E676),
    AMBER("Ámbar", 0xFFFFB300),
    VIOLET("Violeta", 0xFFBB86FC),
    ROSE("Rosa Midnight", 0xFFFF4081),
    LIME("Lima Matrix", 0xFFAEEA00),
    SUNSET("Atardecer Ámbar", 0xFFFFAB40),
    SLATE("Pizarra Profunda", 0xFF90A4AE),
    ELECTRIC_VIOLET("Violeta Eléctrico", 0xFFD500F9)
}

enum class BulkBatchMediaType(val label: String) {
    VIDEO("Video"),
    AUDIO("Audio")
}

enum class UpdateCheckInterval(val label: String, val hours: Long) {
    MANUAL("Solo manual", 0L),
    HOURS_24("Cada 24 horas", 24L),
    DAYS_7("Cada 7 días", 24L * 7L),
    DAYS_15("Cada 15 días", 24L * 15L)
}

enum class BiometricLockMode(val label: String) {
    OFF("Desactivado"),
    LIBRARY_ONLY("Solo Biblioteca"),
    FULL_APP("Toda la app")
}

enum class LibrarySortOrder(val label: String) {
    RECENT("Más recientes"),
    SIZE_DESC("Mayor tamaño"),
    DURATION_DESC("Mayor duración")
}

enum class PlatformFilter(val label: String, val key: String?) {
    ALL("Todas", null),
    INSTAGRAM("Instagram", "INSTAGRAM"),
    FACEBOOK("Facebook", "FACEBOOK"),
    YOUTUBE("YouTube", "YOUTUBE"),
    TIKTOK("TikTok", "TIKTOK"),
    WEB("Web", "WEB")
}

data class CapturedLinkItem(
    val id: String,
    val rawUrl: String,
    val normalizedUrl: String,
    val platform: String,
    val titleHint: String? = null,
    val source: String = "CLIPBOARD",
    val status: String = "PENDING",
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val isDuplicateInLibrary: Boolean = false,
    val thumbnailUrl: String? = null,
    val author: String? = null,
    val durationSeconds: Long = 0L,
    val maxQualityLabel: String? = null,
    val availableQualities: List<MediaFormatOption> = emptyList(),
    val analysisStatus: String = "PENDING",
    val analysisError: String? = null
)

enum class LibraryComponentId {
    YTDLP,
    FFMPEG,
    NEWPIPE,
    SHIELD_FILTERS,
    LIBVLC,
    MEDIA3
}

data class LibraryComponentInfo(
    val id: LibraryComponentId,
    val name: String,
    val currentVersion: String,
    val latestVersion: String? = null,
    val hasUpdateAvailable: Boolean = false,
    val canSelfUpdate: Boolean = false,
    val statusNote: String = "",
    val isCheckingOrUpdating: Boolean = false
)

enum class VideoPlayerEngine(val label: String) {
    AUTO("Automático (Inteligente)"),
    MEDIA3("Media3 (Eficiencia)"),
    LIBVLC("LibVLC (Compatibilidad)")
}

enum class CastProtocolPreference(val label: String) {
    ASK_ALWAYS("Preguntar siempre"),
    CHROMECAST("Chromecast / Google Cast"),
    DLNA("Smart TV (DLNA / UPnP)")
}
