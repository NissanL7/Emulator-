package com.nexus.gamehub.ui.imports

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.nexus.gamehub.data.scanner.RomScanner
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.formatBytes
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportsScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedUri by container.settings.treeUri.collectAsState()

    var scanning by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var importedCount by remember { mutableStateOf(0) }
    var duplicateCount by remember { mutableStateOf(0) }
    var unsupportedCount by remember { mutableStateOf(0) }
    var errorCount by remember { mutableStateOf(0) }
    var results by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) } // name, status, message
    var storage by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            scope.launch { container.settings.setTreeUri(uri.toString()) }
        }
    }

    fun refreshStorage() {
        storage = container.gameRepository.dirSizes()
    }

    remember { refreshStorage(); 0 } // initial fill

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Downloads & Imports", fontWeight = FontWeight.Bold) },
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
                    Text("Game folder", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (savedUri.isBlank()) "No folder selected yet."
                        else android.net.Uri.parse(savedUri).lastPathSegment ?: savedUri,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { treePicker.launch(null) }) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Choose folder")
                        }
                        Button(
                            onClick = {
                                if (savedUri.isBlank()) return@Button
                                scanning = true
                                importedCount = 0; duplicateCount = 0; unsupportedCount = 0; errorCount = 0
                                results = emptyList()
                                scope.launch {
                                    try {
                                        val root = DocumentFile.fromTreeUri(context, android.net.Uri.parse(savedUri))
                                        if (root == null) {
                                            progressText = "Could not open the saved folder — pick it again."
                                        } else {
                                            val rows = mutableListOf<Triple<String, String, String>>()
                                            withContext(Dispatchers.IO) {
                                                walkRomTree(root, 0) { doc ->
                                                    val name = doc.name ?: return@walkRomTree
                                                    val ext = name.substringAfterLast('.', "").lowercase()
                                                    if (ext !in RomScanner.knownExtensions) return@walkRomTree
                                                    progressText = "Scanning $name…"
                                                    if (doc.length() > container.gameRepository.let { 64L * 1024 * 1024 }) {
                                                        rows += Triple(name, "SKIP", "Over 64 MB cap")
                                                        return@walkRomTree
                                                    }
                                                    val bytes = runCatching {
                                                        context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                                                    }.getOrNull()
                                                    if (bytes == null) {
                                                        rows += Triple(name, "ERROR", "Unreadable")
                                                        return@walkRomTree
                                                    }
                                                    val outcome = container.gameRepository.importRomBytes(bytes, name)
                                                    when {
                                                        outcome.imported != null -> {
                                                            importedCount++
                                                            rows += Triple(name, "OK", outcome.detection.message)
                                                        }
                                                        outcome.duplicate -> {
                                                            duplicateCount++
                                                            rows += Triple(name, "DUP", "Already in library")
                                                        }
                                                        else -> {
                                                            if (outcome.detection.coreStatus == "UNSUPPORTED" || outcome.detection.coreStatus == "EXPERIMENTAL") unsupportedCount++
                                                            rows += Triple(name, outcome.detection.coreStatus, outcome.detection.message)
                                                        }
                                                    }
                                                }
                                            }
                                            results = rows
                                            progressText = "Scan complete."
                                            refreshStorage()
                                        }
                                    } finally {
                                        scanning = false
                                    }
                                }
                            },
                            enabled = savedUri.isNotBlank() && !scanning,
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan now")
                        }
                    }
                    if (scanning) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(progressText, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (results.isNotEmpty()) {
                item {
                    CardSurface {
                        Text("Last scan", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        InfoRow("Imported", "$importedCount")
                        InfoRow("Duplicates", "$duplicateCount")
                        InfoRow("Unsupported/experimental", "$unsupportedCount")
                        InfoRow("Errors", "$errorCount")
                    }
                }
                items(results.size) { idx ->
                    val (name, status, message) = results[idx]
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when (status) {
                                "OK" -> Icons.Filled.CheckCircle
                                "ERROR" -> Icons.Filled.ErrorOutline
                                else -> Icons.Filled.Delete
                            },
                            contentDescription = null,
                            tint = when (status) {
                                "OK" -> NexusColors.Green
                                "ERROR" -> NexusColors.Red
                                "DUP" -> NexusColors.Amber
                                else -> NexusColors.Blue
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text(message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                CardSurface {
                    Text("Storage overview", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    storage.forEach { (dir, bytes) ->
                        InfoRow(dir.replaceFirstChar { it.uppercase() }, formatBytes(bytes))
                    }
                }
            }

            item {
                CardSurface {
                    Text("Library integrity", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    var missing by remember { mutableStateOf<List<String>>(emptyList()) }
                    var checked by remember { mutableStateOf(false) }
                    Button(onClick = {
                        scope.launch {
                            val games = container.gameRepository.integrityCheck()
                            missing = games.map { it.title }
                            checked = true
                        }
                    }) { Text("Verify imported files") }
                    if (checked) {
                        Text(
                            if (missing.isEmpty()) "All library files are present on disk."
                            else "Missing: ${missing.joinToString()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (missing.isEmpty()) NexusColors.Green else NexusColors.Red,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            item {
                Text(
                    "Nexus reads folders through Android's Storage Access Framework with permissions " +
                        "you grant — no broad storage access, no root required. Commercial ROMs are never " +
                        "distributed with Nexus; only import files you are legally entitled to use.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private suspend fun walkRomTree(dir: DocumentFile, depth: Int, onFile: suspend (DocumentFile) -> Unit) {
    if (depth > 6) return
    val children = dir.listFiles()
    if (children.size > 2000) return
    for (child in children) {
        if (child.isDirectory) {
            walkRomTree(child, depth + 1, onFile)
        } else {
            onFile(child)
        }
    }
}
