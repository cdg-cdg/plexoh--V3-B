package com.cdgapp.plexoh.data.shield

import android.content.Context
import android.net.Uri
import com.cdgapp.plexoh.data.local.ShieldAllowlistDao
import com.cdgapp.plexoh.data.local.ShieldAllowlistEntity
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.FilterStats
import com.cdgapp.plexoh.domain.model.FilterUpdateResult
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldEvaluation
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Singleton
class RealShieldFilterProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shieldAllowlistDao: ShieldAllowlistDao
) : ShieldFilterProvider {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rulesDir = File(context.filesDir, "shield_rules").apply { mkdirs() }
    private val activeRulesFile = File(rulesDir, "active_rules.txt")
    private val prefs = context.getSharedPreferences("plexoh_shield_prefs", Context.MODE_PRIVATE)

    @Volatile
    private var compiledRules: CompiledRuleSet = CompiledRuleSet.EMPTY

    @Volatile
    private var allowlistHostCache: Set<String> = emptySet()

    private val temporaryAllowedRedirects = ConcurrentHashMap.newKeySet<String>()

    private val _shieldConfig = MutableStateFlow(loadPersistedConfig())
    override val shieldConfig: StateFlow<ShieldConfig> = _shieldConfig.asStateFlow()

    private val _filterStats = MutableStateFlow(FilterStats())
    override val filterStats: StateFlow<FilterStats> = _filterStats.asStateFlow()

    private val _blockedCount = MutableStateFlow(0)
    override val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    override val allowlistedHosts: StateFlow<List<String>> = shieldAllowlistDao.observeHosts()
        .onEach { hosts ->
            allowlistHostCache = hosts.map { it.lowercase() }.toSet()
        }
        .stateIn(ioScope, SharingStarted.Eagerly, emptyList())

    init {
        ioScope.launch {
            allowlistHostCache = shieldAllowlistDao.getAllHostsSnapshot()
                .map { it.lowercase() }
                .toSet()
            initializeRulesFromCacheOrAssets()
        }
    }

    private fun initializeRulesFromCacheOrAssets() {
        val content = if (activeRulesFile.exists() && activeRulesFile.length() > 0L) {
            activeRulesFile.readText()
        } else {
            val assetText = context.assets.open(DEFAULT_ASSET_NAME).bufferedReader().use { it.readText() }
            activeRulesFile.writeText(assetText)
            prefs.edit().putString(KEY_SOURCE_LABEL, DEFAULT_SOURCE_LABEL).apply()
            assetText
        }

        val parsed = RuleListParser.parse(content)
        compiledRules = parsed
        val sourceLabel = prefs.getString(KEY_SOURCE_LABEL, DEFAULT_SOURCE_LABEL) ?: DEFAULT_SOURCE_LABEL
        val lastUpdated = prefs.getString(KEY_LAST_UPDATED, "Base offline lista") ?: "Base offline lista"
        _filterStats.value = FilterStats(
            loadedHostRules = parsed.totalHostRules,
            loadedRedirectPatterns = parsed.totalRedirectRules,
            activeSourceLabel = sourceLabel,
            lastUpdatedLabel = lastUpdated,
            isUpdating = false
        )
    }

    override suspend fun setMasterShieldEnabled(enabled: Boolean) {
        updateConfig {
            ShieldConfig(
                blockAds = enabled,
                blockPopups = enabled,
                blockBackgroundTabs = enabled,
                blockClickRedirects = enabled
            )
        }
    }

    override suspend fun setBlockAds(enabled: Boolean) {
        updateConfig { it.copy(blockAds = enabled) }
    }

    override suspend fun setBlockPopups(enabled: Boolean) {
        updateConfig { it.copy(blockPopups = enabled) }
    }

    override suspend fun setBlockBackgroundTabs(enabled: Boolean) {
        updateConfig { it.copy(blockBackgroundTabs = enabled) }
    }

    override suspend fun setBlockClickRedirects(enabled: Boolean) {
        updateConfig { it.copy(blockClickRedirects = enabled) }
    }

    override suspend fun loadRulesFromUrl(sourceUrl: String): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            val trimmed = sourceUrl.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return@withContext Result.failure(
                    IllegalArgumentException("La URL debe comenzar con http:// o https://")
                )
            }
            _filterStats.update { it.copy(isUpdating = true) }

            runCatching {
                val connection = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "PlexohShield/1.0")
                }
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        error("HTTP $code al descargar lista de filtros")
                    }
                    val content = connection.inputStream.bufferedReader().use { it.readText() }
                    applyAndPersistRules(content, trimmed)
                } finally {
                    connection.disconnect()
                }
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun loadRulesFromFile(filePath: String): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            val trimmed = filePath.trim()
            if (trimmed.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Ruta o URI de archivo vacía"))
            }
            _filterStats.update { it.copy(isUpdating = true) }

            runCatching {
                val (content, displayName) = if (trimmed.startsWith("content://")) {
                    val uri = Uri.parse(trimmed)
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("No se pudo abrir el archivo seleccionado")
                    text to (uri.lastPathSegment ?: "Archivo local")
                } else {
                    val file = File(trimmed)
                    if (!file.exists() || !file.isFile) {
                        error("Archivo no encontrado: $trimmed")
                    }
                    file.readText() to file.name
                }
                applyAndPersistRules(content, displayName)
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun updateAllFilterLists(): Result<FilterUpdateResult> {
        val currentSource = _filterStats.value.activeSourceLabel
        return if (currentSource.startsWith("http://", ignoreCase = true) ||
            currentSource.startsWith("https://", ignoreCase = true)
        ) {
            loadRulesFromUrl(currentSource)
        } else {
            resetToDefaultRules()
        }
    }

    override suspend fun resetToDefaultRules(): Result<FilterUpdateResult> =
        withContext(Dispatchers.IO) {
            _filterStats.update { it.copy(isUpdating = true) }
            runCatching {
                val assetText = context.assets.open(DEFAULT_ASSET_NAME).bufferedReader().use { it.readText() }
                applyAndPersistRules(assetText, DEFAULT_SOURCE_LABEL)
            }.onFailure {
                _filterStats.update { it.copy(isUpdating = false) }
            }
        }

    override suspend fun addToAllowlist(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        shieldAllowlistDao.insertHost(ShieldAllowlistEntity(host = normalized))
    }

    override suspend fun removeFromAllowlist(hostOrUrl: String) {
        val normalized = normalizeAllowlistHost(hostOrUrl) ?: return
        shieldAllowlistDao.deleteHost(normalized)
    }

    override fun isHostAllowlisted(hostOrUrl: String?): Boolean {
        val clean = normalizeAllowlistHost(hostOrUrl) ?: return false
        val cache = allowlistHostCache
        if (cache.isEmpty()) return false
        var candidate = clean
        while (true) {
            if (candidate in cache) return true
            val dotIndex = candidate.indexOf('.')
            if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
            candidate = candidate.substring(dotIndex + 1)
        }
        return false
    }

    private fun normalizeAllowlistHost(hostOrUrl: String?): String? {
        val raw = hostOrUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val extracted = if (raw.contains("://")) {
            DomainUtils.extractHost(raw)
        } else {
            DomainUtils.extractHost("https://$raw")
        }
        return (extracted ?: raw)
            .trim()
            .lowercase()
            .removePrefix("www.")
            .substringBefore('/')
            .substringBefore(':')
            .takeIf { it.contains('.') }
    }

    override fun evaluateRequest(
        url: String,
        pageHost: String?,
        isThirdParty: Boolean
    ): ShieldEvaluation {
        if (!_shieldConfig.value.blockAds) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val reqHost = DomainUtils.extractHost(url)
        if (isHostAllowlisted(pageHost) || isHostAllowlisted(reqHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val matchedRule = compiledRules.matchesAdOrTracker(url, reqHost) ?: return ShieldEvaluation(false)
        return ShieldEvaluation(
            shouldBlock = true,
            reason = if (isThirdParty) BlockReason.TRACKER else BlockReason.AD_HOST,
            matchedRule = matchedRule
        )
    }

    override fun evaluateRedirect(
        sourceUrl: String,
        targetUrl: String,
        hasUserGesture: Boolean
    ): Boolean {
        val config = _shieldConfig.value
        val targetHost = DomainUtils.extractHost(targetUrl)
        val sourceHost = DomainUtils.extractHost(sourceUrl)
        if (isHostAllowlisted(sourceHost) || isHostAllowlisted(targetHost)) {
            return false
        }

        if (!hasUserGesture && config.blockPopups) {
            return true
        }
        if (!config.blockClickRedirects) {
            return false
        }
        if (compiledRules.matchesRedirectBlacklist(targetUrl, targetHost)) {
            return true
        }
        val matchedAd = compiledRules.matchesAdOrTracker(targetUrl, targetHost)
        return matchedAd != null
    }

    override fun allowTemporaryRedirect(targetUrl: String) {
        temporaryAllowedRedirects.add(targetUrl)
    }

    override fun consumeTemporaryRedirectIfAllowed(targetUrl: String): Boolean =
        temporaryAllowedRedirects.remove(targetUrl)

    override fun recordBlockedEvent(reason: BlockReason, url: String) {
        if (reason != BlockReason.ALLOWED) {
            _blockedCount.update { it + 1 }
        }
    }

    override fun resetBlockedCount() {
        _blockedCount.value = 0
    }

    private fun applyAndPersistRules(content: String, sourceLabel: String): FilterUpdateResult {
        val parsed = RuleListParser.parse(content)
        if (parsed.totalHostRules == 0 && parsed.totalRedirectRules == 0) {
            error("El archivo o lista no contiene reglas válidas")
        }
        activeRulesFile.writeText(content)
        compiledRules = parsed

        val timestamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        prefs.edit()
            .putString(KEY_SOURCE_LABEL, sourceLabel)
            .putString(KEY_LAST_UPDATED, "Actualizado $timestamp")
            .apply()

        _filterStats.value = FilterStats(
            loadedHostRules = parsed.totalHostRules,
            loadedRedirectPatterns = parsed.totalRedirectRules,
            activeSourceLabel = sourceLabel,
            lastUpdatedLabel = "Actualizado $timestamp",
            isUpdating = false
        )
        return FilterUpdateResult(
            rulesLoaded = parsed.totalHostRules,
            redirectPatternsLoaded = parsed.totalRedirectRules,
            source = sourceLabel,
            summaryMessage = "Filtros actualizados: ${parsed.totalHostRules} reglas y ${parsed.totalRedirectRules} anti-redirección"
        )
    }

    private fun updateConfig(transform: (ShieldConfig) -> ShieldConfig) {
        _shieldConfig.update { current ->
            val updated = transform(current)
            prefs.edit()
                .putBoolean(KEY_BLOCK_ADS, updated.blockAds)
                .putBoolean(KEY_BLOCK_POPUPS, updated.blockPopups)
                .putBoolean(KEY_BLOCK_BG_TABS, updated.blockBackgroundTabs)
                .putBoolean(KEY_BLOCK_REDIRECTS, updated.blockClickRedirects)
                .apply()
            updated
        }
    }

    private fun loadPersistedConfig(): ShieldConfig = ShieldConfig(
        blockAds = prefs.getBoolean(KEY_BLOCK_ADS, true),
        blockPopups = prefs.getBoolean(KEY_BLOCK_POPUPS, true),
        blockBackgroundTabs = prefs.getBoolean(KEY_BLOCK_BG_TABS, true),
        blockClickRedirects = prefs.getBoolean(KEY_BLOCK_REDIRECTS, true)
    )

    companion object {
        private const val DEFAULT_ASSET_NAME = "default_shield_rules.txt"
        private const val DEFAULT_SOURCE_LABEL = "default_shield_rules.txt (integrado)"
        private const val KEY_SOURCE_LABEL = "source_label"
        private const val KEY_LAST_UPDATED = "last_updated"
        private const val KEY_BLOCK_ADS = "block_ads"
        private const val KEY_BLOCK_POPUPS = "block_popups"
        private const val KEY_BLOCK_BG_TABS = "block_bg_tabs"
        private const val KEY_BLOCK_REDIRECTS = "block_redirects"
    }
}
