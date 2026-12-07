package com.nexus.gamehub.ui.pc

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.nexus.gamehub.data.pc.NxFeaturesIni
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.Routes
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.components.StatusChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Round 79 — THE PC HUB, rebuilt from the approved interface mockup
 * (docs/mockups/nexus-pc-hub.png): the one place that shows and controls the
 * whole PC runtime —
 *   • START WINDOWS DESKTOP hero button
 *   • CONTAINER card (rootfs / wine / box64 component truth + pack size)
 *   • input-method chips (default profile for the next session, r76 overlays)
 *   • PHONE STORAGE → DRIVE D: card (All-files-access grant, r76 mechanism)
 *   • MY PC GAMES (Imported exes; tap = .nxrun launch inside the session, r71)
 *   • SUPER-EMULATOR card (writes nx-features.ini for the r78 feature script)
 * The pack install/manager stays in PCCompatScreen (Routes.PC_COMPAT).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PCHubScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- container (runtime pack) truth — same sources PCCompatScreen uses ----
    var packVersion by remember { mutableStateOf(0) }
    val packComponents = remember(packVersion) { container.pcRuntimeInstaller.installed() }
    var packStats by remember(packVersion) { mutableStateOf<Pair<Long, Int>?>(null) }
    LaunchedEffect(packVersion) {
        packStats = withContext(Dispatchers.IO) {
            container.pcRuntimeInstaller.packStats()
        }
    }
    val packInstalled = packStats != null || listOf(
        packComponents.box64Path,
        packComponents.prootPath,
        packComponents.winePath,
        packComponents.rootfsPath,
        packComponents.guestLoaderPath,
    ).any { it != null }

    // ---- input-method default (r76 profiles; applied by the desktop screen) ---
    val prefs = remember { context.getSharedPreferences("nx-pc", android.content.Context.MODE_PRIVATE) }
    var inputProfile by remember {
        mutableStateOf(prefs.getString("inputProfile", "TOUCHPAD") ?: "TOUCHPAD")
    }

    // ---- drive D: All-Files-Access state (r76 grant card mechanism) -----------
    var storageManagerOk by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            storageManagerOk = if (Build.VERSION.SDK_INT >= 30) {
                runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
            } else true
            kotlinx.coroutines.delay(4000)
        }
    }
    val grantLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { packVersion++ }

    // ---- MY PC GAMES: Imported exe scan (IO) — r68 Z: mapping + r71 .nxrun ----
    var games by remember { mutableStateOf<List<PcGame>>(emptyList()) }
    LaunchedEffect(packVersion) {
        val list = withContext(Dispatchers.IO) {
            val romsPc = File(context.filesDir, "roms/pc")
            val root = NxDesktop.importedDir(romsPc)
            val out = mutableListOf<PcGame>()
            if (root.isDirectory) {
                root.listFiles()?.filter { it.isFile && it.name.endsWith(".exe") }?.forEach {
                    out += PcGame(it.name.removeSuffix(".exe"), it.name, zPathOf(it, romsPc))
                }
                root.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                    dir.listFiles()?.filter { it.isFile && it.name.endsWith(".exe") }?.forEach {
                        out += PcGame(
                            it.name.removeSuffix(".exe"),
                            dir.name + "/" + it.name,
                            zPathOf(it, romsPc),
                        )
                    }
                }
            }
            out
        }
        games = list.sortedBy { it.name.lowercase() }
    }

    // ---- SUPER-EMULATOR features ini (r78 script) ------------------------------
    var features by remember { mutableStateOf(NxFeaturesIni.Settings()) }
    var showFeatures by remember { mutableStateOf(false) }
    LaunchedEffect(packVersion) {
        features = withContext(Dispatchers.IO) {
            val romsIni = File(context.filesDir, "roms/pc/nx-features.ini")
            if (romsIni.isFile) NxFeaturesIni.parse(runCatching { romsIni.readText() }.getOrDefault(""))
            else NxFeaturesIni.Settings()
        }
    }

    fun saveFeatures(s: NxFeaturesIni.Settings) {
        features = s
        scope.launch(Dispatchers.IO) {
            runCatching {
                val text = NxFeaturesIni.build(s)
                File(context.filesDir, "roms/pc").apply { mkdirs() }
                    .resolve("nx-features.ini").writeText(text)
                // drive D: copy (script prefers it) when All-Files-Access is granted
                if (Build.VERSION.SDK_INT >= 30 && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) {
                    File("/storage/emulated/0/NexusPC").apply { mkdirs() }
                        .resolve("features.ini").writeText(text)
                }
            }
        }
    }

    fun launchGame(g: PcGame) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                File(context.filesDir, "roms/pc").apply { mkdirs() }
                    .resolve(".nxrun").writeText(g.zpath + "\n")
            }
        }
        android.widget.Toast.makeText(
            context,
            "${g.name} — launching inside Windows (the desktop boots it via .nxrun)",
            android.widget.Toast.LENGTH_LONG,
        ).show()
        onNavigate(Routes.PC_DESKTOP)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PC RUNTIME", fontWeight = FontWeight.Bold)
                        Text(
                            "Nexus super-emulator · NX r79",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, "Menu") }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            // ---- hero: START WINDOWS DESKTOP ----
            item {
                Button(
                    onClick = { onNavigate(Routes.PC_DESKTOP) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Text("▶  START WINDOWS DESKTOP", fontWeight = FontWeight.Bold)
                }
            }

            // ---- CONTAINER card ----
            item {
                CardSurface {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("CONTAINER", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            StatusChip(if (packInstalled) "READY" else "MISSING")
                        }
                        Spacer(Modifier.height(6.dp))
                        if (packInstalled) {
                            ComponentRow("Ubuntu rootfs", packComponents.rootfsPath)
                            ComponentRow("Wine 9.3 (wow64)", packComponents.winePath)
                            ComponentRow("Box64 0.4.5", packComponents.box64Path)
                            ComponentRow("proot", packComponents.prootPath)
                            InfoRow("Strategy", packComponents.strategy)
                            packStats?.let { (bytes, files) ->
                                InfoRow("Pack size", "${bytes / (1024 * 1024)} MB in $files files")
                            }
                        } else {
                            Text(
                                "No runtime pack installed. Install the pack ZIP to run Windows apps.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = { onNavigate(Routes.PC_COMPAT) }) {
                                Text("Install / manage runtime pack")
                            }
                        }
                        if (packInstalled) {
                            TextButton(onClick = { onNavigate(Routes.PC_COMPAT) }) {
                                Text("Manage pack")
                            }
                        }
                    }
                }
            }

            // ---- input-method chips ----
            item {
                CardSurface {
                    Column(Modifier.padding(12.dp)) {
                        Text("INPUT METHOD (next session)", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = inputProfile == "TOUCHPAD",
                                onClick = {
                                    inputProfile = "TOUCHPAD"
                                    prefs.edit().putString("inputProfile", "TOUCHPAD").apply()
                                },
                                label = { Text("🖐 Touchpad") },
                            )
                            FilterChip(
                                selected = inputProfile == "GAMEPAD",
                                onClick = {
                                    inputProfile = "GAMEPAD"
                                    prefs.edit().putString("inputProfile", "GAMEPAD").apply()
                                },
                                label = { Text("🎮 Gamepad") },
                            )
                            FilterChip(
                                selected = inputProfile == "GAMEKEYS",
                                onClick = {
                                    inputProfile = "GAMEKEYS"
                                    prefs.edit().putString("inputProfile", "GAMEKEYS").apply()
                                },
                                label = { Text("⌨ Game keys") },
                            )
                        }
                        Text(
                            "Switch live in-session with the pills bottom-left (r76).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ---- drive D: card ----
            item {
                CardSurface {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Storage, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("PHONE STORAGE → DRIVE D:", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            StatusChip(if (storageManagerOk) "GRANTED" else "TAP TO GRANT")
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Windows sees your phone as drive D: (Download, DCIM, Android/data…). " +
                                "All-files-access lets wine read the real files (Winlator's mechanism).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!storageManagerOk) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = {
                                runCatching {
                                    val i = if (Build.VERSION.SDK_INT >= 30) {
                                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                                            .setData(Uri.parse("package:com.nexus.gamehub"))
                                    } else {
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                            .setData(Uri.parse("package:com.nexus.gamehub"))
                                    }
                                    grantLauncher.launch(i)
                                }.onFailure {
                                    runCatching {
                                        grantLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                    }
                                }
                            }) { Text("Grant All-files-access") }
                        }
                    }
                }
            }

            // ---- MY PC GAMES ----
            item {
                CardSurface {
                    Column(Modifier.padding(12.dp)) {
                        Text("MY PC GAMES", fontWeight = FontWeight.Bold)
                        if (games.isEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "No exes yet — import installers into roms/pc/Imported (the D: card " +
                                    "and the Nexus Apps folder explain both). Installers you run inside " +
                                    "Windows appear here after a restart of this screen.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Spacer(Modifier.height(6.dp))
                            games.take(8).forEach { g ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(g.name, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Z:\\nexusrom\\Imported\\${g.rel.replace('/', '\\')}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(onClick = { launchGame(g) }) {
                                        Icon(Icons.Filled.PlayArrow, "Launch ${g.name}")
                                    }
                                }
                            }
                            if (games.size > 8) Text("…and ${games.size - 8} more", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // ---- SUPER-EMULATOR features ----
            item {
                CardSurface {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("SUPER-EMULATOR FEATURES", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            StatusChip(if (features.isEmpty) "OFF" else "ON")
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "nx-features.ini — consumed by the r78 all-emulator feature script " +
                                "(Box64 presets, env vars, audio latency, debug, DXVK-HUD).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!features.isEmpty) {
                            InfoRow("Profile", features.profile.ifEmpty { "default" })
                            InfoRow("Box64 preset", features.box64Preset.ifEmpty { "default" })
                            if (features.audioLatency.isNotBlank()) InfoRow("Audio latency", features.audioLatency + " ms")
                            if (features.debug) InfoRow("Debug", "BOX64_LOG + WINEDEBUG")
                            if (features.dxvkHud) InfoRow("DXVK HUD", "fps")
                        }
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = { showFeatures = true }) { Text("Edit features") }
                    }
                }
            }

            item {
                Text(
                    "Engine: proot + box64 + wine-9.3-vanilla-wow64 + Xvnc (in-app VNC). " +
                        "Winlator-class translation stack, researched in docs/PC-EMULATOR-FEATURES.md.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }
    }

    if (showFeatures) {
        NxFeaturesDialog(
            initial = features,
            onDismiss = { showFeatures = false },
            onSave = {
                saveFeatures(it)
                showFeatures = false
            },
        )
    }
}

/** One Imported exe shown in MY PC GAMES. */
private data class PcGame(val name: String, val rel: String, val zpath: String)

@Composable
private fun ComponentRow(label: String, path: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(if (path != null) "●" else "○", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(label, modifier = Modifier.weight(1f))
        Text(
            if (path != null) "present" else "missing",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Host exe path under roms/pc → the wine Z: path the guest uses (r68 mapping). */
internal fun zPathOf(hostFile: File, romsPc: File): String {
    val rel = hostFile.absolutePath.removePrefix(romsPc.absolutePath.trimEnd('/')).trimStart('/')
    return "Z:\\nexusrom\\" + rel.replace('/', '\\')
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NxFeaturesDialog(
    initial: NxFeaturesIni.Settings,
    onDismiss: () -> Unit,
    onSave: (NxFeaturesIni.Settings) -> Unit,
) {
    var profile by remember { mutableStateOf(initial.profile) }
    var preset by remember { mutableStateOf(initial.box64Preset) }
    var audio by remember { mutableStateOf(initial.audioLatency) }
    var debug by remember { mutableStateOf(initial.debug) }
    var hud by remember { mutableStateOf(initial.dxvkHud) }
    var legacy by remember { mutableStateOf(initial.legacyExtensions) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Super-emulator features") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PROFILE (one-key bundle)", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NxFeaturesIni.PROFILES.forEach { p ->
                        FilterChip(
                            selected = profile == p,
                            onClick = { profile = if (profile == p) "" else p },
                            label = { Text(p) },
                        )
                    }
                }
                Text("BOX64_PRESET (Winlator dynarec)", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NxFeaturesIni.BOX64_PRESETS.forEach { p ->
                        FilterChip(
                            selected = preset == p,
                            onClick = { preset = if (preset == p) "" else p },
                            label = { Text(p) },
                        )
                    }
                }
                androidx.compose.material3.OutlinedTextField(
                    value = audio,
                    onValueChange = { audio = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("Audio latency (ms, e.g. 90)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                FeatureSwitch("DEBUG (BOX64_LOG + WINEDEBUG)", debug) { debug = it }
                FeatureSwitch("DXVK HUD (ENV_DXVK_HUD=fps)", hud) { hud = it }
                FeatureSwitch("Legacy GL extensions (2003)", legacy) { legacy = it }
                Text(
                    "Written to roms/pc/nx-features.ini (and D:/NexusPC/features.ini when storage is granted). Applies on the next PC start.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    NxFeaturesIni.Settings(
                        profile = profile,
                        box64Preset = preset,
                        audioLatency = audio,
                        debug = debug,
                        dxvkHud = hud,
                        legacyExtensions = legacy,
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FeatureSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
