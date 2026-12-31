package com.antigravity.mobilecomputer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.mobilecomputer.ui.HealthUiState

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
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Phone Health & Tools",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        }

        item {
            Button(
                onClick = onDiagnoseWithGemini,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Ask Gemini to Diagnose Phone")
            }
        }

        item {
            val h = state.health
            val sr = state.storageRam
            val net = state.network

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard(
                    icon = Icons.Default.BatteryChargingFull,
                    title = "Battery & Thermal",
                    value = if (h != null) "${h.batteryPercent}% (${h.chargeSource})" else "Loading...",
                    subtitle = if (h != null) "${h.temperatureCelsius}°C • Health: ${h.batteryHealth} • Thermal: ${h.thermalStatus}" else ""
                )
                MetricCard(
                    icon = Icons.Default.Memory,
                    title = "RAM (Memory)",
                    value = if (sr != null) "${sr.ramFreeMb} MB free / ${sr.ramTotalMb} MB" else "Loading...",
                    subtitle = if (sr != null) "Low memory warning: ${if (sr.isLowMemory) "Yes" else "No"}" else ""
                )
                MetricCard(
                    icon = Icons.Default.Storage,
                    title = "Internal Storage",
                    value = if (sr != null) "${"%.1f".format(sr.storageFreeMb / 1024.0)} GB free / ${"%.1f".format(sr.storageTotalMb / 1024.0)} GB" else "Loading...",
                    subtitle = if (h != null) "${h.deviceModel} • Android ${h.androidVersion} (API ${h.sdkInt})" else ""
                )
                MetricCard(
                    icon = Icons.Default.Wifi,
                    title = "Network",
                    value = if (net != null) "${net.transport} • ${if (net.hasValidatedInternet) "Internet OK" else "Limited/Offline"}" else "Loading...",
                    subtitle = if (net != null && net.isConnected) "Down: ${net.downstreamKbps / 1000} Mbps • Metered: ${if (net.isMetered) "Yes" else "No"}" else ""
                )
            }
        }

        item {
            Text(
                text = "Quick Android Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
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
                    OutlinedButton(onClick = { onOpenSettingsPage(key) }) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text(label)
                    }
                }
            }
        }

        item {
            Text(
                text = "Installed Apps (${state.apps.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp)
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = state.appFilter,
                onValueChange = onAppFilterChange,
                label = { Text("Search apps...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }

        items(state.apps.take(80), key = { it.packageName }) { app ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.appName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            app.packageName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { onOpenApp(app.packageName) }) {
                        Text("Open")
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    icon: ImageVector,
    title: String,
    value: String,
    subtitle: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
