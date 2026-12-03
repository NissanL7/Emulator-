package com.nexus.gamehub.ui.home

import android.view.InputDevice
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.GetApp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VideogameAsset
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.data.db.GameEntity
import com.nexus.gamehub.data.perf.PerfSample
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.GameCard
import com.nexus.gamehub.ui.components.pressScale
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.PlatformBadge
import com.nexus.gamehub.ui.components.SectionHeader
import com.nexus.gamehub.ui.components.formatBytes
import com.nexus.gamehub.ui.theme.NexusColors
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    container: AppContainer,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val recent by container.gameRepository.observeRecent(8).collectAsState(initial = emptyList())
    val favorites by container.gameRepository.observeFavorites().collectAsState(initial = emptyList())
    val all by container.gameRepository.observeAll().collectAsState(initial = emptyList())
    val profile = remember { container.deviceProfile }
    var perf by remember { mutableStateOf<PerfSample?>(null) }
    val androidGames = remember { container.installedGames.listGames() }
    val deviceCount = remember { android.view.InputDevice.getDeviceIds().size }

    LaunchedEffect(Unit) {
        runCatching { perf = container.performanceMonitor.sample(250) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("NEXUS", fontWeight = FontWeight.Black, color = NexusColors.Blue)
                        Text("GAME HUB", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (recent.isNotEmpty()) {
                item { SectionHeader("Recently played") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recent, key = { it.id }) { game ->
                            GameCard(game, onClick = { onNavigate(Routes.game(game.id)) })
                        }
                    }
                }
            }

            if (favorites.isNotEmpty()) {
                item { SectionHeader("Favorites") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(favorites, key = { it.id }) { game ->
                            GameCard(game, onClick = { onNavigate(Routes.game(game.id)) })
                        }
                    }
                }
            }

            if (all.size > recent.size) {
                item { SectionHeader("Recently added") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(all.take(8), key = { "added${it.id}" }) { game ->
                            GameCard(game, onClick = { onNavigate(Routes.game(game.id)) })
                        }
                    }
                }
            }

            item { SectionHeader("Quick actions") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = { onNavigate(Routes.IMPORTS) }) {
                        Icon(Icons.Filled.GetApp, contentDescription = null, Modifier.height(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import ROMs")
                    }
                    FilledTonalButton(onClick = { onNavigate(Routes.PC) }) {
                        Icon(Icons.Filled.Computer, contentDescription = null, Modifier.height(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("PC Compat")
                    }
                    FilledTonalButton(onClick = { onNavigate(Routes.REMOTE) }) {
                        Icon(Icons.Filled.CloudSync, contentDescription = null, Modifier.height(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remote")
                    }
                }
            }

            if (androidGames.isNotEmpty()) {
                item { SectionHeader("Installed Android games", trailing = {
                    Text("View all", color = NexusColors.Blue, modifier = Modifier.clickable { onNavigate(Routes.ANDROID_GAMES) })
                }) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(androidGames.take(10), key = { "pkg_${it.packageName}" }) { app ->
                            val tileInteraction = remember { MutableInteractionSource() }
                            Card(
                                onClick = { container.installedGames.launch(app.packageName) },
                                modifier = Modifier.width(150.dp).pressScale(tileInteraction),
                                interactionSource = tileInteraction,
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = NexusColors.Blue)
                                    Spacer(Modifier.height(6.dp))
                                    Text(app.label, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }

            item { SectionHeader("Emulated systems") }
            item {
                CardSurface {
                    CoreRegistry.systems.take(9).forEach { system ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Icon(
                                when (system.status.name) {
                                    "WORKING" -> Icons.Filled.VideogameAsset
                                    else -> Icons.Filled.SportsEsports
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(22.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(system.displayName, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            PlatformBadge(system.status.name, system.status.name)
                        }
                    }
                    Text(
                        "Full catalog with honest statuses on the Emulator screen.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            item { SectionHeader("Device & performance") }
            item {
                CardSurface(modifier = Modifier.clickable { onNavigate(Routes.PERFORMANCE) }) {
                    InfoRow("Device", "${profile.manufacturer} ${profile.model}")
                    InfoRow("Profile", profile.tierLabel)
                    InfoRow("RAM", "${profile.totalRamMb / 1024} GB total")
                    perf?.let {
                        it.cpuPercent?.let { cpu -> InfoRow("CPU load", "%.0f%%".format(cpu)) }
                        it.batteryPercent?.let { bat -> InfoRow("Battery", "$bat%") }
                        it.storageFreeMb.takeIf { it > 0 }?.let { free -> InfoRow("Free storage", formatBytes(free * 1024 * 1024)) }
                    }
                }
            }

            item {
                CardSurface(modifier = Modifier.clickable { onNavigate(Routes.CONTROLLERS) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Gamepad, contentDescription = null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(10.dp))
                        Text("$deviceCount input device(s) connected", modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.Bolt, contentDescription = null, tint = NexusColors.Cyan)
                        Text("Controllers", color = NexusColors.Blue)
                    }
                }
            }

            item { SectionHeader("Session") }
            item {
                CardSurface(modifier = Modifier.clickable { onNavigate(Routes.PERFORMANCE) }) {
                    InfoRow("Live FPS", "See Performance during active emulation")
                    InfoRow("Frame pacing", "Display-timed (withFrameNanos)")
                }
            }
        }
    }
}
