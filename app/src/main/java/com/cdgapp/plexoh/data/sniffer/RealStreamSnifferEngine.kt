package com.cdgapp.plexoh.data.sniffer

import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.shield.DomainUtils
import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.DetectedStream
import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.StreamProtocol
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.absoluteValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class RealStreamSnifferEngine @Inject constructor(
    private val shieldFilterProvider: ShieldFilterProvider
) : StreamSnifferEngine {

    internal data class HlsVariant(
        val url: String,
        val bandwidth: Long?,
        val width: Int?,
        val height: Int?,
        val hasVideoCodec: Boolean
    )

    private val inspectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manifestClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _detectedStreams = MutableStateFlow<List<DetectedStream>>(emptyList())
    override val detectedStreams: StateFlow<List<DetectedStream>> = _detectedStreams.asStateFlow()
    private val knownHlsVariantUrls = ConcurrentHashMap.newKeySet<String>()

    private val resolutionRegex =
        Regex("""(?i)(2160p|1440p|1080p|840p|720p|480p|360p|\b\d{3,4}x\d{3,4}\b)""")
    private val segmentPathRegex =
        Regex("""(?i)(^|[/_\-])(seg|segment|chunk|frag|fragment|part|init)[\-_]?\d*""")

    override fun inspectNetworkRequest(
        url: String,
        mimeType: String?,
        headers: Map<String, String>,
        sourceTitle: String?
    ): DetectedStream? {
        val trimmedUrl = normalizeUrl(url)
        if (trimmedUrl.isBlank() || trimmedUrl in knownHlsVariantUrls ||
            isFilteredSegment(trimmedUrl, mimeType)
        ) {
            return null
        }

        // INTEGRACIÓN SHIELD: No procesar si el escudo lo bloquea
        val pageHost = headers["Referer"]?.let { DomainUtils.extractHost(it) }
        val evaluation = shieldFilterProvider.evaluateRequest(
            url = trimmedUrl,
            pageHost = pageHost,
            isThirdParty = true
        )
        if (evaluation.shouldBlock) {
            return null
        }

        val contentTypeHeader = headers["Content-Type"] ?: headers["content-type"]
        val effectiveMime = contentTypeHeader ?: mimeType
        val protocol = detectProtocol(trimmedUrl, effectiveMime) ?: return null

        val metaPage = isMetaPage(headers)

        val resolution = resolutionRegex.find(trimmedUrl)?.value?.lowercase()
        val initialHeights = parseHeightFromText(resolution)?.let { listOf(it) } ?: emptyList()
        val isAudio = isAudioStream(trimmedUrl, protocol, effectiveMime) ||
            (metaPage && protocol == StreamProtocol.HLS && initialHeights.isEmpty())

        val seed = trimmedUrl.hashCode().absoluteValue
        val cleanFileName = trimmedUrl
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() && it.length <= 64 }

        val displayTitle = sourceTitle?.takeIf { it.isNotBlank() }
            ?: cleanFileName
            ?: "Flujo ${protocol.displayBadge}"

        val stream = DetectedStream(
            id = stableId(trimmedUrl),
            url = trimmedUrl,
            title = displayTitle,
            protocol = protocol,
            mimeType = effectiveMime,
            resolutionHint = resolution,
            availableHeights = initialHeights,
            headers = headers,
            isAudioOnly = isAudio,
            isMetaSocial = metaPage,
            audioOptions = MediaOptionFactory.defaultAudioOptions(seed),
            videoOptions = when {
                isAudio -> emptyList()
                protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH ->
                    listOf(MediaOptionFactory.bestVideoOption().copy(resolution = "1080p"))
                else -> MediaOptionFactory.defaultVideoOptions(seed)
            }
        )

        var added = false
        _detectedStreams.update { current ->
            if (current.any { normalizeUrl(it.url) == trimmedUrl }) {
                current
            } else {
                added = true
                val next = listOf(stream) + current
                pairMetaTracks(next)
            }
        }

        if (added && (protocol == StreamProtocol.HLS || protocol == StreamProtocol.DASH) &&
            trimmedUrl.startsWith("http", ignoreCase = true)
        ) {
            inspectManifestResolutionsAsync(stream.id, trimmedUrl, headers, protocol)
        }

        return _detectedStreams.value.firstOrNull { normalizeUrl(it.url) == trimmedUrl } ?: stream
    }

    override fun recordYouTubeShortVisit(pageUrl: String, title: String, headers: Map<String, String>) {
        recordSocialPost(pageUrl, title, null, "YouTube", headers)
    }

    override fun recordSocialPost(
        postUrl: String,
        title: String,
        author: String?,
        platform: String,
        headers: Map<String, String>
    ) {
        val canonicalUrl = normalizeSocialPostUrl(postUrl) ?: return
        val uri = runCatching { URI(canonicalUrl) }.getOrNull() ?: return
        val fallbackTitle = uri.path.substringAfterLast('/').ifBlank { platform }
        val cleanTitle = title.trim()
            .replace(Regex("""\s+"""), " ")
            .take(240)
            .takeIf { it.isNotBlank() && !isGenericSocialTitle(it, platform) }
            ?: fallbackTitle
        val cleanAuthor = author?.trim()
            ?.replace(Regex("""\s+"""), " ")
            ?.take(120)
            ?.takeIf { it.isNotBlank() && !isGenericSocialTitle(it, platform) }
        val stream = DetectedStream(
            id = stableId(canonicalUrl),
            url = canonicalUrl,
            title = cleanTitle,
            protocol = StreamProtocol.MP4,
            mimeType = "video/mp4",
            resolutionHint = "1080p",
            availableHeights = listOf(1080, 840, 720),
            headers = headers,
            isMetaSocial = platform.equals("Instagram", true) || platform.equals("Facebook", true),
            isYouTubeShort = platform.equals("YouTube", true) && uri.path.contains("/shorts/"),
            isPageSource = true,
            authorOrSite = cleanAuthor ?: platform,
            audioOptions = emptyList(),
            videoOptions = MediaOptionFactory.defaultVideoOptions(canonicalUrl.hashCode().absoluteValue)
        )
        _detectedStreams.update { current ->
            if (current.none { normalizeUrl(it.url) == canonicalUrl }) {
                listOf(stream) + current
            } else {
                current.map { existing ->
                    if (normalizeUrl(existing.url) == canonicalUrl) {
                        existing.copy(
                            title = if (cleanTitle == fallbackTitle) existing.title else cleanTitle,
                            authorOrSite = cleanAuthor ?: existing.authorOrSite ?: platform,
                            headers = headers.ifEmpty { existing.headers }
                        )
                    } else existing
                }
            }
        }
    }

    internal fun normalizeUrl(rawUrl: String): String {
        val trimmed = SocialUrlNormalizer.canonicalizeSocialHost(rawUrl.trim().substringBefore('#'))
        val queryIndex = trimmed.indexOf('?')
        if (queryIndex < 0) return trimmed.trimEnd('/')
        val base = trimmed.substring(0, queryIndex).trimEnd('/')
        val retained = trimmed.substring(queryIndex + 1)
            .split('&')
            .filter { parameter ->
                val key = parameter.substringBefore('=').lowercase()
                !key.startsWith("__cft__") &&
                    key !in TRACKING_AND_RANGE_PARAMETERS &&
                    !key.startsWith("utm_")
            }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    private fun normalizeSocialPostUrl(rawUrl: String): String? {
        val normalized = normalizeUrl(rawUrl)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https")) return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty()
        val lowerPath = path.lowercase()
        val queryParams = uri.rawQuery.orEmpty().split('&')
        fun hasQueryParam(name: String): Boolean = queryParams.any {
            it.startsWith("$name=", ignoreCase = true) && it.substringAfter('=').isNotBlank()
        }
        val isYouTube = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        val isInstagram = host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am"
        val isFacebook = host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch"
        val isTikTok = host == "tiktok.com" || host.endsWith(".tiktok.com")
        val validPath = when {
            isYouTube -> (lowerPath.contains("/shorts/") && lowerPath.substringAfter("/shorts/").isNotBlank()) ||
                (lowerPath.endsWith("/watch") && hasQueryParam("v")) ||
                (host == "youtu.be" && lowerPath.trim('/').isNotBlank())
            isInstagram -> (host == "instagr.am" && lowerPath.trim('/').isNotBlank()) ||
                Regex("""/(reel|reels|p|tv)/[^/]+""").containsMatchIn(lowerPath)
            isFacebook -> (host == "fb.watch" && lowerPath.trim('/').isNotBlank()) ||
                Regex("""/(reel|reels|videos|posts|watch|share/r|share/v|share)/[^/]+""").containsMatchIn(lowerPath) ||
                (lowerPath.endsWith("/watch") && hasQueryParam("v")) ||
                (lowerPath.endsWith("/story.php") && hasQueryParam("story_fbid")) ||
                (lowerPath.endsWith("/video.php") && hasQueryParam("v"))
            isTikTok -> lowerPath.contains("/video/") || lowerPath.startsWith("/t/")
            else -> false
        }
        return normalized.takeIf { validPath }
    }

    private fun isGenericSocialTitle(title: String, platform: String): Boolean {
        val normalized = title.lowercase()
        return normalized == platform.lowercase() ||
            normalized.matches(Regex("""${Regex.escape(platform.lowercase())}\s+\d+""")) ||
            normalized.startsWith("video by ") ||
            normalized.startsWith("video de ") ||
            normalized == "watch" ||
            normalized == "reel"
    }

    override suspend fun scanPageStreams(pageUrl: String): Result<List<DetectedStream>> {
        val detected = inspectNetworkRequest(url = pageUrl)
        if (detected != null) return Result.success(listOf(detected))

        val socialUrl = normalizeSocialPostUrl(pageUrl)
        if (socialUrl != null) {
            val lower = socialUrl.lowercase()
            val platform = when {
                lower.contains("instagram.com") || lower.contains("instagr.am") -> "Instagram"
                lower.contains("facebook.com") || lower.contains("fb.watch") -> "Facebook"
                lower.contains("tiktok.com") -> "TikTok"
                else -> "YouTube"
            }
            recordSocialPost(
                postUrl = socialUrl,
                title = "",
                author = null,
                platform = platform,
                headers = mapOf("Referer" to socialUrl)
            )
            val recorded = _detectedStreams.value.firstOrNull { normalizeUrl(it.url) == socialUrl }
            return Result.success(listOfNotNull(recorded))
        }
        return Result.success(emptyList())
    }

    override fun clearDetectedStreams(preserveYouTubeShorts: Boolean) {
        knownHlsVariantUrls.clear()
        _detectedStreams.update { current ->
            if (preserveYouTubeShorts) current.filter { it.isYouTubeShort } else emptyList()
        }
    }

    private fun inspectManifestResolutionsAsync(
        streamId: String,
        manifestUrl: String,
        headers: Map<String, String>,
        protocol: StreamProtocol
    ) {
        inspectScope.launch {
            val result = runCatching {
                val reqBuilder = Request.Builder().url(manifestUrl)
                headers.forEach { (k, v) ->
                    if (!k.equals("Accept", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }
                manifestClient.newCall(reqBuilder.build()).execute().use { resp ->
                    check(resp.isSuccessful) { "Respuesta HTTP ${resp.code} al leer el manifiesto" }
                    val body = resp.body?.string()?.take(131_072).orEmpty()
                    if (protocol == StreamProtocol.HLS) {
                        val parsed = parseHlsManifest(body, manifestUrl).also { manifest ->
                            rememberHlsVariants(manifest.variants)
                        }
                        val best = parsed.variants.bestVariant()
                        var (durationSec, estimatedBytes) = StreamManifestEstimator.estimateHlsMetadata(
                            manifestBody = body,
                            fallbackBandwidthBps = best?.bandwidth
                        )
                        if (durationSec == null && best != null) {
                            val variantMeta = fetchHlsVariantMetadata(best.url, headers, best.bandwidth)
                            durationSec = variantMeta.first
                            estimatedBytes = variantMeta.second
                        }
                        parsed.copy(
                            durationSeconds = durationSec,
                            estimatedBytes = estimatedBytes
                        )
                    } else {
                        val (durationSec, estimatedBytes) = StreamManifestEstimator.estimateDashMetadata(body)
                        ManifestInfo(
                            heights = extractManifestHeights(body, protocol),
                            durationSeconds = durationSec,
                            estimatedBytes = estimatedBytes
                        )
                    }
                }
            }
            val manifest = result.getOrElse { error ->
                DiagnosticLogger.record("MediaSniffer/Manifest", "No se pudo analizar $protocol", error)
                return@launch
            }

            val heights = manifest.heights.distinct()
                .filter { it in 1..MAX_DOWNLOAD_HEIGHT }
                .sorted()
            if (protocol == StreamProtocol.HLS && isMetaPage(headers) &&
                isAudioOnlyMetaHls(manifest)
            ) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = true,
                                videoOptions = emptyList(),
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            } else if (heights.isNotEmpty() || manifest.variants.isNotEmpty()) {
                val best = manifest.variants.bestVariant()
                val bestHeight = best?.height?.takeIf { it <= MAX_DOWNLOAD_HEIGHT }
                    ?: heights.maxOrNull()
                _detectedStreams.update { list ->
                    val variantUrls = manifest.variants.map { normalizeUrl(it.url) }.toSet()
                    list.mapNotNull { item ->
                        if (item.id != streamId && normalizeUrl(item.url) in variantUrls) {
                            return@mapNotNull null
                        }
                        if (item.id == streamId) {
                            item.copy(
                                availableHeights = heights,
                                resolutionHint = bestHeight?.let { "${it}p" } ?: item.resolutionHint,
                                preferredDownloadUrl = manifestUrl,
                                isAudioOnly = if (item.isMetaSocial) false else item.isAudioOnly,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes,
                                videoOptions = listOf(
                                    MediaOptionFactory.bestVideoOption().copy(resolution = "1080p")
                                )
                            )
                        } else {
                            item
                        }
                    }
                }
            } else if (protocol == StreamProtocol.HLS && isMetaPage(headers) &&
                (manifest.hasResolution || manifest.hasVideoCodec)
            ) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = false,
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes,
                                videoOptions = item.videoOptions.ifEmpty {
                                    MediaOptionFactory.defaultVideoOptions()
                                }
                            )
                        } else item
                    }
                }
            } else if (protocol == StreamProtocol.HLS && isMetaPage(headers)) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                isAudioOnly = true,
                                videoOptions = emptyList(),
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            } else if (manifest.durationSeconds != null || manifest.estimatedBytes != null) {
                _detectedStreams.update { streams ->
                    streams.map { item ->
                        if (item.id == streamId) {
                            item.copy(
                                durationSeconds = manifest.durationSeconds ?: item.durationSeconds,
                                estimatedBytes = manifest.estimatedBytes ?: item.estimatedBytes
                            )
                        } else item
                    }
                }
            }
        }
    }

    private fun fetchHlsVariantMetadata(
        variantUrl: String,
        headers: Map<String, String>,
        bandwidthBps: Long?
    ): Pair<Long?, Long?> = runCatching {
        val reqBuilder = Request.Builder().url(variantUrl)
        headers.forEach { (k, v) ->
            if (!k.equals("Accept", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        manifestClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null to null
            val body = resp.body?.string()?.take(131_072).orEmpty()
            StreamManifestEstimator.estimateHlsMetadata(body, bandwidthBps)
        }
    }.getOrDefault(null to null)

    internal fun extractManifestHeights(manifestBody: String, protocol: StreamProtocol): List<Int> {
        val heights = sortedSetOf<Int>()
        if (protocol == StreamProtocol.HLS) {
            Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
                .findAll(manifestBody)
                .forEach { match ->
                    val w = match.groupValues.getOrNull(1)?.toIntOrNull()
                    val h = match.groupValues.getOrNull(2)?.toIntOrNull()
                    val effective = if (w != null && h != null) minOf(w, h) else h
                    effective?.let(heights::add)
                }
        } else if (protocol == StreamProtocol.DASH) {
            val repRegex = Regex("""<Representation\b([^>]*)>""", RegexOption.IGNORE_CASE)
            val widthAttr = Regex("""\bwidth=["'](\d+)["']""", RegexOption.IGNORE_CASE)
            val heightAttr = Regex("""\bheight=["'](\d+)["']""", RegexOption.IGNORE_CASE)
            var matchedRepresentation = false
            repRegex.findAll(manifestBody).forEach { match ->
                val attrs = match.groupValues[1]
                val h = heightAttr.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return@forEach
                matchedRepresentation = true
                val w = widthAttr.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val effective = if (w != null && w > 0) minOf(w, h) else h
                heights.add(effective)
            }
            if (!matchedRepresentation) {
                heightAttr.findAll(manifestBody).forEach { match ->
                    match.groupValues.getOrNull(1)?.toIntOrNull()?.let(heights::add)
                }
            }
        }
        return heights.toList()
    }

    internal fun isAudioOnlyMetaHls(manifestBody: String): Boolean {
        val manifest = parseHlsManifest(manifestBody, "https://localhost/master.m3u8")
        return isAudioOnlyMetaHls(manifest)
    }

    private fun isAudioOnlyMetaHls(manifest: ManifestInfo): Boolean =
        !manifest.hasResolution && !manifest.hasVideoCodec

    private data class ManifestInfo(
        val heights: List<Int> = emptyList(),
        val variants: List<HlsVariant> = emptyList(),
        val hasResolution: Boolean = false,
        val hasVideoCodec: Boolean = false,
        val durationSeconds: Long? = null,
        val estimatedBytes: Long? = null
    )

    internal fun extractHlsVariants(manifestBody: String, manifestUrl: String): List<HlsVariant> =
        parseHlsManifest(manifestBody, manifestUrl).variants

    internal fun registerHlsVariants(manifestBody: String, manifestUrl: String): List<HlsVariant> =
        extractHlsVariants(manifestBody, manifestUrl).also(::rememberHlsVariants)

    private fun rememberHlsVariants(variants: List<HlsVariant>) {
        variants.forEach { knownHlsVariantUrls.add(normalizeUrl(it.url)) }
    }

    internal fun selectBestHlsVariant(manifestBody: String, manifestUrl: String): HlsVariant? =
        extractHlsVariants(manifestBody, manifestUrl).bestVariant()

    private fun List<HlsVariant>.bestVariant(): HlsVariant? {
        val capped = filter { it.height == null || it.height <= MAX_DOWNLOAD_HEIGHT }
        return (capped.ifEmpty { this })
            .maxWithOrNull(compareBy<HlsVariant> { it.height ?: 0 }.thenBy { it.bandwidth ?: 0L })
    }

    private fun parseHlsManifest(manifestBody: String, manifestUrl: String): ManifestInfo {
        val variants = mutableListOf<HlsVariant>()
        val lines = manifestBody.lineSequence().map(String::trim).toList()
        val streamInf = Regex("""^#EXT-X-STREAM-INF:(.*)$""", RegexOption.IGNORE_CASE)
        val attribute = Regex("""(?:^|,)\s*([A-Z0-9-]+)=("[^"]*"|[^,]*)""", RegexOption.IGNORE_CASE)
        val videoCodecs = listOf("avc", "hev", "hvc", "vp8", "vp9", "vp09", "av01")

        lines.forEachIndexed { index, line ->
            val infoLine = streamInf.find(line)?.groupValues?.getOrNull(1) ?: return@forEachIndexed
            val attrs = attribute.findAll(infoLine).associate {
                it.groupValues[1].uppercase() to it.groupValues[2].trim('"')
            }
            val resolution = attrs["RESOLUTION"]
            val dimensions = resolution?.split('x', 'X')?.mapNotNull(String::toIntOrNull)
            val width = dimensions?.getOrNull(0)
            val rawHeight = dimensions?.getOrNull(1)
            val height = if (width != null && rawHeight != null && width > 0 && rawHeight > 0) {
                minOf(width, rawHeight)
            } else {
                rawHeight
            }
            val codecs = attrs["CODECS"].orEmpty().split(',')
            val hasVideoCodec = codecs.any { codec ->
                videoCodecs.any { prefix -> codec.trim().startsWith(prefix, ignoreCase = true) }
            }
            val variantLine = lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                ?: return@forEachIndexed
            val variantUrl = runCatching { URI(manifestUrl).resolve(variantLine).toString() }
                .getOrNull() ?: return@forEachIndexed
            variants += HlsVariant(
                url = variantUrl,
                bandwidth = attrs["BANDWIDTH"]?.toLongOrNull(),
                width = width,
                height = height,
                hasVideoCodec = hasVideoCodec
            )
        }

        val hasResolution = Regex("""RESOLUTION=\d+x\d+""", RegexOption.IGNORE_CASE)
            .containsMatchIn(manifestBody)
        val hasVideoCodec = variants.any { it.hasVideoCodec } ||
            Regex("""CODECS=["'][^"']*(?:avc|hev|hvc|vp0?9|av01)[^"']*["']""", RegexOption.IGNORE_CASE)
                .containsMatchIn(manifestBody)
        return ManifestInfo(
            heights = variants.mapNotNull { it.height }.distinct().sorted(),
            variants = variants,
            hasResolution = hasResolution,
            hasVideoCodec = hasVideoCodec
        )
    }

    private fun isAudioStream(url: String, protocol: StreamProtocol, mimeType: String?): Boolean =
        protocol in setOf(StreamProtocol.MP3, StreamProtocol.M4A, StreamProtocol.AAC) ||
            url.contains("/m78/", ignoreCase = true) ||
            mimeType?.startsWith("audio/", ignoreCase = true) == true

    private fun pairMetaTracks(streams: List<DetectedStream>): List<DetectedStream> {
        val metaTracks = streams.filter { it.isMetaSocial && metaPairKey(it.url) != null }
        val audioTracks = metaTracks.filter { it.isAudioOnly }
        if (audioTracks.isEmpty() || metaTracks.none { !it.isAudioOnly }) return streams

        val audioByKey = audioTracks.associateBy { metaPairKey(it.url) }
        return streams.map { stream ->
            if (!stream.isMetaSocial || stream.isAudioOnly) return@map stream
            val audio = audioByKey[metaPairKey(stream.url)] ?: return@map stream
            stream.copy(
                pairedAudioUrl = audio.url,
                videoOptions = stream.videoOptions.map { it.copy(requiresMuxing = true) }
            )
        }
    }

    private fun metaPairKey(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val path = uri.rawPath ?: return null
        val trackMarker = Regex("""/m(?:86|78)/""", RegexOption.IGNORE_CASE).find(path) ?: return null
        val mediaKeyPrefix = path.substring(0, trackMarker.range.first)
        return "${uri.host.orEmpty().lowercase()}$mediaKeyPrefix"
    }

    private fun stableId(value: String): String =
        UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()

    internal fun isFilteredSegment(url: String, mimeType: String?): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        val mime = mimeType?.lowercase().orEmpty()

        if (cleanPath.endsWith(".ts") || cleanPath.endsWith(".m4s") || cleanPath.endsWith(".cmfv") ||
            cleanPath.endsWith(".cmfa") || mime.contains("mp2t")
        ) {
            return true
        }
        val fileName = cleanPath.substringAfterLast('/')
        if (segmentPathRegex.containsMatchIn(fileName) &&
            !cleanPath.endsWith(".m3u8") && !cleanPath.endsWith(".mpd")
        ) {
            return true
        }
        return false
    }

    private fun detectProtocol(url: String, mimeType: String?): StreamProtocol? {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        val query = url.substringAfter('?', "").lowercase()
        val mime = mimeType?.lowercase().orEmpty()

        return when {
            cleanPath.contains("/m86/") -> StreamProtocol.MP4
            cleanPath.contains("/m78/") -> StreamProtocol.AAC

            cleanPath.endsWith(".m3u8") || query.contains(".m3u8") ||
                mime.contains("mpegurl") || mime.contains("x-mpegurl") -> StreamProtocol.HLS

            cleanPath.endsWith(".mpd") || query.contains(".mpd") ||
                mime.contains("dash+xml") -> StreamProtocol.DASH

            cleanPath.endsWith(".mp4") || mime.contains("video/mp4") -> StreamProtocol.MP4
            cleanPath.endsWith(".webm") || mime.contains("video/webm") -> StreamProtocol.WEBM
            cleanPath.endsWith(".mkv") || mime.contains("x-matroska") -> StreamProtocol.MKV
            cleanPath.endsWith(".mp3") || mime.contains("audio/mpeg") -> StreamProtocol.MP3
            cleanPath.endsWith(".m4a") || mime.contains("audio/mp4") || mime.contains("audio/x-m4a") -> StreamProtocol.M4A
            cleanPath.endsWith(".aac") || mime.contains("audio/aac") -> StreamProtocol.AAC
            else -> null
        }
    }

    private fun isMetaPage(headers: Map<String, String>): Boolean {
        val referer = headers.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        return referer.contains("instagram.com") ||
            referer.contains("facebook.com") ||
            referer.contains("fb.watch")
    }

    companion object {
        private const val MAX_DOWNLOAD_HEIGHT = 1080
        private val TRACKING_AND_RANGE_PARAMETERS = setOf(
            "range", "bytestart", "byteend", "fbclid", "igsh", "igshid", "feature", "si",
            "fqnt", "mibextid", "rdid", "share_url", "ref", "ref_src", "s", "app", "__tn__"
        )

        fun filterStreams(
            streams: List<DetectedStream>,
            config: SnifferFilterConfig
        ): List<DetectedStream> = streams.filter { stream ->
            val matchesType = when (config.mediaType) {
                SnifferMediaTypeFilter.ALL -> true
                SnifferMediaTypeFilter.VIDEO_ONLY -> !stream.isAudioOnly
                SnifferMediaTypeFilter.AUDIO_ONLY -> stream.isAudioOnly
            }
            if (!matchesType) return@filter false

            val minHeight = config.minQuality.minHeight ?: return@filter true
            if (stream.isAudioOnly) return@filter config.mediaType == SnifferMediaTypeFilter.AUDIO_ONLY

            val maxDetectedHeight = stream.availableHeights.maxOrNull()
                ?: parseHeightFromText(stream.resolutionHint)
            // Keep if height meets threshold or is unknown (raw MP4 without tag); drop lower qualities
            maxDetectedHeight == null || maxDetectedHeight >= minHeight
        }.sortedWith(
            compareByDescending<DetectedStream> { stream ->
                val height = stream.availableHeights.maxOrNull()
                    ?: parseHeightFromText(stream.resolutionHint)
                    ?: 0
                when {
                    stream.isMetaSocial && stream.protocol in setOf(StreamProtocol.HLS, StreamProtocol.DASH) &&
                        height >= 720 -> 3
                    stream.isMetaSocial && stream.protocol in setOf(StreamProtocol.HLS, StreamProtocol.DASH) -> 2
                    stream.isMetaSocial -> 1
                    else -> 0
                }
            }.thenByDescending {
                it.availableHeights.maxOrNull() ?: parseHeightFromText(it.resolutionHint) ?: 0
            }.thenByDescending {
                it.protocol == StreamProtocol.HLS || it.protocol == StreamProtocol.DASH
            }
        )

        private fun parseHeightFromText(text: String?): Int? {
            if (text.isNullOrBlank()) return null
            val pMatch = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (pMatch != null) return pMatch
            return Regex("""\d{3,4}x(\d{3,4})""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}
