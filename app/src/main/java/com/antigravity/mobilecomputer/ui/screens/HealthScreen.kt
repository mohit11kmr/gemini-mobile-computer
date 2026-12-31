package com.antigravity.mobilecomputer.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.mobilecomputer.ui.HealthUiState
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthScreen(
    state: HealthUiState,
    onRefresh: () -> Unit,
    onDiagnoseWithGemini: () -> Unit,
    onOpenSettingsPage: (String) -> Unit,
    onAppFilterChange: (String) -> Unit,
    onOpenApp: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Phone Health",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    val deviceLabel = state.health?.let {
                        "${it.deviceModel} • Android ${it.androidVersion}"
                    } ?: "Live hardware & app telemetry"
                    Text(
                        text = deviceLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalIconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        }

        // AI Diagnostics Hero Banner
        item {
            Surface(
                onClick = onDiagnoseWithGemini,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ask Gemini to Diagnose Phone",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Analyze battery health, thermal load, free RAM & network issues",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }

        // 2x2 Bento Telemetry Grid
        item {
            val h = state.health
            val sr = state.storageRam
            val net = state.network

            val batteryFrac = h?.let { (it.batteryPercent / 100f).coerceIn(0f, 1f) }
            val ramUsedFrac = sr?.takeIf { it.ramTotalMb > 0 }?.let {
                ((it.ramTotalMb - it.ramFreeMb).toFloat() / it.ramTotalMb.toFloat()).coerceIn(0f, 1f)
            }
            val storageUsedFrac = sr?.takeIf { it.storageTotalMb > 0 }?.let {
                ((it.storageTotalMb - it.storageFreeMb).toFloat() / it.storageTotalMb.toFloat()).coerceIn(0f, 1f)
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryGridCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.BatteryChargingFull,
                        title = "Battery",
                        value = h?.let { "${it.batteryPercent}%" } ?: "--",
                        subtitle = h?.let { "${it.chargeSource} • ${it.temperatureCelsius}°C" } ?: "Loading...",
                        progress = batteryFrac,
                        accent = if ((h?.batteryPercent ?: 100) <= 20) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                    )
                    TelemetryGridCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Memory,
                        title = "Free RAM",
                        value = sr?.let { String.format(Locale.US, "%.1f GB", it.ramFreeMb / 1024.0) } ?: "--",
                        subtitle = sr?.let {
                            "of ${String.format(Locale.US, "%.1f GB", it.ramTotalMb / 1024.0)} • ${if (it.isLowMemory) "Low" else "Healthy"}"
                        } ?: "Loading...",
                        progress = ramUsedFrac,
                        accent = if (sr?.isLowMemory == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryGridCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Storage,
                        title = "Free Storage",
                        value = sr?.let { String.format(Locale.US, "%.1f GB", it.storageFreeMb / 1024.0) } ?: "--",
                        subtitle = sr?.let {
                            "of ${String.format(Locale.US, "%.0f GB", it.storageTotalMb / 1024.0)} total"
                        } ?: "Loading...",
                        progress = storageUsedFrac,
                        accent = if ((storageUsedFrac ?: 0f) > 0.88f) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                    )
                    TelemetryGridCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Wifi,
                        title = "Network",
                        value = net?.transport ?: "--",
                        subtitle = net?.let {
                            if (it.isConnected && it.hasValidatedInternet) "${it.downstreamKbps / 1000} Mbps • Online"
                            else if (it.isConnected) "Connected (Limited)"
                            else "Offline"
                        } ?: "Loading...",
                        progress = if (net?.hasValidatedInternet == true) 1f else 0.15f,
                        accent = if (net?.hasValidatedInternet == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
                    )
                }
            }
        }

        // Quick Android Settings
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Quick Android Settings",
                    style = MaterialTheme.typography.titleMedium
                )
                val quickPages = listOf(
                    "wifi" to "Wi-Fi",
                    "bluetooth" to "Bluetooth",
                    "battery" to "Battery",
                    "storage" to "Storage",
                    "apps" to "Apps",
                    "accessibility" to "Accessibility",
                    "display" to "Display",
                    "developer" to "Developer"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickPages.forEach { (key, label) ->
                        OutlinedButton(
                            onClick = { onOpenSettingsPage(key) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp).padding(end = 4.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(label, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Installed Apps Header & Filter
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Installed Apps (${state.apps.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedTextField(
                    value = state.appFilter,
                    onValueChange = onAppFilterChange,
                    placeholder = { Text("Search installed apps...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.appFilter.isNotEmpty()) {
                            IconButton(onClick = { onAppFilterChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        }

        items(state.apps.take(80), key = { it.packageName }) { app ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = app.appName.firstOrNull()?.uppercase() ?: "A",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = app.appName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = app.packageName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = { onOpenApp(app.packageName) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Text("Open")
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryGridCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    subtitle: String,
    progress: Float?,
    accent: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = accent
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = accent,
                    trackColor = MaterialTheme.colorScheme.surface,
                    strokeCap = StrokeCap.Round
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
