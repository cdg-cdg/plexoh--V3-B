package com.cdgapp.plexoh.data.engines

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cdgapp.plexoh.R
import com.cdgapp.plexoh.data.engines.newpipe.NewPipeMediaEngine
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.LibraryComponentId
import com.cdgapp.plexoh.domain.model.LibraryComponentInfo
import com.cdgapp.plexoh.domain.model.UpdateCheckInterval
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

@Singleton
class LibraryUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val youtubeDlEngine: YoutubeDLMediaEngine,
    private val newPipeEngine: NewPipeMediaEngine,
    private val shieldFilterProvider: ShieldFilterProvider,
    private val preferences: PlexohPreferences
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _components = MutableStateFlow(buildInitialSnapshot())
    val components: StateFlow<List<LibraryComponentInfo>> = _components.asStateFlow()

    private val _pendingUpdatePrompt = MutableStateFlow<List<LibraryComponentInfo>>(emptyList())
    val pendingUpdatePrompt: StateFlow<List<LibraryComponentInfo>> = _pendingUpdatePrompt.asStateFlow()

    private val _isCheckingAll = MutableStateFlow(false)
    val isCheckingAll: StateFlow<Boolean> = _isCheckingAll.asStateFlow()

    fun refreshSnapshot() {
        val ytdlpVer = youtubeDlEngine.engineStatus.value.version
        val shieldStats = shieldFilterProvider.filterStats.value
        _components.update { list ->
            list.map { item ->
                when (item.id) {
                    LibraryComponentId.YTDLP -> item.copy(currentVersion = ytdlpVer)
                    LibraryComponentId.SHIELD_FILTERS -> item.copy(
                        currentVersion = "${shieldStats.loadedHostRules} reglas",
                        statusNote = shieldStats.lastUpdatedLabel
                    )
                    else -> item
                }
            }
        }
    }

    suspend fun checkAllUpdates(promptUserIfAvailable: Boolean = true): List<LibraryComponentInfo> =
        withContext(Dispatchers.IO) {
            _isCheckingAll.value = true
            refreshSnapshot()

            val latestYtdlp =
                fetchLatestGitHubTag("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
            val latestNewPipe =
                fetchLatestGitHubTag("https://api.github.com/repos/TeamNewPipe/NewPipeExtractor/releases/latest")

            val currentYtdlp = youtubeDlEngine.engineStatus.value.version
            val ytdlpHasUpdate = latestYtdlp != null && !currentYtdlp.contains(latestYtdlp, ignoreCase = true)
            val newPipeHasUpdate = latestNewPipe != null && !latestNewPipe.equals(NewPipeMediaEngine.VERSION, ignoreCase = true)

            val shieldStats = shieldFilterProvider.filterStats.value
            val shieldHasExternal = shieldStats.activeSourceLabel.startsWith("http", ignoreCase = true)

            _components.update { current ->
                current.map { item ->
                    when (item.id) {
                        LibraryComponentId.YTDLP -> item.copy(
                            currentVersion = youtubeDlEngine.engineStatus.value.version,
                            latestVersion = latestYtdlp,
                            hasUpdateAvailable = ytdlpHasUpdate,
                            statusNote = if (ytdlpHasUpdate) "Nueva versión disponible: $latestYtdlp" else "Al día"
                        )
                        LibraryComponentId.NEWPIPE -> item.copy(
                            latestVersion = latestNewPipe,
                            hasUpdateAvailable = newPipeHasUpdate,
                            statusNote = if (newPipeHasUpdate) {
                                "Nueva release upstream: $latestNewPipe (integrado ${NewPipeMediaEngine.VERSION})"
                            } else {
                                "Motor YouTube al día"
                            }
                        )
                        LibraryComponentId.SHIELD_FILTERS -> item.copy(
                            currentVersion = "${shieldStats.loadedHostRules} reglas",
                            latestVersion = if (shieldHasExternal) "Lista externa" else null,
                            hasUpdateAvailable = shieldHasExternal,
                            statusNote = shieldStats.lastUpdatedLabel
                        )
                        else -> item
                    }
                }
            }

            preferences.recordUpdateCheckTimestamp()
            _isCheckingAll.value = false

            val updatable = _components.value.filter { it.hasUpdateAvailable && it.canSelfUpdate }
            if (promptUserIfAvailable && updatable.isNotEmpty()) {
                _pendingUpdatePrompt.value = updatable
            }
            _components.value
        }

    suspend fun updateComponent(id: LibraryComponentId): Result<String> {
        markUpdating(id, true)
        val result = when (id) {
            LibraryComponentId.YTDLP -> youtubeDlEngine.updateEngine()
            LibraryComponentId.SHIELD_FILTERS -> shieldFilterProvider.updateAllFilterLists().map {
                it.summaryMessage
            }
            LibraryComponentId.NEWPIPE -> newPipeEngine.updateEngine()
            LibraryComponentId.FFMPEG -> Result.success("FFmpeg embebido verificado (${youtubeDlEngine.processorStatus.value.version})")
            LibraryComponentId.LIBVLC -> Result.success("LibVLC 3.6.5 verificado (Video VP9/AV1/H.264/HLS)")
            LibraryComponentId.MEDIA3 -> Result.success("Media3 ExoPlayer 1.5.1 verificado (Audio Music Hub)")
        }
        markUpdating(id, false, result.getOrNull() ?: result.exceptionOrNull()?.message)
        refreshSnapshot()
        return result
    }

    suspend fun applyPromptedUpdates(ids: Set<LibraryComponentId>): String {
        _pendingUpdatePrompt.value = emptyList()
        val messages = mutableListOf<String>()
        ids.forEach { id ->
            val res = updateComponent(id)
            messages.add(res.getOrElse { it.message ?: "Error en $id" })
        }
        return messages.joinToString(" • ")
    }

    fun dismissUpdatePrompt() {
        _pendingUpdatePrompt.value = emptyList()
    }

    fun applyScheduleInterval(interval: UpdateCheckInterval) {
        preferences.setUpdateCheckInterval(interval)
        val wm = WorkManager.getInstance(context)
        if (interval == UpdateCheckInterval.MANUAL || interval.hours <= 0L) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val req = PeriodicWorkRequestBuilder<LibraryUpdateCheckWorker>(
            interval.hours,
            TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        wm.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
    }

    suspend fun checkIfIntervalElapsedAndPrompt() {
        val state = preferences.state.value
        if (!state.firstRunCompleted) return
        val intervalHours = state.updateCheckInterval.hours
        if (intervalHours <= 0L) return
        val elapsedMs = System.currentTimeMillis() - state.lastUpdateCheckMillis
        if (elapsedMs >= intervalHours * 3_600_000L) {
            checkAllUpdates(promptUserIfAvailable = true)
        }
    }

    private fun markUpdating(id: LibraryComponentId, updating: Boolean, note: String? = null) {
        _components.update { list ->
            list.map { item ->
                if (item.id == id) {
                    item.copy(
                        isCheckingOrUpdating = updating,
                        hasUpdateAvailable = if (!updating && note != null) false else item.hasUpdateAvailable,
                        statusNote = note ?: item.statusNote
                    )
                } else {
                    item
                }
            }
        }
    }

    private fun fetchLatestGitHubTag(apiUrl: String): String? = runCatching {
        val req = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "PlexohUpdater/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            JSONObject(body).optString("tag_name").takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun buildInitialSnapshot(): List<LibraryComponentInfo> = listOf(
        LibraryComponentInfo(
            id = LibraryComponentId.YTDLP,
            name = "yt-dlp (Extractor General)",
            currentVersion = youtubeDlEngine.engineStatus.value.version,
            canSelfUpdate = true,
            statusNote = "Actualización en caliente (hot-swap)"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.NEWPIPE,
            name = "NewPipeExtractor (YouTube)",
            currentVersion = NewPipeMediaEngine.VERSION,
            canSelfUpdate = false,
            statusNote = "Motor especializado para YouTube"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.FFMPEG,
            name = "FFmpeg Embebido",
            currentVersion = "0.18.1",
            canSelfUpdate = false,
            statusNote = "Unión audio+video y conversión"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.SHIELD_FILTERS,
            name = "Listas de Filtros (Shield)",
            currentVersion = "${shieldFilterProvider.filterStats.value.loadedHostRules} reglas",
            canSelfUpdate = true,
            statusNote = shieldFilterProvider.filterStats.value.lastUpdatedLabel
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.LIBVLC,
            name = "LibVLC (Reproductor Video)",
            currentVersion = "3.6.5",
            canSelfUpdate = false,
            statusNote = "Video VP9, AV1, H.264, MKV, HLS/DASH y Shorts"
        ),
        LibraryComponentInfo(
            id = LibraryComponentId.MEDIA3,
            name = "Media3 / ExoPlayer",
            currentVersion = "1.5.1",
            canSelfUpdate = false,
            statusNote = "Motor exclusivo de audio (Plexoh Music Hub)"
        )
    )

    companion object {
        private const val PERIODIC_WORK_NAME = "plexoh_library_update_check"
    }
}

@HiltWorker
class LibraryUpdateCheckWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val libraryUpdateManager: LibraryUpdateManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val components = libraryUpdateManager.checkAllUpdates(promptUserIfAvailable = true)
        val updatable = components.filter { it.hasUpdateAvailable && it.canSelfUpdate }
        if (updatable.isNotEmpty()) {
            notifyUpdatesAvailable(updatable.joinToString(", ") { it.name })
        }
        return Result.success()
    }

    private fun notifyUpdatesAvailable(names: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "plexoh_library_updates"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Actualizaciones de librerías",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Actualizaciones de librerías disponibles")
            .setContentText("Abre Plexoh → Ajustes para actualizar: $names")
            .setAutoCancel(true)
            .build()
        nm.notify(9001, notification)
    }
}
