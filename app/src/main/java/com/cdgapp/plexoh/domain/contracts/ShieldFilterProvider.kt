package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.FilterStats
import com.cdgapp.plexoh.domain.model.FilterUpdateResult
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.ShieldEvaluation
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure contract for dynamic AdBlock, host list, popup, and anti-redirect filtering
 * loaded from external URLs or local files with no hardcoded rules.
 */
interface ShieldFilterProvider {
    val shieldConfig: StateFlow<ShieldConfig>
    val filterStats: StateFlow<FilterStats>
    val blockedCount: StateFlow<Int>
    val allowlistedHosts: StateFlow<List<String>>

    suspend fun setMasterShieldEnabled(enabled: Boolean)
    suspend fun setBlockAds(enabled: Boolean)
    suspend fun setBlockPopups(enabled: Boolean)
    suspend fun setBlockBackgroundTabs(enabled: Boolean)
    suspend fun setBlockClickRedirects(enabled: Boolean)

    suspend fun loadRulesFromUrl(sourceUrl: String): Result<FilterUpdateResult>
    suspend fun loadRulesFromFile(filePath: String): Result<FilterUpdateResult>
    suspend fun updateAllFilterLists(): Result<FilterUpdateResult>
    suspend fun resetToDefaultRules(): Result<FilterUpdateResult>

    suspend fun addToAllowlist(hostOrUrl: String)
    suspend fun removeFromAllowlist(hostOrUrl: String)
    fun isHostAllowlisted(hostOrUrl: String?): Boolean

    fun evaluateRequest(
        url: String,
        pageHost: String? = null,
        isThirdParty: Boolean = false
    ): ShieldEvaluation

    fun evaluateRedirect(sourceUrl: String, targetUrl: String, hasUserGesture: Boolean): Boolean

    fun allowTemporaryRedirect(targetUrl: String)
    fun consumeTemporaryRedirectIfAllowed(targetUrl: String): Boolean

    fun recordBlockedEvent(reason: BlockReason, url: String)
    fun resetBlockedCount()
}
