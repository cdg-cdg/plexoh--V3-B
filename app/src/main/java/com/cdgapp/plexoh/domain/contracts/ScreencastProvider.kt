package com.cdgapp.plexoh.domain.contracts

import com.cdgapp.plexoh.domain.model.ScreencastState
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure contract for future screen/media casting integration, gated by [isScreencastEnabled].
 */
interface ScreencastProvider {
    val isScreencastEnabled: Boolean
        get() = false

    val castState: StateFlow<ScreencastState>

    suspend fun startDiscovery(): Result<Unit>
    suspend fun stopDiscovery()
    suspend fun castMedia(streamUrl: String, title: String): Result<Unit>
    suspend fun disconnect()
}
