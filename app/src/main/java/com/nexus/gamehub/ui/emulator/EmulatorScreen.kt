package com.nexus.gamehub.ui.emulator

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Button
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
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.core.libretro.LibretroBridge
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.EmptyState
import com.nexus.gamehub.ui.components.PlatformBadge
import com.nexus.gamehub.ui.components.StatusChip
import com.nexus.gamehub.ui.components.formatBytes
import com.nexus.gamehub.ui.theme.NexusColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmulatorScreen(
    container: AppContainer,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val all by container.gameRepository.observeAll().collectAsState(initial = emptyList())
    val chip8Games = remember(all) { all.filter { it.platformId == "chip8" } }
    var biosVersion by remember { mutableStateOf(0) }
    val biosFiles = remember(biosVersion) { container.gameRepository.listBiosFiles() }

    val biosPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.gameRepository.importBios(uri)
            biosVersion++
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Emulator", fontWeight = FontWeight.Bold) },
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
                        StatusChip("WORKING")
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "CHIP-8 / SCHIP — built-in core",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "A complete, original Kotlin interpreter: full opcode set, 64×32 framebuffer, " +
                            "60 Hz timers, sound, save states, rewind, fast-forward and frame stepping. " +
                            "No BIOS needed. CHIP-8 is a public-domain virtual machine, and its game " +
                            "library consists of freely redistributable homebrew — import your .ch8 " +
                            "files from the Imports screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (chip8Games.isEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { onNavigate(Routes.IMPORTS) }) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Import a CHIP-8 program")
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                        chip8Games.forEach { game ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            ) {
                                Text(game.title, modifier = Modifier.weight(1f), maxLines = 1)
                                FilledTonalButton(onClick = { onNavigate(Routes.run(game.id)) }) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play")
                                }
                            }
                        }
                    }
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusChip("EXPERIMENTAL")
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "libretro addon cores (GB · NES · SNES · MD · GBA)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val native = remember { LibretroBridge.tryLoad() }
                    Text(
                        if (native) {
                            "Native bridge compiled in. Cores are still user-supplied addons and are not verified on this device yet."
                        } else {
                            "This build does not include the native bridge (compiled only with -PnexusNative=true). " +
                                "Nexus never bundles GPL cores; when the addon pipeline ships, cores load from files you supply. " +
                                "Launch buttons stay disabled until then — Nexus will not pretend otherwise."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { Text("System catalog", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(CoreRegistry.systems, key = { it.id }) { system ->
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(system.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                system.manufacturer,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        PlatformBadge(system.status.name, system.status.name)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Core: ${system.coreName}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "License: ${system.license}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        system.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Folder, null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(8.dp))
                        Text("BIOS / firmware manager", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = { biosPicker.launch(arrayOf("*/*")) }) {
                            Text("Add file")
                        }
                    }
                    Text(
                        "CHIP-8 requires no BIOS. Libretro addon systems are HLE and need none. " +
                            "Planned systems (PS1/PS2-class) would require BIOS files you supply — " +
                            "Nexus stores them in its private storage only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    if (biosFiles.isEmpty()) {
                        Text(
                            "No BIOS files stored.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        biosFiles.forEach { f ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(f.name, modifier = Modifier.weight(1f), maxLines = 1)
                                Text(
                                    formatBytes(f.length()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (chip8Games.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.VideogameAsset,
                        title = "No CHIP-8 programs yet",
                        subtitle = "Public-domain CHIP-8 programs (from the original 1977-era archives and " +
                            "modern homebrew released under open licenses) are legal to download and run. " +
                            "Import one to start playing immediately.",
                    )
                }
            }
        }
    }
}
