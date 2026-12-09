package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.data.playback.MusicPlaybackState
import com.cdgapp.plexoh.ui.theme.PlexohColors

@Composable
fun MusicMiniPlayerBar(
    state: MusicPlaybackState,
    controller: MusicPlaybackController,
    onExpand: () -> Unit = {}
) {
    val track = state.currentTrack ?: return
    var pendingSeek by remember(track.sourceUrl) { mutableFloatStateOf(-1f) }
    val total = state.durationMillis.coerceAtLeast(1L)
    val seekValue = if (pendingSeek >= 0f) pendingSeek else state.positionMillis.toFloat() / total

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand)
            .testTag("music_mini_player_bar"),
        color = PlexohColors.SurfaceCard,
        tonalElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Expandir reproductor",
                    tint = PlexohColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(4.dp))
                AsyncImage(
                    model = track.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = PlexohColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track.authorOrSite,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = controller::togglePlayback) {
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                        tint = PlexohColors.ElectricCyan
                    )
                }
                IconButton(onClick = controller::playNext) {
                    Icon(Icons.Rounded.SkipNext, "Siguiente", tint = PlexohColors.ElectricCyan)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(state.positionMillis), color = PlexohColors.TextSecondary)
                Slider(
                    value = seekValue.coerceIn(0f, 1f),
                    onValueChange = { pendingSeek = it },
                    onValueChangeFinished = {
                        controller.seekTo((pendingSeek * total).toLong())
                        pendingSeek = -1f
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                        .padding(horizontal = 6.dp)
                )
                Text(formatTime(state.durationMillis), color = PlexohColors.TextSecondary)
            }
            state.errorMessage?.let { error ->
                Text(error, color = PlexohColors.Error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun formatTime(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
