package com.nexus.gamehub.ui.library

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.CardSurface
import kotlinx.coroutines.launch

/**
 * Per-game configuration: overrides global settings without touching them (spec §12).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameSettingsScreen(
    container: AppContainer,
    gameId: Long,
    onBack: () -> Unit,
) {
    val game by container.gameRepository.observeById(gameId).collectAsState(initial = null)
    val globalCycles by container.settings.cyclesPerFrame.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var useOverride by remember { mutableStateOf(false) }
    var cycles by remember { mutableStateOf(globalCycles) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(game) {
        val g = game ?: return@LaunchedEffect
        if (!loaded) {
            g.cyclesOverride?.let {
                useOverride = true
                cycles = it
            }
            loaded = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Per-game settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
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
                Text(
                    game?.title ?: "…",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Override global emulation speed", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Global default: $globalCycles cycles/frame",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = useOverride, onCheckedChange = { useOverride = it })
                    }
                    if (useOverride) {
                        Spacer(Modifier.height(8.dp))
                        Text("Speed: $cycles cycles/frame (~${cycles * 60} instr/s)")
                        Slider(
                            value = cycles.toFloat(),
                            onValueChange = { cycles = it.toInt().coerceIn(1, 20) },
                            valueRange = 1f..20f,
                            steps = 18,
                        )
                    }
                }
            }

            item {
                val g = game
                androidx.compose.material3.Button(
                    onClick = {
                        if (g != null) {
                            scope.launch {
                                container.gameRepository.setCyclesOverride(g.id, if (useOverride) cycles else null)
                                onBack()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save per-game settings") }
            }

            item {
                Text(
                    "These settings apply only to this game. Touch layout customization is available " +
                        "on the emulation screen via the layout editor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
