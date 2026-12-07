package com.nexus.gamehub.ui.pc

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.data.pc.PcSessionLauncher
import com.nexus.gamehub.data.pc.PcVncClient
import com.nexus.gamehub.data.pc.PcVncKeysyms
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.theme.NexusColors
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * NX DESKTOP (round 69) — the DEDICATED Windows-PC place, reachable from the slider
 * drawer ("Windows Desktop"), independent of any game: opening it boots the persistent
 * Windows desktop (wine explorer /desktop on the in-app Xvnc display — the r66-r68
 * WINDOWS DESKTOP MODE chain) and drives it Winlator-style:
 *
 *  - TOUCHPAD mouse (default, Winlator-like): one-finger drag moves the guest cursor
 *    (sensitivity-scaled), a quick tap clicks AT THE CURSOR, a two-finger tap
 *    right-clicks, a two-finger vertical drag is the scroll wheel. DIRECT mode keeps
 *    the classic r63 finger==pointer behavior.
 *  - NX toolbar (right edge): keyboard panel (IME text + sticky Ctrl/Alt/Shift/Win +
 *    full key rows), L/R/M click + wheel buttons, Ctrl+Alt+Del, Install-EXE picker
 *    (SAF -> Z:\nexusrom\Imported), storage manager, live logs, restart/stop/exit.
 *  - Storage: pack (rootfs+wineprefix) and Z:\nexusrom sizes, device free space,
 *    per-file delete.
 *  - Internet pill: proot shares the host network stack, so any Win32 networked app
 *    connects — the pill mirrors real connectivity from ConnectivityManager.
 *
 * The session is the r67 single-session-guarded one: leaving the screen KEEPS the PC
 * running (it is a computer, not a game — reattach on return), Stop is explicit.
 */

/** Bounded tail of a possibly-huge guest log (same trick as the console screen). */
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

private fun netUp(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(false)

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }
}.getOrNull()

private data class StorageSnapshot(
    val packBytes: Long,
    val packFiles: Int,
    val romsBytes: Long,
    val romsFiles: Int,
    val freeBytes: Long,
    val files: List<Pair<String, Long>>,
)

/** Round 73: the guest cursor SHAPE (RichCursor rect) drawn locally by the app. */
private class CursorImageData(
    val argb: IntArray,
    val w: Int,
    val h: Int,
    val hotX: Int,
    val hotY: Int,
    val img: Bitmap,
)

private val ChipShape = RoundedCornerShape(14.dp)
private val PanelColor = Color(0xF20A0A14)

