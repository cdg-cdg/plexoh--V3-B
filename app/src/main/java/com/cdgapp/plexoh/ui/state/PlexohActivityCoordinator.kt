package com.cdgapp.plexoh.ui.state

import androidx.compose.runtime.staticCompositionLocalOf
import com.cdgapp.plexoh.domain.model.LibraryItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveVideoRequest(
    val item: LibraryItem,
    val headers: Map<String, String> = emptyMap(),
    val playlist: List<LibraryItem> = emptyList(),
    val allowExternalShare: Boolean = true,
    val onDismiss: () -> Unit,
    val onError: (String) -> Unit,
    val onCastClick: ((LibraryItem) -> Unit)? = null
)

@Singleton
class PlexohActivityCoordinator @Inject constructor() {

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private val _canEnterPipOnLeave = MutableStateFlow(false)
    val canEnterPipOnLeave: StateFlow<Boolean> = _canEnterPipOnLeave.asStateFlow()

    private val _pendingRoute = MutableStateFlow<String?>(null)
    val pendingRoute: StateFlow<String?> = _pendingRoute.asStateFlow()

    private val _pipEnterRequestCounter = MutableStateFlow(0)
    val pipEnterRequestCounter: StateFlow<Int> = _pipEnterRequestCounter.asStateFlow()

    private val _activeVideoRequest = MutableStateFlow<ActiveVideoRequest?>(null)
    val activeVideoRequest: StateFlow<ActiveVideoRequest?> = _activeVideoRequest.asStateFlow()

    private val _biometricUnlocked = MutableStateFlow(false)
    val biometricUnlocked: StateFlow<Boolean> = _biometricUnlocked.asStateFlow()

    private val _pipAspectRatio = MutableStateFlow(16 to 9)
    val pipAspectRatio: StateFlow<Pair<Int, Int>> = _pipAspectRatio.asStateFlow()

    @Volatile
    private var lastBackgroundedAtMillis: Long = 0L

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun setCanEnterPipOnLeave(canEnter: Boolean) {
        _canEnterPipOnLeave.value = canEnter
    }

    fun setPipAspectRatio(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            _pipAspectRatio.value = width to height
        }
    }

    fun requestEnterPip() {
        _pipEnterRequestCounter.value += 1
    }

    fun requestNavigateToRoute(route: String) {
        _pendingRoute.value = route
    }

    fun consumePendingRoute() {
        _pendingRoute.value = null
    }

    fun setBiometricUnlocked(unlocked: Boolean) {
        _biometricUnlocked.value = unlocked
        if (unlocked) {
            lastBackgroundedAtMillis = 0L
        }
    }

    fun onAppBackgrounded() {
        lastBackgroundedAtMillis = System.currentTimeMillis()
    }

    fun onAppForegrounded(graceMillis: Long = 15_000L) {
        val bgAt = lastBackgroundedAtMillis
        if (bgAt > 0L && System.currentTimeMillis() - bgAt >= graceMillis) {
            _biometricUnlocked.value = false
        }
        lastBackgroundedAtMillis = 0L
    }

    fun showVideoPlayer(request: ActiveVideoRequest) {
        _activeVideoRequest.value = request
        _pipAspectRatio.value = 16 to 9
        _canEnterPipOnLeave.value = request.item.category != com.cdgapp.plexoh.domain.model.MediaCategory.AUDIO
    }

    fun hideVideoPlayer() {
        _activeVideoRequest.value = null
        _canEnterPipOnLeave.value = false
    }
}

val LocalActivityCoordinator = staticCompositionLocalOf<PlexohActivityCoordinator?> { null }
