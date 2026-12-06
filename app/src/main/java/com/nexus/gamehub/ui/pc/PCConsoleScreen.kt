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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Computer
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
import androidx.compose.runtime.LaunchedEffect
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
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import com.nexus.gamehub.data.pc.PcSessionLauncher
import com.nexus.gamehub.data.pc.PcVncClient
import com.nexus.gamehub.data.pc.PcVncKeysyms
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import kotlin.math.min

/**
 * Live console for an experimental PC-runtime session. Shows the real argv, the environment
 * handed to the runtime, and the real process output — no fake progress bars.
 */

/** Bounded tail of a possibly-huge guest log: reads only the last 16 KB (box64 LOG floods). */
private fun tailLines(f: File, max: Int): List<String> {
    if (!f.isFile) return emptyList()
    val len = f.length()
    if (len == 0L) return emptyList()
    val start = (len - 16_000).coerceAtLeast(0)
    return RandomAccessFile(f, "r").use { raf ->
        raf.seek(start)
        val buf = ByteArray((len - start).toInt())
        raf.readFully(buf)
        String(buf, Charsets.UTF_8).split('\n')
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
            .takeLast(max)
    }
}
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

    // Display layer (round 42 + in-app round 44): where Windows GUI windows open.
    // "vnc" = the built-in display: an Xvnc server runs inside the session and this
    // app's own VNC screen renders it (no external app, nothing else to install).
    val context = LocalContext.current
    var showDisplayPicker by remember { mutableStateOf(false) }
    var displayAddress by remember { mutableStateOf(PcSessionLauncher.displayAddress(context) ?: "") }
    // Round 66: both in-app display modes share the whole Xvnc UI path (status line,
    // Computer icon, log mirrors); "vncdesktop" additionally switches the probe to
    // WINDOWS DESKTOP MODE (chain = explorer /desktop, exes run from inside Windows).
    val isVncDisplay = displayAddress == "vnc" || displayAddress == "vncdesktop"
    var showDisplayOverlay by remember { mutableStateOf(false) }
    var vncClient by remember { mutableStateOf<PcVncClient?>(null) }
    var vncBmp by remember { mutableStateOf<Bitmap?>(null) }
    var vncTick by remember { mutableStateOf(0) }
    var vncStatus by remember { mutableStateOf("") }
    // Round 56 (device paste): console pastes keep losing the probe's display
    // section, so the UI derives Xvnc's state ITSELF — the guest /tmp is a bind of
    // files/pcruntime/winetmp (proot shares the app's filesystem view), so the
    // Xvnc unix socket appears HOST-side and can be polled with plain File.exists.
    var xvncSocketUp by remember { mutableStateOf(false) }
    var xvncWaitSec by remember { mutableStateOf(0) }
    LaunchedEffect(displayAddress, session != null, exitCode == null) {
        val live = isVncDisplay && session != null && exitCode == null
        if (!live) {
            xvncSocketUp = false
            xvncWaitSec = 0
            return@LaunchedEffect
        }
        while (true) {
            // round 75: stat() off the main thread (StrictMode disk discipline)
            xvncSocketUp = withContext(Dispatchers.IO) {
                PcSessionLauncher.xvncSocketFile(context).exists()
            }
            if (xvncSocketUp) break
            delay(1000)
            xvncWaitSec++
        }
    }
    // Round 59 (device paste): the console paste lost BOTH the display section
    // (probe-build marker, xkbcomp shim state, socket verdict) AND the tail
    // (nx-diag re-stream + FINAL VERDICT) — Xvnc's fate, the one thing that
    // matters, was unobservable AGAIN. But the app reads the truth directly:
    // /nexusrom IS the app's roms/pc folder, so .xvnc.log and nx-diag.txt are
    // plain host files. Poll them every second and render the Xvnc log tail in
    // the console — independent of any guest output, paste truncation, or probe
    // vintage. Runs while a session exists (also after the runtime exits, so the
    // death reason stays visible).
    var currentExePath by remember { mutableStateOf<String?>(null) }
    var xvncLogTail by remember { mutableStateOf<List<String>>(emptyList()) }
    var chainLogTail by remember { mutableStateOf<List<String>>(emptyList()) }
    var xvncDiagExists by remember { mutableStateOf(false) }
    // Round 65: visible mouse cursor — the VNC client negotiates ONLY RAW
    // (no cursor-shape pseudo-encoding) and Xvnc sends none, so without a LOCAL
    // pointer dot there is zero touch feedback ("mouse is not moving"). Track the
    // last guest position from the gesture handler and draw a cursor on top.
    var cursorGuest by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(session != null) {
        while (session != null) {
            val dir = currentExePath?.let { File(it).parent }
            if (dir != null) {
                // round 75: the reads run on IO — they were on Main (file reads
                // EVERY second on the UI thread).
                withContext(Dispatchers.IO) {
                    xvncDiagExists = File(dir, "nx-diag.txt").exists()
                    val log = File(dir, ".xvnc.log")
                    xvncLogTail = if (log.isFile) runCatching {
                        log.useLines { ls -> ls.toList().takeLast(10) }
                    }.getOrDefault(emptyList()) else emptyList()
                    // Round 64: ALSO mirror the chain log (.nxchain.out — the wine/exe
                    // output the probe captures). The guest app's OWN errors (installer
                    // failures, missing DLLs, blank-window causes) appear here LIVE —
                    // bounded tail read, the file can grow huge under box64 LOG.
                    chainLogTail = runCatching {
                        tailLines(File(dir, ".nxchain.out"), 14)
                    }.getOrDefault(emptyList())
                }
            }
            delay(1000)
        }
    }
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
                        "vnc" to "In-app display (built-in screen)",
                        "vncdesktop" to "Windows desktop (in-app) — persistent desktop + explorer; run exes from Z:\\nexusrom",
                        "" to "Headless (no display)",
                        "127.0.0.1:0" to "XServer XSDL app — 127.0.0.1:0 (optional fallback)",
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
                        "In-app display: runs a virtual X server inside the session and renders it here " +
                            "(the pack ships Xvnc). External address: X over TCP, port = 6000 + display " +
                            "number; the X server app must be OPEN before launching. A bare number " +
                            "(e.g. 5900 — that is a VNC port, not an X display) falls back to the in-app screen.",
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
        currentExePath = exePath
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
                // ROUND-62 (device screenshot "stuck on starting"): waitFor BLOCKS its
                // caller — on the Main/UI thread here, so the moment a session went
                // live the WHOLE screen froze (subtitle stuck on the pre-session
                // "starting…", console not streaming, Computer icon untappable) until
                // the process exited. With r61's stay-open display sessions that froze
                // the UI for the entire run. Wait OFF the main thread: the console
                // streams live, the Xvnc status/icon/log-mirror react, Stop/Back work.
                exitCode = withContext(Dispatchers.IO) {
                    container.pcSessionLauncher.waitFor(result.session)
                }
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
                                session != null && isVncDisplay && xvncSocketUp ->
                                    "running — display READY (Computer icon, top bar)"
                                session != null && isVncDisplay ->
                                    "running — display starting… (${xvncWaitSec}s)"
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
                    // IN-APP display (round 44 + r56 gate): opens the built-in VNC
                    // screen only once Xvnc's socket actually exists (host-side poll)
                    // — before that the console shows the "Xvnc: starting…" status.
                    if (isVncDisplay && session != null && exitCode == null && xvncSocketUp) {
                        IconButton(onClick = {
                            if (vncClient == null) {
                                val c = PcVncClient(
                                    onReady = { w, h ->
                                        vncBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        vncStatus = "connected ${w}x${h}"
                                    },
                                    onFrame = { x, y, w, h, px ->
                                        vncBmp?.setPixels(px, 0, w, x, y, w, h)
                                        vncTick++
                                    },
                                    onStatus = { vncStatus = it },
                                )
                                vncClient = c
                                c.start()
                            }
                            showDisplayOverlay = true
                        }) {
                            Icon(Icons.Filled.Computer, contentDescription = "Open in-app display")
                        }
                    }
                    // ROUND-67 WINDOWS DESKTOP LAUNCH — a separate place to open the PC
                    // desktop (like Winlator): one button that switches to vncdesktop
                    // mode and (re)starts the session as the Windows desktop shell.
                    // The exe argv is not auto-run in desktop mode; you browse
                    // Z:\nexusrom and double-click from inside Windows.
                    IconButton(onClick = {
                        if (displayAddress != "vncdesktop") {
                            PcSessionLauncher.setDisplayAddress(context, "vncdesktop")
                            displayAddress = "vncdesktop"
                        }
                        val path = currentExePath ?: game?.filePath ?: return@IconButton
                        launchNow(path)
                    }) {
                        Icon(Icons.Filled.Computer, contentDescription = "Open Windows desktop (persistent)")
                    }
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
            // Round 56: live Xvnc status line — independent of the probe console.
            if (isVncDisplay && session != null && exitCode == null) {
                item {
                    Text(
                        if (xvncSocketUp)
                            "Xvnc: READY — tap the Computer icon (top bar) to open the display"
                        else
                            "Xvnc: starting… (${xvncWaitSec}s — first start compiles a lot of code; typically ready within ~1 min; wine launches after the server is up)",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (xvncSocketUp) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Round 59: the Xvnc log, read by the APP from roms/pc/.xvnc.log (host
            // file — /nexusrom binds there). Survives every paste truncation: the
            // last 10 lines tell exactly why Xvnc started or died (lock error,
            // xkbcomp keymap fatal, port conflict…). Rendered while the socket is
            // down OR Xvnc logged anything — even after the runtime exited.
            if (session != null && xvncLogTail.isNotEmpty()) {
                item {
                    Text(
                        "Xvnc log (app-read from roms/pc/.xvnc.log" +
                            (if (!xvncSocketUp && isVncDisplay) " — server NOT ready" else "") + "):",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (xvncSocketUp || displayAddress != "vnc") MaterialTheme.colorScheme.onSurfaceVariant
                                else NexusColors.Red,
                    )
                    Text(
                        xvncLogTail.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (session != null && chainLogTail.isNotEmpty()) {
                item {
                    Text(
                        "chain log (app-read from roms/pc/.nxchain.out — the exe's own output):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        chainLogTail.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (session != null && xvncDiagExists) {
                item {
                    Text(
                        "nx-diag.txt present — full display diagnostics at roms/pc/nx-diag.txt (boot log, wow64 state, Xvnc log, chain rc + verdict). Share that file if the console paste is truncated.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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

    // The built-in Windows display (round 44): full-screen VNC frame, tap = click.
    if (showDisplayOverlay) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            val bmp = vncBmp
            if (bmp != null) {
                key(vncTick) {
                    // ROUND-63 TOUCH FIX: the r44 tap handler mapped screen->guest
                    // coordinates as if the frame FILLED the box, but the Image uses
                    // ContentScale.Fit (letterboxed) — on a 19.5:9 phone the 16:9 guest
                    // frame only occupies the middle band, so EVERY tap landed tens of
                    // pixels above/below the real guest position ("touch is not
                    // working" device screenshot: a Win32 dialog rendered, taps on OK
                    // missed). Correct mapping: scale + letterbox offset (guestPoint
                    // lives INSIDE pointerInput where PointerInputScope.size exists).
                    // Also sends press/move/release (drag) instead of a single click so
                    // scrollbars and hover-following UI work; guest apps draw their own
                    // on-screen pads INSIDE this frame (e.g. Limbo's SDL controls) —
                    // tapping them directly is the gamepad input path.
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Windows display",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bmp) {
                                fun guestPoint(p: Offset): Pair<Int, Int> {
                                    val sx = size.width.toFloat()
                                    val sy = size.height.toFloat()
                                    val scale = min(sx / bmp.width, sy / bmp.height)
                                    val dx = (sx - bmp.width * scale) / 2f
                                    val dy = (sy - bmp.height * scale) / 2f
                                    val vx = (((p.x - dx) / scale).toInt()).coerceIn(0, bmp.width - 1)
                                    val vy = (((p.y - dy) / scale).toInt()).coerceIn(0, bmp.height - 1)
                                    return vx to vy
                                }
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    var (vx0, vy0) = guestPoint(down.position)
                                    cursorGuest = vx0 to vy0
                                    vncClient?.pointer(vx0, vy0, true)
                                    var last = down.position
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull() ?: break
                                        if (c.pressed) {
                                            last = c.position
                                            val (vx, vy) = guestPoint(last)
                                            cursorGuest = vx to vy
                                            vncClient?.pointer(vx, vy, true)
                                        } else break
                                    }
                                    val (vx1, vy1) = guestPoint(last)
                                    cursorGuest = vx1 to vy1
                                    vncClient?.pointer(vx1, vy1, false)
                                }
                            },
                    )
                }
            }
            // Round 65: the local mouse cursor (black-rimmed white dot) drawn at the
            // guest position — moves with the finger, so touch has visible feedback
            // and the user can aim before lifting (tap = click on lift).
            val cg = cursorGuest
            if (bmp != null && cg != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width.toFloat()
                    val sy = size.height.toFloat()
                    val scale = min(sx / bmp.width, sy / bmp.height)
                    val dx = (sx - bmp.width * scale) / 2f
                    val dy = (sy - bmp.height * scale) / 2f
                    val c = Offset(dx + cg.first * scale, dy + cg.second * scale)
                    drawCircle(Color.Black, radius = 11f, center = c)
                    drawCircle(Color.White, radius = 7f, center = c)
                }
            }
            // Round 64: guest keyboard bar — installer dialogs have default buttons
            // and menus; real keyboard input beyond the mouse (RFB KeyEvent, tap =
            // press+release). Guest apps drawing their own on-screen pads (Limbo's
            // SDL controls) remain the direct-tap path.
            if (bmp != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val keys = listOf(
                        "⏎" to PcVncKeysyms.RETURN,
                        "Esc" to PcVncKeysyms.ESCAPE,
                        "Tab" to PcVncKeysyms.TAB,
                        "←" to PcVncKeysyms.LEFT,
                        "↑" to PcVncKeysyms.UP,
                        "↓" to PcVncKeysyms.DOWN,
                        "→" to PcVncKeysyms.RIGHT,
                    )
                    keys.forEach { (label, sym) ->
                        TextButton(
                            onClick = {
                                vncClient?.key(sym, true)
                                vncClient?.key(sym, false)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Text(
                (if (bmp != null) "display ${bmp.width}x${bmp.height}" else vncStatus.ifEmpty { "connecting…" }) +
                    " — tap = click" +
                    (if (displayAddress == "vncdesktop")
                        " · Windows desktop: black at first — taskbar + explorer (Z:\\nexusrom) appear within ~1 min"
                    else ""),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
            )
            IconButton(
                onClick = {
                    vncClient?.stop()
                    showDisplayOverlay = false
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            ) { Icon(Icons.Filled.Close, contentDescription = "Close display", tint = Color.White) }
        }
    }
}
