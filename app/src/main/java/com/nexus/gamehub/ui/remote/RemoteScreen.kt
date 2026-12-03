package com.nexus.gamehub.ui.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("47989") }
    var latency by remember { mutableStateOf<Long?>(null) }
    var testing by remember { mutableStateOf(false) }
    val downstream = remember { container.remoteIntegrations.downstreamKbps() }
    val metered = remember { container.remoteIntegrations.isMetered() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Remote Gaming", fontWeight = FontWeight.Bold) },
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
                Card {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CloudSync, null, tint = NexusColors.Cyan)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Streaming runs through the official clients below — Nexus launches them, " +
                                "keeps local emulation separate, and gives you real network diagnostics. " +
                                "No passwords, no accounts, no DRM bypassing.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            items(container.remoteIntegrations.apps.size) { idx ->
                val app = container.remoteIntegrations.apps[idx]
                val installed = remember(app.id) { container.remoteIntegrations.isInstalled(app.packageName) }
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.name, fontWeight = FontWeight.Bold)
                            Text(
                                app.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Requires: ${app.requiresHost}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (installed) {
                            Button(onClick = { container.remoteIntegrations.launch(app.packageName) }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Open")
                            }
                        } else {
                            FilledTonalButton(onClick = { container.remoteIntegrations.openUrl(app.installUrl) }) {
                                Icon(Icons.Filled.Download, contentDescription = null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Install")
                            }
                        }
                    }
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Wifi, null, tint = NexusColors.Blue)
                        Spacer(Modifier.width(8.dp))
                        Text("LAN diagnostics", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Host IP") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.width(110.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                testing = true
                                latency = null
                                scope.launch {
                                    latency = container.remoteIntegrations.tcpLatencyMs(host, port.toIntOrNull() ?: 0)
                                    testing = false
                                }
                            },
                            enabled = host.isNotBlank() && !testing,
                        ) { Text("Test latency") }
                        Text(
                            when {
                                testing -> "Testing…"
                                latency == null && host.isNotBlank() -> "Unreachable / refused"
                                latency != null -> "%.0f ms — ${if (latency!! < 20) "excellent" else if (latency!! < 50) "good" else "weak"}".format(latency)
                                else -> "Sunshine default port is 47989; Steam Remote Play uses 27036."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (latency != null && latency!! < 50) NexusColors.Green else NexusColors.Amber,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Link estimate", downstream?.let { "$it kbps down" } ?: "not reported")
                    InfoRow("Connection", if (metered) "metered network" else "unmetered")
                }
            }

            item {
                CardSurface {
                    Text("Host setup guidance", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "• Sunshine (open source) + Moonlight: install Sunshine on your gaming PC, pair " +
                            "this device in Moonlight, stream any game.\n" +
                        "• Steam Remote Play: enable Remote Play in Steam, then open Steam Link here.\n" +
                        "• Use 5 GHz Wi-Fi or Ethernet on both ends; latency above ~50 ms feels laggy.\n" +
                        "• Controller forwarding is handled by the official clients themselves.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
