package com.cdgapp.plexoh.data.cookies

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CookieImportResult(
    val importedCount: Int,
    val domainsCount: Int,
    val message: String
)

@Singleton
class PlexohCookieManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: PlexohPreferences
) {
    private val cookiesDir = File(context.filesDir, "cookies").apply { mkdirs() }
    private val netscapeCookiesFile = File(cookiesDir, "imported_cookies.txt")

    fun getCookiesFileIfAvailable(): File? =
        netscapeCookiesFile.takeIf { it.exists() && it.length() > 0L }

    fun createTemporaryYtDlpCookiesFile(url: String): File? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        val candidateUrls = buildCookieLookupUrls(url, host)
        val mergedWebCookies = linkedMapOf<String, Pair<String, String>>() // name -> (domain, value)
        candidateUrls.forEach { lookupUrl ->
            val lookupHost = runCatching { URI(lookupUrl).host?.lowercase() }.getOrNull() ?: host
            val rawHeader = getWebViewCookieHeader(lookupUrl).orEmpty()
            rawHeader.split(';').forEach { cookie ->
                val separator = cookie.indexOf('=')
                if (separator > 0) {
                    val name = cookie.substring(0, separator).trim()
                    val value = cookie.substring(separator + 1).trim()
                    if (name.isNotBlank() && lookupHost != null) {
                        val rootDomain = rootCookieDomain(lookupHost)
                        mergedWebCookies.putIfAbsent(name, rootDomain to value)
                    }
                }
            }
        }

        if (mergedWebCookies.isEmpty() && getCookiesFileIfAvailable() == null) return null
        if (host == null) return getCookiesFileIfAvailable()

        val importedCookiesFile = getCookiesFileIfAvailable()
        val importedLines = importedCookiesFile?.readLines()
            ?.filterNot { it.isBlank() || it.startsWith("#") }
            .orEmpty()

        val isYouTubeHost = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        if (isYouTubeHost) {
            val hasWebAuth = hasYouTubeAuthCookie(mergedWebCookies.keys)
            val hasImportedAuth = hasDomainAuthCookie(
                importedLines,
                listOf("youtube.com", "youtu.be"),
                YOUTUBE_AUTH_COOKIE_NAMES
            )
            if (!hasWebAuth && !hasImportedAuth) {
                return null
            }
        }

        val isInstagramHost = host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am"
        if (isInstagramHost) {
            val hasWebAuth = hasInstagramAuthCookie(mergedWebCookies.keys)
            val hasImportedAuth = hasDomainAuthCookie(
                importedLines,
                listOf("instagram.com", "instagr.am"),
                INSTAGRAM_AUTH_COOKIE_NAMES
            )
            if (!hasWebAuth && !hasImportedAuth) {
                return null
            }
        }

        val importedKeys = importedLines.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size >= 7) {
                val domain = rootCookieDomain(parts[0].trim().trimStart('.').lowercase())
                val name = parts[5].trim()
                "$domain:$name"
            } else {
                null
            }
        }.toSet()

        val expiry = System.currentTimeMillis() / 1000L + 31_536_000L
        val tempFile = File.createTempFile("plexoh_ytdlp_", ".txt", context.cacheDir)
        var completed = false
        try {
            tempFile.bufferedWriter().use { writer ->
                writer.appendLine("# Netscape HTTP Cookie File")
                importedLines.forEach { writer.appendLine(it) }
                mergedWebCookies.forEach { (name, domainAndValue) ->
                    val (cookieDomain, value) = domainAndValue
                    if ("$cookieDomain:$name" !in importedKeys) {
                        writer.appendLine(".$cookieDomain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value")
                    }
                }
            }
            completed = true
            return tempFile
        } finally {
            if (!completed) {
                tempFile.delete()
            }
        }
    }

    internal fun hasYouTubeAuthCookie(cookieNames: Collection<String>): Boolean =
        cookieNames.any { it in YOUTUBE_AUTH_COOKIE_NAMES }

    internal fun hasInstagramAuthCookie(cookieNames: Collection<String>): Boolean =
        cookieNames.any { it in INSTAGRAM_AUTH_COOKIE_NAMES }

    private fun hasDomainAuthCookie(
        netscapeLines: List<String>,
        domainSuffixes: List<String>,
        authCookieNames: Set<String>
    ): Boolean = netscapeLines.any { line ->
        val parts = line.split('\t')
        if (parts.size < 7) return@any false
        val domain = parts[0].trim().trimStart('.').lowercase()
        val name = parts[5].trim()
        name in authCookieNames && domainSuffixes.any { suffix ->
            domain == suffix || domain.endsWith(".$suffix")
        }
    }

    private fun buildCookieLookupUrls(originalUrl: String, host: String?): List<String> {
        val urls = linkedSetOf(originalUrl)
        val cleanHost = host?.removePrefix("www.") ?: return urls.toList()
        when {
            cleanHost == "instagram.com" || cleanHost.endsWith(".instagram.com") || cleanHost == "instagr.am" -> {
                urls.add("https://www.instagram.com/")
                urls.add("https://instagram.com/")
                urls.add("https://i.instagram.com/")
            }
            cleanHost == "facebook.com" || cleanHost.endsWith(".facebook.com") || cleanHost == "fb.watch" -> {
                urls.add("https://www.facebook.com/")
                urls.add("https://m.facebook.com/")
                urls.add("https://facebook.com/")
            }
            cleanHost == "youtube.com" || cleanHost.endsWith(".youtube.com") || cleanHost == "youtu.be" -> {
                urls.add("https://www.youtube.com/")
                urls.add("https://m.youtube.com/")
            }
        }
        return urls.toList()
    }

    private fun rootCookieDomain(host: String): String {
        val clean = host.removePrefix("www.").removePrefix("m.").removePrefix("l.").removePrefix("lm.")
        return when {
            clean.endsWith("instagram.com") -> "instagram.com"
            clean.endsWith("facebook.com") || clean == "fb.watch" -> "facebook.com"
            clean.endsWith("youtube.com") -> "youtube.com"
            else -> host
        }
    }

    fun getWebViewCookieHeader(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()

    fun getAuthenticatedYouTubeWebViewCookieHeader(url: String): String? {
        val raw = getWebViewCookieHeader(url)?.takeIf { it.isNotBlank() } ?: return null
        val names = raw.split(';')
            .mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotBlank) }
        return raw.takeIf { hasYouTubeAuthCookie(names) }
    }

    suspend fun importFromUri(uri: Uri): Result<CookieImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: error("No se pudo leer el archivo de cookies")
            importRawCookies(content)
        }.mapCatching { it.getOrThrow() }
    }

    suspend fun importRawCookies(
        rawText: String,
        targetDomainFallback: String = ""
    ): Result<CookieImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawText.trim()
            if (trimmed.isBlank()) error("El contenido de cookies está vacío")

            val parsedEntries = parseCookies(trimmed, targetDomainFallback)
            if (parsedEntries.isEmpty()) {
                error("No se detectaron cookies válidas (usa formato Netscape cookies.txt o nombre=valor)")
            }

            // Persist Netscape file for yt-dlp (--cookies)
            val netscapeContent = buildString {
                appendLine("# Netscape HTTP Cookie File")
                parsedEntries.forEach { entry ->
                    val includeSubdomains = if (entry.domain.startsWith(".")) "TRUE" else "FALSE"
                    val secureFlag = if (entry.secure) "TRUE" else "FALSE"
                    appendLine(
                        "${entry.domain}\t$includeSubdomains\t${entry.path}\t$secureFlag\t${entry.expiry}\t${entry.name}\t${entry.value}"
                    )
                }
            }
            netscapeCookiesFile.writeText(netscapeContent)

            // Inject into Android WebView CookieManager
            val webCookieManager = CookieManager.getInstance()
            webCookieManager.setAcceptCookie(true)
            val distinctDomains = linkedSetOf<String>()
            parsedEntries.forEach { entry ->
                val cleanHost = entry.domain.trimStart('.')
                if (cleanHost.isNotBlank()) {
                    distinctDomains.add(cleanHost)
                    val scheme = if (entry.secure) "https" else "https"
                    val cookieHeader = buildString {
                        append("${entry.name}=${entry.value}; Domain=${entry.domain}; Path=${entry.path}")
                        if (entry.secure) append("; Secure")
                    }
                    webCookieManager.setCookie("$scheme://$cleanHost", cookieHeader)
                }
            }
            webCookieManager.flush()

            preferences.setImportedCookiesCount(parsedEntries.size)
            CookieImportResult(
                importedCount = parsedEntries.size,
                domainsCount = distinctDomains.size,
                message = "Importadas ${parsedEntries.size} cookies para ${distinctDomains.size} dominios"
            )
        }
    }

    suspend fun exportToUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val content = if (netscapeCookiesFile.exists() && netscapeCookiesFile.length() > 0L) {
                netscapeCookiesFile.readText()
            } else {
                error("No hay cookies importadas para exportar")
            }
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(content)
            } ?: error("No se pudo escribir el archivo de cookies")
            "Cookies exportadas correctamente"
        }
    }

    suspend fun clearAllCookies() = withContext(Dispatchers.IO) {
        if (netscapeCookiesFile.exists()) {
            check(netscapeCookiesFile.delete()) { "No se pudo eliminar el archivo de cookies" }
        }
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("plexoh_ytdlp_") && it.extension == "txt" }
            ?.forEach { file ->
                check(file.delete()) { "No se pudo eliminar un archivo temporal de cookies" }
            }
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }.onFailure {
            throw IllegalStateException("No se pudieron eliminar las cookies del WebView", it)
        }
        preferences.setImportedCookiesCount(0)
    }

    private data class ParsedCookie(
        val domain: String,
        val path: String,
        val secure: Boolean,
        val expiry: Long,
        val name: String,
        val value: String
    )

    private fun parseCookies(raw: String, fallbackDomain: String): List<ParsedCookie> {
        val entries = mutableListOf<ParsedCookie>()
        val cleanFallback = fallbackDomain.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')

        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach

            val tabParts = trimmed.split('\t')
            if (tabParts.size >= 7) {
                val domain = tabParts[0].trim()
                val path = tabParts[2].trim().ifBlank { "/" }
                val secure = tabParts[3].equals("TRUE", ignoreCase = true)
                val expiry = tabParts[4].toLongOrNull() ?: (System.currentTimeMillis() / 1000L + 31_536_000L)
                val name = tabParts[5].trim()
                val value = tabParts[6].trim()
                if (domain.isNotBlank() && name.isNotBlank()) {
                    entries.add(ParsedCookie(domain, path, secure, expiry, name, value))
                }
            } else if (trimmed.contains("=") && cleanFallback.isNotBlank()) {
                trimmed.split(';').forEach { pair ->
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0) {
                        val name = pair.substring(0, eqIdx).trim()
                        val value = pair.substring(eqIdx + 1).trim()
                        if (name.isNotBlank()) {
                            entries.add(
                                ParsedCookie(
                                    domain = cleanFallback,
                                    path = "/",
                                    secure = true,
                                    expiry = System.currentTimeMillis() / 1000L + 31_536_000L,
                                    name = name,
                                    value = value
                                )
                            )
                        }
                    }
                }
            }
        }
        return entries
    }

    private companion object {
        val YOUTUBE_AUTH_COOKIE_NAMES = setOf(
            "SID",
            "HSID",
            "SSID",
            "APISID",
            "SAPISID",
            "__Secure-1PSID",
            "__Secure-3PSID",
            "LOGIN_INFO"
        )

        val INSTAGRAM_AUTH_COOKIE_NAMES = setOf(
            "sessionid",
            "ds_user_id"
        )
    }
}
