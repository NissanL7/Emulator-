package com.nexus.gamehub.ui.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.data.pc.PcVncKeysyms

/**
 * ROUND 76 — Winlator-style INPUT PROFILES for playing PC games on the NX desktop
 * (the user's reference screenshots: a GAMEPAD overlay with L1/L2/R1/R2, d-pad,
 * analog stick, Y/X/B/A + a GAME-KEYBOARD overlay with 1-4, F1-F4, MLB/MRB,
 * WASD-cluster keys, CTRL/ALT/SHIFT/TAB/ESC/ENTER).
 *
 * Both profiles are OVERLAY BUTTONS that send real guest input:
 *  - key buttons HOLD their X keysym while pressed (down on touch, up on release)
 *    — exactly what a physical keyboard/gamepad does;
 *  - MLB/MRB click at the real pointer (left/right mouse button);
 *  - the analog stick maps deflection to held ARROW keys (with hysteresis).
 *
 * All writes go through the r75 writer queue — thread-safe from the UI thread.
 */
enum class NxInputProfile { TOUCHPAD, GAMEPAD, GAMEKEYS }

/** A hold-able key: keysym down on press, keysym up on release (real keyboard semantics). */
@Composable
private fun HoldButton(
    label: String,
    size: Dp,
    keysyms: List<Int>,
    onKey: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var held by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (held) Color(0x667CB4FF) else Color(0x33181820))
            .border(1.5.dp, Color(0x88DDE6F5), CircleShape)
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown()
                    held = true
                    keysyms.forEach { onKey(it, true) }
                    while (true) {
                        val ev = awaitPointerEvent()
                        val still = ev.changes.any { it.pressed }
                        if (!still) break
                    }
                    held = false
                    keysyms.forEach { onKey(it, false) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = Color(0xFFEAF1FF),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** A pill-shaped hold-able key (L1/L2/R1/R2/ESC/ENTER style). */
@Composable
private fun HoldPill(
    label: String,
    keysyms: List<Int>,
    onKey: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 64.dp,
) {
    var held by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .width(width)
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (held) Color(0x667CB4FF) else Color(0x33181820))
            .border(1.5.dp, Color(0x88DDE6F5), RoundedCornerShape(10.dp))
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown()
                    held = true
                    keysyms.forEach { onKey(it, true) }
                    while (true) {
                        val ev = awaitPointerEvent()
                        val still = ev.changes.any { it.pressed }
                        if (!still) break
                    }
                    held = false
                    keysyms.forEach { onKey(it, false) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = Color(0xFFEAF1FF),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Mouse-button button: clicks at the real pointer (MLB/MRB in the reference). */
@Composable
private fun MouseCircle(label: String, buttons: Int, onClick: (Int) -> Unit) {
    var held by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(if (held) Color(0x667CB4FF) else Color(0x33181820))
            .border(1.5.dp, Color(0x88DDE6F5), CircleShape)
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown()
                    held = true
                    awaitPointerEvent()
                    held = false
                    onClick(buttons)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color(0xFFEAF1FF), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

/**
 * The ANALOG STICK: drag the knob; deflection holds ARROW keys (hysteresis zones,
 * all released when the finger lifts) — the gamepad-style movement input.
 */
@Composable
private fun AnalogStick(onKey: (Int, Boolean) -> Unit) {
    var knob by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val held = remember { mutableSetOf<Int>() }
    val radius = 56f
    fun zone(ox: Float, oy: Float): Int? {
        val d = kotlin.math.sqrt(ox * ox + oy * oy)
        if (d < radius * 0.35f) return null
        return if (kotlin.math.abs(ox) > kotlin.math.abs(oy)) {
            if (ox > 0) PcVncKeysyms.RIGHT else PcVncKeysyms.LEFT
        } else {
            if (oy > 0) PcVncKeysyms.DOWN else PcVncKeysyms.UP
        }
    }
    Box(
        modifier = Modifier
            .size(132.dp)
            .clip(CircleShape)
            .background(Color(0x2A181820))
            .border(2.dp, Color(0x88DDE6F5), CircleShape)
            .pointerInput("stick") {
                awaitEachGesture {
                    awaitFirstDown()
                    val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                    var cur: Int? = null
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: break
                        if (c.pressed) {
                            val o = c.position - center
                            knob = androidx.compose.ui.geometry.Offset(
                                o.x.coerceIn(-radius, radius),
                                o.y.coerceIn(-radius, radius),
                            )
                            val z = zone(o.x, o.y)
                            if (z != cur) {
                                cur?.let { onKey(it, false); held.remove(it) }
                                z?.let { onKey(it, true); held.add(it) }
                                cur = z
                            }
                        } else {
                            knob = androidx.compose.ui.geometry.Offset.Zero
                            cur?.let { onKey(it, false); held.remove(it) }
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(knob.x.toInt(), knob.y.toInt()) }
                .size(56.dp)
                .clip(CircleShape)
                .background(Color(0x99303A4A))
                .border(1.5.dp, Color(0xAADDE6F5), CircleShape),
        )
    }
}

/**
 * The full overlay for [profile]. [onKey] sends keysym down/up; [onMouse] clicks
 * a button-mask at the real pointer; [onSwitchProfile] cycles the profile pills.
 */
@Composable
fun NxGamepadOverlay(
    profile: NxInputProfile,
    onKey: (Int, Boolean) -> Unit,
    onMouse: (Int) -> Unit,
    onSwitchProfile: (NxInputProfile) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (profile == NxInputProfile.GAMEPAD) {
            // ---- GAMEPAD (reference screenshot 1) ----
            Column(
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 16.dp),
            ) {
                HoldPill("L2", listOf('2'.code), onKey)
                HoldPill("L1", listOf('1'.code), onKey)
            }
            Column(
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 12.dp, top = 16.dp),
            ) {
                HoldPill("R2", listOf('4'.code), onKey)
                HoldPill("R1", listOf('3'.code), onKey)
            }
            // d-pad (left, mid-low)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 16.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HoldButton("▲", 52.dp, listOf(PcVncKeysyms.UP), onKey)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HoldButton("◀", 52.dp, listOf(PcVncKeysyms.LEFT), onKey)
                        HoldButton("▶", 52.dp, listOf(PcVncKeysyms.RIGHT), onKey)
                    }
                    HoldButton("▼", 52.dp, listOf(PcVncKeysyms.DOWN), onKey)
                }
                Spacer(Modifier.width(10.dp))
                AnalogStick(onKey)
            }
            HoldButton("L3", 46.dp, listOf('5'.code), onKey, modifier = Modifier.align(Alignment.BottomStart).padding(start = 150.dp, bottom = 24.dp))
            // face buttons Y/X/B/A (right, mid-low)
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldButton("Y", 52.dp, listOf('Y'.code), onKey)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoldButton("X", 52.dp, listOf('X'.code), onKey)
                        HoldButton("B", 52.dp, listOf('B'.code), onKey)
                    }
                    HoldButton("A", 52.dp, listOf('A'.code), onKey)
                    HoldButton("R3", 46.dp, listOf('6'.code), onKey)
                }
            }
        } else {
            // ---- GAME-KEYBOARD (reference screenshot 2) ----
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 16.dp),
            ) {
                listOf('1', '2', '3', '4').forEach { ch ->
                    HoldPill(ch.toString(), listOf(ch.code), onKey, width = 44.dp)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 12.dp, top = 16.dp),
            ) {
                listOf("F1" to PcVncKeysyms.F1, "F2" to PcVncKeysyms.F2, "F3" to PcVncKeysyms.F3, "F4" to PcVncKeysyms.F4).forEach { (l, s) ->
                    HoldPill(l, listOf(s), onKey, width = 44.dp)
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 16.dp),
            ) {
                MouseCircle("MRB", NxDesktop.MASK_RIGHT, onMouse)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldButton("CTL", 48.dp, listOf(PcVncKeysyms.CONTROL_L), onKey)
                    HoldButton("TAB", 48.dp, listOf(PcVncKeysyms.TAB), onKey)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HoldButton("▲", 48.dp, listOf(PcVncKeysyms.UP), onKey)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HoldButton("◀", 48.dp, listOf(PcVncKeysyms.LEFT), onKey)
                        HoldButton("▶", 48.dp, listOf(PcVncKeysyms.RIGHT), onKey)
                    }
                    HoldButton("▼", 48.dp, listOf(PcVncKeysyms.DOWN), onKey)
                }
                Spacer(Modifier.width(8.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MouseCircle("MLB", NxDesktop.MASK_LEFT, onMouse)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HoldButton("R", 46.dp, listOf('R'.code), onKey)
                        HoldButton("E", 46.dp, listOf('E'.code), onKey)
                    }
                    HoldButton("SPACE", 56.dp, listOf(PcVncKeysyms.SPACE), onKey)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            ) {
                HoldPill("L CTRL", listOf(PcVncKeysyms.CONTROL_L), onKey)
                HoldPill("ESC", listOf(PcVncKeysyms.ESCAPE), onKey)
                HoldPill("ENTER", listOf(PcVncKeysyms.RETURN), onKey)
                HoldPill("L ALT", listOf(PcVncKeysyms.ALT_L), onKey)
                HoldPill("L SHIFT", listOf(PcVncKeysyms.SHIFT_L), onKey)
            }
        }

        // ---- the Winlator-style PROFILE SWITCHER (always visible, bottom-center) ----
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 44.dp),
        ) {
            ProfilePill("🖐", profile == NxInputProfile.TOUCHPAD) { onSwitchProfile(NxInputProfile.TOUCHPAD) }
            ProfilePill("🎮", profile == NxInputProfile.GAMEPAD) { onSwitchProfile(NxInputProfile.GAMEPAD) }
            ProfilePill("⌨", profile == NxInputProfile.GAMEKEYS) { onSwitchProfile(NxInputProfile.GAMEKEYS) }
        }
    }
}

@Composable
private fun ProfilePill(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(52.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) Color(0xFF3D6FE0) else Color(0x55101828))
            .border(1.dp, Color(0x88DDE6F5), RoundedCornerShape(18.dp))
            .pointerInput(label) { awaitEachGesture { awaitFirstDown(); awaitPointerEvent(); onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

