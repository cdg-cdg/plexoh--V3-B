package com.cdgapp.plexoh.data.stub

import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.FilterStats
import com.cdgapp.plexoh.domain.model.FilterUpdateResult
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldEvaluation
import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Singleton
class StubShieldFilterProvider @Inject constructor() : ShieldFilterProvider {

    private val _shieldConfig = MutableStateFlow(ShieldConfig())
    override val shieldConfig: StateFlow<ShieldConfig> = _shieldConfig.asStateFlow()

    private val _filterStats = MutableStateFlow(FilterStats())
    override val filterStats: StateFlow<FilterStats> = _filterStats.asStateFlow()

    private val _blockedCount = MutableStateFlow(0)
    override val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val _allowlistedHosts = MutableStateFlow<List<String>>(emptyList())
    override val allowlistedHosts: StateFlow<List<String>> = _allowlistedHosts.asStateFlow()

    // Dynamic rule stores populated exclusively via external sources (URL or local file)
    private val dynamicHostRules = linkedSetOf<String>()
    private val dynamicRedirectPatterns = linkedSetOf<String>()

    override suspend fun setMasterShieldEnabled(enabled: Boolean) {
        _shieldConfig.update {
            ShieldConfig(
                blockAds = enabled,
                blockPopups = enabled,
                blockBackgroundTabs = enabled,
                blockClickRedirects = enabled
            )
        }
    }

    override suspend fun setBlockAds(enabled: Boolean) {
        _shieldConfig.update { it.copy(blockAds = enabled) }
    }

    override suspend fun setBlockPopups(enabled: Boolean) {
        _shieldConfig.update { it.copy(blockPopups = enabled) }
    }

    override suspend fun setBlockBackgroundTabs(enabled: Boolean) {
        _shieldConfig.update { it.copy(blockBackgroundTabs = enabled) }
    }

    override suspend fun setBlockClickRedirects(enabled: Boolean) {
        _shieldConfig.update { it.copy(blockClickRedirects = enabled) }
    }

