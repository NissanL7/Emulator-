package com.nexus.gamehub.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.data.db.GameEntity
import com.nexus.gamehub.data.repo.GameRepository
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.PlatformBadge
import com.nexus.gamehub.ui.components.StatusChip
import com.nexus.gamehub.ui.components.formatBytes
import com.nexus.gamehub.ui.components.formatDate
import com.nexus.gamehub.ui.components.formatPlaytime
import com.nexus.gamehub.ui.theme.NexusColors
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameDetailScreen(
    container: AppContainer,
    gameId: Long,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit,
) {
    val game by container.gameRepository.observeById(gameId).collectAsState(initial = null)
    val saveStates by container.gameRepository.observeSaveStates(gameId).collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var showNotes by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { container.gameRepository.setCoverFromUri(gameId, uri) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Game details", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { coverPicker.launch(arrayOf("image/*")) }) {
                        Icon(Icons.Filled.Image, contentDescription = "Set cover art")
                    }
                    IconButton(onClick = { showDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete game")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        val g = game
        if (g == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Card(modifier = Modifier.size(120.dp)) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            if (g.coverPath != null && File(g.coverPath).exists()) {
                                AsyncImage(
                                    model = File(g.coverPath),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                            }
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(g.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            CoreRegistry.displayNameOf(g.platformId),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            StatusChip(g.coreStatus)
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { scope.launch { container.gameRepository.setFavorite(g.id, !g.isFavorite) } }) {
                                Icon(
                                    if (g.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = "Favorite",
                                    tint = if (g.isFavorite) NexusColors.Red else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            item {
                StatusBanner(g)
            }

            item {
                val playable = GameRepository.isPlayableNow(g.coreStatus)
                val pcComponents = remember(g.id) {
                    if (g.platformId == "pc") container.pcRuntimeInstaller.installed() else null
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (g.platformId == "pc") {
                        // PC programs have no emulator core — never show the misleading
                        // "Core not available" placeholder for them.
                        val pcReady = pcComponents?.isLaunchable == true
                        Button(
                            onClick = { onNavigate(Routes.pcConsole(g.id)) },
                            enabled = pcReady,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Computer, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (pcReady) "Run (experimental PC runtime)" else "PC runtime pack required")
                        }
                        FilledTonalButton(onClick = { onNavigate(Routes.PC) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Computer, contentDescription = null, Modifier.height(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (pcReady) "Open PC Compatibility assessment"
                                else "Install runtime pack (PC Compatibility)",
                            )
                        }
                    } else {
                        Button(
                            onClick = { onNavigate(Routes.run(g.id)) },
                            enabled = playable,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (playable) "Play" else "Core not available")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = { showNotes = true }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Edit, contentDescription = null, Modifier.height(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Notes")
                        }
                        if (g.platformId != "pc") {
                            FilledTonalButton(onClick = { onNavigate(Routes.gameSettings(g.id)) }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.Tune, contentDescription = null, Modifier.height(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Settings")
                            }
                        }
                    }
                }
            }

            item {
                CardSurface {
                    InfoRow("Playtime", formatPlaytime(g.playtimeMs))
                    InfoRow("Launches", "${g.launchCount}")
                    InfoRow("Last played", formatDate(g.lastPlayedMs))
                    InfoRow("Added", formatDate(g.addedAtMs))
                    InfoRow("File", g.fileName)
                    InfoRow("Size", formatBytes(g.fileSize))
                    g.crc32?.let { InfoRow("CRC-32", "%08X".format(it)) }
                }
            }

            if (g.notes.isNotBlank()) {
                item {
                    CardSurface {
                        Text("Notes", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(g.notes)
                    }
                }
            }

            // Save states are an emulator-core concept; PC programs have none.
            if (g.platformId != "pc") item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Save, null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(8.dp))
                        Text("Save states (${saveStates.size}/9 slots used)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    }
                    saveStates.forEach { st ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text("Slot ${st.slot + 1}", modifier = Modifier.weight(1f))
                            Text(
                                formatDate(st.createdAtMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                formatBytes(st.stateSize),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(onClick = { scope.launch { container.gameRepository.deleteSaveState(st) } }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete state", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    if (saveStates.isEmpty()) {
                        Text(
                            "Save states are created from the emulation screen (Save button, 9 slots).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (showNotes) {
            var draft by remember { mutableStateOf(g.notes) }
            AlertDialog(
                onDismissRequest = { showNotes = false },
                title = { Text("Game notes") },
                text = {
                    OutlinedTextField(value = draft, onValueChange = { draft = it }, minLines = 3)
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch { container.gameRepository.setNotes(g.id, draft) }
                        showNotes = false
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showNotes = false }) { Text("Cancel") }
                },
            )
        }

        if (showDelete) {
            AlertDialog(
                onDismissRequest = { showDelete = false },
                title = { Text("Delete \"${g.title}\"?") },
                text = { Text("Removes the game file, its covers and save states from Nexus. Original source files outside Nexus are untouched.") },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            container.gameRepository.delete(g)
                            showDelete = false
                            onBack()
                        }
                    }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun StatusBanner(game: GameEntity) {
    if (game.platformId == "pc") {
        Card {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, null, tint = NexusColors.Amber)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Windows program (.exe). Import, storage and integrity checks work; execution " +
                        "uses the experimental PC runtime (Box64 + Wine from a user-supplied pack) " +
                        "and is pending on-device verification. Install a runtime pack on the PC " +
                        "Compatibility screen to enable the run button.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusColors.Amber,
                )
            }
        }
        return
    }
    val (text, color) = when (game.coreStatus) {
        "WORKING" -> "Ready — runs on the built-in ${CoreRegistry.displayNameOf(game.platformId)} core." to NexusColors.Green
        "EXPERIMENTAL" -> "Experimental: requires a user-supplied libretro core addon. Launching is disabled until the addon pipeline (Phase 3) is enabled." to NexusColors.Amber
        "PLANNED" -> "Planned system: no core is available yet. Kept in your library so metadata and notes persist." to NexusColors.Blue
        else -> "Unsupported: Nexus has no core for this system. The import is kept so you can see exactly what was detected — launching is disabled." to NexusColors.Red
    }
    Card {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, tint = color)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}
