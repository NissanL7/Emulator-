package com.nexus.gamehub.ui.emulator

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.focusable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.core.chip8.Chip8Core
import com.nexus.gamehub.data.perf.LiveMetrics
import com.nexus.gamehub.data.repo.SettingsRepository
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

private const val SAMPLE_RATE = 44100

private val KEYPAD_LABELS = listOf(
    "1", "2", "3", "C",
    "4", "5", "6", "D",
    "7", "8", "9", "E",
    "A", "0", "B", "F",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmulatorRuntimeScreen(
    container: AppContainer,
    gameId: Long,
    onExit: () -> Unit,
) {
    val game by container.gameRepository.observeById(gameId).collectAsState(initial = null)
    val showFps by container.settings.showFps.collectAsState()
    val audioEnabled by container.settings.audioEnabled.collectAsState()
    val touchOpacity by container.settings.touchOpacity.collectAsState()
    val touchScale by container.settings.touchScale.collectAsState()
    val remapsEncoded by container.settings.keyRemaps.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var core by remember { mutableStateOf<Chip8Core?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    var speedMul by remember { mutableStateOf(1f) }
    var fps by remember { mutableStateOf(0f) }
    var frameTick by remember { mutableStateOf(0L) }
    var slotDialog by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var editingLayout by remember { mutableStateOf(false) }
    var rewinding by remember { mutableStateOf(false) }

    val bitmap = remember { Bitmap.createBitmap(Chip8Core.FRAME_W, Chip8Core.FRAME_H, Bitmap.Config.ARGB_8888) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val paint = remember { Paint().apply { isFilterBitmap = false } }
    val focusRequester = remember { FocusRequester() }
    val rewindBuffer = remember { ArrayDeque<ByteArray>() }

    val onColor = NexusColors.Blue.toArgb()
    val offColor = Color(0xFF05050A).toArgb()

    // ---- ROM load ----
    LaunchedEffect(game?.id) {
        val g = game ?: return@LaunchedEffect
        if (core != null || loadError != null) return@LaunchedEffect
        if (g.platformId != "chip8") {
            loadError = "The ${g.platformId} core is not available in this build. See the Emulator screen for the honest status of every system."
            return@LaunchedEffect
        }
        val bytes = withContext(Dispatchers.IO) { runCatching { File(g.filePath).readBytes() } }
        bytes.onSuccess { data ->
            val c = Chip8Core()
            try {
                c.loadRom(data)
                core = c
            } catch (e: IllegalArgumentException) {
                loadError = e.message ?: "Invalid CHIP-8 program"
            } catch (e: Exception) {
                loadError = "Failed to load ROM: ${e.message}"
            }
        }.onFailure {
            loadError = "Could not read ROM file: ${it.message}"
        }
    }

    // ---- Real-time frame loop (display-paced via withFrameNanos) ----
    val cyclesPerFrame = game?.cyclesOverride ?: container.settings.cyclesPerFrame.value
    LaunchedEffect(core, paused, speedMul, cyclesPerFrame, audioEnabled) {
        val c = core ?: return@LaunchedEffect
        var audio: AudioTrack? = null
        if (audioEnabled) {
            audio = runCatching {
                val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(minBuf, SAMPLE_RATE / 60 * 2 * 4))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            }.getOrNull()
            runCatching { audio?.play() }
        }
        try {
            var lastFrameNanos = 0L
            var frameCount = 0
            var totalFrames = 0L
            var fpsMark = 0L
            var timerAccum = 0.0
            var phase = 0
            val pixels = IntArray(Chip8Core.FRAME_W * Chip8Core.FRAME_H)
            val audioBuf = ShortArray(SAMPLE_RATE / 60)

            while (isActive) {
                withFrameNanos { now ->
                    if (lastFrameNanos != 0L) {
                        val dtMs = ((now - lastFrameNanos) / 1_000_000.0).coerceAtMost(50.0)
                        if (!paused && !c.isHalted()) {
                            val cycles = (cyclesPerFrame * speedMul * dtMs / 16.666).toInt().coerceIn(0, 4000)
                            c.stepCycles(cycles)
                            timerAccum += dtMs
                            while (timerAccum >= 16.666) {
                                c.tickTimers()
                                timerAccum -= 16.666
                            }
                            totalFrames++
                            if (totalFrames % 3 == 0L) {
                                rewindBuffer.addLast(c.saveState())
                                if (rewindBuffer.size > 180) rewindBuffer.removeFirst()
                            }
                        }
                        frameCount++
                        if (now - fpsMark >= 1_000_000_000L) {
                            fps = frameCount.toFloat()
                            frameCount = 0
                            fpsMark = now
                            LiveMetrics.publish(game?.title, fps)
                        }
                        val frameData = c.frame()
                        for (i in pixels.indices) {
                            pixels[i] = if (frameData[i].toInt() == 1) onColor else offColor
                        }
                        bitmap.setPixels(pixels, 0, Chip8Core.FRAME_W, 0, 0, Chip8Core.FRAME_W, Chip8Core.FRAME_H)
                        frameTick++
                        audio?.let { track ->
                            if (track.state == AudioTrack.STATE_INITIALIZED) {
                                if (c.isSoundActive()) {
                                    val halfPeriod = SAMPLE_RATE / 440
                                    for (i in audioBuf.indices) {
                                        audioBuf[i] = if ((phase / halfPeriod) % 2 == 0) 10923 else -10923
                                        phase++
                                    }
                                } else {
                                    audioBuf.fill(0)
                                }
                                // Non-blocking: never let audio back-pressure stall the frame loop.
                                track.write(audioBuf, 0, audioBuf.size, AudioTrack.WRITE_NON_BLOCKING)
                            }
                        }
                    }
                    lastFrameNanos = now
                }
            }
        } finally {
            audio?.release()
            LiveMetrics.clearSession()
        }
    }

    // ---- Rewind (hold) ----
    LaunchedEffect(rewinding) {
        while (rewinding) {
            val c = core ?: break
            val state = rewindBuffer.removeLastOrNull()
            if (state == null) break
            runCatching { c.loadState(state) }
            delay(32)
        }
    }

    // ---- Session playtime tracking (real elapsed time) ----
    DisposableEffect(gameId) {
        val start = android.os.SystemClock.elapsedRealtime()
        onDispose {
            val duration = android.os.SystemClock.elapsedRealtime() - start
            container.appScope.launch { container.gameRepository.recordSession(gameId, duration) }
        }
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(toast) {
        if (toast != null) {
            android.widget.Toast.makeText(context, toast, android.widget.Toast.LENGTH_SHORT).show()
            toast = null
        }
    }

    fun captureScreenshotBytes(): ByteArray? {
        val c = core ?: return null
        return runCatching {
            val frameData = c.frame()
            val px = IntArray(frameData.size)
            for (i in px.indices) px[i] = if (frameData[i].toInt() == 1) onColor else offColor
            val shot = Bitmap.createBitmap(Chip8Core.FRAME_W, Chip8Core.FRAME_H, Bitmap.Config.ARGB_8888)
            shot.setPixels(px, 0, Chip8Core.FRAME_W, 0, 0, Chip8Core.FRAME_W, Chip8Core.FRAME_H)
            val out = ByteArrayOutputStream()
            shot.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }.getOrNull()
    }

    // ---- Input mapping ----
    val defaultKb = remember { SettingsRepository.defaultKeyboardMap() }
    val defaultGp = remember { SettingsRepository.defaultGamepadMap() }
    val remaps = remember(remapsEncoded) { SettingsRepository.parseRemaps(remapsEncoded) }
    val keyHandler: (KeyEvent) -> Boolean = { ev ->
        val c = core
        val chipKey = remaps[ev.nativeKeyEvent.keyCode]
            ?: defaultGp[ev.nativeKeyEvent.keyCode]
            ?: defaultKb[ev.nativeKeyEvent.keyCode]
        if (c != null && chipKey != null) {
            when (ev.type) {
                KeyEventType.KeyDown -> c.setKey(chipKey, true)
                KeyEventType.KeyUp -> c.setKey(chipKey, false)
                else -> {}
            }
            true
        } else {
            false
        }
    }

    // ---- Touch layout persistence ----
    var layoutOffsets by remember(gameId, game?.touchLayout) {
        mutableStateOf(parseLayout(game?.touchLayout))
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(game?.title ?: "Emulator", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text(
                            buildString {
                                append("CHIP-8 · ")
                                if (core?.isHalted() == true) append("program exited · ")
                                append(if (paused) "paused" else "running")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onExit) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Exit") }
                },
                actions = {
                    if (showFps) {
                        Text(
                            "%.1f fps".format(fps),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                    IconButton(onClick = { editingLayout = !editingLayout }) {
                        Icon(Icons.Filled.GridOn, contentDescription = "Touch layout editor")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F)),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color.Black)) {
            // ---- Screen ----
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(8.dp)
                    .onPreviewKeyEvent(keyHandler)
                    .focusRequester(focusRequester)
                    .focusable(),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    frameTick // state read: redraw every rendered frame
                    val s = min(size.width / Chip8Core.FRAME_W, size.height / Chip8Core.FRAME_H)
                    if (s > 0) {
                        val w = Chip8Core.FRAME_W * s
                        val h = Chip8Core.FRAME_H * s
                        val left = (size.width - w) / 2f
                        val top = (size.height - h) / 2f
                        drawContext.canvas.nativeCanvas.drawBitmap(
                            bitmap,
                            null,
                            RectF(left, top, left + w, top + h),
                            paint,
                        )
                    }
                }
                if (loadError != null) {
                    Text(
                        loadError ?: "",
                        color = NexusColors.Red,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                }
            }

            // ---- Controls row 1 ----
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { paused = !paused }) {
                    Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = "Pause/Resume")
                }
                IconButton(
                    onClick = { scope.launch { core?.stepCycles(cyclesPerFrame) } },
                    enabled = paused,
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Frame step")
                }
                IconButton(onClick = {
                    rewindBuffer.clear()
                    core?.reset()
                    val g = game
                    if (g != null) scope.launch(Dispatchers.IO) { runCatching { core?.loadRom(File(g.filePath).readBytes()) } }
                    paused = false
                }) {
                    Icon(Icons.Filled.Replay, contentDescription = "Reset")
                }
                FilledTonalButton(onClick = {
                    speedMul = when (speedMul) { 1f -> 2f; 2f -> 4f; else -> 1f }
                }) {
                    Icon(Icons.Filled.FastForward, contentDescription = null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${speedMul}x")
                }
            }

            // ---- Controls row 2 ----
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { slotDialog = "save" }) {
                    Icon(Icons.Filled.Save, contentDescription = "Save state")
                }
                IconButton(onClick = { slotDialog = "load" }) {
                    Icon(Icons.Filled.Redo, contentDescription = "Load state")
                }
                IconButton(onClick = {
                    scope.launch {
                        val bytes = captureScreenshotBytes()
                        if (bytes != null) {
                            container.gameRepository.saveScreenshot(gameId, bytes)
                            toast = "Screenshot saved"
                        } else toast = "Nothing to capture yet"
                    }
                }) {
                    Icon(Icons.Filled.PhotoCamera, contentDescription = "Screenshot")
                }
                IconButton(onClick = { rewinding = !rewinding }) {
                    Icon(
                        Icons.Filled.CenterFocusStrong,
                        contentDescription = "Hold rewind",
                        tint = if (rewinding) NexusColors.Violet else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = {
                    val c = core
                    if (c != null) {
                        paused = true
                        c.reset()
                        val g = game
                        if (g != null) scope.launch(Dispatchers.IO) { runCatching { c.loadRom(File(g.filePath).readBytes()) } }
                        paused = false
                    }
                }) {
                    Icon(Icons.Filled.Stop, contentDescription = "Restart")
                }
            }

            // ---- Layout editor controls ----
            if (editingLayout) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        "Layout editor: drag buttons to reposition. Saved per-game.",
                        style = MaterialTheme.typography.labelSmall,
                        color = NexusColors.Violet,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = {
                            val g = game
                            if (g != null) {
                                scope.launch {
                                    container.gameRepository.setTouchLayout(g.id, encodeLayout(layoutOffsets))
                                    toast = "Layout saved for this game"
                                }
                            }
                        }) { Text("Save layout") }
                        TextButton(onClick = {
                            layoutOffsets = emptyMap()
                            val g = game
                            if (g != null) scope.launch { container.gameRepository.setTouchLayout(g.id, "") }
                        }) { Text("Reset layout") }
                    }
                }
            }

            // ---- CHIP-8 keypad ----
            Chip8Pad(
                onKey = { index, pressed -> core?.setKey(index, pressed) },
                opacity = touchOpacity,
                scale = touchScale,
                editing = editingLayout,
                offsets = layoutOffsets,
                onOffsetsChanged = { layoutOffsets = it },
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
        }

        if (slotDialog != null) {
            val isSave = slotDialog == "save"
            AlertDialog(
                onDismissRequest = { slotDialog = null },
                title = { Text(if (isSave) "Save state to slot" else "Load state from slot") },
                text = {
                    Column {
                        (0..8).forEach { slot ->
                            TextButton(onClick = {
                                if (isSave) {
                                    val c = core
                                    if (c != null) {
                                        scope.launch {
                                            container.gameRepository.writeSaveState(
                                                gameId, slot, c.saveState(), captureScreenshotBytes(),
                                            )
                                            toast = "Saved to slot ${slot + 1}"
                                        }
                                    }
                                } else {
                                    scope.launch {
                                        val data = container.gameRepository.readSaveState(gameId, slot)
                                        toast = if (data == null) {
                                            "Slot ${slot + 1} is empty"
                                        } else {
                                            runCatching { core?.loadState(data) }
                                            "Loaded slot ${slot + 1}"
                                        }
                                    }
                                }
                                slotDialog = null
                            }) { Text("Slot ${slot + 1}") }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { slotDialog = null }) { Text("Cancel") }
                },
            )
        }
    }
}

