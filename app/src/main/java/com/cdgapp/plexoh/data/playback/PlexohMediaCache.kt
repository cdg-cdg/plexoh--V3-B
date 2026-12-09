package com.cdgapp.plexoh.data.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
@OptIn(UnstableApi::class)
class PlexohMediaCache @Inject constructor(
    @ApplicationContext private val context: Context,
    preferences: PlexohPreferences
) {
    private val cacheDir = File(context.cacheDir, "plexoh_media3_cache").apply { mkdirs() }
    private val databaseProvider = StandaloneDatabaseProvider(context)
    private val maxBytes = preferences.state.value.simpleCacheMaxMb.coerceIn(64, 1024) * 1024L * 1024L

    val simpleCache: SimpleCache by lazy {
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(maxBytes),
            databaseProvider
        )
    }

    fun buildCacheDataSourceFactory(headers: Map<String, String> = emptyMap()): CacheDataSource.Factory {
        val resolvedUa = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_USER_AGENT
        val filteredHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(resolvedUa)
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (filteredHeaders.isNotEmpty()) {
                    setDefaultRequestProperties(filteredHeaders)
                }
            }
        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    suspend fun getCacheUsageBytes(): Long = withContext(Dispatchers.IO) {
        val media3Bytes = runCatching { simpleCache.cacheSpace }.getOrDefault(0L)
        val coilBytes = directorySizeBytes(File(context.cacheDir, "coil_image_cache"))
        val newPipeBytes = directorySizeBytes(File(context.cacheDir, "newpipe_http"))
        media3Bytes + coilBytes + newPipeBytes
    }

    suspend fun clearAllCache(): Long = withContext(Dispatchers.IO) {
        val beforeBytes = getCacheUsageBytes()
        runCatching {
            simpleCache.keys.toList().forEach { key ->
                runCatching { simpleCache.removeResource(key) }
            }
        }
        runCatching { File(context.cacheDir, "coil_image_cache").deleteRecursively() }
        runCatching { File(context.cacheDir, "newpipe_http").deleteRecursively() }
        beforeBytes
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    suspend fun prefetchUrl(
        url: String,
        maxPrefetchBytes: Long = DEFAULT_PREFETCH_BYTES,
        headers: Map<String, String> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@withContext
        runCatching {
            val dataSource = buildCacheDataSourceFactory(headers).createDataSource()
            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(url))
                .setPosition(0L)
                .setLength(maxPrefetchBytes)
                .build()
            CacheWriter(dataSource, dataSpec, null, null).cache()
        }
    }

    companion object {
        private const val DEFAULT_PREFETCH_BYTES = 1_500_000L
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
