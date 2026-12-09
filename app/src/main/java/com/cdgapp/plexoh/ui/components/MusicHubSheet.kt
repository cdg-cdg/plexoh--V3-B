package com.cdgapp.plexoh.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.playback.MusicPlaybackState
import com.cdgapp.plexoh.data.playback.MusicPlaybackController
import com.cdgapp.plexoh.domain.model.AudioQualityFormat
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.MediaFormatOption
import com.cdgapp.plexoh.domain.model.MediaMetadata
import com.cdgapp.plexoh.ui.theme.PlexohColors

private data class SuggestedGenre(
    val label: String,
    val query: String
)

private val MUSIC_HUB_GENRES = listOf(
    SuggestedGenre("Rock", "rock hits music"),
    SuggestedGenre("EDM", "edm electronic dance music"),
    SuggestedGenre("Pop", "pop top hits music"),
    SuggestedGenre("Lo-Fi", "lofi hip hop beats"),
    SuggestedGenre("Hip-Hop", "hip hop rap music"),
    SuggestedGenre("Reggaeton", "reggaeton hits"),
    SuggestedGenre("Synthwave", "synthwave retrowave music"),
    SuggestedGenre("Jazz", "smooth jazz instrumental")
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun MusicHubSheet(
    query: String,
    results: List<MediaMetadata>,
    isSearching: Boolean,
    isLoadingMore: Boolean,
    hasMoreResults: Boolean,
    history: List<String>,
    selectedIds: Set<String>,
    selectionMode: Boolean,
    playbackState: MusicPlaybackState,
    playbackController: MusicPlaybackController,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onSelectSuggestedQuery: (String) -> Unit,
    onClearQuery: () -> Unit,
    onDownload: (MediaMetadata, AudioQualityFormat) -> Unit,
    onToggleSelection: (MediaMetadata) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onPlayTrack: (List<MediaMetadata>, Int) -> Unit,
    onTogglePlayback: () -> Unit,
    onAddToPlaylist: (MediaMetadata) -> Unit,
    onDownloadSelected: (AudioQualityFormat) -> Unit,
    onAddSelectedToPlaylist: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    var downloadTarget by remember { mutableStateOf<MediaMetadata?>(null) }
    var showBulkDownloadSelector by remember { mutableStateOf(false) }

    fun submitSearch() {
        val search = query.trim()
        if (search.isNotBlank()) {
            focusManager.clearFocus()
            onSearch()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.Background,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(PlexohColors.BorderSubtle, CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = PlexohColors.ElectricCyan
                    )
                    Text(
                        text = "Plexoh Music Hub",
                        style = MaterialTheme.typography.titleLarge,
                        color = PlexohColors.ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (results.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggleSelectionMode) {
                            Icon(
                                imageVector = Icons.Rounded.Checklist,
                                contentDescription = "Selección múltiple",
                                tint = if (selectionMode || selectedIds.isNotEmpty()) {
                                    PlexohColors.ElectricCyan
                                } else {
                                    PlexohColors.TextSecondary
                                }
                            )
                        }
                        IconButton(onClick = onToggleSelectAll) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Seleccionar todo",
                                tint = PlexohColors.TextPrimary
                            )
                        }
                    }
                }
            }

            // Search Bar
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Busca una canción, álbum o artista...") },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = {
                                onClearQuery()
                            }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Limpiar búsqueda",
                                    tint = PlexohColors.TextSecondary
                                )
                            }
                        }
                        IconButton(onClick = ::submitSearch) {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = "Buscar",
                                tint = PlexohColors.ElectricCyan
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PlexohColors.ElectricCyan,
                    unfocusedBorderColor = PlexohColors.BorderSubtle,
                    focusedTextColor = PlexohColors.TextPrimary,
                    unfocusedTextColor = PlexohColors.TextPrimary,
                    cursorColor = PlexohColors.ElectricCyan
                )
            )

            // Selection Bar
            AnimatedVisibility(visible = selectedIds.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = PlexohColors.SurfaceCard,
                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "${selectedIds.size} seleccionados",
                            color = PlexohColors.ElectricCyan,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onAddSelectedToPlaylist,
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Text("A playlist", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { showBulkDownloadSelector = true },
                            colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan, contentColor = PlexohColors.OnCyan)
                        ) {
                            Text("Descargar", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Main Content
            if (isSearching) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                }
            } else if (results.isEmpty()) {
                GenresAndHistoryView(history, onSelectSuggestedQuery)
            } else {
                ResultsListView(
                    results = results,
                    isLoadingMore = isLoadingMore,
                    hasMoreResults = hasMoreResults,
                    playbackState = playbackState,
                    selectionMode = selectionMode || selectedIds.isNotEmpty(),
                    selectedIds = selectedIds,
                    onToggleSelection = onToggleSelection,
                    onPlayTrack = { onPlayTrack(results, it) },
                    onPlayPause = onTogglePlayback,
                    onDownload = { downloadTarget = it },
                    onAddToPlaylist = onAddToPlaylist,
                    onLoadMore = onLoadMore
                )
            }

            if (playbackState.currentTrack != null) {
                MusicMiniPlayerBar(
                    state = playbackState,
                    controller = playbackController
                )
            }
        }
    }

    // Format Selector Dialog for Single Track
    downloadTarget?.let { metadata ->
        MusicFormatSelectorDialog(
            title = metadata.title,
            onSelect = { format ->
                onDownload(metadata, format)
                downloadTarget = null
            },
            onDismiss = { downloadTarget = null }
        )
    }

    // Format Selector Dialog for Bulk
    if (showBulkDownloadSelector) {
        MusicFormatSelectorDialog(
            title = "Descarga en lote (${selectedIds.size})",
            onSelect = { format ->
                onDownloadSelected(format)
                showBulkDownloadSelector = false
            },
            onDismiss = { showBulkDownloadSelector = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenresAndHistoryView(history: List<String>, onSelect: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Explora géneros", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MUSIC_HUB_GENRES.forEach { genre ->
                FilterChip(
                    selected = false,
                    onClick = { onSelect(genre.query) },
                    label = { Text(genre.label) },
                    leadingIcon = { Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(16.dp)) }
                )
            }
        }

        if (history.isNotEmpty()) {
            Text("Búsquedas recientes", style = MaterialTheme.typography.titleMedium, color = PlexohColors.TextPrimary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                history.take(8).forEach { item ->
                    AssistChip(
                        onClick = { onSelect(item) },
                        label = { Text(item) },
                        leadingIcon = { Icon(Icons.Rounded.History, null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.ResultsListView(
    results: List<MediaMetadata>,
    isLoadingMore: Boolean,
    hasMoreResults: Boolean,
    playbackState: MusicPlaybackState,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelection: (MediaMetadata) -> Unit,
    onPlayTrack: (Int) -> Unit,
    onPlayPause: () -> Unit,
    onDownload: (MediaMetadata) -> Unit,
    onAddToPlaylist: (MediaMetadata) -> Unit,
    onLoadMore: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(results, key = { index, item -> "${item.sourceUrl}_$index" }) { index, item ->
            val isPlaying = playbackState.currentTrack?.sourceUrl == item.sourceUrl && playbackState.isPlaying
            val isSelected = item.sourceUrl in selectedIds
            
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = PlexohColors.SurfaceCard,
                border = BorderStroke(1.dp, if (isSelected) PlexohColors.ElectricCyan else PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth().combinedClickable(
                    onClick = { if (selectionMode) onToggleSelection(item) else onPlayTrack(index) },
                    onLongClick = { onToggleSelection(item) }
                )
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (selectionMode) {
                        Checkbox(checked = isSelected, onCheckedChange = { onToggleSelection(item) }, colors = CheckboxDefaults.colors(checkedColor = PlexohColors.ElectricCyan))
                    }
                    AsyncImage(model = item.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = PlexohColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.authorOrSite, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary, maxLines = 1)
                    }
                    IconButton(onClick = { if (playbackState.currentTrack?.sourceUrl == item.sourceUrl) onPlayPause() else onPlayTrack(index) }) {
                        Icon(if (isPlaying) Icons.Rounded.PauseCircleFilled else Icons.Rounded.PlayCircleFilled, null, tint = PlexohColors.ElectricCyan)
                    }
                    IconButton(onClick = { onDownload(item) }) {
                        Icon(Icons.Rounded.DownloadForOffline, null, tint = PlexohColors.TextSecondary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { onAddToPlaylist(item) }) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, tint = PlexohColors.TextSecondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        if (hasMoreResults) {
            item {
                TextButton(
                    onClick = onLoadMore,
                    enabled = !isLoadingMore,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLoadingMore) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = PlexohColors.ElectricCyan,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (isLoadingMore) "Cargando..." else "Mostrar más")
                }
            }
        }
    }
}

@Composable
private fun MusicFormatSelectorDialog(title: String, onSelect: (AudioQualityFormat) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlexohColors.SurfaceCard,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Selecciona el formato de audio:", style = MaterialTheme.typography.labelMedium, color = PlexohColors.TextSecondary)
                AudioQualityFormat.entries.filter { it != AudioQualityFormat.AAC && it != AudioQualityFormat.M4A }.forEach { format ->
                    Button(
                        onClick = { onSelect(format) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.SurfaceElevated, contentColor = PlexohColors.TextPrimary)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(format.label, fontWeight = FontWeight.Bold)
                            Text(format.bitrateHint, style = MaterialTheme.typography.labelSmall, color = PlexohColors.ElectricCyan)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
