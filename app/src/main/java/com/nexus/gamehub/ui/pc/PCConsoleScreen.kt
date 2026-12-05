package com.nexus.gamehub.ui.pc

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.nexus.gamehub.data.pc.PcSessionLauncher
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch

/**
 * Live console for an experimental PC-runtime session. Shows the real argv, the environment
 * handed to the runtime, and the real process output — no fake progress bars.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PCConsoleScreen(
    container: AppContainer,
    gameId: Long,
    onExit: () -> Unit,
) {
    val game by container.gameRepository.observeById(gameId).collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val consoleLines = remember { mutableStateListOf<String>() }
    var session by remember { mutableStateOf<PcSessionLauncher.Session?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var planSummary by remember { mutableStateOf("") }
    var exitCode by remember { mutableStateOf<Int?>(null) }
    var started by remember { mutableStateOf(false) }

    // Display layer (round 42): where Windows GUI windows open. Headless = old behavior;
    // otherwise an X11 address (XServer XSDL app = 127.0.0.1:0, X over TCP port 6000).
    val context = LocalContext.current
    var showDisplayPicker by remember { mutableStateOf(false) }
    var displayAddress by remember { mutableStateOf(PcSessionLauncher.displayAddress(context) ?: "") }
    if (showDisplayPicker) {
        AlertDialog(
            onDismissRequest = { showDisplayPicker = false },
            title = { Text("Display") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Where Windows GUI windows open. Headless keeps the current behavior " +
                            "(GUI apps exit with nodrv_CreateWindow).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    listOf(
                        "" to "Headless (no display)",
                        "127.0.0.1:0" to "XServer XSDL — 127.0.0.1:0",
                    ).forEach { (value, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RadioButton(
                                selected = displayAddress == value,
                                onClick = { displayAddress = value },
                            )
                            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    OutlinedTextField(
                        value = displayAddress,
                        onValueChange = { displayAddress = it },
                        label = { Text("Custom DISPLAY (host:display)") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "X over TCP: port = 6000 + display number (127.0.0.1:1 → port 6001). " +
                            "Install and OPEN the X server app before launching.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    PcSessionLauncher.setDisplayAddress(context, displayAddress)
                    Toast.makeText(
                        context,
                        "Display: " + displayAddress.trim().ifEmpty { "headless" },
                        Toast.LENGTH_SHORT,
                    ).show()
                    showDisplayPicker = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showDisplayPicker = false }) { Text("Cancel") }
            },
        )
    }

    fun launchNow(exePath: String) {
        consoleLines.clear()
        started = true
        scope.launch {
            val plan = container.pcSessionLauncher.planFor(exePath)
            planSummary = buildString {
                append("strategy: ${plan.strategy}\n")
                append("argv: ${plan.command.joinToString(" ")}\n")
                append("env: ${plan.environment.entries.joinToString(", ") { "${it.key}=${it.value}" }}")
            }
            val result = container.pcSessionLauncher.start(exePath) { line ->
                // Keep the LAST MAX_CONSOLE_LINES lines: the probe's verdict + KEY
                // lines are the END of the output — with a wine flood in between,
                // head-keeping would scroll the diagnosis off (round 40).
                if (consoleLines.size >= PcSessionLauncher.MAX_CONSOLE_LINES) {
                    consoleLines.removeRange(0, 200)
                }
                consoleLines.add(line)
            }
            if (result.session != null) {
                session = result.session
                val code = container.pcSessionLauncher.waitFor(result.session)
                exitCode = code
            } else {
                errorText = result.error
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(game?.id) {
        val g = game ?: return@LaunchedEffect
        if (!started && g.platformId == "pc" && g.filePath.isNotBlank()) {
            launchNow(g.filePath)
        }
    }

    Scaffold(
        containerColor = Color(0xFF05050A),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(game?.title ?: "PC session", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                exitCode != null -> "runtime exited (code $exitCode)"
                                session != null -> "running (experimental runtime)"
                                errorText != null -> "could not start"
                                else -> "starting…"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        session?.let { container.pcSessionLauncher.stop(it) }
                        onExit()
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    // DISPLAY picker (round 42): pick where GUI windows open.
                    IconButton(onClick = {
                        displayAddress = PcSessionLauncher.displayAddress(context) ?: ""
                        showDisplayPicker = true
                    }) {
                        Icon(Icons.Filled.Monitor, contentDescription = "Display")
                    }
                    // COPY OUTPUT: puts the whole console (plan + live output + exit code)
                    // on the clipboard — full logs instead of screenshots for diagnosis.
                    if (consoleLines.isNotEmpty() || planSummary.isNotBlank()) {
                        val clipboard = LocalClipboardManager.current
                        IconButton(onClick = {
                            val text = buildString {
                                if (planSummary.isNotBlank()) append(planSummary + "\n")
                                for (line in consoleLines) append(line + "\n")
                                if (exitCode != null) append("runtime exited (code $exitCode)\n")
                            }
                            clipboard.setText(AnnotatedString(text))
                            Toast.makeText(
                                context,
                                "Console output copied (${consoleLines.size} lines)",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy console output")
                        }
                    }
                    if (session != null && exitCode == null) {
                        IconButton(onClick = {
                            session?.let { container.pcSessionLauncher.stop(it) }
                        }) { Icon(Icons.Filled.Stop, contentDescription = "Stop", tint = NexusColors.Red) }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F)),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (errorText != null) {
                item {
                    Text(
                        "ERROR\n$errorText",
                        color = NexusColors.Red,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            if (planSummary.isNotBlank()) {
                item {
                    Text(
                        planSummary,
                        color = NexusColors.Cyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "EXPERIMENTAL: on-device verification is pending (Phase 7). Output below is the " +
                            "real stdout/stderr of the runtime process.",
                        color = NexusColors.Amber,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            items(consoleLines.size) { idx ->
                Text(
                    consoleLines[idx],
                    color = Color(0xFFD6E4FF),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (consoleLines.isEmpty() && errorText == null && started) {
                item {
                    Text(
                        "Waiting for runtime output…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
