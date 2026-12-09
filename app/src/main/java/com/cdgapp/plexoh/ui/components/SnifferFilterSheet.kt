package com.cdgapp.plexoh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.SnifferQualityFilter
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnifferFilterSheet(
    currentFilter: SnifferFilterConfig,
    onSelectMediaType: (SnifferMediaTypeFilter) -> Unit,
    onSelectMinQuality: (SnifferQualityFilter) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = PlexohColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Filtros de Media Sniffer",
                style = MaterialTheme.typography.titleLarge,
                color = PlexohColors.TextPrimary
            )
            Text(
                text = "Oculta audio suelto o calidades bajas cuando solo buscas video HD/Full HD.",
                style = MaterialTheme.typography.bodyMedium,
                color = PlexohColors.TextSecondary
            )

            Text(
                text = "Tipo de archivo",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferMediaTypeFilter.entries.forEach { type ->
                    FilterChip(
                        selected = currentFilter.mediaType == type,
                        onClick = { onSelectMediaType(type) },
                        label = { Text(type.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Calidad mínima",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.ElectricCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnifferQualityFilter.entries.forEach { quality ->
                    FilterChip(
                        selected = currentFilter.minQuality == quality,
                        onClick = { onSelectMinQuality(quality) },
                        label = { Text(quality.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                            selectedLabelColor = PlexohColors.ElectricCyan,
                            containerColor = PlexohColors.SurfaceElevated,
                            labelColor = PlexohColors.TextSecondary
                        )
                    )
                }
            }
        }
    }
}
