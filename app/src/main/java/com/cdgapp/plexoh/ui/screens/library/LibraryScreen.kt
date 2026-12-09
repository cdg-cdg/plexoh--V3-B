package com.cdgapp.plexoh.ui.screens.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.domain.model.BiometricLockMode
import com.cdgapp.plexoh.domain.model.LibraryItem
import com.cdgapp.plexoh.domain.model.LibrarySortOrder
import com.cdgapp.plexoh.domain.model.MediaCategory
import com.cdgapp.plexoh.domain.model.PlatformFilter
import com.cdgapp.plexoh.domain.model.WatchLaterItem
import com.cdgapp.plexoh.ui.components.MediaPlayerDialog
import com.cdgapp.plexoh.ui.theme.PlexohColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    initialTab: LibraryFilterTab = LibraryFilterTab.ALL,
    onOpenBulkDownload: () -> Unit = {},
    onOpenBrowserForAuth: (String) -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val completedItems by viewModel.completedItems.collectAsStateWithLifecycle()
    val watchLaterItems by viewModel.watchLaterItems.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedPlatform by viewModel.selectedPlatform.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val biometricLockMode by viewModel.biometricLockMode.collectAsStateWithLifecycle()
    val biometricUnlocked by viewModel.biometricUnlocked.collectAsStateWithLifecycle()
    val storageSyncResult by viewModel.storageSyncResult.collectAsStateWithLifecycle()
    val isVerifyingStorage by viewModel.isVerifyingStorage.collectAsStateWithLifecycle()

    var playingItem by remember { mutableStateOf<LibraryItem?>(null) }
    var playingHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var playingPlaylist by remember { mutableStateOf<List<LibraryItem>>(emptyList()) }
    var playingIsRemoteStream by remember { mutableStateOf(false) }
    var selectedPlaylistFilter by remember { mutableStateOf("Todas") }

    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(initialTab) {
        if (initialTab != LibraryFilterTab.ALL) {
            viewModel.selectTab(initialTab)
        }
    }

    val isLocked = biometricLockMode == BiometricLockMode.LIBRARY_ONLY && !biometricUnlocked
    LaunchedEffect(isLocked) {
        if (isLocked && activity != null) {
            viewModel.unlockWithBiometric(activity) { err ->
                uiScope.launch { snackbarHostState.showSnackbar(err) }
            }
        }
    }

    if (isLocked) {
        BiometricLockGate(
            title = "Biblioteca protegida",
            subtitle = "Usa tu huella, rostro o PIN para acceder a tus descargas.",
            onUnlock = {
                activity?.let {
                    viewModel.unlockWithBiometric(it) { err ->
                        uiScope.launch { snackbarHostState.showSnackbar(err) }
                    }
                }
            }
        )
        return
    }

    val queryLower = searchQuery.trim().lowercase()
    val filteredCompleted = remember(completedItems, selectedTab, selectedPlatform, sortOrder, queryLower) {
        val list = completedItems.filter { item ->
            val matchesTab = when (selectedTab) {
                LibraryFilterTab.ALL -> true
                LibraryFilterTab.VIDEO -> item.category == MediaCategory.VIDEO
                LibraryFilterTab.MUSIC -> item.category == MediaCategory.AUDIO
                LibraryFilterTab.BATCHES -> item.isBatchItem || item.category == MediaCategory.BATCH
                LibraryFilterTab.WATCH_LATER -> false
            }
            val matchesPlatform = selectedPlatform.key == null ||
                item.platform.equals(selectedPlatform.key, ignoreCase = true)
            val matchesSearch = queryLower.isEmpty() ||
                item.title.lowercase().contains(queryLower) ||
                item.resolutionOrCodec.lowercase().contains(queryLower) ||
                item.platform.lowercase().contains(queryLower)
            matchesTab && matchesPlatform && matchesSearch
        }
        when (sortOrder) {
            LibrarySortOrder.RECENT -> list.sortedByDescending { it.createdAtMillis }
            LibrarySortOrder.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            LibrarySortOrder.DURATION_DESC -> list.sortedByDescending { it.durationSeconds }
        }
    }

    val distinctPlaylists = remember(watchLaterItems) {
        listOf("Todas") + watchLaterItems.map { it.playlistName }.distinct()
    }

    val filteredWatchLater = remember(watchLaterItems, selectedPlaylistFilter, selectedPlatform, queryLower) {
        watchLaterItems.filter { item ->
            val matchesPlaylist = selectedPlaylistFilter == "Todas" || item.playlistName == selectedPlaylistFilter
            val matchesPlatform = selectedPlatform.key == null ||
                item.platform.equals(selectedPlatform.key, ignoreCase = true)
            val matchesQuery = queryLower.isEmpty() ||
                item.title.lowercase().contains(queryLower) ||
                item.protocol.lowercase().contains(queryLower) ||
                item.playlistName.lowercase().contains(queryLower)
            matchesPlaylist && matchesPlatform && matchesQuery
        }
    }

    fun watchLaterToLibraryItem(item: WatchLaterItem): LibraryItem {
        val isAudio = item.protocol.contains("MP3", true) ||
            item.protocol.contains("M4A", true) ||
            item.protocol.contains("AAC", true)
        return LibraryItem(
            id = item.id,
            title = item.title,
            category = if (isAudio) MediaCategory.AUDIO else MediaCategory.VIDEO,
            resolutionOrCodec = item.resolution ?: item.protocol,
            sizeLabel = item.protocol,
            sizeBytes = 0L,
            filePath = item.streamUrl,
            createdAtMillis = item.addedAtMillis,
            sourceUrl = item.streamUrl,
            platform = item.platform,
            durationSeconds = item.durationSeconds
        )
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(PlexohColors.Background)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Biblioteca",
                        style = MaterialTheme.typography.headlineMedium,
                        color = PlexohColors.TextPrimary
                    )
                    OutlinedButton(
                        onClick = { viewModel.verifyStorage(pruneMissing = false) },
                        enabled = !isVerifyingStorage,
                        modifier = Modifier.testTag("library_verify_storage_btn"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        if (isVerifyingStorage) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Storage, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Verificar disco", style = MaterialTheme.typography.labelMedium)
                    }
                }

                storageSyncResult?.let { syncResult ->
                    StorageSyncBanner(
                        result = syncResult,
                        onPruneMissing = { viewModel.verifyStorage(pruneMissing = true) },
                        onDismiss = viewModel::dismissStorageSyncResult
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = viewModel::onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input"),
                    singleLine = true,
                    placeholder = { Text("Buscar archivos, plataforma o listas...", color = PlexohColors.TextSecondary) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = PlexohColors.ElectricCyan) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                Icon(Icons.Rounded.Close, "Limpiar búsqueda", tint = PlexohColors.TextSecondary)
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PlexohColors.ElectricCyan,
                        unfocusedBorderColor = PlexohColors.BorderSubtle,
                        focusedContainerColor = PlexohColors.SurfaceCard,
                        unfocusedContainerColor = PlexohColors.SurfaceCard,
                        focusedTextColor = PlexohColors.TextPrimary,
                        unfocusedTextColor = PlexohColors.TextPrimary
                    )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlatformFilter.entries.forEach { platform ->
                        FilterChip(
                            selected = selectedPlatform == platform,
                            onClick = { viewModel.selectPlatform(platform) },
                            label = { Text(platform.label) },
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

            val tabs = LibraryFilterTab.entries
            val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)

            ScrollableTabRow(
                selectedTabIndex = selectedIndex,
                containerColor = PlexohColors.Background,
                contentColor = PlexohColors.ElectricCyan,
                edgePadding = 16.dp,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedIndex]),
                        color = PlexohColors.ElectricCyan
                    )
                }
            ) {
                tabs.forEach { tab ->
                    val labelText = if (tab == LibraryFilterTab.WATCH_LATER && watchLaterItems.isNotEmpty()) {
                        "${tab.label} (${watchLaterItems.size})"
                    } else {
                        tab.label
                    }
                    Tab(
                        selected = tab == selectedTab,
                        onClick = { viewModel.selectTab(tab) },
                        text = {
                            Text(
                                text = labelText,
                                fontWeight = if (tab == selectedTab) FontWeight.Bold else FontWeight.Medium,
                                color = if (tab == selectedTab) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                    )
                }
            }

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWide = maxWidth >= 600.dp

                if (selectedTab == LibraryFilterTab.WATCH_LATER) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (distinctPlaylists.size > 2) {
                            item(key = "wl_playlists") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    distinctPlaylists.forEach { playlistName ->
                                        FilterChip(
                                            selected = selectedPlaylistFilter == playlistName,
                                            onClick = { selectedPlaylistFilter = playlistName },
                                            label = { Text(playlistName) },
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
                        if (filteredWatchLater.isNotEmpty()) {
                            item(key = "play_all_wl") {
                                Button(
                                    onClick = {
                                        val asPlaylist = filteredWatchLater.map(::watchLaterToLibraryItem)
                                        playingPlaylist = asPlaylist
                                        playingHeaders = filteredWatchLater.first().headers
                                        playingIsRemoteStream = true
                                        playingItem = asPlaylist.first()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PlexohColors.ElectricCyan,
                                        contentColor = PlexohColors.OnCyan
                                    )
                                ) {
                                    Icon(Icons.Rounded.PlaylistPlay, null, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Reproducir lista (${filteredWatchLater.size})", fontWeight = FontWeight.Bold)
                                }
                            }

                            items(filteredWatchLater, key = { "wl_${it.id}" }) { wlItem ->
                                WatchLaterCard(
                                    item = wlItem,
                                    onPlay = {
                                        playingPlaylist = emptyList()
                                        playingHeaders = wlItem.headers
                                        playingIsRemoteStream = true
                                        playingItem = watchLaterToLibraryItem(wlItem)
                                    },
                                    onDownload = {
                                        viewModel.downloadWatchLaterItem(wlItem)
                                        uiScope.launch { snackbarHostState.showSnackbar("Descarga iniciada: ${wlItem.title}") }
                                    },
                                    onDelete = { viewModel.deleteWatchLaterItem(wlItem.id) }
                                )
                            }
                        } else {
                            item(key = "empty_wl") {
                                EmptyLibraryCard("Tu lista de Ver Después está vacía. Guarda flujos desde el Navegador o Cola de Captura para verlos sin descargar.")
                            }
                        }
                    }
                } else if (isWide && activeDownloads.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        LazyColumn(
                            modifier = Modifier.weight(0.42f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "active_header_wide") {
                                Text(
                                    text = "Descargando (${activeDownloads.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PlexohColors.ElectricCyan
                                )
                            }
                            items(activeDownloads, key = { "active_wide_${it.downloadId}" }) { download ->
                                ActiveDownloadCard(
                                    download = download,
                                    onPause = { viewModel.pauseDownload(download.downloadId) },
                                    onRetry = { viewModel.retryDownload(download.downloadId) },
                                    onRetryAlternateEngine = { viewModel.retryWithAlternateEngine(download.downloadId) },
                                    onOpenLogin = onOpenBrowserForAuth,
                                    onCancel = { viewModel.cancelDownload(download.downloadId) }
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(0.58f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "sort_row_wide") {
                                CompletedHeaderAndSortRow(
                                    count = filteredCompleted.size,
                                    sortOrder = sortOrder,
                                    onSelectSort = viewModel::setSortOrder,
                                    canPlayAll = filteredCompleted.size > 1,
                                    onPlayAll = {
                                        playingPlaylist = filteredCompleted
                                        playingHeaders = emptyMap()
                                        playingIsRemoteStream = false
                                        playingItem = filteredCompleted.first()
                                    }
                                )
                            }
                            if (filteredCompleted.isEmpty()) {
                                item(key = "empty_completed_wide") {
                                    EmptyLibraryCard("No hay archivos descargados en esta vista.")
                                }
                            } else {
                                items(filteredCompleted, key = { "completed_wide_${it.id}" }) { item ->
                                    LibraryItemCard(
                                        item = item,
                                        onClick = {
                                            playingPlaylist = filteredCompleted
                                            playingHeaders = emptyMap()
                                            playingIsRemoteStream = false
                                            playingItem = item
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (selectedTab == LibraryFilterTab.BATCHES) {
                            item(key = "bulk_shortcut") {
                                OutlinedButton(
                                    onClick = onOpenBulkDownload,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PlexohColors.ElectricCyan)
                                ) {
                                    Icon(Icons.Rounded.DownloadForOffline, null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Abrir Descarga Masiva (.txt y lotes)", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (activeDownloads.isNotEmpty()) {
                            item(key = "active_header_narrow") {
                                Text(
                                    text = "Descargando (${activeDownloads.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PlexohColors.ElectricCyan
                                )
                            }
                            items(activeDownloads, key = { "active_${it.downloadId}" }) { download ->
                                ActiveDownloadCard(
                                    download = download,
                                    onPause = { viewModel.pauseDownload(download.downloadId) },
                                    onRetry = { viewModel.retryDownload(download.downloadId) },
                                    onRetryAlternateEngine = { viewModel.retryWithAlternateEngine(download.downloadId) },
                                    onOpenLogin = onOpenBrowserForAuth,
                                    onCancel = { viewModel.cancelDownload(download.downloadId) }
                                )
                            }
                        }

                        item(key = "completed_header") {
                            Spacer(modifier = Modifier.height(4.dp))
                            CompletedHeaderAndSortRow(
                                count = filteredCompleted.size,
                                sortOrder = sortOrder,
                                onSelectSort = viewModel::setSortOrder,
                                canPlayAll = filteredCompleted.size > 1,
                                onPlayAll = {
                                    playingPlaylist = filteredCompleted
                                    playingHeaders = emptyMap()
                                    playingIsRemoteStream = false
                                    playingItem = filteredCompleted.first()
                                }
                            )
                        }

                        if (filteredCompleted.isEmpty()) {
                            item(key = "empty_completed_narrow") {
                                EmptyLibraryCard("No hay archivos descargados en esta vista.")
                            }
                        } else {
                            items(filteredCompleted, key = { "completed_${it.id}" }) { item ->
                                LibraryItemCard(
                                    item = item,
                                    onClick = {
                                        playingPlaylist = filteredCompleted
                                        playingHeaders = emptyMap()
                                        playingIsRemoteStream = false
                                        playingItem = item
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val itemToPlay = playingItem
    if (itemToPlay != null) {
        MediaPlayerDialog(
            item = itemToPlay,
            headers = playingHeaders,
            playlist = playingPlaylist,
            allowExternalShare = !playingIsRemoteStream,
            onDismiss = { playingItem = null },
            onError = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }
}

@Composable
private fun CompletedHeaderAndSortRow(
    count: Int,
    sortOrder: LibrarySortOrder,
    onSelectSort: (LibrarySortOrder) -> Unit,
    canPlayAll: Boolean,
    onPlayAll: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Archivos descargados ($count)",
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary
            )
            if (canPlayAll) {
                OutlinedButton(
                    onClick = onPlayAll,
                    modifier = Modifier.testTag("library_play_all_btn"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.PlaylistPlay, null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reproducir todo", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LibrarySortOrder.entries.forEach { order ->
                FilterChip(
                    selected = sortOrder == order,
                    onClick = { onSelectSort(order) },
                    label = { Text(order.label) },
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

@Composable
private fun EmptyLibraryCard(message: String) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
        border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = PlexohColors.TextSecondary,
            modifier = Modifier.padding(20.dp)
        )
    }
}
