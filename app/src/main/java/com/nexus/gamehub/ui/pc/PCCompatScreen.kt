package com.nexus.gamehub.ui.pc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.StatusChip
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PCCompatScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
    onNavigate: (String) -> Unit = {},
) {
    val profilesEncoded by container.settings.pcProfiles.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showAdd by remember { mutableStateOf(false) }
    val profile = remember { container.deviceProfile }

    // ---- Experimental runtime pack state ----
    var packVersion by remember { mutableStateOf(0) }
    val packComponents = remember(packVersion) { container.pcRuntimeInstaller.installed() }
    // Round 75: packStats() walks the ENTIRE pack (rootfs = thousands of files,
    // potentially GBs) — it ran during COMPOSITION on the main thread and froze the
    // screen on every entry. Measured off-thread; the value streams in.
    var packStats by remember(packVersion) { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(packVersion) {
        packStats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            container.pcRuntimeInstaller.packStats()
        }
    }
        var packStatusText by remember { mutableStateOf("") }
    var packStatusOk by remember { mutableStateOf<Boolean?>(null) }
    var packStatusWarn by remember { mutableStateOf(false) }
    var installingPack by remember { mutableStateOf(false) }
    var showPackHelp by remember { mutableStateOf(false) }
    val pcGames by container.gameRepository.observeAll().collectAsState(initial = emptyList())

    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            installingPack = true
            packStatusText = "Extracting runtime pack…"
            packStatusOk = null
            packStatusWarn = false
            scope.launch {
                val result = container.pcRuntimeInstaller.installFromUri(uri)
                packStatusOk = result.success
                packStatusWarn = !result.success && result.extracted
                packStatusText = when {
                    result.success ->
                        "Pack installed: ${result.fileCount} files, ${result.extractedBytes / (1024 * 1024)} MB."
                    else -> result.error ?: "Install failed."
                }
                installingPack = false
                packVersion++
            }
        }
    }

    val profiles = remember(profilesEncoded) {
        profilesEncoded.split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size == 5) PCProfile(parts[0], parts[1], parts[2], parts[3] == "1", parts[4]) else null
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("PC Compatibility", fontWeight = FontWeight.Bold) },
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
                        Icon(Icons.Filled.Warning, null, tint = NexusColors.Amber)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "EXPERIMENTAL — this module assesses and stores compatibility profiles. " +
                                "It does not run Windows games yet and never claims to. See the honest " +
                                "blockers below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusColors.Amber,
                        )
                    }
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Computer, null, tint = NexusColors.Blue)
                        Spacer(Modifier.width(8.dp))
                        Text("This device's real capability report", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoRow("SoC architecture", profile.abi)
                    InfoRow("CPU cores", "${profile.cores}")
                    InfoRow("RAM", "${profile.totalRamMb / 1024} GB${if (profile.isLowRam) " (low-RAM device)" else ""}")
                    InfoRow("Android", "API ${profile.androidVersion}")
                    InfoRow("Vulkan", if (profile.vulkan) "available" else "not available")
                    InfoRow("Display", "${profile.screenWidth}×${profile.screenHeight} @ %.0f Hz".format(profile.refreshHz))
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Computer, null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(8.dp))
                        Text("Experimental runtime pack", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusChip("EXPERIMENTAL")
                    }
                    Spacer(Modifier.height(8.dp))
                    val packInstalled = packStats != null || listOf(
                        packComponents.box64Path,
                        packComponents.prootPath,
                        packComponents.winePath,
                        packComponents.rootfsPath,
                        packComponents.guestLoaderPath,
                    ).any { it != null }

                    if (!packInstalled) {
                        Text(
                            "No runtime pack installed. To actually run Windows programs, supply a " +
                                "ZIP pack containing Android(bionic) arm64 builds of Box64 (MIT) and " +
                                "Wine (LGPL), optionally a glibc rootfs and proot (GPL-2.0) — see " +
                                "docs/PC-RUNTIME.md for the exact layout. Nexus never bundles these " +
                                "components for licensing and size reasons.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        packStats?.let { (bytes, files) ->
                            InfoRow("Pack size (extracted)", "${bytes / (1024 * 1024)} MB in $files files")
                        }
                        Spacer(Modifier.height(8.dp))
                        ComponentCheckRow("Box64 — x86-64 → ARM64 translation", packComponents.box64Path)
                        ComponentCheckRow("proot — no-root path binding", packComponents.prootPath)
                        ComponentCheckRow("Wine — Windows API layer", packComponents.winePath)
                        ComponentCheckRow("glibc rootfs — Linux userland", packComponents.rootfsPath)
                        ComponentCheckRow("Guest dynamic linker — ld-linux*.so", packComponents.guestLoaderPath)
                        Spacer(Modifier.height(6.dp))
                        InfoRow("Strategy", packComponents.strategy)
                        Spacer(Modifier.height(6.dp))
                        if (packComponents.isLaunchable) {
                            Text(
                                "Runtime layout complete — programs in your library can be run.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusColors.Green,
                            )
                        } else {
                            Text(
                                "Pack imported, but not launchable yet. Still missing: " +
                                    packComponents.missingRequirements().joinToString("; ") + ".",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusColors.Amber,
                            )
                        }
                    }
                    packStatusText.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                installingPack -> NexusColors.Blue
                                packStatusOk == true -> NexusColors.Green
                                packStatusWarn -> NexusColors.Amber
                                packStatusOk == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> NexusColors.Red
                            },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { packPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            enabled = !installingPack,
                        ) { Text(if (!packInstalled) "Import pack (ZIP)" else "Replace pack") }
                        OutlinedButton(onClick = { showPackHelp = true }, enabled = !installingPack) {
                            Text("Where to get a pack?")
                        }
                        if (packInstalled) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        container.pcRuntimeInstaller.remove()
                                        packStatusText = "Runtime pack removed."
                                        packStatusOk = null
                                        packVersion++
                                    }
                                },
                                enabled = !installingPack,
                            ) { Text("Remove") }
                        }
                    }
                }
            }

            if (pcGames.any { it.platformId == "pc" }) {
                item {
                    CardSurface {
                        Text("Windows programs in your library", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        val launchable = packComponents.isLaunchable
                        val pcPackInstalled = packStats != null || listOf(
                            packComponents.box64Path,
                            packComponents.prootPath,
                            packComponents.winePath,
                            packComponents.rootfsPath,
                            packComponents.guestLoaderPath,
                        ).any { it != null }
                        pcGames.filter { it.platformId == "pc" }.forEach { game ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(game.title, modifier = Modifier.weight(1f), maxLines = 1)
                                Button(
                                    onClick = { onNavigate(Routes.pcConsole(game.id)) },
                                    enabled = launchable,
                                ) {
                                    Text(
                                        when {
                                            launchable -> "Run (experimental)"
                                            pcPackInstalled -> "Runtime incomplete"
                                            else -> "Pack required"
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        when {
                            launchable -> {}
                            pcPackInstalled -> Text(
                                "Your imported pack is still missing components (checklist above) — " +
                                    "running unlocks the moment the pack contains Wine + a glibc rootfs.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> Text(
                                "Running is disabled until a valid runtime pack is installed above.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                val rows = listOf(
                    Triple("Box64 (x86→ARM translation)", profile.abi.startsWith("arm64") || profile.abi.startsWith("aarch64"),
                        "Needs arm64 (ARMv8.0A+) CPU. Your device reports ${profile.abi}."),
                    Triple("Wine (Windows API layer)", profile.totalRamMb >= 3072,
                        "Requires 3+ GB free RAM for typical builds; you have ${profile.totalRamMb} MB total."),
                    Triple("DXVK (DirectX→Vulkan)", profile.vulkan,
                        "Requires Vulkan 1.1+. Reported: ${if (profile.vulkan) "present" else "absent"}."),
                    Triple("Storage for a Linux/Wine rootfs", profile.freeStorageMb > 2048,
                        "A minimal Wine/Box64 rootfs needs ~2 GB. Free: ${profile.freeStorageMb} MB."),
                )
                CardSurface {
                    Text("Technology feasibility on this hardware", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    rows.forEach { (name, ok, note) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = if (ok) NexusColors.Green else NexusColors.Amber,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            item {
                CardSurface {
                    Text("Known blockers (honest list)", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "1. No redistributable Android Wine/Box64 builds can be bundled — they must come " +
                            "from a user-supplied rootfs (legal + size constraints).\n" +
                            "2. A proot-style Linux runtime (Termux-class) is required and adds overhead.\n" +
                            "3. Games with anti-cheat, DRM or 32-bit x86-only builds may be impossible.\n" +
                            "4. Performance depends entirely on translation; no smoothness is promised.\n\n" +
                            "Planned path (Phase 4): user-supplied Box64/Wine runtime executed in an isolated " +
                            "proot container, driven by these saved profiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Compatibility profiles (${profiles.size})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Button(onClick = { showAdd = true }) {
                            Icon(Icons.Filled.Add, contentDescription = null, Modifier.height(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New profile")
                        }
                    }
                    profiles.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${p.game} · ${p.wineVersion} · DXVK ${if (p.dxvk) "on" else "off"} · dynarec: ${p.dynarec}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = {
                                val updated = profiles.filterNot { it.name == p.name }
                                scope.launch { container.settings.setPcProfiles(updated.joinToString("\n") { it.encode() }) }
                            }) { Icon(Icons.Filled.Delete, contentDescription = "Delete profile", Modifier.height(18.dp)) }
                        }
                    }
                    OutlinedButton(onClick = {
                        clipboard.setText(
                            AnnotatedString(
                                buildString {
                                    appendLine("Nexus Game Hub — PC compatibility report")
                                    appendLine("Device: ${profile.manufacturer} ${profile.model} (Android ${profile.androidVersion})")
                                    appendLine("ABI: ${profile.abi}  Cores: ${profile.cores}  RAM: ${profile.totalRamMb} MB")
                                    appendLine("Vulkan: ${profile.vulkan}  Tier: ${profile.tierLabel}")
                                    appendLine("Free storage: ${profile.freeStorageMb} MB")
                                    appendLine("Profiles: ${if (profiles.isEmpty()) "none" else profiles.joinToString() { it.name }}")
                                },
                            ),
                        )
                    }) { Text("Copy technical report") }
                }
            }
        }

        if (showAdd) {
            var name by remember { mutableStateOf("") }
            var game by remember { mutableStateOf("") }
            var wineVersion by remember { mutableStateOf("Wine 9.x (user rootfs)") }
            var dxvk by remember { mutableStateOf(true) }
            var dynarec by remember { mutableStateOf("ARMv8 compatible") }
            AlertDialog(
                onDismissRequest = { showAdd = false },
                title = { Text("New compatibility profile") },
                text = {
                    Column {
                        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile name") }, singleLine = true)
                        OutlinedTextField(value = game, onValueChange = { game = it }, label = { Text("Game title") }, singleLine = true)
                        OutlinedTextField(value = wineVersion, onValueChange = { wineVersion = it }, label = { Text("Wine/rootfs version") }, singleLine = true)
                        OutlinedTextField(value = dynarec, onValueChange = { dynarec = it }, label = { Text("Box64 dynarec preset") }, singleLine = true)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = dxvk, onCheckedChange = { dxvk = it })
                            Text("Enable DXVK (needs Vulkan)")
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (name.isNotBlank()) {
                                val newProfile = PCProfile(name, game.ifBlank { "unknown" }, wineVersion, dxvk, dynarec)
                                val updated = profiles + newProfile
                                scope.launch { container.settings.setPcProfiles(updated.joinToString("\n") { it.encode() }) }
                                showAdd = false
                            }
                        },
                    ) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } },
            )
        }

        if (showPackHelp) {
            AlertDialog(
                onDismissRequest = { showPackHelp = false },
                title = { Text("Where to get a runtime pack?") },
                text = {
                    Column {
                        Text(
                            "A pack is a ZIP with Android (bionic) arm64 builds of the runtime " +
                                "components. Nexus cannot bundle them (licensing/size), but here " +
                                "are real sources:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl(
                                "https://github.com/NissanL7/Emulator-/releases/download/v0.1.0-debug/NexusPCRuntimePack.zip",
                            )
                        }) {
                            Text("1. Starter pack (Box64 + proot) — DIRECT download, built by this repo's CI")
                        }
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl(
                                "https://github.com/NissanL7/Emulator-/releases/download/v0.1.0-debug/NexusFullRuntimePack.zip",
                            )
                        }) {
                            Text("2. FULL pack (Wine + glibc rootfs, Mobox components) — DIRECT download if CI built it")
                        }
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl("https://github.com/NissanL7/Emulator-/releases/tag/v0.1.0-debug")
                        }) {
                            Text("3. Releases page (APK + all packs)")
                        }
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl("https://github.com/ptitSeb/box64")
                        }) {
                            Text("4. Box64 source (MIT) — pc-runtime.yml in this repo compiles it with the NDK")
                        }
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl("https://github.com/olegos2/mobox")
                        }) {
                            Text("5. Wine + rootfs components — the open-source Mobox project documents the ones it uses")
                        }
                        TextButton(onClick = {
                            container.remoteIntegrations.openUrl("https://github.com/proot-me/proot")
                        }) {
                            Text("6. proot source (GPL-2.0, optional)")
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Full ZIP layout: docs/PC-RUNTIME.md in the repository. After installing a " +
                                "pack, this screen lists exactly which components were found and which " +
                                "are still missing.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showPackHelp = false }) { Text("Close") }
                },
            )
        }
    }
}

private data class PCProfile(val name: String, val game: String, val wineVersion: String, val dxvk: Boolean, val dynarec: String) {
    fun encode(): String = "$name|$game|$wineVersion|${if (dxvk) 1 else 0}|$dynarec"
}

@Composable
private fun ComponentCheckRow(label: String, path: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (path != null) "✔" else "✘",
            color = if (path != null) NexusColors.Green else NexusColors.Red,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                if (path != null) path else "missing",
                style = MaterialTheme.typography.labelSmall,
                color = if (path != null) MaterialTheme.colorScheme.onSurfaceVariant else NexusColors.Red,
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}