    override suspend fun loadRulesFromUrl(sourceUrl: String): Result<FilterUpdateResult> {
        if (sourceUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("URL de lista de filtros vacía"))
        }
        _filterStats.update { it.copy(isUpdating = true) }
        delay(650)
        // Stub simulation: in phase 2, real HTTP fetch parses EasyList/hosts lines into dynamicHostRules.
        val simulatedHostsAdded = 1420
        val simulatedRedirectsAdded = 48
        _filterStats.update {
            FilterStats(
                loadedHostRules = dynamicHostRules.size + simulatedHostsAdded,
                loadedRedirectPatterns = dynamicRedirectPatterns.size + simulatedRedirectsAdded,
                activeSourceLabel = sourceUrl.trim(),
                lastUpdatedLabel = "Actualizado ahora",
                isUpdating = false
            )
        }
        return Result.success(
            FilterUpdateResult(
                rulesLoaded = _filterStats.value.loadedHostRules,
                redirectPatternsLoaded = _filterStats.value.loadedRedirectPatterns,
                source = sourceUrl.trim(),
                summaryMessage = "Lista cargada desde URL (${_filterStats.value.loadedHostRules} reglas)"
            )
        )
    }

    override suspend fun loadRulesFromFile(filePath: String): Result<FilterUpdateResult> {
        val trimmed = filePath.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Ruta de archivo vacía"))
        }
        _filterStats.update { it.copy(isUpdating = true) }
        val file = File(trimmed)
        if (file.exists() && file.isFile) {
            file.readLines().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isNotEmpty() && !line.startsWith("#") && !line.startsWith("!")) {
                    if (line.startsWith("redirect:")) {
                        dynamicRedirectPatterns.add(line.removePrefix("redirect:").trim())
                    } else {
                        val cleaned = line.removePrefix("0.0.0.0 ").removePrefix("127.0.0.1 ").trim()
                        if (cleaned.isNotEmpty()) dynamicHostRules.add(cleaned.lowercase())
                    }
                }
            }
        }
        _filterStats.update {
            FilterStats(
                loadedHostRules = dynamicHostRules.size,
                loadedRedirectPatterns = dynamicRedirectPatterns.size,
                activeSourceLabel = file.name.ifBlank { trimmed },
                lastUpdatedLabel = "Archivo local cargado",
                isUpdating = false
            )
        }
        return Result.success(
            FilterUpdateResult(
                rulesLoaded = dynamicHostRules.size,
                redirectPatternsLoaded = dynamicRedirectPatterns.size,
                source = trimmed,
                summaryMessage = "Archivo local procesado (${dynamicHostRules.size} hosts)"
            )
        )
    }

    override suspend fun updateAllFilterLists(): Result<FilterUpdateResult> {
        val currentSource = _filterStats.value.activeSourceLabel
            .takeIf { it != "Sin listas externas cargadas" }
            ?: "https://filters.plexoh.invalid/dynamic-hosts.txt"
        return loadRulesFromUrl(currentSource)
    }

    override suspend fun resetToDefaultRules(): Result<FilterUpdateResult> = Result.success(
        FilterUpdateResult(
            rulesLoaded = dynamicHostRules.size,
            redirectPatternsLoaded = dynamicRedirectPatterns.size,
            source = "stub",
            summaryMessage = "Lista base restaurada (stub)"
        )
    )

    override suspend fun addToAllowlist(hostOrUrl: String) {
        val clean = runCatching { URI(hostOrUrl).host ?: hostOrUrl }.getOrDefault(hostOrUrl)
            .trim().lowercase().removePrefix("www.")
        if (clean.isNotBlank() && clean !in _allowlistedHosts.value) {
            _allowlistedHosts.value = listOf(clean) + _allowlistedHosts.value
        }
    }

    override suspend fun removeFromAllowlist(hostOrUrl: String) {
        val clean = runCatching { URI(hostOrUrl).host ?: hostOrUrl }.getOrDefault(hostOrUrl)
            .trim().lowercase().removePrefix("www.")
        _allowlistedHosts.value = _allowlistedHosts.value.filterNot { it == clean }
    }

    override fun isHostAllowlisted(hostOrUrl: String?): Boolean {
        val clean = hostOrUrl?.trim()?.lowercase()?.removePrefix("www.") ?: return false
        return _allowlistedHosts.value.any { clean == it || clean.endsWith(".$it") }
    }

    override fun evaluateRequest(
        url: String,
        pageHost: String?,
        isThirdParty: Boolean
    ): ShieldEvaluation {
        if (!_shieldConfig.value.blockAds || isHostAllowlisted(pageHost)) {
            return ShieldEvaluation(shouldBlock = false)
        }
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull().orEmpty()
        val matched = dynamicHostRules.firstOrNull { rule ->
            host == rule || host.endsWith(".$rule")
        }
        return if (matched != null) {
            _blockedCount.update { it + 1 }
            ShieldEvaluation(
                shouldBlock = true,
                reason = if (isThirdParty) BlockReason.TRACKER else BlockReason.AD_HOST,
                matchedRule = matched
            )
        } else {
            ShieldEvaluation(shouldBlock = false)
        }
    }

    override fun evaluateRedirect(
        sourceUrl: String,
        targetUrl: String,
        hasUserGesture: Boolean
    ): Boolean {
        val config = _shieldConfig.value
        if (!hasUserGesture && config.blockPopups) {
            _blockedCount.update { it + 1 }
            return true
        }
        if (config.blockClickRedirects && dynamicRedirectPatterns.any {
                targetUrl.contains(it, ignoreCase = true)
            }
        ) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    override fun allowTemporaryRedirect(targetUrl: String) = Unit

    override fun consumeTemporaryRedirectIfAllowed(targetUrl: String): Boolean = false

    override fun recordBlockedEvent(reason: BlockReason, url: String) {
        if (reason != BlockReason.ALLOWED) {
            _blockedCount.update { it + 1 }
        }
    }

    override fun resetBlockedCount() {
        _blockedCount.value = 0
    }
}
