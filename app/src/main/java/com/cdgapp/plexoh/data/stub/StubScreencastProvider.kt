package com.cdgapp.plexoh.data.stub

import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.model.ScreencastState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class StubScreencastProvider @Inject constructor() : ScreencastProvider {

    override val isScreencastEnabled: Boolean = false

    private val _castState = MutableStateFlow<ScreencastState>(ScreencastState.Disabled)
    override val castState: StateFlow<ScreencastState> = _castState.asStateFlow()

    override suspend fun startDiscovery(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Screencast estará disponible próximamente"))

    override suspend fun stopDiscovery() = Unit

    override suspend fun castMedia(streamUrl: String, title: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Screencast desactivado por Feature Flag"))

    override suspend fun disconnect() = Unit
}
