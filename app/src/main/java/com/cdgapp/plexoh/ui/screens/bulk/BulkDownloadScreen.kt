package com.cdgapp.plexoh.ui.screens.bulk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.BulkBatchMediaType
import com.cdgapp.plexoh.domain.model.BulkBatchSummary
import com.cdgapp.plexoh.domain.model.BulkQualityOption
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BulkDownloadScreen(onBack: () -> Unit, viewModel: BulkDownloadViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val batches by viewModel.bulkBatches.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val txtPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importTxtUri(context, uri)
        }
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Descarga Masiva",
                        color = PlexohColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver",
                            tint = PlexohColors.ElectricCyan
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PlexohColors.Background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "bulk_form") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.folderName,
                            onValueChange = viewModel::onFolderNameChange,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Nombre de la carpeta") },
                            supportingText = {
                                Text(
                                    text = "Se guardará en Download/Plexoh/Bulk/${uiState.folderName.ifBlank { "MiLote" }}/",
                                    color = PlexohColors.TextSecondary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null,
                                    tint = PlexohColors.ElectricCyan
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )

                        OutlinedTextField(
                            value = uiState.linksText,
                            onValueChange = viewModel::onLinksTextChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp),
                            label = { Text("Enlaces, uno por línea") },
                            placeholder = { Text("https://...\nhttps://...") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { txtPickerLauncher.launch(arrayOf("text/plain", "*/*")) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = PlexohColors.ElectricCyan
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FileOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Abrir .txt", fontWeight = FontWeight.SemiBold)
                            }

                            val totalParsed = uiState.parsedUrls.size
                            val dupesCount = uiState.duplicateUrls.size
                            Text(
                                text = if (dupesCount > 0) {
                                    "$totalParsed enlaces • $dupesCount ya descargadas (omitidas)"
                                } else {
                                    "$totalParsed enlaces detectados"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (dupesCount > 0) PlexohColors.Warning else PlexohColors.TextSecondary
                            )
                        }

                        Text(
                            text = "Tipo de lote",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BulkBatchMediaType.entries.forEach { type ->
                                FilterChip(
                                    selected = uiState.mediaType == type,
                                    onClick = { viewModel.selectMediaType(type) },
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

                        Text(
                            text = if (uiState.mediaType == BulkBatchMediaType.AUDIO) {
                                "Formato de audio del lote"
                            } else {
                                "Calidad global del lote"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (uiState.mediaType == BulkBatchMediaType.AUDIO) {
                                AudioQualityFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = uiState.selectedAudioFormat == fmt,
                                        onClick = { viewModel.selectAudioFormat(fmt) },
                                        label = { Text(fmt.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = PlexohColors.ElectricCyanContainer,
                                            selectedLabelColor = PlexohColors.ElectricCyan,
                                            containerColor = PlexohColors.SurfaceElevated,
                                            labelColor = PlexohColors.TextSecondary
                                        )
                                    )
                                }
                            } else {
                                BulkQualityOption.entries.forEach { quality ->
                                    FilterChip(
                                        selected = uiState.selectedQuality == quality,
                                        onClick = { viewModel.selectQuality(quality) },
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

                        Button(
                            onClick = viewModel::startBulkDownload,
                            enabled = !uiState.isSubmitting && uiState.parsedUrls.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.ElectricCyan,
                                contentColor = PlexohColors.OnCyan
                            )
                        ) {
                            if (uiState.isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = PlexohColors.OnCyan
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadForOffline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("Iniciar Descarga Masiva", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            item(key = "history_header") {
                Text(
                    text = "Historial de Lotes (${batches.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexohColors.TextPrimary
                )
            }

            if (batches.isEmpty()) {
                item(key = "empty_batches") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Aún no hay lotes procesados.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexohColors.TextSecondary,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            } else {
                items(batches, key = { it.id }) { batch ->
                    BatchHistoryCard(
                        batch = batch,
                        onRetryFailed = { viewModel.retryBatchFailed(batch.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchHistoryCard(batch: BulkBatchSummary, onRetryFailed: () -> Unit) {
    val total = batch.totalLinks.coerceAtLeast(1)
    val downloadedFrac = batch.downloadedCount / total.toFloat()
    val skippedFrac = batch.skippedDuplicateCount / total.toFloat()
    val failedFrac = batch.failedCount / total.toFloat()
    val pendingFrac = (1f - downloadedFrac - skippedFrac - failedFrac).coerceAtLeast(0f)

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = batch.folderName,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexohColors.TextPrimary
                    )
                    Text(
                        text = "${batch.quality.label} • ${batch.totalLinks} enlaces",
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexohColors.TextSecondary
                    )
                }

                if (batch.failedCount > 0) {
                    TextButton(onClick = onRetryFailed) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Reintentar fallidos",
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Color-segmented progress bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(PlexohColors.SurfaceElevated)
            ) {
                if (downloadedFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(downloadedFrac)
                            .fillMaxHeight()
                            .background(PlexohColors.Success)
                    )
                }
                if (skippedFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(skippedFrac)
                            .fillMaxHeight()
                            .background(PlexohColors.Warning)
                    )
                }
                if (failedFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(failedFrac)
                            .fillMaxHeight()
                            .background(PlexohColors.Error)
                    )
                }
                if (pendingFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(pendingFrac)
                            .fillMaxHeight()
                            .background(PlexohColors.SurfaceElevated)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LegendPill("Descargados: ${batch.downloadedCount}", PlexohColors.Success)
                LegendPill("Omitidos: ${batch.skippedDuplicateCount}", PlexohColors.Warning)
                LegendPill("Fallidos: ${batch.failedCount}", PlexohColors.Error)
            }
        }
    }
}

@Composable
private fun LegendPill(label: String, color: androidx.compose.ui.graphics.Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
