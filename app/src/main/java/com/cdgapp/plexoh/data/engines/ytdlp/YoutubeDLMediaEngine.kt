package com.cdgapp.plexoh.data.engines.ytdlp

import android.content.Context
import android.os.Build
import android.os.Environment
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.MediaProcessorEngine
import com.cdgapp.plexoh.domain.model.*
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Motor Plexoh-V2 de Alto Rendimiento.
 * Integración de Turbo (aria2c 32), Fix Exynos, Sincronización de Rutas y FFmpeg Pro.
 */
@Singleton
class YoutubeDLMediaEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieManager: PlexohCookieManager,
    private val preferences: PlexohPreferences
) : MediaExtractorEngine, MediaProcessorEngine {

    private val initMutex = Mutex()
    private var initialized = false
    private val downloadProcesses = ConcurrentHashMap<String, Process>()
    private val activeExecutionIds = ConcurrentHashMap<String, String>()
    private val cancelledExecutions = ConcurrentHashMap.newKeySet<String>()

    private val _engineStatus = MutableStateFlow(EngineStatus("yt-dlp + FFmpeg", "Embebido", "Listo"))
    override val engineStatus: StateFlow<EngineStatus> = _engineStatus.asStateFlow()

    private val _processorStatus = MutableStateFlow(EngineStatus("FFmpeg Embebido", "v0.18.1", "Listo"))
    override val processorStatus: StateFlow<EngineStatus> = _processorStatus.asStateFlow()

    private suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context)
                FFmpeg.getInstance().init(context)
                initialized = true
                val now = System.currentTimeMillis()
                if (now - preferences.state.value.lastUpdateCheckMillis >= UPDATE_CHECK_INTERVAL_MILLIS) {
                    preferences.recordUpdateCheckTimestamp(now)
                    runCatching { YoutubeDL.getInstance().updateYoutubeDL(context) }
                        .onFailure { DiagnosticLogger.record("yt-dlp", "No se pudo actualizar al inicializar", it) }
                }
                val ver = YoutubeDL.getInstance().versionName(context) ?: "v2024.x"
                _engineStatus.update { it.copy(version = ver, lastUpdatedLabel = "Inicializado") }
            }
        }
    }

    override suspend fun updateEngine(): Result<String> = withContext(Dispatchers.IO) {
        _engineStatus.update { it.copy(isUpdating = true) }
        runCatching {
            ensureInitialized()
            try {
                YoutubeDL.getInstance().updateYoutubeDL(context)
            } finally {
                preferences.recordUpdateCheckTimestamp()
            }
            val newVer = YoutubeDL.getInstance().versionName(context) ?: "STABLE"
            _engineStatus.update { it.copy(version = newVer, isUpdating = false) }
            "Actualizado a $newVer"
        }.onFailure { err ->
            _engineStatus.update { it.copy(isUpdating = false, lastResultMessage = err.message) }
        }
    }

    override suspend fun extractMetadata(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val trimmed = SocialUrlNormalizer.normalize(url)
        if (!trimmed.startsWith("ytsearch", ignoreCase = true) &&
            !trimmed.startsWith("ytmsearch", ignoreCase = true)
        ) {
            SocialUrlNormalizer.getNonDownloadableReason(trimmed)?.let { reason ->
                return@withContext Result.failure(IllegalArgumentException(reason))
            }
        }
        try {
            ensureInitialized()
            val cookieFile = cookieManager.createTemporaryYtDlpCookiesFile(trimmed)
            val isYouTube = YtDlpDownloadPolicy.isYouTubeUrl(trimmed)
            val isInstagram = YtDlpDownloadPolicy.isInstagramUrl(trimmed)
            try {
                try {
                    Result.success(executeMetadataRequest(trimmed, cookieFile))
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    var latestError: Exception = e
                    var recovered: MediaMetadata? = null

                    if (YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)) {
                        DiagnosticLogger.record("yt-dlp", "Timeout en extracción; reintentando...", latestError)
                        delay(1_200L)
                        currentCoroutineContext().ensureActive()
                        try {
                            recovered = executeMetadataRequest(trimmed, cookieFile)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (retryError: Exception) {
                            retryError.addSuppressed(latestError)
                            latestError = retryError
                        }
                    }

                    if (recovered == null && cookieFile != null && (
                            (isYouTube && YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)) ||
                                (isInstagram && (
                                    YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(latestError.message) ||
                                        YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)
                                    ))
                            )
                    ) {
                        DiagnosticLogger.record("yt-dlp", "Reintentando metadatos sin cookies", latestError)
                        try {
                            recovered = executeMetadataRequest(trimmed, cookieFile = null)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (noCookieError: Exception) {
                            noCookieError.addSuppressed(latestError)
                            latestError = noCookieError
                        }
                    }

                    Result.success(
                        recovered ?: throw wrapActionableErrorIfNeeded(
                            trimmed,
                            hadCookies = cookieFile != null,
                            error = latestError
                        )
                    )
                }
            } finally {
                cookieFile?.delete()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            DiagnosticLogger.record("yt-dlp", "Error extracción", e)
            Result.failure(e)
        }
    }

    private fun executeMetadataRequest(url: String, cookieFile: File?): MediaMetadata {
        val req = YoutubeDLRequest(url).apply {
            addOption("--quiet")
            addOption("--no-warnings")
            addOption("--no-playlist")
            addOption("--skip-download")
            addOption("--dump-single-json")
            cookieFile?.let { addOption("--cookies", it.absolutePath) }
            applyPlatformOptions(this, url, emptyMap())
        }
        val response = YoutubeDL.getInstance().execute(req)
        return mapPrintedInfoToMetadata(url, response.out)
    }

    override suspend fun search(query: String, filterAudioOnly: Boolean): Result<List<MediaMetadata>> = withContext(Dispatchers.IO) {
        // Reemplazar ytmsearch10 (no soportado en algunas versiones) por ytsearch10
        val prefix = "ytsearch10:"
        extractMetadata("$prefix$query").map { listOf(it) }.recover { emptyList() }
    }

    override fun downloadMedia(request: MediaDownloadRequest): Flow<DownloadProgress> = callbackFlow {
        val job = launch(Dispatchers.IO) {
            var temporaryCookieFile: File? = null
            var tempDir: File? = null
            try {
                val cleanUrl = SocialUrlNormalizer.normalize(request.sourceUrl)
                SocialUrlNormalizer.getNonDownloadableReason(cleanUrl)?.let { reason ->
                    throw IllegalArgumentException(reason)
                }
                ensureInitialized()
                val downloadStartedAtMillis = System.currentTimeMillis()
                val outputDir = resolveOutputDirectory(request.outputDirectory)
                val downloadTempDir = File(context.cacheDir, "turbo_temp_${request.id}_${UUID.randomUUID().toString().take(8)}").apply {
                    if (!isDirectory && !mkdirs()) {
                        error("No se pudo crear el directorio temporal de descarga: $absolutePath")
                    }
                }
                tempDir = downloadTempDir
                temporaryCookieFile = cookieManager.createTemporaryYtDlpCookiesFile(cleanUrl)

                val hasAria2c = File(context.applicationInfo.nativeLibraryDir, "libaria2c.so").isFile
                val secondaryAudioUrl = request.secondarySourceUrl?.takeIf { it.isNotBlank() }

                val buildReq = { useAria: Boolean, useCookies: Boolean, targetUrl: String, isAudioOverride: Boolean?, outputTemplate: String?, hlsSafeMode: Boolean ->
                    YoutubeDLRequest(targetUrl).apply {
                        addOption("--newline")
                        addOption("--no-warnings")
                        addOption("--no-mtime")
                        addOption("--no-playlist")
                        addOption("--print", "after_move:filepath")

                        val safeTitle = YtDlpDownloadPolicy.sanitizeTitle(request.title)
                        if (outputTemplate != null) {
                            addOption("-o", outputTemplate)
                            addOption("--paths", "temp:${downloadTempDir.absolutePath}")
                        } else {
                            addOption("--paths", "home:${outputDir.absolutePath}")
                            addOption("--paths", "temp:${downloadTempDir.absolutePath}")
                            addOption("-o", "$safeTitle [%(id).16s].%(ext)s")
                        }

                        if (hlsSafeMode) {
                            addOption("--concurrent-fragments", "1")
                            addOption("--hls-use-mpegts")
                            addOption("--no-part")
                        } else {
                            val threads = request.turboThreads.coerceIn(4, 32)
                            addOption("--concurrent-fragments", threads.toString())
                            addOption("--http-chunk-size", "10M")
                            if (useAria && hasAria2c) {
                                addOption("--external-downloader", "aria2c")
                                addOption("--external-downloader-args", YtDlpDownloadPolicy.aria2Arguments())
                            }
                        }

                        if (useCookies) {
                            temporaryCookieFile?.let { addOption("--cookies", it.absolutePath) }
                        }
                        applyPlatformOptions(this, targetUrl, request.headers)

                        val isAudio = isAudioOverride ?: (request.selectedFormat.category == MediaCategory.AUDIO)
                        if (isAudio) {
                            addOption("-f", YtDlpDownloadPolicy.audioFormatSelector())
                            if (isAudioOverride == null) {
                                addOption("-x")
                                val audioFormat = YtDlpDownloadPolicy.normalizeAudioExtension(request.selectedFormat.extension)
                                addOption("--audio-format", audioFormat)
                                addOption("--audio-quality", "0")
                                if (request.embedMetadata) {
                                    addOption("--embed-metadata")
                                    if (!request.thumbnailUrl.isNullOrBlank()) {
                                        addOption("--embed-thumbnail")
                                    }
                                }
                            }
                        } else {
                            val requestedResolution = request.selectedFormat.resolution
                            val preferAvc = preferences.state.value.preferAvcCompatibility
                            addOption("-f", YtDlpDownloadPolicy.videoFormatSelector(requestedResolution))
                            addOption("-S", YtDlpDownloadPolicy.videoFormatSort(requestedResolution, preferAvc))
                            addOption("--merge-output-format", "mp4")
                        }
                    }
                }

                suspend fun runDownload(useCookies: Boolean, hlsSafeMode: Boolean = false): String =
                    if (hasAria2c && !hlsSafeMode) {
                        try {
                            executeDownloadRequest(
                                buildReq(true, useCookies, cleanUrl, null, null, false),
                                request.id,
                                downloadTempDir,
                                request.selectedFormat.estimatedSizeBytes
                            ) { parsed, line ->
                                emitProgress(request, parsed, line, isAria = true)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (ariaError: Exception) {
                            currentCoroutineContext().ensureActive()
                            DiagnosticLogger.record("yt-dlp", "aria2 falló; se reintenta sin aria2", ariaError)
                            try {
                                executeDownloadRequest(
                                    buildReq(false, useCookies, cleanUrl, null, null, false),
                                    request.id,
                                    downloadTempDir,
                                    request.selectedFormat.estimatedSizeBytes
                                ) { parsed, line ->
                                    emitProgress(request, parsed, line, isAria = false)
                                }
                            } catch (fallbackError: Exception) {
                                fallbackError.addSuppressed(ariaError)
                                throw fallbackError
                            }
                        }
                    } else {
                        executeDownloadRequest(
                            buildReq(false, useCookies, cleanUrl, null, null, hlsSafeMode),
                            request.id,
                            downloadTempDir,
                            request.selectedFormat.estimatedSizeBytes
                        ) { parsed, line ->
                            emitProgress(request, parsed, line, isAria = false)
                        }
                    }

                val finalFile = if (secondaryAudioUrl != null && request.selectedFormat.category == MediaCategory.VIDEO) {
                    val safeTitle = YtDlpDownloadPolicy.sanitizeTitle(request.title)
                    val videoTempTemplate = File(downloadTempDir, "paired_video.%(ext)s").absolutePath
                    val audioTempTemplate = File(downloadTempDir, "paired_audio.%(ext)s").absolutePath
                    val videoOutput = executeDownloadRequest(
                        buildReq(false, true, cleanUrl, false, videoTempTemplate, false),
                        request.id,
                        downloadTempDir,
                        request.selectedFormat.estimatedSizeBytes
                    ) { parsed, line -> emitProgress(request, parsed, line, isAria = false) }
                    val audioOutput = executeDownloadRequest(
                        buildReq(false, true, secondaryAudioUrl, true, audioTempTemplate, false),
                        request.id,
                        downloadTempDir,
                        0L
                    ) { _, _ -> }
                    val videoFile = findOutputFile(videoOutput, downloadTempDir)
                        ?: error("No se descargó la pista de video para ${request.title}")
                    val audioFile = findOutputFile(audioOutput, downloadTempDir)
                        ?: error("No se descargó la pista de audio para ${request.title}")
                    val mergedTarget = File(outputDir, "$safeTitle [${request.id.take(8)}].mp4")
                    mergeAudioVideo(
                        v = videoFile.absolutePath,
                        a = audioFile.absolutePath,
                        o = mergedTarget.absolutePath,
                        p = {}
                    ).getOrThrow()
                    mergedTarget.takeIf { it.isFile && it.length() > 0L }
                } else {
                    val hasCookies = temporaryCookieFile != null
                    val output = try {
                        runDownload(hasCookies)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (primaryError: Exception) {
                        currentCoroutineContext().ensureActive()
                        var latestError: Exception = primaryError
                        var recoveredOutput: String? = null

                        if (YtDlpDownloadPolicy.isHlsRenameOrFragmentError(latestError.message)) {
                            DiagnosticLogger.record("yt-dlp", "Fallo en fragmento HLS; reintentando en modo seguro", latestError)
                            try {
                                recoveredOutput = runDownload(hasCookies, hlsSafeMode = true)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (hlsError: Exception) {
                                hlsError.addSuppressed(latestError)
                                latestError = hlsError
                            }
                        }

                        if (recoveredOutput == null && YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)) {
                            DiagnosticLogger.record("yt-dlp", "Timeout en descarga; reintentando...", latestError)
                            delay(1_500L)
                            currentCoroutineContext().ensureActive()
                            try {
                                recoveredOutput = runDownload(hasCookies)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (retryError: Exception) {
                                retryError.addSuppressed(latestError)
                                latestError = retryError
                            }
                        }

                        if (recoveredOutput == null && hasCookies && (
                                (YtDlpDownloadPolicy.isYouTubeUrl(cleanUrl) &&
                                    YtDlpDownloadPolicy.isFormatOrClientRetryableError(latestError.message)) ||
                                    (YtDlpDownloadPolicy.isInstagramUrl(cleanUrl) && (
                                        YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(latestError.message) ||
                                            YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(latestError.message)
                                        ))
                                )
                        ) {
                            DiagnosticLogger.record("yt-dlp", "Reintentando descarga sin cookies", latestError)
                            try {
                                recoveredOutput = runDownload(false)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (noCookieError: Exception) {
                                noCookieError.addSuppressed(latestError)
                                latestError = noCookieError
                            }
                        }

                        recoveredOutput ?: throw wrapActionableErrorIfNeeded(cleanUrl, hasCookies, latestError)
                    }
                    findOutputFile(output, outputDir, downloadStartedAtMillis)
                }
                    ?: error("No se encontró video descargable en este enlace (puede ser solo imagen, carrusel de fotos o un enlace privado).")

                trySend(DownloadProgress(
                    request.id, finalFile.nameWithoutExtension, request.sourceUrl,
                    request.selectedFormat.category, request.selectedFormat.resolution ?: "MP4",
                    finalFile.length(), finalFile.length(), 1f, DownloadStatus.COMPLETED,
                    outputFilePath = finalFile.absolutePath
                ))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                currentCoroutineContext().ensureActive()
                val cleanMessage = sanitizeYtDlpErrorMessage(e.message).ifBlank { e.javaClass.simpleName }
                DiagnosticLogger.record("yt-dlp", "Error de descarga ${request.id}: $cleanMessage", e)
                trySend(DownloadProgress(
                    request.id, request.title, request.sourceUrl, request.selectedFormat.category,
                    "Error", 0, 0, 0f, DownloadStatus.FAILED,
                    errorMessage = cleanMessage
                ))
            } finally {
                temporaryCookieFile?.delete()
                tempDir?.deleteRecursively()
                close()
            }
        }
        awaitClose { destroyDownloadProcess(request.id) }
    }.flowOn(Dispatchers.IO)

    private fun executeDownloadRequest(
        request: YoutubeDLRequest,
        processId: String,
        downloadDirectory: File,
        estimatedSizeBytes: Long,
        onLine: (ParsedDownloadProgress, String) -> Unit
    ): String {
        val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
        val baseDir = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val packagesDir = File(baseDir, "packages")
        val pythonDir = File(packagesDir, "python")
        val ffmpegDir = File(packagesDir, "ffmpeg")
        val aria2cDir = File(packagesDir, "aria2c")
        val pythonHome = File(pythonDir, "usr")
        val ytdlpBinary = File(File(baseDir, YoutubeDL.ytdlpDirName), YoutubeDL.ytdlpBin)
        val pythonBinary = File(nativeLibraryDir, "libpython.so")
        val ffmpegBinary = File(nativeLibraryDir, "libffmpeg.so")
        val quickJsBinary = File(nativeLibraryDir, "libqjs.so")
        check(pythonBinary.isFile && ytdlpBinary.isFile && ffmpegBinary.isFile && quickJsBinary.isFile) {
            "No se encontraron los binarios requeridos para ejecutar yt-dlp."
        }

        if (!request.hasOption("--cache-dir") || request.getOption("--cache-dir") == null) {
            request.addOption("--no-cache-dir")
        }
        request.addOption("--js-runtimes", "quickjs:${quickJsBinary.absolutePath}")
        request.addOption("--ffmpeg-location", ffmpegBinary.absolutePath)

        val command = buildList {
            add(pythonBinary.absolutePath)
            add(ytdlpBinary.absolutePath)
            addAll(request.buildCommand())
        }
        val processBuilder = ProcessBuilder(command)
        processBuilder.environment().apply {
            put(
                "LD_LIBRARY_PATH",
                YtDlpDownloadPolicy.buildProcessLibraryPath(nativeLibraryDir, context.noBackupFilesDir)
                    .joinToString(":")
            )
            put("SSL_CERT_FILE", File(pythonDir, "usr/etc/tls/cert.pem").absolutePath)
            put("PATH", (System.getenv("PATH") ?: "") + ":" + nativeLibraryDir)
            put("PYTHONHOME", pythonHome.absolutePath)
            put("HOME", pythonHome.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
        }

        val execId = "${processId}_${UUID.randomUUID().toString().take(8)}"
        activeExecutionIds.put(processId, execId)?.let { previousExecId ->
            destroyExecutionById(previousExecId)
        }

        val process = try {
            processBuilder.start()
        } catch (e: IOException) {
            activeExecutionIds.remove(processId, execId)
            throw IOException("No se pudo iniciar yt-dlp.", e)
        }
        downloadProcesses[execId] = process

        val stdout = BoundedOutput(MAX_CAPTURED_PROCESS_OUTPUT)
        val stderr = BoundedOutput(MAX_CAPTURED_PROCESS_OUTPUT)
        val readFailure = AtomicReference<Exception?>()
        val lastReportedBytes = AtomicLong(0L)
        val lastEventTimestamp = AtomicLong(System.currentTimeMillis())
        val parser = YtDlpProgressParser()
        val stdoutReader = Thread({
            drainProcessStream(execId, process.inputStream, stdout, readFailure) { line ->
                lastEventTimestamp.set(System.currentTimeMillis())
                val progress = parser.parse(line)
                if (progress.downloadedBytes > 0L) {
                    lastReportedBytes.accumulateAndGet(progress.downloadedBytes, ::maxOf)
                }
                if (progress.percent >= 0f || isMuxProgressLine(line)) {
                    onLine(progress, line)
                }
            }
        }, "yt-dlp-stdout-${execId.take(8)}")
        val stderrReader = Thread({
            drainProcessStream(execId, process.errorStream, stderr, readFailure)
        }, "yt-dlp-stderr-${execId.take(8)}")
        val diskProgressReader = Thread({
            var lastSampleTime = System.nanoTime()
            while (isProcessRunning(process) && execId !in cancelledExecutions) {
                try {
                    Thread.sleep(DISK_PROGRESS_INTERVAL_MILLIS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                val diskBytes = downloadDirectory.walkTopDown()
                    .filter(File::isFile)
                    .sumOf(File::length)
                val previousBytes = lastReportedBytes.get()
                val nowMillis = System.currentTimeMillis()
                if (diskBytes <= previousBytes) {
                    if (nowMillis - lastEventTimestamp.get() >= 30_000L) {
                        lastEventTimestamp.set(nowMillis)
                        val percent = if (estimatedSizeBytes > 0L && previousBytes > 0L) {
                            (previousBytes.toDouble() * 100.0 / estimatedSizeBytes).coerceIn(0.0, 99.0).toFloat()
                        } else 0f
                        onLine(
                            ParsedDownloadProgress(
                                percent = percent,
                                etaSeconds = -1L,
                                downloadedBytes = previousBytes,
                                totalBytes = estimatedSizeBytes,
                                speed = "Procesando..."
                            ),
                            "Heartbeat"
                        )
                    }
                    continue
                }

                lastEventTimestamp.set(nowMillis)
                val previousTime = lastSampleTime
                lastSampleTime = System.nanoTime()
                val elapsedSeconds = ((lastSampleTime - previousTime) / 1_000_000_000.0)
                    .coerceAtLeast(0.001)
                val bytesPerSecond = ((diskBytes - previousBytes) / elapsedSeconds).toLong()
                lastReportedBytes.accumulateAndGet(diskBytes, ::maxOf)
                val percent = if (estimatedSizeBytes > 0L) {
                    (diskBytes.toDouble() * 100.0 / estimatedSizeBytes)
                        .coerceIn(0.0, 99.0)
                        .toFloat()
                } else {
                    -1f
                }
                val etaSeconds = if (estimatedSizeBytes > diskBytes && bytesPerSecond > 0L) {
                    (estimatedSizeBytes - diskBytes) / bytesPerSecond
                } else {
                    -1L
                }
                onLine(
                    ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = etaSeconds,
                        downloadedBytes = diskBytes,
                        totalBytes = estimatedSizeBytes,
                        speed = formatTransferSpeed(bytesPerSecond)
                    ),
                    "Disk progress"
                )
            }
        }, "yt-dlp-disk-progress-${execId.take(8)}").apply {
            isDaemon = true
        }

        try {
            stdoutReader.start()
            stderrReader.start()
            diskProgressReader.start()
            val exitCode = process.waitFor()
            stdoutReader.join(2_000L)
            stderrReader.join(2_000L)
            if (execId !in cancelledExecutions) {
                readFailure.get()?.let { throw IOException("No se pudo leer la salida de yt-dlp.", it) }
            }
            if (exitCode != 0) {
                error(stderr.toString().ifBlank { "yt-dlp terminó con código $exitCode." })
            }
            return stdout.toString()
        } catch (e: InterruptedException) {
            cancelledExecutions.add(execId)
            destroyProcess(process)
            Thread.currentThread().interrupt()
            throw CancellationException("Ejecución de yt-dlp interrumpida").apply { initCause(e) }
        } finally {
            diskProgressReader.interrupt()
            if (isProcessRunning(process)) {
                cancelledExecutions.add(execId)
                destroyProcess(process)
            }
            stdoutReader.join(1_000L)
            stderrReader.join(1_000L)
            downloadProcesses.remove(execId, process)
            activeExecutionIds.remove(processId, execId)
            cancelledExecutions.remove(execId)
        }
    }

    private fun isProcessRunning(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun drainProcessStream(
        execId: String,
        stream: java.io.InputStream,
        output: BoundedOutput,
        failure: AtomicReference<Exception?>,
        onLine: (String) -> Unit = {}
    ) {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    output.appendLine(line)
                    try {
                        onLine(line)
                    } catch (e: Exception) {
                        if (execId !in cancelledExecutions) {
                            failure.compareAndSet(null, e)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (execId !in cancelledExecutions && !Thread.currentThread().isInterrupted) {
                failure.compareAndSet(null, e)
            }
        }
    }

    private fun destroyDownloadProcess(processId: String) {
        activeExecutionIds.remove(processId)?.let(::destroyExecutionById)
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun destroyExecutionById(execId: String) {
        cancelledExecutions.add(execId)
        downloadProcesses.remove(execId)?.let(::destroyProcess)
    }

    private fun destroyProcess(process: Process) {
        process.destroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(500, TimeUnit.MILLISECONDS)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                process.destroyForcibly()
            }
        }
    }

    private class BoundedOutput(private val maxCharacters: Int) {
        private val buffer = StringBuilder()

        fun appendLine(line: String) {
            if (line.length >= maxCharacters) {
                buffer.setLength(0)
                buffer.append(line, line.length - maxCharacters, line.length)
            } else {
                buffer.append(line)
            }
            buffer.append('\n')
            if (buffer.length > maxCharacters) {
                buffer.delete(0, buffer.length - maxCharacters)
            }
        }

        override fun toString(): String = buffer.toString()
    }

    private data class ParsedDownloadProgress(
        val percent: Float = -1f,
        val etaSeconds: Long = -1L,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val speed: String? = null
    )

    private inner class YtDlpProgressParser {
        private var progress = ParsedDownloadProgress()

        fun parse(line: String): ParsedDownloadProgress {
            val downloadMatch = DOWNLOAD_PROGRESS_REGEX.find(line)
            val ariaMatch = ARIA_PROGRESS_REGEX.find(line)
            when {
                downloadMatch != null -> {
                    val percent = downloadMatch.groupValues[1].toFloatOrNull() ?: progress.percent
                    val totalBytes = parseByteCount(downloadMatch.groupValues[2])
                    progress = ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = parseEtaSeconds(downloadMatch.groupValues[4]),
                        downloadedBytes = (totalBytes * percent / 100f).toLong(),
                        totalBytes = totalBytes,
                        speed = downloadMatch.groupValues[3]
                    )
                }
                ariaMatch != null -> {
                    val percent = ariaMatch.groupValues[1].toFloatOrNull() ?: progress.percent
                    val minutes = ariaMatch.groupValues[3].toLongOrNull() ?: 0L
                    val seconds = ariaMatch.groupValues[5].toLongOrNull()
                    val sizes = ARIA_SIZE_REGEX.find(line)?.destructured
                    val downloaded = sizes?.component1()?.let(::parseByteCount) ?: progress.downloadedBytes
                    val total = sizes?.component2()?.let(::parseByteCount) ?: progress.totalBytes
                    progress = ParsedDownloadProgress(
                        percent = percent,
                        etaSeconds = if (seconds == null) -1L else minutes * 60 + seconds,
                        downloadedBytes = downloaded.takeIf { it > 0L }
                            ?: (total * percent / 100f).toLong(),
                        totalBytes = total,
                        speed = ARIA_SPEED_REGEX.find(line)?.groupValues?.getOrNull(1)
                    )
                }
                line.contains("size=") -> progress = progress.copy(percent = 99f)
            }
            return progress
        }
    }

    private fun ProducerScope<DownloadProgress>.emitProgress(
        req: MediaDownloadRequest,
        parsed: ParsedDownloadProgress,
        line: String,
        isAria: Boolean
    ) {
        val totalBytes = parsed.totalBytes.takeIf { it > 0L } ?: req.selectedFormat.estimatedSizeBytes
        val downloadedBytes = parsed.downloadedBytes.takeIf { it > 0L }
            ?: (totalBytes * (parsed.percent.coerceIn(0f, 100f) / 100f)).toLong()
        val speed = parsed.speed
            ?: Regex("""DL:([^\s\]]+)""").find(line)?.groupValues?.getOrNull(1)
            ?: Regex("""at\s+([^\s]+)""").find(line)?.groupValues?.getOrNull(1)
        val details = buildList {
            speed?.let(::add)
            parsed.etaSeconds.takeIf { it >= 0L }?.let { add("ETA ${formatEta(it)}") }
            if (isAria) add("Turbo")
        }.joinToString(" • ").ifBlank { null }
        val isMux = isMuxProgressLine(line)

        trySend(DownloadProgress(
            req.id, req.title, req.sourceUrl, req.selectedFormat.category, req.selectedFormat.resolution ?: "HD",
            totalBytes, downloadedBytes,
            parsed.percent.coerceIn(0f, 100f) / 100f,
            if (isMux) DownloadStatus.PROCESSING else DownloadStatus.DOWNLOADING,
            details
        ))
    }

    private fun isMuxProgressLine(line: String): Boolean =
        line.contains("[Merger]") || line.contains("ffmpeg") || line.contains("[ExtractAudio]")

    private fun parseByteCount(value: String): Long {
        val match = SIZE_VALUE_REGEX.find(value) ?: return 0L
        val amount = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = match.groupValues[2]
        val exponent = when (unit.firstOrNull()?.uppercaseChar()) {
            'K' -> 1
            'M' -> 2
            'G' -> 3
            'T' -> 4
            'P' -> 5
            else -> 0
        }
        val base = if (unit.contains("i", ignoreCase = true)) 1024.0 else 1000.0
        return (amount * Math.pow(base, exponent.toDouble())).toLong().coerceAtLeast(0L)
    }

    private fun parseEtaSeconds(value: String): Long =
        value.split(':').mapNotNull(String::toLongOrNull).fold(0L) { total, part ->
            total * 60L + part
        }

    private fun formatTransferSpeed(bytesPerSecond: Long): String {
        val speed = bytesPerSecond / 1024.0
        return if (speed >= 1024.0) {
            String.format(Locale.US, "%.1f MB/s", speed / 1024.0)
        } else {
            String.format(Locale.US, "%.0f KB/s", speed)
        }
    }

    private fun formatEta(seconds: Long): String {
        val hours = seconds / 3600L
        val minutes = seconds % 3600L / 60L
        val remainingSeconds = seconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, remainingSeconds)
        }
    }

    override suspend fun executeCommand(command: List<String>, onProgress: (Float) -> Unit): Result<MediaProcessOutput> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized()
            val nativeLibraryDir = context.applicationInfo.nativeLibraryDir
            val ffmpegBin = File(nativeLibraryDir, "libffmpeg.so")
            check(ffmpegBin.isFile) { "No se encontró el binario libffmpeg.so en $nativeLibraryDir" }
            val pb = ProcessBuilder(listOf(ffmpegBin.absolutePath) + command).redirectErrorStream(true)
            pb.environment().apply {
                put(
                    "LD_LIBRARY_PATH",
                    YtDlpDownloadPolicy.buildProcessLibraryPath(nativeLibraryDir, context.noBackupFilesDir)
                        .joinToString(":")
                )
                put("TMPDIR", context.cacheDir.absolutePath)
                put("HOME", File(context.noBackupFilesDir, "${YoutubeDL.baseName}/packages/python/usr").absolutePath)
            }
            val process = pb.start()
            
            val logsBuilder = StringBuilder()
            var durationSeconds = 0.0
            val durRegex = Regex("""Duration:\s*(\d{2}):(\d{2}):(\d{2})""")
            val timeRegex = Regex("""time=(\d{2}):(\d{2}):(\d{2})""")

            process.inputStream.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    logsBuilder.appendLine(line)
                    durRegex.find(line)?.let { m -> durationSeconds = m.groupValues[1].toDouble()*3600 + m.groupValues[2].toDouble()*60 + m.groupValues[3].toDouble() }
                    if (durationSeconds > 0) {
                        timeRegex.find(line)?.let { m ->
                            val current = m.groupValues[1].toDouble()*3600 + m.groupValues[2].toDouble()*60 + m.groupValues[3].toDouble()
                            onProgress((current / durationSeconds).toFloat().coerceIn(0f, 0.99f))
                        }
                    }
                }
            }
            val exitCode = process.waitFor()
            val logs = logsBuilder.toString()
            check(exitCode == 0) {
                "FFmpeg finalizó con código $exitCode: ${logs.takeLast(2_000)}"
            }
            MediaProcessOutput(exitCode, command.last(), logs)
        }
    }

    override suspend fun mergeAudioVideo(v: String, a: String, o: String, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", v, "-i", a, "-c", "copy", "-movflags", "+faststart", o), p).map { it.outputPath }

    override suspend fun convertMedia(i: String, o: String, f: MediaFormatOption, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", i, o), p).map { it.outputPath }

    override suspend fun convertAudioWithTags(i: String, o: String, f: MediaFormatOption, t: String, a: String?, thumb: String?, p: (Float) -> Unit): Result<String> =
        executeCommand(listOf("-y", "-i", i, "-metadata", "title=$t", "-metadata", "artist=${a ?: ""}", o), p).map { it.outputPath }

    private fun mapVideoInfoToMetadata(sourceUrl: String, info: VideoInfo): MediaMetadata {
        return buildMediaMetadata(
            sourceUrl = sourceUrl,
            title = info.title ?: "Video",
            author = info.uploader ?: "Web",
            durationSeconds = info.duration.toLong().coerceAtLeast(0L),
            thumbnailUrl = info.thumbnail
        )
    }

    private fun mapPrintedInfoToMetadata(sourceUrl: String, output: String): MediaMetadata {
        val jsonLine = output.lineSequence().lastOrNull { it.isNotBlank() }
            ?: error("yt-dlp no devolvió metadatos para $sourceUrl")
        val info = JSONObject(jsonLine)
        val title = info.optString("title").takeIf { it.isNotBlank() && it != "null" && it != "NA" } ?: "Video"
        val author = info.optString("uploader").takeIf { it.isNotBlank() && it != "null" && it != "NA" } ?: "Web"
        val thumbnailUrl = info.optString("thumbnail")
            .takeIf { it.isNotBlank() && it != "null" && it != "NA" }
        return YtDlpFormatMapper.buildMetadata(
            sourceUrl = sourceUrl,
            title = title,
            author = author,
            durationSeconds = info.optLong("duration").coerceAtLeast(0L),
            thumbnailUrl = thumbnailUrl,
            info = info
        )
    }

    private fun buildMediaMetadata(
        sourceUrl: String,
        title: String,
        author: String,
        durationSeconds: Long,
        thumbnailUrl: String?
    ): MediaMetadata {
        val audioOptions = AudioQualityFormat.entries.map {
            MediaFormatOption("audio_${it.extension}", it.label, it.extension, MediaCategory.AUDIO, it.bitrateHint, 0, "Tamaño variable", true)
        }
        val videoOptions = VideoQualityOption.entries.map {
            MediaFormatOption("video_${it.label}", it.label, it.container, MediaCategory.VIDEO, it.label, 0, "Tamaño variable", true)
        }
        return MediaMetadata(sourceUrl, title, author, durationSeconds, thumbnailUrl, audioOptions, videoOptions)
    }

    private fun resolveOutputDirectory(custom: String?): File {
        val defaultDirectory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        val outputDirectory = custom?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File(defaultDirectory, preferences.state.value.downloadSubfolder.ifBlank { "Plexoh" })
        if (!outputDirectory.isDirectory && !outputDirectory.mkdirs()) {
            error("No se pudo crear el directorio de descarga: ${outputDirectory.absolutePath}")
        }
        return outputDirectory
    }

    private fun findOutputFile(
        output: String,
        expectedDir: File,
        startedAtMillis: Long = 0L
    ): File? {
        val canonicalDir = runCatching { expectedDir.canonicalFile }.getOrNull() ?: expectedDir
        val fromStdout = output.lineSequence()
            .map { it.trim() }
            .lastOrNull { line ->
                if (line.isBlank()) {
                    false
                } else {
                    val direct = File(line)
                    val candidate = if (direct.isAbsolute) direct else File(canonicalDir, line)
                    candidate.isFile &&
                        candidate.length() > 0L &&
                        runCatching { candidate.canonicalFile.parentFile == canonicalDir }.getOrDefault(false)
                }
            }
            ?.let { line ->
                val direct = File(line)
                if (direct.isAbsolute) direct else File(canonicalDir, line)
            }
        if (fromStdout != null) return fromStdout

        if (startedAtMillis <= 0L) return null
        return canonicalDir.listFiles()
            ?.asSequence()
            ?.filter { file ->
                if (!file.isFile || file.length() <= 0L) return@filter false
                val nameLower = file.name.lowercase(Locale.US)
                !nameLower.endsWith(".part") &&
                    !nameLower.endsWith(".ytdl") &&
                    !nameLower.endsWith(".temp") &&
                    !nameLower.endsWith(".tmp") &&
                    !nameLower.contains(".part-frag") &&
                    file.lastModified() >= startedAtMillis - 2_000L
            }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun sanitizeYtDlpErrorMessage(raw: String?): String {
        val original = raw.orEmpty().trim()
        if (original.isBlank()) return ""
        return original
            .substringBefore("; please report this issue on")
            .substringBefore("; please report this issue at")
            .replace(Regex("""https?://github\.com/yt-dlp/yt-dlp[^\s,;]*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .trimEnd(';', '.', ',', ' ')
    }

    private fun wrapActionableErrorIfNeeded(
        url: String,
        hadCookies: Boolean,
        error: Exception
    ): Exception {
        val cleanRaw = sanitizeYtDlpErrorMessage(error.message)
        val lower = cleanRaw.lowercase(Locale.US)

        if (YtDlpDownloadPolicy.isInstagramUrl(url)) {
            when {
                YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(cleanRaw) -> {
                    val detail = cleanRaw.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    val guidance = if (hadCookies) {
                        "Contenido de Instagram restringido o sesión caducada. Inicia sesión de nuevo en Instagram desde el navegador o actualiza tus cookies.$detail"
                    } else {
                        "Este contenido de Instagram está restringido o requiere iniciar sesión. Abre Instagram en el navegador de Plexoh para iniciar sesión o importa tus cookies.$detail"
                    }
                    return IllegalStateException(guidance, error)
                }
                lower.contains("there is no video in this post") ||
                    lower.contains("no video formats found") -> {
                    return IllegalStateException(
                        "Esta publicación de Instagram no contiene video (solo imágenes o carrusel de fotos).",
                        error
                    )
                }
                lower.contains("unable to extract data") -> {
                    return IllegalStateException(
                        "No se pudo extraer video de este enlace de Instagram. Verifica que sea un Reel o publicación con video (no un perfil).",
                        error
                    )
                }
            }
        }

        if (lower.contains("unsupported url")) {
            return IllegalStateException(
                "Enlace no compatible para descarga directa. Abre una publicación, reel o video específico.",
                error
            )
        }

        if (cleanRaw.isNotBlank() && cleanRaw != error.message) {
            return IllegalStateException(cleanRaw, error)
        }
        return error
    }

    private fun applyPlatformOptions(req: YoutubeDLRequest, url: String, headers: Map<String, String>) {
        val isYouTube = YtDlpDownloadPolicy.isYouTubeUrl(url)
        val isMetaSocial = YtDlpDownloadPolicy.isMetaSocialUrl(url)
        if (!isYouTube) {
            req.addOption("--user-agent", DESKTOP_USER_AGENT)
        }
        if (isMetaSocial) {
            req.addOption("--force-ipv4")
            req.addOption("--socket-timeout", "15")
            req.addOption("--extractor-retries", "2")
            req.addOption("--retries", "3")
        }
        if (isMetaSocial && headers.keys.none { it.equals("Referer", ignoreCase = true) }) {
            val referer = if (YtDlpDownloadPolicy.isInstagramUrl(url)) {
                "https://www.instagram.com/"
            } else {
                url
            }
            req.addOption("--referer", referer)
        }
        val stripWebViewSessionHeaders = isYouTube || SocialUrlNormalizer.isSupportedSocialPostUrl(url)
        headers.forEach { (k, v) ->
            if (k.isBlank() || v.isBlank()) return@forEach
            val lowerKey = k.lowercase(Locale.US)
            if (stripWebViewSessionHeaders && (lowerKey == "user-agent" || lowerKey == "cookie")) {
                return@forEach
            }
            req.addOption("--add-header", "$k:$v")
        }
    }

    companion object {
        private const val MAX_CAPTURED_PROCESS_OUTPUT = 32 * 1024
        private const val DISK_PROGRESS_INTERVAL_MILLIS = 1_000L
        private const val UPDATE_CHECK_INTERVAL_MILLIS = 24 * 60 * 60 * 1000L
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val DOWNLOAD_PROGRESS_REGEX = Regex(
            """\[download\]\s+(\d+(?:\.\d+)?)%\s+of\s+~?([\d.]+\s*[KMGTP]?i?B)\s+at\s+([\d.]+\s*[KMGTP]?i?B/s)\s+ETA\s+(\d+(?::\d{2}){1,2})"""
        )
        private val ARIA_PROGRESS_REGEX = Regex("""\[#\w{6}.*\((\d*\.?\d+)%\).*?((\d+)m)*((\d+)s)*]""")
        private val ARIA_SIZE_REGEX = Regex("""([\d.]+\s*[KMGTP]?i?B)/([\d.]+\s*[KMGTP]?i?B)""")
        private val ARIA_SPEED_REGEX = Regex("""DL:([^\s\]]+)""")
        private val SIZE_VALUE_REGEX = Regex("""([\d.]+)\s*([KMGTP]?i?B)""", RegexOption.IGNORE_CASE)
        private const val METADATA_PRINT_TEMPLATE =
            """{"title":%(title).256j,"uploader":%(uploader).128j,"duration":%(duration)j,"thumbnail":%(thumbnail).2048j}"""
    }
}

internal object YtDlpDownloadPolicy {
    private val supportedAudioExtensions = setOf("mp3", "m4a", "aac", "flac", "wav")

    fun sanitizeTitle(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(68)
            .trimEnd('.', ' ')
            .ifBlank { "Plexoh descarga" }

    fun normalizeAudioExtension(extension: String): String =
        extension.lowercase(Locale.US).trim().takeIf { it in supportedAudioExtensions } ?: "m4a"

    fun resolutionHeight(resolution: String?): Int =
        resolution?.filter(Char::isDigit)?.toIntOrNull()?.coerceIn(144, 4320) ?: 720

    fun requestedTargetHeight(resolution: String?): Int? {
        val trimmed = resolution?.trim().orEmpty()
        if (trimmed.equals("BEST", ignoreCase = true) || trimmed.equals("AUTO", ignoreCase = true)) {
            return null
        }
        val digits = trimmed.filter(Char::isDigit).toIntOrNull()
        return when {
            digits == null -> 1080
            digits >= 4320 -> null
            else -> digits.coerceIn(144, 4320)
        }
    }

    fun videoFormatSelector(resolution: String? = "1080p"): String {
        val target = requestedTargetHeight(resolution) ?: return "bv*+ba/b"
        val maxLongSide = ((target * 16) / 9).coerceAtLeast(target)
        return "bv*[height<=?$maxLongSide][width<=?$maxLongSide]+ba/" +
            "b[height<=?$maxLongSide][width<=?$maxLongSide]/bv*+ba/b"
    }

    fun videoFormatSort(resolution: String? = "1080p", preferAvc: Boolean = true): String {
        val target = requestedTargetHeight(resolution)
        val resKey = if (target != null) "res:$target" else "res"
        return if (preferAvc) {
            "$resKey,vcodec:h264,ext:mp4:m4a"
        } else {
            "$resKey,ext:mp4:m4a"
        }
    }

    fun buildProcessLibraryPath(nativeLibraryDir: String, noBackupFilesDir: File): List<String> {
        val packagesDir = File(File(noBackupFilesDir, YoutubeDL.baseName), "packages")
        return listOf(
            File(packagesDir, "ffmpeg/usr/lib").absolutePath,
            File(packagesDir, "python/usr/lib").absolutePath,
            File(packagesDir, "aria2c/usr/lib").absolutePath,
            nativeLibraryDir
        )
    }

    fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("youtube.com") || lower.contains("youtu.be")
    }

    fun isInstagramUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("instagram.com") || lower.contains("instagr.am")
    }

    fun isMetaSocialUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return isInstagramUrl(lower) ||
            lower.contains("facebook.com") ||
            lower.contains("fb.watch") ||
            lower.contains("fb.com")
    }

    fun isTimeoutOrTransientNetworkError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("timed out") ||
            lower.contains("transporterror") ||
            lower.contains("connection reset") ||
            lower.contains("temporary failure in name resolution") ||
            lower.contains("http error 429") ||
            lower.contains("http error 502") ||
            lower.contains("http error 503") ||
            lower.contains("http error 504")
    }

    fun isInstagramRestrictedOrAuthError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("can't be seen by certain audiences") ||
            lower.contains("isn't available to everyone") ||
            lower.contains("login required") ||
            lower.contains("login_required") ||
            lower.contains("requested content is not available") ||
            lower.contains("challenge_required") ||
            lower.contains("checkpoint")
    }

    fun isFormatOrClientRetryableError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("requested format is not available") ||
            lower.contains("sign in to confirm") ||
            lower.contains("http error 403") ||
            lower.contains("player response")
    }

    fun isHlsRenameOrFragmentError(message: String?): Boolean {
        val lower = message?.lowercase(Locale.US).orEmpty()
        return lower.contains("unable to rename file") ||
            lower.contains(".part-frag") ||
            lower.contains("fragment")
    }

    fun audioFormatSelector(): String = "bestaudio/best"

    fun aria2Arguments(): String =
        "aria2c:-x 16 -s 16 -k 1M --file-allocation=none"
}

internal object YtDlpFormatMapper {
    fun buildMetadata(
        sourceUrl: String,
        title: String,
        author: String,
        durationSeconds: Long,
        thumbnailUrl: String?,
        info: JSONObject
    ): MediaMetadata {
        val audioOptions = AudioQualityFormat.entries.map {
            MediaFormatOption(
                "audio_${it.extension}",
                it.label,
                it.extension,
                MediaCategory.AUDIO,
                it.bitrateHint,
                0,
                "Tamaño variable",
                true
            )
        }
        val videoOptions = parseVideoOptions(info)
            .ifEmpty {
                VideoQualityOption.entries.map {
                    MediaFormatOption(
                        "video_${it.label}",
                        it.label,
                        it.container,
                        MediaCategory.VIDEO,
                        it.label,
                        0,
                        "Tamaño variable",
                        true
                    )
                }
            }
        return MediaMetadata(
            sourceUrl,
            title,
            author,
            durationSeconds,
            thumbnailUrl,
            audioOptions,
            videoOptions
        )
    }

    fun parseVideoOptions(info: JSONObject): List<MediaFormatOption> {
        val formats = info.optJSONArray("formats") ?: return emptyList()
        val formatsByHeight = mutableMapOf<Int, JSONObject>()
        val durationSeconds = info.optLong("duration").takeIf { it > 0L }
        val allFormats = (0 until formats.length()).mapNotNull(formats::optJSONObject)
        val audioFormat = allFormats
            .filter { it.optString("vcodec").equals("none", ignoreCase = true) }
            .maxByOrNull { formatQualityScore(it) }

        for (format in allFormats) {
            val rawHeight = format.optInt("height", 0)
            val rawWidth = format.optInt("width", 0)
            val height = listOf(rawHeight, rawWidth).filter { it > 0 }.minOrNull() ?: 0
            if (height <= 0) continue
            val vcodec = format.optString("vcodec").lowercase(Locale.US)
            if (vcodec == "none" || vcodec.isBlank()) continue
            val previous = formatsByHeight[height]
            if (previous == null || formatQualityScore(format) > formatQualityScore(previous)) {
                formatsByHeight[height] = format
            }
        }

        return formatsByHeight.entries
            .sortedByDescending { it.key }
            .filter { it.key in 144..4320 }
            .map { (height, format) ->
                val isVideoOnly = format.optString("acodec").equals("none", ignoreCase = true)
                val audioSize = audioFormat?.let { companion ->
                    reportedSize(companion).takeIf { it > 0L }
                        ?: estimatedSizeBytes(companion, durationSeconds, false)
                } ?: 0L
                val videoSize = reportedSize(format)
                val sizeBytes = when {
                    isVideoOnly && videoSize > 0L -> videoSize + audioSize
                    videoSize > 0L -> videoSize
                    else -> estimatedSizeBytes(format, durationSeconds, isVideoOnly)
                        .let { estimate ->
                            if (isVideoOnly) {
                                estimate + audioSize
                            } else {
                                estimate
                            }
                        }
                }
                val extension = format.optString("ext").lowercase(Locale.US)
                    .takeIf { it == "mp4" || it == "mkv" || it == "webm" }
                    ?: "mp4"
                val label = "${height}p"
                MediaFormatOption(
                    "video_${height}",
                    label,
                    extension,
                    MediaCategory.VIDEO,
                    label,
                    sizeBytes,
                    if (sizeBytes > 0) formatSize(sizeBytes) else "Tamaño variable",
                    true
                )
            }
    }

    private fun formatQualityScore(format: JSONObject): Double {
        val codec = format.optString("vcodec").lowercase(Locale.US)
        val codecPreference = if (codec.startsWith("avc1") || codec.contains("h264")) 1.0e15 else 0.0
        val containerPreference = if (format.optString("ext").equals("mp4", ignoreCase = true)) 1.0e12 else 0.0
        return codecPreference + containerPreference +
            format.optDouble("tbr", 0.0) * 1.0e6 +
            format.optDouble("fps", 0.0) * 1.0e3 +
            format.optLong("filesize", 0L).coerceAtMost(1_000_000_000L) / 1_000_000.0
    }

    private fun reportedSize(format: JSONObject): Long =
        format.optLong("filesize").takeIf { it > 0L }
            ?: format.optLong("filesize_approx").takeIf { it > 0L }
            ?: 0L

    private fun estimatedSizeBytes(format: JSONObject, durationSeconds: Long?, isVideoOnly: Boolean): Long {
        val duration = durationSeconds?.takeIf { it > 0L } ?: return 0L
        val videoBitrate = format.optDouble("vbr").takeIf { it > 0.0 }
        val audioBitrate = format.optDouble("abr").takeIf { it > 0.0 } ?: 0.0
        val totalBitrate = when {
            videoBitrate != null -> videoBitrate + if (isVideoOnly) 0.0 else audioBitrate
            format.optDouble("tbr") > 0.0 -> format.optDouble("tbr")
            audioBitrate > 0.0 -> audioBitrate
            else -> return 0L
        }
        return (totalBitrate * 1000.0 * duration / 8.0).toLong().coerceAtLeast(0L)
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
