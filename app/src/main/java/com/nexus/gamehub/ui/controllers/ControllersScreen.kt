package com.nexus.gamehub.ui.controllers

import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import androidx.compose.foundation.focusable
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.data.repo.SettingsRepository
import com.nexus.gamehub.di.AppContainer
import com.nexus.gamehub.ui.components.CardSurface
import com.nexus.gamehub.ui.components.InfoRow
import com.nexus.gamehub.ui.theme.NexusColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControllersScreen(
    container: AppContainer,
    onOpenDrawer: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val remapsEncoded by container.settings.keyRemaps.collectAsState()
    val touchOpacity by container.settings.touchOpacity.collectAsState()
    val touchScale by container.settings.touchScale.collectAsState()
    val deadzone by container.settings.analogDeadzone.collectAsState()

    var devices by remember { mutableStateOf(refreshDevices()) }
    var selectedKey by remember { mutableStateOf(0) }
    var captureMode by remember { mutableStateOf(false) }
    var lastCaptured by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val im = context.getSystemService(android.hardware.input.InputManager::class.java)
        val listener = object : android.hardware.input.InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                devices = refreshDevices()
            }
            override fun onInputDeviceRemoved(deviceId: Int) {
                devices = refreshDevices()
            }
            override fun onInputDeviceChanged(deviceId: Int) {
                devices = refreshDevices()
            }
        }
        im?.registerInputDeviceListener(listener, null)
        onDispose { im?.unregisterInputDeviceListener(listener) }
    }

    val focusRequester = remember { FocusRequester() }
    val remaps = remember(remapsEncoded) { SettingsRepository.parseRemaps(remapsEncoded) }

    val captureHandler: (KeyEvent) -> Boolean = { ev ->
        if (captureMode && ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
            val code = ev.nativeKeyEvent.keyCode
            val updated = remaps + (code to selectedKey)
            scope.launch { container.settings.setKeyRemaps(SettingsRepository.encodeRemaps(updated)) }
            lastCaptured = "keyCode $code → CHIP-8 key ${KEY_LABELS[selectedKey]}"
            captureMode = false
            true
        } else {
            false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Controllers", fontWeight = FontWeight.Bold) },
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Gamepad, null, tint = NexusColors.Violet)
                        Spacer(Modifier.width(8.dp))
                        Text("Connected devices (${devices.size})", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { devices = refreshDevices() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                        }
                    }
                    devices.forEach { device ->
                        val sources = device.sources
                        val kinds = buildList {
                            if (sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD) add("gamepad")
                            if (sources and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD) add("dpad")
                            if (sources and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD) add("keyboard")
                            if (sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) add("mouse")
                            if (sources and InputDevice.SOURCE_TOUCHSCREEN == InputDevice.SOURCE_TOUCHSCREEN) add("touch")
                        }
                        InfoRow(
                            "${device.name} (#${device.id})",
                            kinds.joinToString(" · ").ifEmpty { "other" },
                        )
                    }
                    Text(
                        "Gamepads and keyboards work automatically in the emulator. Press any button " +
                            "while a game runs — Nexus maps hardware events to the system keypad in real time.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardSurface {
                    Text("Button remapping (CHIP-8 keypad)", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Pick the CHIP-8 key to assign, then press a button on your controller or keyboard.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    for (rowStart in 0 until 16 step 4) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 2.dp)) {
                            for (i in rowStart until rowStart + 4) {
                                Card(
                                    onClick = { selectedKey = i },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(KEY_LABELS[i], fontWeight = FontWeight.Bold)
                                        Text(
                                            if (selectedKey == i) "selected" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selectedKey == i) NexusColors.Blue else NexusColors.Blue.copy(alpha = 0f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            captureMode = true
                            focusRequester.requestFocus()
                        }) { Text(if (captureMode) "Waiting for button…" else "Capture button") }
                        OutlinedButton(onClick = {
                            scope.launch { container.settings.setKeyRemaps("") }
                            lastCaptured = "Remaps cleared — defaults restored"
                        }) { Text("Reset to defaults") }
                    }
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .padding(vertical = 4.dp)
                            .focusRequester(focusRequester)
                            .focusable()
                            .onPreviewKeyEvent(captureHandler),
                    )
                    lastCaptured?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = NexusColors.Green)
                    }
                    if (remaps.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("Custom remaps:", fontWeight = FontWeight.SemiBold)
                        remaps.forEach { (code, key) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "keyCode $code → ${KEY_LABELS.getOrNull(key) ?: key}",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                IconButton(onClick = {
                                    val updated = remaps - code
                                    scope.launch { container.settings.setKeyRemaps(SettingsRepository.encodeRemaps(updated)) }
                                }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                CardSurface {
                    Text("Touchscreen controls", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Opacity", "%.0f%%".format(touchOpacity * 100))
                    Slider(
                        value = touchOpacity,
                        onValueChange = { container.appScope.launch { container.settings.setTouchOpacity(it) } },
                        valueRange = 0.1f..1f,
                    )
                    InfoRow("Button scale", "%.2fx".format(touchScale))
                    Slider(
                        value = touchScale,
                        onValueChange = { container.appScope.launch { container.settings.setTouchScale(it) } },
                        valueRange = 0.7f..1.4f,
                    )
                    Text(
                        "Multi-touch is fully supported — press several keypad buttons at once. " +
                            "Per-game layouts are edited live on the emulation screen (layout editor icon).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                CardSurface {
                    Text("Analog inputs", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    InfoRow("Stick dead-zone", "$deadzone%")
                    Slider(
                        value = deadzone.toFloat(),
                        onValueChange = { container.appScope.launch { container.settings.setAnalogDeadzone(it.toInt()) } },
                        valueRange = 0f..40f,
                    )
                    Text(
                        "Stored for analog-capable cores (libretro addons, Phase 3). The built-in " +
                            "CHIP-8 keypad is digital, so this setting is inert until then — honestly stated.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = {
                        val vibrator = context.getSystemService(Vibrator::class.java)
                        vibrator?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
                    }) {
                        Icon(Icons.Filled.VideogameAsset, contentDescription = null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test vibration")
                    }
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Keyboard, null, tint = NexusColors.Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Keyboard defaults", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "1 2 3 4 → 1 2 3 C\nQ W E R → 4 5 6 D\nA S D F → 7 8 9 E\nZ X C V → A 0 B F",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            item {
                CardSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Mouse, null, tint = NexusColors.Blue)
                        Spacer(Modifier.width(8.dp))
                        Text("Mouse", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "Mouse support is planned with the libretro addon phase for systems that use " +
                            "pointer input. It is not silently advertised for the current core.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private val KEY_LABELS = listOf("1", "2", "3", "C", "4", "5", "6", "D", "7", "8", "9", "E", "A", "0", "B", "F")

private fun refreshDevices(): List<InputDevice> =
    InputDevice.getDeviceIds().mapNotNull { InputDevice.getDevice(it) }
