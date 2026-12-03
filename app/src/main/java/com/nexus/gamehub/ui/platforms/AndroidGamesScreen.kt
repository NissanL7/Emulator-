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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.di.AppContainer
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.nexus.gamehub.ui.components.EmptyState
import com.nexus.gamehub.ui.components.pressScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AndroidGamesScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
) {
    var version by remember { mutableStateOf(0) }
    val games = remember(version) { container.installedGames.listGames() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Android Games", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
                },
                actions = {
                    IconButton(onClick = { version++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (games.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Filled.SportsEsports,
                        title = "No apps flagged as games",
                        subtitle = "Nexus lists Android apps that declare themselves as games and launches " +
                            "them with the standard system mechanism — it does not re-run Android apps " +
                            "inside a sandbox, because the OS does not allow that.",
                    )
                }
            } else {
                items(games.size) { idx ->
                    val game = games[idx]
                    val tileInteraction = remember { MutableInteractionSource() }
                    Card(
                        onClick = { container.installedGames.launch(game.packageName) },
                        modifier = Modifier.pressScale(tileInteraction),
                        interactionSource = tileInteraction,
                    ) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(game.label, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${game.packageName}${game.versionName?.let { " · v$it" } ?: ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Launch", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
