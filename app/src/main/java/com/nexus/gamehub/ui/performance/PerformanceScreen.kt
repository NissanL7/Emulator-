package com.nexus.gamehub.ui.performance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.data.perf.LiveMetrics
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.formatBytes
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerformanceScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
) {
    val sample by remember { container.performanceMonitor.observe() }.collectAsState(initial = null)
    val sessionFps by LiveMetrics.sessionFps.collectAsState()
    val sessionGame by LiveMetrics.sessionGame.collectAsState()
    val perfMode by container.settings.perfMode.collectAsState()
    val profile = remember { container.deviceProfile }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Performance", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Speed, null, tint = NexusColors.Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Live session", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    }
                    val fps = sessionFps
                    if (fps == null) {
                        Text(
                            "No active emulation session. FPS is measured from real display frame pacing " +
                                "(withFrameNanos) and shown here only while a game is running — Nexus never " +
                                "invents numbers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    } else {
                        InfoRow("Game", sessionGame ?: "unknown")
                        InfoRow("Measured FPS", "%.1f".format(fps), valueColor = NexusColors.Green)
                    }
                }
            }

            item {
                val s = sample
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Memory, null, tint = NexusColors.Blue)
                        Spacer(Modifier.width(8.dp))
                        Text("CPU (via /proc/stat deltas)", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (s == null || s.cpuPercent == null) {
                        Text("Sampling…", style = MaterialTheme.typography.bodySmall)
                    } else {
                        InfoRow("Overall", "%.0f%%".format(s.cpuPercent))
                        s.perCore.forEachIndexed { idx, pct ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                Text("core $idx", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(56.dp))
                                LinearProgressIndicator(
                                    progress = { pct / 100f },
                                    modifier = Modifier.weight(1f).height(6.dp),
                                )
                                Text(" %.0f%%".format(pct), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            item {
                val s = sample
                CardSurface {
                    Text("Memory", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    if (s == null) {
                        Text("Sampling…", style = MaterialTheme.typography.bodySmall)
                    } else {
                        val used = (s.memTotalMb - s.memAvailMb).coerceAtLeast(0)
                        InfoRow("Used / total", "$used MB / ${s.memTotalMb} MB")
                        LinearProgressIndicator(
                            progress = { used.toFloat() / s.memTotalMb.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                        )
                        s.appPssMb?.let { InfoRow("Nexus app memory (PSS)", "%.1f MB".format(it)) }
                        if (s.memLow) {
                            Text(
                                "System is in a low-memory state — consider closing background apps.",
                                color = NexusColors.Amber,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            item {
                val s = sample
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bolt, null, tint = NexusColors.Green)
                        Spacer(Modifier.width(8.dp))
                        Text("Battery & thermal", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (s == null) {
                        Text("Sampling…", style = MaterialTheme.typography.bodySmall)
                    } else {
                        InfoRow("Battery", s.batteryPercent?.let { "$it%" } ?: "not reported")
                        InfoRow("Temperature", s.batteryTempC?.let { "%.1f °C".format(it) } ?: "not reported")
                        InfoRow("Current draw", s.batteryCurrentMa?.let { "$it mA" } ?: "not reported")
                        val thermal = s.thermalStatus
                        InfoRow(
                            "Thermal status",
                            if (thermal == null) "requires Android 10+" else container.performanceMonitor.thermalNames.getOrElse(thermal) { "unknown" },
                            valueColor = when {
                                thermal == null -> null
                                thermal <= 1 -> NexusColors.Green
                                thermal <= 2 -> NexusColors.Amber
                                else -> NexusColors.Red
                            },
                        )
                    }
                }
            }

            item {
                val s = sample
                CardSurface {
                    Text("Storage & uptime", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    if (s == null) {
                        Text("Sampling…", style = MaterialTheme.typography.bodySmall)
                    } else {
                        InfoRow("Free storage", formatBytes(s.storageFreeMb * 1024 * 1024))
                        InfoRow("Total storage", formatBytes(s.storageTotalMb * 1024 * 1024))
                        val bootTime = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(s.uptimeMs))
                        InfoRow("Device booted", bootTime)
                    }
                }
            }

            item {
                CardSurface {
                    Text("Performance profile", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Device tier: ${profile.tierLabel}. Profiles steer defaults for speed and " +
                            "render scaling; hardware limits are respected — they cannot be bypassed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Low", "Balanced", "Quality").forEachIndexed { idx, label ->
                            FilterChip(
                                selected = perfMode == idx,
                                onClick = { container.appScope.launch { container.settings.setPerfMode(idx) } },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }
    }
}