@Composable
private fun Chip8Pad(
    onKey: (Int, Boolean) -> Unit,
    opacity: Float,
    scale: Float,
    editing: Boolean,
    offsets: Map<Int, Offset>,
    onOffsetsChanged: (Map<Int, Offset>) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.height(230.dp)) {
        val cellW = maxWidth / 4
        val cellH = maxHeight / 4
        KEYPAD_LABELS.forEachIndexed { index, label ->
            val row = index / 4
            val col = index % 4
            val delta = offsets[index] ?: Offset.Zero
            var drag by remember(index, editing) { mutableStateOf(delta) }
            val keyWidth = cellW * 0.86f * scale
            val keyHeight = cellH * 0.72f * scale

            Box(
                Modifier
                    .offset {
                        IntOffset(
                            ((col * cellW + 8.dp).toPx() + drag.x).roundToInt(),
                            ((row * cellH + 6.dp).toPx() + drag.y).roundToInt(),
                        )
                    }
                    .size(keyWidth, keyHeight)
                    .background(
                        color = if (editing) NexusColors.Violet.copy(alpha = 0.30f) else NexusColors.Blue.copy(alpha = opacity),
                        shape = MaterialTheme.shapes.small,
                    )
                    .pointerInput(index, editing) {
                        if (editing) {
                            detectDragGestures(
                                onDrag = { _, dragAmount ->
                                    drag += dragAmount
                                    onOffsetsChanged(offsets + (index to drag))
                                },
                            )
                        } else {
                            detectTapGestures(
                                onPress = {
                                    onKey(index, true)
                                    tryAwaitRelease()
                                    onKey(index, false)
                                },
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}

private fun parseLayout(encoded: String?): Map<Int, Offset> {
    if (encoded.isNullOrBlank()) return emptyMap()
    return runCatching {
        encoded.split(";").mapNotNull { part ->
            val pieces = part.split(",")
            if (pieces.size == 3) {
                val key = pieces[0].trim().toIntOrNull() ?: return@mapNotNull null
                val x = pieces[1].trim().toFloatOrNull() ?: return@mapNotNull null
                val y = pieces[2].trim().toFloatOrNull() ?: return@mapNotNull null
                key to Offset(x, y)
            } else null
        }.toMap()
    }.getOrDefault(emptyMap())
}

private fun encodeLayout(offsets: Map<Int, Offset>): String =
    offsets.entries.sortedBy { it.key }
        .joinToString(";") { "${it.key},${it.value.x},${it.value.y}" }
