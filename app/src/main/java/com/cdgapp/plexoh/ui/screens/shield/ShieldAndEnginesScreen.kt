package com.cdgapp.plexoh.ui.screens.shield

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldAndEnginesScreen(onBack: () -> Unit, viewModel: ShieldViewModel = hiltViewModel()) {
    val shieldConfig by viewModel.shieldConfig.collectAsStateWithLifecycle()
    val filterStats by viewModel.filterStats.collectAsStateWithLifecycle()
    val extractorStatus by viewModel.extractorStatus.collectAsStateWithLifecycle()
    val allowlistedHosts by viewModel.allowlistedHosts.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.loadFilterFile(uri.toString())
        }
    }

    LaunchedEffect(uiState.feedbackBanner) {
        val banner = uiState.feedbackBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(banner)
        viewModel.dismissBanner()
    }

    Scaffold(
        containerColor = PlexohColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Escudo y Motores",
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionTitle(
                icon = Icons.Rounded.Shield,
                title = "Protección de Navegación"
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PlexohColors.SurfaceCard),
                border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ShieldToggleRow(
                        title = "Bloquear Anuncios",
                        subtitle = "Filtra hosts publicitarios y rastreadores dinámicos",
                        checked = shieldConfig.blockAds,
                        onCheckedChange = viewModel::setBlockAds
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Popups Emergentes",
                        subtitle = "Impide ventanas emergentes sin interacción real",
                        checked = shieldConfig.blockPopups,
                        onCheckedChange = viewModel::setBlockPopups
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Pestañas en Segundo Plano",
                        subtitle = "Evita aperturas ocultas o tab-unders",
                        checked = shieldConfig.blockBackgroundTabs,
                        onCheckedChange = viewModel::setBlockBackgroundTabs
                    )
                    HorizontalDivider(color = PlexohColors.BorderSubtle)
                    ShieldToggleRow(
                        title = "Bloquear Redirecciones por Clic",
                        subtitle = "Detiene desvíos forzados y esquemas externos (desactívalo para permitir redirecciones manuales)",
                        checked = shieldConfig.blockClickRedirects,
                        onCheckedChange = viewModel::setBlockClickRedirects
                    )
                }
            }

            SectionTitle(
                icon = Icons.Rounded.SystemUpdateAlt,
                title = "Motores Independientes (Hot-Swap)"
            )

            // Independent Extractor Engine Update Card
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = extractorStatus.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexohColors.TextPrimary
                    )
                    Text(
                        text = "Versión actual: ${extractorStatus.version} • ${extractorStatus.lastUpdatedLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextSecondary
                    )
                    Button(
                        onClick = viewModel::updateExtractorEngine,
                        enabled = !extractorStatus.isUpdating,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PlexohColors.ElectricCyan,
                            contentColor = PlexohColors.OnCyan
                        )
                    ) {
                        if (extractorStatus.isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.OnCyan
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Actualizar Motor Extractor",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Independent Filter Lists Update Card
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = null,
                            tint = PlexohColors.ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Listas de Filtros Dinámicos",
                            style = MaterialTheme.typography.titleMedium,
                            color = PlexohColors.TextPrimary
                        )
                    }

                    Text(
                        text = "Hosts cargados: ${filterStats.loadedHostRules} • Patrones redirección: ${filterStats.loadedRedirectPatterns}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexohColors.TextSecondary
                    )
                    Text(
                        text = "Origen: ${filterStats.activeSourceLabel} (${filterStats.lastUpdatedLabel})",
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexohColors.TextSecondary
                    )

                    OutlinedTextField(
                        value = uiState.customFilterUrl,
                        onValueChange = viewModel::onCustomFilterUrlChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("URL de lista externa (opcional)") },
                        placeholder = { Text("https://.../hosts.txt") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PlexohColors.ElectricCyan,
                            unfocusedBorderColor = PlexohColors.BorderSubtle,
                            focusedLabelColor = PlexohColors.ElectricCyan,
                            unfocusedLabelColor = PlexohColors.TextSecondary,
                            focusedTextColor = PlexohColors.TextPrimary,
                            unfocusedTextColor = PlexohColors.TextPrimary
                        )
                    )

                    OutlinedButton(
                        onClick = viewModel::updateFilterLists,
                        enabled = !filterStats.isUpdating,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, PlexohColors.ElectricCyan),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = PlexohColors.ElectricCyan
                        )
                    ) {
                        if (filterStats.isUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = PlexohColors.ElectricCyan
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Actualizar Listas de Filtros",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                filePickerLauncher.launch(arrayOf("text/plain", "application/json", "*/*"))
                            },
                            enabled = !filterStats.isUpdating,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextPrimary
                            )
                        ) {
                            Text(text = "Cargar .txt / .json")
                        }
                        OutlinedButton(
                            onClick = viewModel::resetDefaultFilters,
                            enabled = !filterStats.isUpdating,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = PlexohColors.TextSecondary
                            )
                        ) {
                            Text(text = "Restaurar base")
                        }
                    }
                }
            }

            SectionTitle(
                icon = Icons.Rounded.CheckCircle,
                title = "Sitios Permitidos (Lista Blanca)"
            )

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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Los dominios agregados omiten el bloqueo de anuncios y redirecciones en el navegador.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.manualAllowlistHost,
                            onValueChange = viewModel::onManualAllowlistHostChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("shield_allowlist_input"),
                            singleLine = true,
                            label = { Text("Dominio (ej. ejemplo.com)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PlexohColors.ElectricCyan,
                                unfocusedBorderColor = PlexohColors.BorderSubtle,
                                focusedLabelColor = PlexohColors.ElectricCyan,
                                unfocusedLabelColor = PlexohColors.TextSecondary,
                                focusedTextColor = PlexohColors.TextPrimary,
                                unfocusedTextColor = PlexohColors.TextPrimary
                            )
                        )
                        Button(
                            onClick = viewModel::addAllowlistHost,
                            modifier = Modifier.testTag("shield_allowlist_add_btn"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlexohColors.ElectricCyan,
                                contentColor = PlexohColors.OnCyan
                            )
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Agregar dominio")
                        }
                    }

                    if (allowlistedHosts.isEmpty()) {
                        Text(
                            text = "No hay sitios en la lista blanca.",
                            style = MaterialTheme.typography.labelMedium,
                            color = PlexohColors.TextSecondary
                        )
                    } else {
                        allowlistedHosts.forEach { host ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = host,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexohColors.TextPrimary
                                )
                                IconButton(
                                    onClick = { viewModel.removeAllowlistHost(host) },
                                    modifier = Modifier.testTag("shield_allowlist_remove_$host")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Quitar $host",
                                        tint = PlexohColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PlexohColors.ElectricCyan,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = PlexohColors.ElectricCyan
        )
    }
}

@Composable
private fun ShieldToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = PlexohColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = PlexohColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PlexohColors.OnCyan,
                checkedTrackColor = PlexohColors.ElectricCyan,
                uncheckedThumbColor = PlexohColors.TextSecondary,
                uncheckedTrackColor = PlexohColors.SurfaceElevated
            )
        )
    }
}
