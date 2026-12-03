package com.nexus.gamehub.ui.library

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.EmptyState
import com.nexus.gamehub.ui.components.GameCard
import com.nexus.gamehub.ui.components.PlatformBadge
import com.nexus.gamehub.ui.components.formatPlaytime
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val all by container.gameRepository.observeAll().collectAsState(initial = emptyList())

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var platformFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(0) } // 0 title, 1 recent, 2 playtime
    var gridMode by rememberSaveable { mutableStateOf(true) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var filterMenuOpen by remember { mutableStateOf(false) }

    val platforms = remember(all) { all.map { it.platformId }.distinct().sorted() }

    val filtered = remember(all, query, platformFilter, favOnly, sortMode) {
        val q = query.trim().lowercase()
        val list = all.filter { game ->
            (q.isEmpty() || game.title.lowercase().contains(q)) &&
                (platformFilter == null || game.platformId == platformFilter) &&
                (!favOnly || game.isFavorite)
        }
        when (sortMode) {
            1 -> list.sortedByDescending { it.lastPlayedMs ?: 0 }
            2 -> list.sortedByDescending { it.playtimeMs }
            else -> list.sortedBy { it.title.lowercase() }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (searchOpen) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search library…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text("Game Library", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
                },
                actions = {
                    IconButton(onClick = {
                        searchOpen = !searchOpen
                        if (!searchOpen) query = ""
                    }) {
                        Icon(if (searchOpen) Icons.Filled.Close else Icons.Filled.Search, contentDescription = "Search")
                    }
                    Box {
                        IconButton(onClick = { filterMenuOpen = true }) {
                            Icon(Icons.Filled.FilterList, contentDescription = "Filter")
                        }
                        DropdownMenu(expanded = filterMenuOpen, onDismissRequest = { filterMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("All platforms") },
                                onClick = { platformFilter = null; filterMenuOpen = false },
                                trailingIcon = { if (platformFilter == null) Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) },
                            )
                            platforms.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(CoreRegistry.displayNameOf(p)) },
                                    onClick = { platformFilter = p; filterMenuOpen = false },
                                    trailingIcon = { if (platformFilter == p) Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { favOnly = !favOnly }) {
                        Icon(
                            if (favOnly) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "Favorites only",
                            tint = if (favOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Box {
                        IconButton(onClick = { sortMenuOpen = true }) {
                            Icon(Icons.Filled.Sort, contentDescription = "Sort")
                        }
                        DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("Title") }, onClick = { sortMode = 0; sortMenuOpen = false })
                            DropdownMenuItem(text = { Text("Recently played") }, onClick = { sortMode = 1; sortMenuOpen = false })
                            DropdownMenuItem(text = { Text("Most played") }, onClick = { sortMode = 2; sortMenuOpen = false })
                        }
                    }
                    IconButton(onClick = { gridMode = !gridMode }) {
                        Icon(Icons.Filled.ViewList, contentDescription = "Toggle layout")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (all.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.VideogameAsset,
                    title = "Your library is empty",
                    subtitle = "Import game files from your device storage. Nexus supports CHIP-8 out " +
                        "of the box, and recognizes many retro formats with clear compatibility labels.",
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    FilledTonalButton(onClick = { onNavigate(Routes.IMPORTS) }) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Import games")
                    }
                }
            } else if (gridMode) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 110.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.id }) { game ->
                        GameCard(game, onClick = { onNavigate(Routes.game(game.id)) }, width = 110.dp)
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { "row${it.id}" }) { game ->
                        Card(
                            onClick = { onNavigate(Routes.game(game.id)) },
                            modifier = Modifier.fillMaxWidth().clickable { onNavigate(Routes.game(game.id)) },
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(56.dp).height(56.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (game.coverPath != null && File(game.coverPath).exists()) {
                                        AsyncImage(
                                            model = File(game.coverPath),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(Icons.Filled.VideogameAsset, null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(game.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${CoreRegistry.displayNameOf(game.platformId)} · ${formatPlaytime(game.playtimeMs)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                PlatformBadge(game.coreStatus, game.coreStatus)
                            }
                        }
                    }
                }
            }
        }
    }
}
