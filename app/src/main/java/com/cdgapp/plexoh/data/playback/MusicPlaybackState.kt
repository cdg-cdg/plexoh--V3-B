package com.cdgapp.plexoh.data.playback

import com.cdgapp.plexoh.domain.model.MediaMetadata

enum class PlexohRepeatMode(val label: String) {
    OFF("Desactivado"),
    ALL("Repetir todo"),
    ONE("Repetir una")
}

data class MusicPlaybackState(
    val isPlaying: Boolean = false,
    val queue: List<MediaMetadata> = emptyList(),
    val currentIndex: Int = -1,
    val positionMillis: Long = 0L,
    val durationMillis: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: PlexohRepeatMode = PlexohRepeatMode.OFF,
    val sleepTimerRemainingSeconds: Long? = null,
    val errorMessage: String? = null
) {
    val currentTrack: MediaMetadata?
        get() = queue.getOrNull(currentIndex)
}