@Composable
private fun ToolIcon(icon: ImageVector, desc: String, tint: Color = Color.White, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun KeyChip(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ProfileSwitchPill(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(52.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) Color(0xFF3D6FE0) else Color(0x55101828))
            .border(1.dp, Color(0x88DDE6F5), RoundedCornerShape(18.dp))
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown()
                    awaitPointerEvent()
                    onClick()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun StickyKeyChip(label: String, active: Boolean, onToggle: () -> Unit) {
    TextButton(
        onClick = onToggle,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Text(
            label,
            color = if (active) Color.Black else Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
        Surface(
            color = if (active) Color.White else Color.Transparent,
            shape = RoundedCornerShape(50),
            modifier = Modifier.padding(start = 2.dp).size(8.dp),
        ) {}
    }
}

@Composable
fun PCDesktopScreen(
    container: AppContainer,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- session state (single-session-guarded launcher, r67) ----
    var session by remember { mutableStateOf<PcSessionLauncher.Session?>(null) }
    var started by remember { mutableStateOf(false) }
    var exitCode by remember { mutableStateOf<Int?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val consoleLines = remember { mutableStateListOf<String>() }

    // ---- display (in-app Xvnc, desktop mode is forced here) ----
    var xvncSocketUp by remember { mutableStateOf(false) }
    var xvncWaitSec by remember { mutableStateOf(0) }
    var vncClient by remember { mutableStateOf<PcVncClient?>(null) }
    var vncBmp by remember { mutableStateOf<Bitmap?>(null) }
    var vncTick by remember { mutableStateOf(0) }
    var vncStatus by remember { mutableStateOf("") }
    var cursorGuest by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var touchpadMouse by remember { mutableStateOf<TouchpadMouse?>(null) }
    // Round 70 INPUT-TRUTH layer: cursor-position feedback tells us where the
    // REAL guest pointer is, whether our pointer events actually move it, and lets the
    // touchpad cursor snap to it (so taps always land where the visible arrow is).
    // Round 72: the encoding is TigerVNC's 0x574d5666 (the r70 -223 guess was
    // DesktopSize — feedback never existed, the model drifted from the arrow).
    var guestReal by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var cursorFeedback by remember { mutableStateOf(0) }
    var reconnects by remember { mutableStateOf(0) }
    var streamAttemptMs by remember { mutableStateOf(0L) }
    // Round 73: the REAL cursor shape (RichCursor rect) — Xvnc stops painting the
    // arrow into the framebuffer and hands us shape + hotspot; we draw it locally
    // at the real reported position, like every real VNC viewer.
    var cursorImage by remember { mutableStateOf<CursorImageData?>(null) }
    // Round 73: input self-test result line (Logs dialog).
    var selfTestText by remember { mutableStateOf("") }
    // Round 74: double-tap detection state (survives across gestures).
    var lastTapUptime by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf<Offset?>(null) }
    var lastFeedbackTrace by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Round 74: INPUT EVENT TRACE — the last 24 input actions with timestamps
    // (what we SENT vs what the server REPORTED back) — rendered in the Logs
    // dialog; the next screenshot of it is the complete input story.
    val inputTrace = remember { mutableStateListOf<String>() }
    fun nxTrace(line: String) {
        val ts = SimpleDateFormat("mm:ss.SSS", Locale.US).format(Date())
        inputTrace.add("$ts $line")
        while (inputTrace.size > 24) inputTrace.removeAt(0)
    }
    // True while a finger is actively driving the pointer (drags send relative
    // moves from the model) — cursor-position reports are applied to the model
    // only OUTSIDE a drag, so async reports never fight the in-flight deltas.
    // AtomicBoolean: written on the UI thread, read on the VNC reader thread.
    val inputDragging = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    // ---- Winlator-style input ----
    var mouseMode by remember { mutableStateOf("touchpad") }
    var stickyCtrl by remember { mutableStateOf(false) }
    var stickyAlt by remember { mutableStateOf(false) }
    var stickyShift by remember { mutableStateOf(false) }
    var stickyWin by remember { mutableStateOf(false) }
    var showKeyboard by remember { mutableStateOf(false) }
    var imeText by remember { mutableStateOf("") }

    // Round 71 — the Winlator-style side menu features.
    var showInputControls by remember { mutableStateOf(false) }
    var showTouchpadHelp by remember { mutableStateOf(false) }
    var magnify by remember { mutableStateOf(1f) }      // Magnifier: 1x -> 2x -> 3x
    var screenEffect by remember { mutableStateOf(false) } // scanlines overlay
    var fullscreen by remember { mutableStateOf(false) }   // hide overlays + system bars
    // Round 76: INPUT PROFILES (Winlator-style) — touchpad (desktop work),
    // gamepad overlay, game-keyboard overlay. The switcher pills sit bottom-left.
    // Round 79: initial profile comes from the hub's chips (SharedPreferences
    // "nx-pc"/inputProfile) so the chosen method is active from session start.
    var inputProfile by remember {
        val saved = runCatching {
            context.getSharedPreferences("nx-pc", android.content.Context.MODE_PRIVATE)
                .getString("inputProfile", "TOUCHPAD")
        }.getOrNull() ?: "TOUCHPAD"
        mutableStateOf(
            NxInputProfile.values().firstOrNull { it.name == saved } ?: NxInputProfile.TOUCHPAD,
        )
    }
    // Round 76: mobile storage (drive D:) — All-Files-Access grant state.
    var storageManagerOk by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            storageManagerOk = if (Build.VERSION.SDK_INT >= 30) {
                runCatching { android.os.Environment.isExternalStorageManager() }.getOrDefault(false)
            } else {
                runCatching {
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
            }
            delay(4000)
        }
    }

    // ---- panels ----
    var toolbarOpen by remember { mutableStateOf(true) }
    var showLogs by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf<StorageSnapshot?>(null) }
    var storageTick by remember { mutableStateOf(0) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    var chainLogTail by remember { mutableStateOf<List<String>>(emptyList()) }
    var xvncLogTail by remember { mutableStateOf<List<String>>(emptyList()) }
    var netOk by remember { mutableStateOf<Boolean?>(null) }
    var clockText by remember { mutableStateOf("") }

    fun activeMods(): List<Int> = buildList {
        if (stickyCtrl) add(PcVncKeysyms.CONTROL_L)
        if (stickyAlt) add(PcVncKeysyms.ALT_L)
        if (stickyShift) add(PcVncKeysyms.SHIFT_L)
        if (stickyWin) add(PcVncKeysyms.SUPER_L)
    }

    fun guestCursor(): Pair<Int, Int> {
        val b = vncBmp
        val tp = touchpadMouse ?: TouchpadMouse(b?.width ?: 1024, b?.height ?: 576)
        // Round 70: the REAL guest pointer position (cursor-position feedback) wins —
        // clicks must land where the PC's visible arrow actually is, not where our
        // touchpad model believes it is.
        guestReal?.let { (rx, ry) -> tp.teleport(rx, ry) }
        return tp.pos
    }

    /** Click an arbitrary button-mask at the cursor, wrapped in sticky modifiers. */
    fun sendClick(buttons: Int) {
        val (gx, gy) = guestCursor()
        val mods = activeMods()
        mods.forEach { vncClient?.key(it, true) }
        vncClient?.clickButtons(gx, gy, buttons, TouchpadMouse.CLICK_HOLD_MS)
        mods.forEach { vncClient?.key(it, false) }
        nxTrace(
            "click " + when (buttons) {
                NxDesktop.MASK_LEFT -> "left"
                NxDesktop.MASK_RIGHT -> "right"
                NxDesktop.MASK_MIDDLE -> "middle"
                else -> "mask$buttons"
            } + " @ $gx,$gy",
        )
    }

    /** Round 74: a real DOUBLE CLICK — what opens icons inside the explorer.
     *  Round 75: fully queued — the writer thread serializes the two press/hold/
     *  release cycles (no main-thread sleep; X counts two quick clicks as DBLCLK). */
    fun sendDoubleClick() {
        val (gx, gy) = guestCursor()
        vncClient?.clickButtons(gx, gy, NxDesktop.MASK_LEFT, TouchpadMouse.CLICK_HOLD_MS)
        vncClient?.clickButtons(gx, gy, NxDesktop.MASK_LEFT, TouchpadMouse.CLICK_HOLD_MS)
        nxTrace("double-click @ $gx,$gy")
    }

    fun sendWheel(up: Boolean) {
        val (gx, gy) = guestCursor()
        vncClient?.scroll(gx, gy, up)
        nxTrace("wheel " + (if (up) "up" else "down") + " @ $gx,$gy")
    }

    fun sendCad() {
        val (gx, gy) = guestCursor()
        vncClient?.key(PcVncKeysyms.CONTROL_L, true)
        vncClient?.key(PcVncKeysyms.ALT_L, true)
        vncClient?.key(PcVncKeysyms.DELETE, true)
        vncClient?.pointerButtons(gx, gy, 0)
        vncClient?.key(PcVncKeysyms.DELETE, false)
        vncClient?.key(PcVncKeysyms.ALT_L, false)
        vncClient?.key(PcVncKeysyms.CONTROL_L, false)
        nxTrace("Ctrl+Alt+Del sent")
    }

    fun sendText(t: String) {
        val mods = activeMods()
        mods.forEach { vncClient?.key(it, true) }
        var sent = 0
        for (ch in t) {
            when {
                ch == '\n' -> {
                    vncClient?.key(PcVncKeysyms.RETURN, true)
                    vncClient?.key(PcVncKeysyms.RETURN, false)
                    sent++
                }
                ch == '\t' -> {
                    vncClient?.key(PcVncKeysyms.TAB, true)
                    vncClient?.key(PcVncKeysyms.TAB, false)
                    sent++
                }
                ch.code in 0x20..0x7E -> {
                    vncClient?.key(ch.code, true)
                    vncClient?.key(ch.code, false)
                    sent++
                }
            }
        }
        mods.forEach { vncClient?.key(it, false) }
        nxTrace("text: $sent keys sent")
        Toast.makeText(context, "$sent characters sent to Windows", Toast.LENGTH_SHORT).show()
    }

    fun startDesktop() {
        started = true
        errorText = null
        exitCode = null
        consoleLines.clear()
        // This screen IS the desktop — force the r66 WINDOWS DESKTOP MODE layer.
        PcSessionLauncher.setDisplayAddress(context, "vncdesktop")
        scope.launch {
            val exe = withContext(Dispatchers.IO) {
                NxDesktop.desktopSessionExe(File(context.filesDir, "roms/pc"))
            }
            val result = container.pcSessionLauncher.start(exe.absolutePath) { line ->
                if (consoleLines.size >= 300) consoleLines.removeRange(0, 100)
                consoleLines.add(line)
            }
            if (result.session != null) {
                session = result.session
                // r62 lesson: never block the main thread on waitFor.
                exitCode = withContext(Dispatchers.IO) {
                    container.pcSessionLauncher.waitFor(result.session)
                }
            } else {
                errorText = result.error ?: "could not start"
            }
        }
    }

    fun stopDesktop() {
        session?.let { container.pcSessionLauncher.stop(it) }
        session = null
        exitCode = null
    }

    /**
     * Round 71: launch a program INSIDE the running Windows session from the app
     * menu (Winlator's Task Manager / Active Windows entries). The probe's
     * stay-open loop polls /nexusrom/.nxrun (= roms/pc/.nxrun on the host) every
     * 2 s and runs the program through the same box64+wine chain — one X server,
     * one prefix, no second session (the r67 guard stays intact).
     */
    fun runInWindows(prog: String) {
        if (session == null || exitCode != null) {
            Toast.makeText(context, "The PC is not running", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                File(context.filesDir, "roms/pc").apply { mkdirs() }
                    .resolve(".nxrun").writeText(prog + "\n")
            }
        }
        Toast.makeText(context, "$prog — launching inside Windows (output joins the chain log)", Toast.LENGTH_SHORT).show()
    }

    // Attach to a live PC (e.g. started earlier and left running) or boot one.
    LaunchedEffect(Unit) {
        val live = container.pcSessionLauncher.activeSession
        if (live != null) {
            started = true
            session = live
        } else if (!started) {
            startDesktop()
        }
    }

    // Xvnc liveness — host-side socket poll (r56 ground truth, independent of logs).
    LaunchedEffect(session != null, exitCode == null) {
        val live = session != null && exitCode == null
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

    // VNC client lifecycle — ROUND 70 SELF-HEALING STREAM. Round 69 shipped a ONE-SHOT
    // connect: when the stream died after connect (server kick, socket reset, Xvnc
    // restart), the client went dead but stayed installed, `out` became null and EVERY
    // pointer/key event was silently dropped — the local cursor dot kept moving while
    // the guest's arrow froze at its initial center position ("the touch mouse is not
    // connected with PC"). Now: the stream is polled; a dead client is torn down and
    // recreated while the session is live (throttled by attempt time — connect timeout
    // is 5 s), the frame buffer is cleared so a frozen image is never mistaken for a
    // live one, and the reconnect count lands in the logs dialog.
    LaunchedEffect(xvncSocketUp, session != null, exitCode == null) {
        val live = session != null && exitCode == null
        if (!live) {
            vncClient?.stop()
            vncClient = null
            vncBmp = null
            cursorGuest = null
            guestReal = null
            cursorImage = null
            return@LaunchedEffect
        }
        if (!xvncSocketUp) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            val c = vncClient
            if ((c == null || !c.isAlive) && now - streamAttemptMs > 8000) {
                if (c != null) {
                    c.stop()
                    reconnects++
                    // Clear the STALE frame — a frozen desktop must never read as live.
                    vncBmp = null
                    cursorGuest = null
                    guestReal = null
                    cursorImage = null
                }
                streamAttemptMs = now
                val nc = PcVncClient(
                    onReady = { w, h ->
                        vncBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val tp = touchpadMouse ?: TouchpadMouse(w, h).also { touchpadMouse = it }
                        cursorGuest = tp.pos
                        vncStatus = "connected ${w}x${h}"
                        // Sync the guest pointer to the touchpad cursor right away (a
                        // plain hover move — mask 0), so the PC's arrow starts where
                        // the user's cursor model sits instead of at screen center.
                        vncClient?.pointerButtons(tp.x, tp.y, 0)
                    },
                    onFrame = { x, y, w, h, px ->
                        vncBmp?.setPixels(px, 0, w, x, y, w, h)
                        vncTick++
                    },
                    onCursorPosition = { gx, gy ->
                        cursorFeedback++
                        guestReal = gx to gy
                        // Continuous sync (round 72): outside a drag, the touchpad
                        // model CHASES the real pointer — the dot and the PC's arrow
                        // can never drift apart, and taps land under the arrow.
                        if (!inputDragging.get()) {
                            touchpadMouse?.teleport(gx, gy)
                            cursorGuest = gx to gy
                        }
                        // Round 74: throttled trace of the SERVER-reported pointer
                        // position — the "received" half of the input trace.
                        val last = lastFeedbackTrace
                        if (last == null || abs(gx - last.first) + abs(gy - last.second) > 24) {
                            nxTrace("server reports pointer $gx,$gy")
                            lastFeedbackTrace = gx to gy
                        }
                    },
                    onCursorImage = { argb, cw, ch, hx, hy ->
                        runCatching {
                            val bmp = Bitmap.createBitmap(argb, cw, ch, Bitmap.Config.ARGB_8888)
                            cursorImage = CursorImageData(argb, cw, ch, hx, hy, bmp)
                        }
                    },
                    onStatus = { vncStatus = it },
                )
                vncClient = nc
                nc.start()
            }
            delay(1500)
        }
    }

    DisposableEffect(Unit) {
        onDispose { vncClient?.stop() }
    }

    // Round 71: Toggle Fullscreen — immersive mode hides the system bars (and the
    // app's own overlays are hidden by the fullscreen flag).
    val composeView = LocalView.current
    LaunchedEffect(fullscreen) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, composeView)
        if (fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = (context as? Activity)?.window ?: return@onDispose
            runCatching { WindowCompat.getInsetsController(window, composeView).show(WindowInsetsCompat.Type.systemBars()) }
        }
    }

    // Live app-read log mirrors (r59/r64 trick): /nexusrom IS roms/pc on the host fs.
    // Round 75: the reads run on IO — they were on Main (up-to-32KB file reads EVERY
    // second on the UI thread).
    LaunchedEffect(session != null) {
        while (session != null) {
            val dir = File(context.filesDir, "roms/pc")
            withContext(Dispatchers.IO) {
                xvncLogTail = runCatching {
                    tailLines(File(dir, ".xvnc.log"), 10)
                }.getOrDefault(emptyList())
                chainLogTail = runCatching {
                    tailLines(File(dir, ".nxchain.out"), 14)
                }.getOrDefault(emptyList())
            }
            delay(1000)
        }
    }

    // Internet pill (proot shares the host network stack).
    LaunchedEffect(Unit) {
        while (true) {
            netOk = netUp(context)
            delay(5000)
        }
    }

    // PC-style clock in the status chip.
    LaunchedEffect(Unit) {
        while (true) {
            clockText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(20_000)
        }
    }

    // Storage manager data (pack incl. rootfs+wineprefix, Z:\nexusrom, free space).
    LaunchedEffect(showStorage, storageTick) {
        if (!showStorage) return@LaunchedEffect
        storage = withContext(Dispatchers.IO) {
            val pack = container.pcRuntimeInstaller.packStats()
            val roms = File(context.filesDir, "roms/pc")
            var rb = 0L
            var rc = 0
            roms.walkBottomUp().forEach { if (it.isFile) { rb += it.length(); rc++ } }
            val free = runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
            val listing = roms.listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.length() }
                ?.map { it.name to it.length() }
                ?: emptyList()
            StorageSnapshot(pack?.first ?: 0L, pack?.second ?: 0, rb, rc, free, listing)
        }
    }

    // Install EXE / data files: SAF pick -> Z:\nexusrom\Imported (visible in the
    // ALREADY-RUNNING explorer instantly — /nexusrom is a live host-dir bind).
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val roms = File(context.filesDir, "roms/pc")
                        val dir = NxDesktop.importedDir(roms).apply { mkdirs() }
                        val name = queryDisplayName(context, uri)
                            ?: "imported_${System.currentTimeMillis()}.exe"
                        val dest = File(dir, NxDesktop.safeFileName(name))
                        context.contentResolver.openInputStream(uri)!!.use { inp ->
                            dest.outputStream().use { inp.copyTo(it) }
                        }
                        "Copied to Z:\\nexusrom\\Imported\\${dest.name} — open it inside Windows and double-click to install."
                    }.getOrElse { "Import failed: ${it.message ?: it.javaClass.simpleName}" }
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    // Round 70: expose the display-stream truth — a dead/reconnecting stream is never
    // shown as a READY desktop (r69 bug: frozen frame + moving local dot). Local copy:
    // smart casts are impossible on delegated state properties.
    val vncNow = vncClient
    val stateText = when {
        exitCode != null -> "desktop exited (code $exitCode)"
        session == null && errorText != null -> "could not start"
        session == null -> "booting the PC…"
        !xvncSocketUp -> "X server starting… (${xvncWaitSec}s)"
        vncNow == null || !vncNow.isAlive ->
            "display connecting…" + (if (reconnects > 0) " (reconnect #$reconnects)" else "")
        vncBmp == null -> "display ready — syncing…"
        else -> "desktop READY"
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF05050A)),
    ) {
        // ---- the Windows desktop itself: stable Canvas (draw-phase redraw per frame,
        // so the gesture handler is NEVER remounted mid-drag) + letterboxed drawImage.
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(mouseMode) {
                    fun geomScale(): Float {
                        val b = vncBmp
                        val sx = size.width.toFloat()
                        val sy = size.height.toFloat()
                        if (b == null || b.width == 0 || b.height == 0) return 1f
                        return min(sx / b.width, sy / b.height)
                    }
                    fun guestPoint(p: Offset): Pair<Int, Int> {
                        val b = vncBmp ?: return 0 to 0
                        val sx = size.width.toFloat()
                        val sy = size.height.toFloat()
                        val scale = min(sx / b.width, sy / b.height)
                        val dx = (sx - b.width * scale) / 2f
                        val dy = (sy - b.height * scale) / 2f
                        val vx = ((p.x - dx) / scale).toInt().coerceIn(0, b.width - 1)
                        val vy = ((p.y - dy) / scale).toInt().coerceIn(0, b.height - 1)
                        return vx to vy
                    }
                    if (mouseMode == "direct") {
                        // Classic r63 mode: the finger IS the pointer (press/move/release).
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            inputDragging.set(true)
                            val (vx0, vy0) = guestPoint(down.position)
                            cursorGuest = vx0 to vy0
                            touchpadMouse?.teleport(vx0, vy0)
                            vncClient?.pointer(vx0, vy0, true)
                            var last = down.position
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull() ?: break
                                if (c.pressed) {
                                    last = c.position
                                    val (vx, vy) = guestPoint(last)
                                    cursorGuest = vx to vy
                                    touchpadMouse?.teleport(vx, vy)
                                    vncClient?.pointer(vx, vy, true)
                                } else break
                            }
                            val (vx1, vy1) = guestPoint(last)
                            cursorGuest = vx1 to vy1
                            inputDragging.set(false)
                            vncClient?.pointer(vx1, vy1, false)
                        }
                    } else {
                        // Winlator TOUCHPAD mode (round 74 — the full gesture set):
                        // one-finger drag = move · quick tap = click · DOUBLE TAP =
                        // double-click (opens icons in explorer!) · long-press with
                        // no movement = RIGHT click · long-press then move =
                        // press-and-drag (file/text selection) · two-finger tap =
                        // right click · two-finger drag = scroll wheel.
                        awaitEachGesture {
                            val b = vncBmp ?: return@awaitEachGesture
                            val tp = touchpadMouse
                                ?: TouchpadMouse(b.width, b.height).also { touchpadMouse = it }
                            val down = awaitFirstDown()
                            // Sync the touchpad cursor to the REAL guest pointer at
                            // gesture start — taps always land where the PC's visible
                            // arrow actually is.
                            guestReal?.let { (rx, ry) ->
                                if (tp.x != rx || tp.y != ry) {
                                    tp.teleport(rx, ry)
                                    cursorGuest = rx to ry
                                }
                            }
                            vncClient?.pointerButtons(tp.x, tp.y, 0)
                            val t0 = down.uptimeMillis
                            inputDragging.set(true)
                            var lastT = t0
                            var prev = down.position
                            var moved = 0f
                            var multi = false
                            var scrollAnchor = 0f
                            var scrollConsumed = 0f
                            // round 74 long-press state:
                            var held = false            // hold threshold crossed
                            var heldMoved = 0f          // movement AFTER the threshold
                            var pressSent = false       // press-and-drag button down
                            // round 74 double-tap state (persists per gesture run):
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    lastT = ev.changes.firstOrNull()?.uptimeMillis ?: t0
                                    inputDragging.set(false)
                                    break
                                }
                                lastT = pressed.first().uptimeMillis
                                if (pressed.size >= 2) {
                                    if (!multi) {
                                        multi = true
                                        scrollAnchor = pressed.first().position.y
                                        scrollConsumed = 0f
                                    }
                                    val dy = pressed.first().position.y - scrollAnchor
                                    val steps = ((dy - scrollConsumed) / TouchpadMouse.SCROLL_STEP_PX).toInt()
                                    if (steps != 0) {
                                        val dir = steps > 0
                                        repeat(abs(steps)) { vncClient?.scroll(tp.x, tp.y, dir) }
                                        scrollConsumed += steps * TouchpadMouse.SCROLL_STEP_PX
                                    }
                                } else if (multi) {
                                    // One finger of the pair lifted: re-anchor so the
                                    // position JUMP never scrolls or moves the cursor.
                                    scrollAnchor = pressed.first().position.y
                                    scrollConsumed = 0f
                                } else {
                                    val c = pressed.first()
                                    val d = c.position - prev
                                    moved += d.getDistance()
                                    val (gx, gy) = tp.moveBy(d.x, d.y, geomScale())
                                    prev = c.position
                                    cursorGuest = gx to gy
                                    if (pressSent) {
                                        // press-and-drag: the button stays DOWN while moving
                                        vncClient?.pointerButtons(gx, gy, NxDesktop.MASK_LEFT)
                                    } else {
                                        vncClient?.pointerButtons(gx, gy, 0)
                                        if (!held && lastT - t0 >= TouchpadMouse.LONG_PRESS_MS) {
                                            held = true
                                            heldMoved = 0f
                                            nxTrace("hold (long-press threshold)")
                                        }
                                        if (held) {
                                            heldMoved += d.getDistance()
                                            if (heldMoved > TouchpadMouse.DRAG_SLOP_PX_AFTER_HOLD) {
                                                // Winlator: long-press then move = drag-select
                                                pressSent = true
                                                vncClient?.pointerButtons(gx, gy, NxDesktop.MASK_LEFT)
                                                nxTrace("drag-press left @ $gx,$gy")
                                            }
                                        }
                                    }
                                }
                            }
                            val dt = lastT - t0
                            if (pressSent) {
                                vncClient?.pointerButtons(tp.x, tp.y, 0)
                                nxTrace("drag-release")
                            } else if (multi) {
                                sendClick(NxDesktop.MASK_RIGHT)
                            } else if (held) {
                                // long-press WITHOUT movement = right click (Winlator)
                                sendClick(NxDesktop.MASK_RIGHT)
                                nxTrace("long-press right-click")
                            } else if (moved <= TouchpadMouse.TAP_MAX_PX && dt <= TouchpadMouse.TAP_MAX_MS) {
                                // tap: single or DOUBLE (double-click opens icons)
                                val lp = lastTapPos
                                val isDouble = lastTapUptime > 0 &&
                                    lastT - lastTapUptime <= TouchpadMouse.DOUBLE_TAP_MS &&
                                    lp != null &&
                                    (lp - down.position).getDistance() <= TouchpadMouse.DOUBLE_TAP_SLOP_PX
                                if (isDouble) {
                                    sendDoubleClick()
                                    lastTapUptime = 0
                                    lastTapPos = null
                                } else {
                                    sendClick(NxDesktop.MASK_LEFT)
                                    lastTapUptime = lastT
                                    lastTapPos = down.position
                                }
                            }
                        }
                    }
                },
        ) {
            val b = vncBmp
            if (b != null) {
                val sx = size.width.toFloat()
                val sy = size.height.toFloat()
                val scale = min(sx / b.width, sy / b.height)
                // Round 71 MAGNIFIER: zoom the letterboxed frame AROUND THE CURSOR —
                // the cursor keeps its on-screen position while the frame scales by
                // [magnify] (dxM = dx + gx*(scale - scale*M)); touchpad input is
                // relative so the mapping is unaffected. magnify == 1f → the plain
                // letterbox transform.
                val scaleM = scale * magnify
                val dw = (b.width * scaleM).toInt().coerceAtLeast(1)
                val dh = (b.height * scaleM).toInt().coerceAtLeast(1)
                val cgz = cursorGuest
                val dx = if (cgz != null && magnify > 1f)
                    ((sx - b.width * scale) / 2f + cgz.first * (scale - scaleM)).toInt()
                else ((sx - dw) / 2f).toInt()
                val dy = if (cgz != null && magnify > 1f)
                    ((sy - b.height * scale) / 2f + cgz.second * (scale - scaleM)).toInt()
                else ((sy - dh) / 2f).toInt()
                drawImage(
                    b.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(b.width, b.height),
                    dstOffset = IntOffset(dx, dy),
                    dstSize = IntSize(dw, dh),
                )
            }
        }

        // ---- the local cursor: ROUND 73 draws the REAL Windows cursor shape
        // (RichCursor) at the real reported position — same magnifier transform as
        // the frame; a faint dot marks the exact click point. Fallback = the r65
        // white dot when no shape has arrived yet.
        val cg = cursorGuest
        Canvas(Modifier.fillMaxSize()) {
            val b = vncBmp
            if (b != null && cg != null) {
                val sx = size.width.toFloat()
                val sy = size.height.toFloat()
                val scale = min(sx / b.width, sy / b.height)
                val scaleM = scale * magnify
                val dx = (sx - b.width * scale) / 2f + cg.first * (scale - scaleM)
                val dy = (sy - b.height * scale) / 2f + cg.second * (scale - scaleM)
                val c = Offset(dx + cg.first * scaleM, dy + cg.second * scaleM)
                val ci = cursorImage
                if (ci != null && ci.w > 0 && ci.h > 0) {
                    // The arrow's TIP is the hotspot: top-left = cursor - hotspot.
                    val left = (dx + (cg.first - ci.hotX) * scaleM).toInt()
                    val top = (dy + (cg.second - ci.hotY) * scaleM).toInt()
                    drawImage(
                        ci.img.asImageBitmap(),
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(ci.w, ci.h),
                        dstOffset = IntOffset(left, top),
                        dstSize = IntSize(
                            (ci.w * scaleM).toInt().coerceAtLeast(1),
                            (ci.h * scaleM).toInt().coerceAtLeast(1),
                        ),
                    )
                    drawCircle(Color(0x66FFFFFF), radius = 3f, center = c)
                } else {
                    drawCircle(Color.Black, radius = 11f, center = c)
                    drawCircle(Color(0xFFE8F0FF), radius = 7f, center = c)
                }
            }
            // Round 71 SCREEN EFFECT: a scanlines overlay (Winlator's screen-effect
            // menu entry) — subtle horizontal lines over the desktop.
            if (screenEffect) {
                var ly = 0f
                while (ly < size.height) {
                    drawLine(
                        Color.Black.copy(alpha = 0.10f),
                        Offset(0f, ly),
                        Offset(size.width, ly),
                        strokeWidth = 1f,
                    )
                    ly += 3f
                }
            }
        }

        // ---- status chip (PC look: round tag, state, internet, clock) — hidden in
        // fullscreen (r71 Toggle Fullscreen) ----
        if (!fullscreen) Surface(
            shape = ChipShape,
            color = PanelColor,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "NX DESKTOP r${NxDesktop.ROUND}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stateText,
                    color = when {
                        stateText.endsWith("READY") -> MaterialTheme.colorScheme.primary
                        exitCode != null || errorText != null -> NexusColors.Red
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
                Icon(
                    if (netOk == true) Icons.Filled.Wifi else Icons.Filled.WifiOff,
                    contentDescription = if (netOk == true) "Internet available" else "No internet",
                    tint = if (netOk == true) Color(0xFF7CE38B) else NexusColors.Red,
                    modifier = Modifier.size(14.dp),
                )
                if (clockText.isNotBlank()) {
                    Text(
                        clockText,
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // ---- desktop usage hint (only once the desktop is actually painting) ----
        if (vncBmp != null && !fullscreen) {
            Surface(
                shape = ChipShape,
                color = Color(0xB30A0A14),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 44.dp),
            ) {
                Text(
                    "Z:\\nexusrom = games · Install EXE -> Imported · Nexus Apps folder on the desktop · D: = phone storage",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // ---- error banner ----
        if (errorText != null) {
            Surface(
                shape = ChipShape,
                color = Color(0xCC3A0A0A),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 40.dp)
                    .fillMaxWidth(0.9f),
            ) {
                Text(
                    errorText ?: "",
                    color = NexusColors.Red,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        // ---- boot / reconnect card (no desktop pixels yet) ----
        if (vncBmp == null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = PanelColor,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.86f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp),
                ) {
                    Text(
                        "NX DESKTOP r${NxDesktop.ROUND}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (exitCode == null && errorText == null) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp))
                    }
                    Text(
                        stateText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        "Your phone is becoming a Windows PC. The desktop paints BLACK at " +
                            "first — the taskbar and explorer (Z:\\nexusrom) appear within " +
                            "~1 minute on first boot. Stay here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { startDesktop() }) {
                            Text(if (session == null) "Boot the PC" else "Restart desktop")
                        }
                        if (session != null) {
                            OutlinedButton(onClick = { stopDesktop() }) { Text("Stop") }
                        }
                        TextButton(onClick = onExit) { Text("Exit") }
                    }
                    TextButton(onClick = { showHelp = true }) {
                        Text("How do I use this PC?", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // ---- NX toolbar (right edge) ----
        if (toolbarOpen) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = PanelColor,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .fillMaxHeight(0.72f)
                    .width(68.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ToolIcon(Icons.Filled.ChevronRight, "Hide toolbar") { toolbarOpen = false }
                    ToolIcon(
                        Icons.Filled.Keyboard,
                        if (showKeyboard) "Hide keyboard" else "Keyboard",
                        tint = if (showKeyboard) MaterialTheme.colorScheme.primary else Color.White,
                    ) { showKeyboard = !showKeyboard }
                    // ---- Round 71: the Winlator-style side menu (user request:
                    // "Add these features in the pc slider" — Keyboard, Input
                    // Controls, Toggle Fullscreen, Task Manager, Active Windows,
                    // Magnifier, Screen Effect, PiP Mode, Touchpad Help, Exit).
                    ToolIcon(Icons.Filled.Gamepad, "Input Controls") { showInputControls = true }
                    ToolIcon(
                        Icons.Filled.Fullscreen,
                        if (fullscreen) "Exit fullscreen" else "Toggle Fullscreen",
                        tint = if (fullscreen) MaterialTheme.colorScheme.primary else Color.White,
                    ) { fullscreen = !fullscreen }
                    ToolIcon(Icons.Filled.Memory, "Task Manager (inside Windows)") { runInWindows("taskmgr") }
                    ToolIcon(Icons.Filled.Layers, "Active Windows (inside Windows)") { runInWindows("taskmgr") }
                    ToolIcon(
                        Icons.Filled.ZoomIn,
                        if (magnify > 1f) "Magnifier ${magnify.toInt()}x (cycle)" else "Magnifier 1x (cycle)",
                        tint = if (magnify > 1f) MaterialTheme.colorScheme.primary else Color.White,
                    ) {
                        magnify = when (magnify) {
                            1f -> 2f
                            2f -> 3f
                            else -> 1f
                        }
                    }
                    ToolIcon(
                        Icons.Filled.Contrast,
                        if (screenEffect) "Screen Effect: scanlines" else "Screen Effect: off",
                        tint = if (screenEffect) MaterialTheme.colorScheme.primary else Color.White,
                    ) { screenEffect = !screenEffect }
                    ToolIcon(Icons.Filled.PictureInPicture, "PiP Mode") {
                        val act = context as? Activity
                        if (act == null || Build.VERSION.SDK_INT < 26) {
                            Toast.makeText(context, "Picture-in-picture unavailable on this device", Toast.LENGTH_SHORT).show()
                        } else {
                            runCatching {
                                act.enterPictureInPictureMode(
                                    PictureInPictureParams.Builder()
                                        .setAspectRatio(Rational(16, 9))
                                        .build(),
                                )
                            }.onFailure {
                                Toast.makeText(context, "PiP failed: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    ToolIcon(Icons.Filled.HelpOutline, "Touchpad Help") { showTouchpadHelp = true }
                    ToolIcon(Icons.Filled.Close, "Exit (desktop keeps running)") { onExit() }
                    // ---- the r69 utilities below ----
                    Text(
                        "MOUSE",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    ToolIcon(Icons.Filled.TouchApp, "Mouse mode: $mouseMode (toggle)") {
                        mouseMode = if (mouseMode == "touchpad") "direct" else "touchpad"
                        Toast.makeText(
                            context,
                            if (mouseMode == "touchpad")
                                "Touchpad: drag=move, tap=click, 2-finger tap=right click, 2-finger drag=scroll"
                            else
                                "Direct: your finger is the pointer",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    // Mouse buttons — click at the cursor (Winlator's on-screen keys).
                    KeyChip("L·click") { sendClick(NxDesktop.MASK_LEFT) }
                    KeyChip("R·click") { sendClick(NxDesktop.MASK_RIGHT) }
                    KeyChip("M·click") { sendClick(NxDesktop.MASK_MIDDLE) }
                    KeyChip("wheel ▲") { sendWheel(true) }
                    KeyChip("wheel ▼") { sendWheel(false) }
                    KeyChip("Ctrl+Alt+Del") { sendCad() }
                    ToolIcon(Icons.Filled.Add, "Install EXE / data file -> Z:\\nexusrom\\Imported") {
                        importPicker.launch(arrayOf("*/*"))
                    }
                    ToolIcon(Icons.Filled.Storage, "Storage manager") { showStorage = true }
                    ToolIcon(Icons.Filled.BugReport, "Logs and diagnostics") { showLogs = true }
                    ToolIcon(Icons.Filled.Info, "Help") { showHelp = true }
                    ToolIcon(Icons.Filled.Refresh, "Restart desktop") { startDesktop() }
                    ToolIcon(Icons.Filled.Stop, "Stop the PC", tint = NexusColors.Red) { stopDesktop() }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = PanelColor,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp),
            ) {
                ToolIcon(Icons.Filled.ChevronLeft, "Show toolbar") { toolbarOpen = true }
            }
        }

        // ---- keyboard panel (IME text + sticky modifiers + key rows) ----
        if (showKeyboard && vncBmp != null) {
            Surface(
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                color = PanelColor,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = imeText,
                            onValueChange = { imeText = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Type into Windows…", style = MaterialTheme.typography.bodySmall) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = Color.White),
                            singleLine = false,
                        )
                        Button(
                            onClick = { sendText(imeText); imeText = "" },
                            modifier = Modifier.padding(start = 6.dp),
                        ) { Text("Send") }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        StickyKeyChip("Ctrl", stickyCtrl) { stickyCtrl = !stickyCtrl }
                        StickyKeyChip("Alt", stickyAlt) { stickyAlt = !stickyAlt }
                        StickyKeyChip("Shift", stickyShift) { stickyShift = !stickyShift }
                        StickyKeyChip("Win", stickyWin) { stickyWin = !stickyWin }
                        Spacer(Modifier.width(6.dp))
                        KeyChip("Esc") {
                            vncClient?.key(PcVncKeysyms.ESCAPE, true)
                            vncClient?.key(PcVncKeysyms.ESCAPE, false)
                        }
                        KeyChip("Tab") {
                            vncClient?.key(PcVncKeysyms.TAB, true)
                            vncClient?.key(PcVncKeysyms.TAB, false)
                        }
                        KeyChip("Del") {
                            vncClient?.key(PcVncKeysyms.DELETE, true)
                            vncClient?.key(PcVncKeysyms.DELETE, false)
                        }
                        KeyChip("⏎") {
                            vncClient?.key(PcVncKeysyms.RETURN, true)
                            vncClient?.key(PcVncKeysyms.RETURN, false)
                        }
                        KeyChip("Home") {
                            vncClient?.key(PcVncKeysyms.HOME, true)
                            vncClient?.key(PcVncKeysyms.HOME, false)
                        }
                        KeyChip("End") {
                            vncClient?.key(PcVncKeysyms.END, true)
                            vncClient?.key(PcVncKeysyms.END, false)
                        }
                        KeyChip("PgUp") {
                            vncClient?.key(PcVncKeysyms.PAGE_UP, true)
                            vncClient?.key(PcVncKeysyms.PAGE_UP, false)
                        }
                        KeyChip("PgDn") {
                            vncClient?.key(PcVncKeysyms.PAGE_DOWN, true)
                            vncClient?.key(PcVncKeysyms.PAGE_DOWN, false)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        KeyChip("←") {
                            vncClient?.key(PcVncKeysyms.LEFT, true)
                            vncClient?.key(PcVncKeysyms.LEFT, false)
                        }
                        KeyChip("↑") {
                            vncClient?.key(PcVncKeysyms.UP, true)
                            vncClient?.key(PcVncKeysyms.UP, false)
                        }
                        KeyChip("↓") {
                            vncClient?.key(PcVncKeysyms.DOWN, true)
                            vncClient?.key(PcVncKeysyms.DOWN, false)
                        }
                        KeyChip("→") {
                            vncClient?.key(PcVncKeysyms.RIGHT, true)
                            vncClient?.key(PcVncKeysyms.RIGHT, false)
                        }
                        listOf(
                            "F1" to PcVncKeysyms.F1, "F2" to PcVncKeysyms.F2,
                            "F3" to PcVncKeysyms.F3, "F4" to PcVncKeysyms.F4,
                            "F5" to PcVncKeysyms.F5, "F6" to PcVncKeysyms.F6,
                            "F7" to PcVncKeysyms.F7, "F8" to PcVncKeysyms.F8,
                            "F9" to PcVncKeysyms.F9, "F10" to PcVncKeysyms.F10,
                            "F11" to PcVncKeysyms.F11, "F12" to PcVncKeysyms.F12,
                        ).forEach { (label, sym) ->
                            KeyChip(label) {
                                vncClient?.key(sym, true)
                                vncClient?.key(sym, false)
                            }
                        }
                    }
                }
            }
        }

        // ---- round 71: Input Controls dialog (Winlator's menu entry) ----
        if (showInputControls) {
            AlertDialog(
                onDismissRequest = { showInputControls = false },
                title = { Text("Input Controls") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Mouse mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(onClick = { mouseMode = "touchpad" }) {
                                Text(
                                    if (mouseMode == "touchpad") "● Touchpad" else "Touchpad",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            OutlinedButton(onClick = { mouseMode = "direct" }) {
                                Text(
                                    if (mouseMode == "direct") "● Direct" else "Direct",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        Text(
                            if (mouseMode == "touchpad")
                                "Touchpad: drag = move the cursor, quick tap = click AT THE CURSOR, two-finger tap = right click, two-finger vertical drag = scroll."
                            else
                                "Direct: your finger IS the pointer (press, drag, release = click at the finger).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text("Touchpad sensitivity", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        val tp = touchpadMouse
                        Slider(
                            value = tp?.sensitivity ?: TouchpadMouse.DEFAULT_SENSITIVITY,
                            onValueChange = { tp?.sensitivity = it },
                            valueRange = TouchpadMouse.MIN_SENSITIVITY..TouchpadMouse.MAX_SENSITIVITY,
                        )
                        Text(
                            "value: ${tp?.sensitivity?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "1.7"}× — " +
                                "how far the guest cursor moves per screen pixel of drag.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Sticky modifiers (keyboard panel): Ctrl/Alt/Shift/Win wrap the next click — e.g. Ctrl+click multi-selects.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { showInputControls = false }) { Text("Close") } },
            )
        }

        // ---- round 71: Touchpad Help dialog (Winlator's menu entry) ----
        if (showTouchpadHelp) {
            AlertDialog(
                onDismissRequest = { showTouchpadHelp = false },
                title = { Text("Touchpad Help") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("TOUCHPAD MODE (default):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        Text(
                            "• Drag ONE finger — the cursor moves like on a laptop touchpad (not under your finger).\n" +
                                "• Quick TAP — left click at the cursor.\n" +
                                "• DOUBLE TAP — double-click (opens icons and exes in the explorer).\n" +
                                "• LONG-PRESS without moving — right click.\n" +
                                "• LONG-PRESS then move — press-and-drag (select files / text).\n" +
                                "• Tap with TWO fingers — right click.\n" +
                                "• Drag TWO fingers vertically — scroll wheel.\n" +
                                "• The drawn arrow is the PC's real pointer; taps land at its tip.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text("DIRECT MODE:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        Text(
                            "• Your finger IS the pointer — press/drag/release clicks where you touch (classic).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• Toolbar buttons (L·click / R·click / M·click / wheel / Ctrl+Alt+Del) work in BOTH modes.\n" +
                                "• Magnifier zooms around the cursor (touchpad mode recommended).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { showTouchpadHelp = false }) { Text("Close") } },
            )
        }

        // ---- help dialog ----
        if (showHelp) {
            AlertDialog(
                onDismissRequest = { showHelp = false },
                title = { Text("Using your NX Desktop") },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            "• This is a real persistent Windows desktop (wine explorer) on your " +
                                "device's virtual screen. Leave the screen — it keeps running; " +
                                "come back via the slider and it reattaches.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• MOUSE (Winlator-style): drag one finger to move the cursor, quick " +
                                "tap = left click at the cursor, two-finger tap = right click, " +
                                "two-finger vertical drag = scroll. The toolbar has L/R/M click " +
                                "and wheel buttons too. Toggle Direct mode (finger = pointer) " +
                                "with the mouse button.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• FILES: Z:\\nexusrom IS this app's games folder (roms/pc). Use " +
                            "Install EXE (toolbar) to copy any installer from your phone into " +
                            "Z:\\nexusrom\\Imported, then double-click it inside Windows. " +
                            "D: IS YOUR PHONE STORAGE — after granting All-files-access, the " +
                            "whole shared storage (Download, DCIM…) opens as drive D: in Windows.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• APPS: the 'Nexus Apps' folder on the Windows desktop has " +
                            "double-clickable launchers — Notepad, Command Prompt, Task " +
                            "Manager, Control Panel, Wine Configuration, Registry Editor.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• GAME CONTROLS: the pills at the bottom-left switch input " +
                            "profiles — 🖐 touchpad (desktop work), 🎮 gamepad (L1/L2/R1/R2, " +
                            "d-pad, analog stick = arrows, Y/X/B/A, L3/R3), ⌨ game keyboard " +
                            "(1-4, F1-F4, MLB/MRB, R/E/SPACE, CTRL/TAB/ALT/SHIFT/ESC/ENTER). " +
                            "Buttons HOLD their key while pressed — exactly like a real " +
                            "gamepad, Winlator-style.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• STORAGE: the storage dialog shows the runtime pack (rootfs + " +
                            "wineprefix) size, the Z-drive size, free space, and lets you " +
                            "delete files.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• INTERNET: Windows shares your phone's network — installers and " +
                            "networked apps can go online. The pill in the status chip shows " +
                            "real connectivity.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• KEYBOARD: the keyboard panel types straight into Windows; " +
                            "Ctrl/Alt/Shift/Win are sticky and wrap your next click (e.g. " +
                            "Ctrl + click = multi-select).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "• First boot after install is slow (wine compiles a lot) — the " +
                            "desktop paints black for up to ~1 minute before the taskbar " +
                            "appears.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { showHelp = false }) { Text("Close") } },
            )
        }

        // ---- logs dialog (chain + Xvnc + console mirrors) ----
        if (showLogs) {
            AlertDialog(
                onDismissRequest = { showLogs = false },
                title = { Text("Desktop logs") },
                text = {
                    Column(
                        modifier = Modifier
                            .height(340.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        // Round 70: input/stream ground truth — proves whether the
                        // touchpad's pointer/key events actually leave the app and
                        // whether the guest reports its REAL pointer position back.
                        val vc = vncClient
                        Text(
                            "display stream: " + (if (vc?.isAlive == true) "ALIVE" else "DEAD") +
                                " · reconnects: $reconnects" +
                                (if (reconnects > 0) " — a dead stream was auto-healed (r69 froze instead)" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (vc?.isAlive == true) MaterialTheme.colorScheme.primary else NexusColors.Red,
                        )
                        Text(
                            "input written: ${vc?.sentPointerEvents ?: 0} pointer events, " +
                                "${vc?.sentKeyEvents ?: 0} key events",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "guest pointer feedback (0x574d5666): $cursorFeedback updates" +
                                (guestReal?.let { " · real cursor at (${it.first}, ${it.second})" }
                                    ?: " · none yet (server may not report it)"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        // Round 72: the definitive on-device sync diagnosis — the
                        // touchpad model vs where the server says the pointer REALLY is.
                        guestReal?.let { (rx, ry) ->
                            val tp = touchpadMouse
                            if (tp != null) {
                                val off = kotlin.math.abs(tp.x - rx) + kotlin.math.abs(tp.y - ry)
                                Text(
                                    "cursor sync: app model (${tp.x}, ${tp.y}) vs server (${rx}, ${ry})" +
                                        (if (off > 40) " — DIVERGED by $off px: a drag re-syncs (events land, then the model chases the real pointer)" else " — in sync"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (off > 40) NexusColors.Amber else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        vc?.lastInputError?.let {
                            Text(
                                "last input write error: $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusColors.Red,
                            )
                        }
                        // ROUND 73 INPUT SELF-TEST: one tap → one pointer event to
                        // (10,10) → did the server report the move back? Decides
                        // client-side vs server-side in a single step.
                        Button(onClick = {
                            val c2 = vncClient
                            if (c2 == null) {
                                selfTestText = "self-test: no display client"
                            } else {
                                val before = cursorFeedback
                                c2.pointerButtons(10, 10, 0)
                                selfTestText = "self-test: event to (10,10) written — waiting for server feedback…"
                                scope.launch {
                                    kotlinx.coroutines.delay(2500)
                                    val after = cursorFeedback
                                    selfTestText = "self-test: event to (10,10) WRITTEN · " +
                                        "server position feedback before=$before after=$after" +
                                        (if (after > before) " → INPUT PATH LIVE"
                                         else " → server did NOT report the move (input dropped server-side)")
                                }
                            }
                        }) { Text("Run input self-test") }
                        if (selfTestText.isNotBlank()) {
                            Text(selfTestText, style = MaterialTheme.typography.bodySmall)
                        }
                        // Round 74: the INPUT EVENT TRACE — exactly what the app sent
                        // and what the server reported, newest last.
                        if (inputTrace.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "input event trace (last ${inputTrace.size}, newest last):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                inputTrace.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (chainLogTail.isNotEmpty()) {
                            Text(
                                "chain log (.nxchain.out — the desktop's own output):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                chainLogTail.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (xvncLogTail.isNotEmpty()) {
                            Text(
                                "Xvnc log (.xvnc.log):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                xvncLogTail.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (consoleLines.isNotEmpty()) {
                            Text(
                                "console (last 40 lines):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                consoleLines.takeLast(40).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        if (chainLogTail.isEmpty() && xvncLogTail.isEmpty() && consoleLines.isEmpty()) {
                            Text(
                                "No output yet — the desktop is still booting.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "nx-desktop-logs",
                                (chainLogTail + xvncLogTail + consoleLines.takeLast(40)).joinToString("\n"),
                            ),
                        )
                        Toast.makeText(context, "Logs copied", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy") }
                },
                dismissButton = { TextButton(onClick = { showLogs = false }) { Text("Close") } },
            )
        }

        // ---- storage manager dialog ----
        if (showStorage) {
            AlertDialog(
                onDismissRequest = { showStorage = false },
                title = { Text("Storage") },
                text = {
                    val s = storage
                    Column(
                        modifier = Modifier
                            .height(380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (s == null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                Text(
                                    "  measuring…",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        } else {
                            Text(
                                "Runtime pack (rootfs + wineprefix): ${NxDesktop.humanBytes(s.packBytes)} " +
                                    "(${s.packFiles} files)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "Z:\\nexusrom (games + Imported): ${NxDesktop.humanBytes(s.romsBytes)} " +
                                    "(${s.romsFiles} files)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "Device free space: ${NxDesktop.humanBytes(s.freeBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Z-drive files (top level) — tap 🗑 to delete:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            s.files.forEach { (name, bytes) ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        Text(
                                            NxDesktop.humanBytes(bytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = { pendingDelete = name },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "Delete $name",
                                            tint = NexusColors.Red,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showStorage = false }) { Text("Close") } },
            )
        }

        // ---- ROUND 76: Winlator-style input profiles (gamepad / game-keyboard
        // overlays + the always-visible switcher pills, bottom-left) ----
        if (inputProfile != NxInputProfile.TOUCHPAD) {
            NxGamepadOverlay(
                profile = inputProfile,
                onKey = { sym, down -> vncClient?.key(sym, down); if (down) nxTrace("key ${sym.toString(16)} down") },
                onMouse = { buttons -> sendClick(buttons) },
                onSwitchProfile = { inputProfile = it },
            )
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 44.dp),
            ) {
                ProfileSwitchPill("🖐", inputProfile == NxInputProfile.TOUCHPAD) { inputProfile = NxInputProfile.TOUCHPAD }
                ProfileSwitchPill("🎮", inputProfile == NxInputProfile.GAMEPAD) { inputProfile = NxInputProfile.GAMEPAD }
                ProfileSwitchPill("⌨", inputProfile == NxInputProfile.GAMEKEYS) { inputProfile = NxInputProfile.GAMEKEYS }
            }
        }

        // ---- ROUND 76: mobile-storage grant card (drive D: needs All files access) ----
        if (!storageManagerOk && Build.VERSION.SDK_INT >= 30) {
            Surface(
                shape = ChipShape,
                color = PanelColor,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 92.dp)
                    .width(210.dp),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(10.dp),
                ) {
                    Text(
                        "Phone storage → drive D:",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Grant All-files-access so Windows can open your phone's storage as D:.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:com.nexus.gamehub"),
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.onFailure {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) { Text("Grant", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }

        // ---- always-visible build tag (round 72): survives fullscreen and crops —
        // every screenshot self-identifies which APK produced it ----
        Text(
            "NX r${NxDesktop.ROUND}",
            color = Color(0x5AFFFFFF),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp),
        )

        // ---- delete confirmation ----
        if (pendingDelete != null) {
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("Delete file?") },
                text = { Text("Delete Z:\\nexusrom\\$pendingDelete from storage? This cannot be undone.") },
                confirmButton = {
                    Button(onClick = {
                        val name = pendingDelete
                        pendingDelete = null
                        if (name != null) {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        File(File(context.filesDir, "roms/pc"), name).delete()
                                        File(NxDesktop.importedDir(File(context.filesDir, "roms/pc")), name).delete()
                                    }
                                }
                                storageTick++
                                Toast.makeText(context, "Deleted $name", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
            )
        }
    }
}
