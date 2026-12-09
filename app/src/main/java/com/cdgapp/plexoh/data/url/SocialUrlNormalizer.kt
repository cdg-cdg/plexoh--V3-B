package com.cdgapp.plexoh.data.url

import java.net.URI
import java.net.URLDecoder

object SocialUrlNormalizer {

    private val TRACKING_QUERY_PARAMS = setOf(
        "fqnt", "mibextid", "rdid", "share_url", "ref", "ref_src",
        "s", "app", "si", "fbclid", "igsh", "igshid", "feature",
        "__tn__", "range", "bytestart", "byteend", "utm_source",
        "utm_medium", "utm_campaign", "utm_term", "utm_content"
    )

    private val URL_EXTRACT_REGEX = Regex("""https?://[^\s<>"'\]\)]+""", RegexOption.IGNORE_CASE)

    fun normalize(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() ||
            trimmed.startsWith("ytsearch", ignoreCase = true) ||
            trimmed.startsWith("ytmsearch", ignoreCase = true)
        ) {
            return trimmed
        }
        val withoutFragment = trimmed.substringBefore('#')
        val unwrapped = canonicalizeSocialHost(unwrapFacebookRedirect(withoutFragment))
        val queryIdx = unwrapped.indexOf('?')
        if (queryIdx < 0) return unwrapped.trimEnd('/')
        val base = unwrapped.substring(0, queryIdx)
        val retained = unwrapped.substring(queryIdx + 1)
            .split('&')
            .filter { it.isNotBlank() }
            .filter { param ->
                val key = param.substringBefore('=').lowercase()
                key !in TRACKING_QUERY_PARAMS &&
                    !key.startsWith("utm_") &&
                    !key.startsWith("__cft__")
            }
        return if (retained.isEmpty()) base else "$base?${retained.joinToString("&")}"
    }

    internal fun canonicalizeSocialHost(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase() ?: return url
        val replacementHost = when (host) {
            "m.facebook.com", "mbasic.facebook.com", "touch.facebook.com", "web.facebook.com" -> "www.facebook.com"
            "m.instagram.com" -> "www.instagram.com"
            "m.youtube.com" -> "www.youtube.com"
            else -> return url
        }
        return runCatching {
            URI(
                uri.scheme,
                uri.rawUserInfo,
                replacementHost,
                uri.port,
                uri.rawPath,
                uri.rawQuery,
                uri.rawFragment
            ).toASCIIString()
        }.getOrDefault(url)
    }

    fun extractAllHttpUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        return URL_EXTRACT_REGEX.findAll(rawText)
            .map { match ->
                match.value.trimEnd('.', ',', ';', ')', ']', '!')
            }
            .map(::normalize)
            .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            .filter { getNonDownloadableReason(it) == null }
            .distinct()
            .toList()
    }

    fun getNonDownloadableReason(url: String): String? {
        val normalized = normalize(url)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return "Enlace inválido"
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return "Enlace inválido"
        val path = uri.path.orEmpty().trimEnd('/').lowercase()

        if (host == "github.com" && path.startsWith("/yt-dlp/yt-dlp")) {
            return "Enlace interno de diagnóstico de yt-dlp ignorado; pega el enlace del video."
        }

        return when {
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" -> {
                val isStoryItem = Regex("""/stories/[^/]+/\d+""").containsMatchIn(path)
                when {
                    path.startsWith("/accounts/") ||
                        path.startsWith("/direct") ||
                        path.startsWith("/challenge") ||
                        path.startsWith("/checkpoint") ->
                        "Los enlaces de inicio de sesión o mensajes de Instagram no son descargables; inicia sesión desde el Navegador de Plexoh."
                    !isSupportedSocialPostUrl(normalized) && !isStoryItem ->
                        "Los perfiles, inicio o secciones de Instagram no son descargables directamente; comparte o copia el enlace de un Reel o publicación específica."
                    else -> null
                }
            }
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> {
                when {
                    path.isBlank() ||
                        path == "/login" ||
                        path.startsWith("/login/") ||
                        path.startsWith("/checkpoint") ||
                        path.startsWith("/recover") ->
                        "Los enlaces de inicio de sesión o portada de Facebook no son descargables; abre el video o reel específico."
                    else -> null
                }
            }
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> {
                when {
                    path.isBlank() || path == "/login" || path == "/explore" || path == "/foryou" || path == "/following" ->
                        "Pega el enlace específico de un video de TikTok para descargarlo."
                    else -> null
                }
            }
            host == "youtube.com" || host.endsWith(".youtube.com") -> {
                when {
                    path.isBlank() || path.startsWith("/accounts") || path.startsWith("/feed") ->
                        "Pega el enlace de un video, Short o playlist de YouTube."
                    else -> null
                }
            }
            else -> null
        }
    }

    fun detectPlatform(url: String): String {
        val host = runCatching { URI(normalize(url)).host?.lowercase()?.removePrefix("www.") }
            .getOrNull()
            .orEmpty()
        return when {
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" -> "INSTAGRAM"
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> "FACEBOOK"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> "YOUTUBE"
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> "TIKTOK"
            else -> "WEB"
        }
    }

    fun isSupportedSocialPostUrl(url: String): Boolean {
        val normalized = normalize(url)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        val path = uri.path.orEmpty().trimEnd('/').lowercase()
        val query = uri.rawQuery.orEmpty().split('&')
        fun hasQuery(name: String): Boolean = query.any {
            it.startsWith("$name=", ignoreCase = true) && it.substringAfter('=').isNotBlank()
        }

        return when {
            host == "youtube.com" || host.endsWith(".youtube.com") ->
                (path == "/watch" && hasQuery("v")) ||
                    Regex("""/(shorts|live|embed)/[^/]+""").containsMatchIn(path)
            host == "youtu.be" -> path.trim('/').isNotBlank()
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" ->
                (host == "instagr.am" && path.trim('/').isNotBlank()) ||
                    Regex("""/(reel|reels|p|tv)/[^/]+""").containsMatchIn(path)
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" ->
                (host == "fb.watch" && path.trim('/').isNotBlank()) ||
                    Regex("""/(reel|reels|videos|posts|watch|share/r|share/v|share)/[^/]+""").containsMatchIn(path) ||
                    (path == "/watch" && hasQuery("v")) ||
                    (path == "/story.php" && hasQuery("story_fbid")) ||
                    (path == "/video.php" && hasQuery("v"))
            host == "tiktok.com" || host.endsWith(".tiktok.com") ->
                Regex("""/(video/[^/]+|@[^/]+/video/\d+|t/[^/]+)""").containsMatchIn(path)
            else -> false
        }
    }

    fun unwrapFacebookRedirect(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return url
        if ((host == "l.facebook.com" || host == "lm.facebook.com") &&
            uri.path?.equals("/l.php", ignoreCase = true) == true
        ) {
            val target = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.startsWith("u=") }
                ?.substringAfter('=')
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (!target.isNullOrBlank()) return target
        }
        return url
    }
}
