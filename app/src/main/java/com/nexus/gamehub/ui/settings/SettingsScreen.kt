package com.nexus.gamehub.ui.settings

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.BuildConfig
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme by container.settings.theme.collectAsState()
    val cycles by container.settings.cyclesPerFrame.collectAsState()
    val audio by container.settings.audioEnabled.collectAsState()
    val showFps by container.settings.showFps.collectAsState()
    val treeUri by container.settings.treeUri.collectAsState()
    var showClearData by remember { mutableStateOf(false) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = container.gameRepository.exportBackup(uri)
                android.widget.Toast.makeText(
                    context,
                    if (ok) "Library database exported" else "Export failed",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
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
                    Text("General", fontWeight = FontWeight.Bold, color = NexusColors.Blue)
                    Spacer(Modifier.height(8.dp))
                    listOf("Dark (default)", "Black AMOLED", "Light").forEachIndexed { idx, label ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { scope.launch { container.settings.setTheme(idx) } },
                        ) {
                            RadioButton(selected = theme == idx, onClick = { scope.launch { container.settings.setTheme(idx) } })
                            Text(label)
                        }
                    }
                    Text(
                        "Language: follows the system language (English UI in this release; translations planned).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardSurface {
                    Text("Emulation", fontWeight = FontWeight.Bold, color = NexusColors.Violet)
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Global speed", "$cycles cycles/frame (~${cycles * 60} instr/s)")
                    Slider(
                        value = cycles.toFloat(),
                        onValueChange = { scope.launch { container.settings.setCyclesPerFrame(it.toInt().coerceIn(1, 20)) } },
                        valueRange = 1f..20f,
                        steps = 18,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Audio (beep channel)", modifier = Modifier.weight(1f))
                        Switch(checked = audio, onCheckedChange = { scope.launch { container.settings.setAudioEnabled(it) } })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show FPS overlay", modifier = Modifier.weight(1f))
                        Switch(checked = showFps, onCheckedChange = { scope.launch { container.settings.setShowFps(it) } })
                    }
                }
            }

            item {
                CardSurface {
                    Text("Controls", fontWeight = FontWeight.Bold, color = NexusColors.Cyan)
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = { onNavigate(Routes.CONTROLLERS) }) { Text("Open controller settings") }
                }
            }

            item {
                CardSurface {
                    Text("Network", fontWeight = FontWeight.Bold, color = NexusColors.Blue)
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = { onNavigate(Routes.REMOTE) }) { Text("Remote gaming & diagnostics") }
                }
            }

            item {
                CardSurface {
                    Text("Security & data", fontWeight = FontWeight.Bold, color = NexusColors.Amber)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "• Permissions used: INTERNET (LAN diagnostics), VIBRATE (controller feedback). " +
                            "Storage access is granted per-folder via the Android Storage Access Framework.\n" +
                        "• No accounts, no passwords, no analytics, no silent data collection. Everything " +
                            "stays in this app's private storage unless you export it.\n" +
                        "• Backup: exports your library database (games, notes, playtime) to a file you choose.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { backupLauncher.launch("nexus_backup_${System.currentTimeMillis()}.db") }) {
                            Text("Export backup")
                        }
                        Button(onClick = { showClearData = true }) { Text("Clear library data") }
                    }
                }
            }

            item {
                CardSurface {
                    Text("About", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    InfoRow("Version", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                    InfoRow("Working core", "CHIP-8 (built-in)")
                    InfoRow("Experimental", "libretro addons, PC compatibility")
                    TextButton(onClick = { onNavigate(Routes.LICENSES) }) {
                        Icon(Icons.Filled.Info, contentDescription = null, Modifier.height(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open-source licenses")
                    }
                }
            }
        }

        if (showClearData) {
            AlertDialog(
                onDismissRequest = { showClearData = false },
                title = { Text("Clear all library data?") },
                text = { Text("Deletes the game database and all imported ROM files, save states and screenshots stored inside Nexus. This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            container.gameRepository.clearAll()
                            showClearData = false
                        }
                    }) { Text("Delete everything") }
                },
                dismissButton = { TextButton(onClick = { showClearData = false }) { Text("Cancel") } },
            )
        }
    }
}
