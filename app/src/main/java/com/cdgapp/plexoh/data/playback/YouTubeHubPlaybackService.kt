package com.cdgapp.plexoh.data.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import com.cdgapp.plexoh.MainActivity
import com.cdgapp.plexoh.R
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

@AndroidEntryPoint
@OptIn(UnstableApi::class)
class YouTubeHubPlaybackService : MediaSessionService() {

    @Inject
    lateinit var playbackManager: YouTubeHubPlaybackManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        ensurePlaybackChannel()
        val sessionIntent = PendingIntent.getActivity(
            this,
            202,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, playbackManager.player)
            .setId("plexoh_youtube_hub_session")
            .setSessionActivity(sessionIntent)
            .build()

        serviceScope.launch {
            playbackManager.state
                .distinctUntilChangedBy { state ->
                    Triple(
                        state.nowPlaying?.sourceUrl,
                        state.nowPlaying?.title,
                        state.isPlaying
                    )
                }
                .collectLatest { state ->
                    val notificationManager =
                        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                    notificationManager.notify(
                        FOREGROUND_NOTIFICATION_ID,
                        buildForegroundNotification(state)
                    )
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            FOREGROUND_NOTIFICATION_ID,
            buildForegroundNotification(playbackManager.state.value)
        )
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!playbackManager.player.isPlaying) stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        playbackManager.release()
        super.onDestroy()
    }

    private fun ensurePlaybackChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.playback_channel_desc)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(
        state: YouTubeHubPlaybackState = playbackManager.state.value
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(
            state.nowPlaying?.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
        )
        .setContentText(
            state.nowPlaying?.author?.takeIf { it.isNotBlank() }
                ?: getString(R.string.playback_channel_name)
        )
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                202,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .apply {
            mediaSession?.let { session ->
                setStyle(MediaStyleNotificationHelper.MediaStyle(session))
            }
        }
        .build()

    companion object {
        private const val CHANNEL_ID = "youtube_hub_playback"
        private const val FOREGROUND_NOTIFICATION_ID = 202
    }
}
