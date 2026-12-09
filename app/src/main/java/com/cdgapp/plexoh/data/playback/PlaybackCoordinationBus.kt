package com.cdgapp.plexoh.data.playback

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackCoordinationBus @Inject constructor() {
    @Volatile
    private var musicPauser: (() -> Unit)? = null

    @Volatile
    private var youtubePauser: (() -> Unit)? = null

    fun registerMusicPauser(action: () -> Unit) {
        musicPauser = action
    }

    fun registerYouTubePauser(action: () -> Unit) {
        youtubePauser = action
    }

    fun onYouTubePlaybackStarted() {
        musicPauser?.invoke()
    }

    fun onMusicPlaybackStarted() {
        youtubePauser?.invoke()
    }

    fun onScreencastStarted() {
        musicPauser?.invoke()
        youtubePauser?.invoke()
    }
}
