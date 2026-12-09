package com.cdgapp.plexoh.ui.screens.shorts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeAudioTrack
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeVideoVariant
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeHubOptionsSheet(
    item: ShortVideoItem,
    sources: ShortPlaybackSources?,
    activeAudioTrack: YouTubeAudioTrack?,
    selectedVariant: YouTubeVideoVariant?,
    subtitlesEnabled: Boolean,
    activeSubtitleLanguage: String?,
    playbackSpeed: Float,
    autoAdvanceShorts: Boolean,
    isShortsMode: Boolean,
    onDismiss: () -> Unit,
    onSelectAudioTrack: (YouTubeAudioTrack) -> Unit,
    onSelectVariant: (YouTubeVideoVariant) -> Unit,
    onToggleSubtitles: (Boolean) -> Unit,
    onSelectSubtitleLanguage: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSetAutoAdvanceShorts: (Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val audioTracks = sources?.availableAudioTracks.orEmpty()
    val variants = sources?.availableVariants.orEmpty()
    val subtitles = sources?.subtitles.orEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = PlexohColors.ElectricCyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Opciones de reproducción",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                }
            }

            // 1. Audio track / dubbed language selector
            OptionSectionHeader(
                icon = Icons.Rounded.Translate,
                title = "Idioma de audio",
                subtitle = activeAudioTrack?.let {
                    buildString {
                        append(it.displayName)
                        it.trackTypeLabel?.let { lbl -> append(" ($lbl)") }
                    }
                } ?: if (sources == null) "Cargando..." else "Pista estándar"
            )
            if (audioTracks.isEmpty()) {
                Text(
                    text = if (sources == null) {
                        "Analizando pistas de audio disponibles..."
                    } else {
                        "Este video solo tiene una pista de audio predeterminada."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = PlexohColors.TextSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    audioTracks.forEach { track ->
                        val isSelected = activeAudioTrack?.id == track.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                PlexohColors.ElectricCyan.copy(alpha = 0.16f)
                            } else {
                                PlexohColors.SurfaceElevated
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectAudioTrack(track)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    val details = listOfNotNull(
                                        track.trackTypeLabel,
                                        track.languageTag.takeIf { it.isNotBlank() }?.uppercase(),
                                        track.bitrate.takeIf { it > 0 }?.let { "${it} kbps" }
                                    ).joinToString(" · ")
                                    if (details.isNotBlank()) {
                                        Text(
                                            text = details,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = PlexohColors.TextSecondary
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Seleccionado",
                                        tint = PlexohColors.ElectricCyan
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Video Quality
            if (variants.isNotEmpty()) {
                OptionSectionHeader(
                    icon = Icons.Rounded.HighQuality,
                    title = "Calidad de video",
                    subtitle = selectedVariant?.resolutionLabel ?: sources?.resolutionLabel ?: "Auto"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(variants, key = { "${it.height}_${it.videoOnly}" }) { variant ->
                        val isSelected = selectedVariant?.height == variant.height ||
                            (selectedVariant == null && sources?.resolutionLabel == variant.resolutionLabel)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                onSelectVariant(variant)
                                onDismiss()
                            },
                            label = { Text(variant.resolutionLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PlexohColors.ElectricCyan,
                                selectedLabelColor = PlexohColors.OnCyan,
                                containerColor = PlexohColors.SurfaceElevated,
                                labelColor = Color.White
                            )
                        )
                    }
                }
            }

            // 3. Subtitles
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.ClosedCaption, contentDescription = null, tint = PlexohColors.ElectricCyan)
                    Text("Subtítulos (CC)", style = MaterialTheme.typography.titleSmall, color = Color.White)
                }
                Switch(
                    checked = subtitlesEnabled,
                    onCheckedChange = onToggleSubtitles,
                    colors = SwitchDefaults.colors(checkedThumbColor = PlexohColors.ElectricCyan)
                )
            }
            if (subtitles.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(subtitles, key = { "${it.languageTag}_${it.isAutoGenerated}" }) { track ->
                        val selected = subtitlesEnabled &&
                            activeSubtitleLanguage.equals(track.languageTag, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSubtitleLanguage(track.languageTag) },
                            label = {
                                Text(
                                    if (track.isAutoGenerated) "${track.displayName} (auto)" else track.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PlexohColors.ElectricCyan,
                                selectedLabelColor = PlexohColors.OnCyan,
                                containerColor = PlexohColors.SurfaceElevated,
                                labelColor = Color.White
                            )
                        )
                    }
                }
            } else if (sources != null) {
                Text(
                    text = "Sin subtítulos disponibles para este video.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PlexohColors.TextSecondary
                )
            }

            // 4. Playback Speed
            OptionSectionHeader(
                icon = Icons.Rounded.Speed,
                title = "Velocidad de reproducción",
                subtitle = "${playbackSpeed}x"
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) { speed ->
                    FilterChip(
                        selected = playbackSpeed == speed,
                        onClick = { onSelectSpeed(speed) },
                        label = { Text("${speed}x") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = Color.White
                        )
                    )
                }
            }

            // 5. Shorts End Behavior
            if (isShortsMode) {
                OptionSectionHeader(
                    icon = Icons.Rounded.RepeatOne,
                    title = "Al finalizar el Short",
                    subtitle = if (autoAdvanceShorts) "Avanzar al siguiente" else "Repetir en bucle"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !autoAdvanceShorts,
                        onClick = { onSetAutoAdvanceShorts(false) },
                        leadingIcon = {
                            Icon(Icons.Rounded.RepeatOne, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Repetir bucle") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = Color.White
                        )
                    )
                    FilterChip(
                        selected = autoAdvanceShorts,
                        onClick = { onSetAutoAdvanceShorts(true) },
                        leadingIcon = {
                            Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Auto-siguiente") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyan,
                            selectedLabelColor = PlexohColors.OnCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = Color.White
                        )
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun OptionSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelMedium,
            color = PlexohColors.ElectricCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
