package com.nexus.gamehub.ui.platforms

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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.theme.NexusColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

private data class Quad(val name: String, val description: String, val pkg: String, val url: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlatformsScreen(
    container: AppContainer,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val platformRows = remember {
        listOf(
            Quad("Steam", "Launch Steam Link to stream and browse your Steam library remotely.", "com.valvesoftware.steamlink", "https://play.google.com/store/apps/details?id=com.valvesoftware.steamlink"),
            Quad("Xbox", "Official Xbox app: remote play to your console and cloud gaming where available.", "com.microsoft.xboxone.smartglass", "https://play.google.com/store/apps/details?id=com.microsoft.xboxone.smartglass"),
            Quad("GeForce NOW", "NVIDIA's official cloud-streaming client for supported titles.", "com.nvidia.geforce.now", "https://play.google.com/store/apps/details?id=com.nvidia.geforce.now"),
            Quad("Epic Games", "No official Android remote-play client exists; use the Epic web store or install games via the Epic Games app.", "", "https://store.epicgames.com"),
            Quad("PlayStation", "Official PS Remote Play client streams your PS4/PS5 to Android.", "com.playstation.remoteplay", "https://play.google.com/store/apps/details?id=com.playstation.remoteplay"),
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Gaming Platforms", fontWeight = FontWeight.Bold) },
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
                        Icon(Icons.Filled.CheckCircle, null, tint = NexusColors.Green)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Nexus never asks for your platform passwords and never stores account " +
                                "credentials. Connections use the official apps below — tokens live only " +
                                "inside those apps.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            items(platformRows.size) { idx ->
                val (name, description, pkg, url) = platformRows[idx]
                val installed = remember(idx, pkg) { pkg.isNotBlank() && container.remoteIntegrations.isInstalled(pkg) }
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.SportsEsports, null, tint = NexusColors.Blue)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.Bold)
                            Text(
                                description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        when {
                            pkg.isNotBlank() && installed -> Button(onClick = { container.remoteIntegrations.launch(pkg) }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Open")
                            }
                            pkg.isNotBlank() -> FilledTonalButton(onClick = { container.remoteIntegrations.openUrl(url) }) {
                                Icon(Icons.Filled.Download, contentDescription = null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Install")
                            }
                            else -> FilledTonalButton(onClick = { container.remoteIntegrations.openUrl(url) }) {
                                Icon(Icons.Filled.Language, contentDescription = null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Web")
                            }
                        }
                    }
                }
            }

            item {
                CardSurface(modifier = Modifier) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.VideogameAsset, null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Installed Android games", fontWeight = FontWeight.Bold)
                            Text(
                                "Unified launcher for games installed on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = { onNavigate(Routes.ANDROID_GAMES) }) { Text("Open") }
                    }
                }
            }

            item {
                Text(
                    "Library listing via Steam/Epic APIs requires partner agreements that do not exist " +
                        "for third-party launchers — pretending otherwise would mean fake features. " +
                        "Artwork and metadata for your emulator library can be imported per game.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
