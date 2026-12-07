package com.nexus.gamehub.ui.pc

import java.io.File
import java.util.Locale

/**
 * NX DESKTOP (round 69) — pure, unit-testable pieces of the dedicated Windows-desktop
 * screen: RFB button masks, the Winlator-style touchpad cursor math, and small
 * host-side helpers. NO Android imports — everything here runs in plain JVM tests.
 */
object NxDesktop {
    const val ROUND = 78

    // RFB PointerEvent button-mask bits (the spec's bits 0..4 — unit-tested byte framing
    // in NxDesktopTest): bit0=left, bit1=middle, bit2=right, bit3=wheel-up, bit4=wheel-down.
    const val MASK_LEFT = 0x01
    const val MASK_MIDDLE = 0x02
    const val MASK_RIGHT = 0x04
    const val MASK_WHEEL_UP = 0x08
    const val MASK_WHEEL_DOWN = 0x10

    fun wheelMask(up: Boolean): Int = if (up) MASK_WHEEL_UP else MASK_WHEEL_DOWN

    /**
     * The desktop session's argv anchor file. The launch plan binds the exe's PARENT
     * directory to /nexusrom (= Z:\nexusrom in wine) and in desktop mode the chain runs
     * `explorer /desktop` INSTEAD of the exe — so a tiny marker file inside roms/pc is
     * all a game-less desktop needs to boot. Creating it is idempotent.
     */
    fun desktopSessionExe(romsPc: File): File {
        if (!romsPc.isDirectory) romsPc.mkdirs()
        val anchor = File(romsPc, "NxDesktopSession.exe")
        if (!anchor.isFile) {
            anchor.writeText(
                "NX desktop session anchor file.\r\n" +
                    "The Windows desktop binds this folder as Z:\\nexusrom - " +
                    "your games and installers live here.\r\n" +
                    "Never launch THIS file; use the desktop or the console.\r\n",
            )
        }
        return anchor
    }

    /** SAF-picked files land here (Z:\nexusrom\Imported inside Windows). */
    fun importedDir(romsPc: File): File = File(romsPc, "Imported")

    /** Filesystem-safe copy of a picked file name. */
    fun safeFileName(name: String): String =
        name.trim().replace(Regex("[^A-Za-z0-9 ._()\\-]"), "_").ifBlank { "imported.bin" }

    /** Human-readable size for the storage manager. */
    fun humanBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/**
 * Winlator-style TOUCHPAD mouse: the screen acts like a laptop touchpad. The finger
 * position and the guest cursor position are DECOUPLED — drags move the cursor by the
 * finger's delta (scaled by [sensitivity]), and taps/clicks land at the CURSOR, not
 * under the finger. The instance tracks the guest cursor for the whole screen so
 * gestures, the on-screen buttons and the local cursor dot all agree on one position.
 */
class TouchpadMouse(
    val guestW: Int,
    val guestH: Int,
    sensitivity: Float = DEFAULT_SENSITIVITY,
) {
    companion object {
        const val DEFAULT_SENSITIVITY = 1.7f
        const val MIN_SENSITIVITY = 0.6f
        const val MAX_SENSITIVITY = 4f

        /** A press+lift inside these bounds is a tap (= click), not a move. */
        const val TAP_MAX_MS = 260L
        const val TAP_MAX_PX = 12f

        /** Two-finger drag: one wheel event per this many screen px of vertical travel. */
        const val SCROLL_STEP_PX = 48f

        /** Round 74 (Winlator gesture set): a hold longer than this starts the
         *  long-press gesture — right-click on release WITHOUT movement, or a
         *  press-and-drag (text/file selection) once the finger moves. */
        const val LONG_PRESS_MS = 480f

        /** Movement (screen px) after the long-press threshold that turns the hold
         *  into a press-and-drag. */
        const val DRAG_SLOP_PX_AFTER_HOLD = 14f

        /** Two taps inside this window (and this close) are a DOUBLE CLICK —
         *  what opens icons in the Windows explorer. */
        const val DOUBLE_TAP_MS = 320f
        const val DOUBLE_TAP_SLOP_PX = 28f

        /** How long a click's button press is held before the release (ms) — a
         *  press with zero duration can be dropped by X clients racing their
         *  event loops; 20 ms is invisible to the user and visible to X. */
        const val CLICK_HOLD_MS = 20L
        const val DOUBLE_CLICK_GAP_MS = 70L
    }

    var sensitivity: Float = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    var x: Int = (guestW / 2).coerceIn(0, (guestW - 1).coerceAtLeast(0))
        private set
    var y: Int = (guestH / 2).coerceIn(0, (guestH - 1).coerceAtLeast(0))
        private set

    /** Cursor position as the (x, y) pair the VNC layer sends. */
    val pos: Pair<Int, Int> get() = x to y

    /**
     * Move by a SCREEN-space drag delta (px). [scale] is the letterbox scale
     * (screen px per guest px); the guest delta is scaled by [sensitivity] on top.
     * Returns the new clamped cursor position.
     */
    fun moveBy(dxScreen: Float, dyScreen: Float, scale: Float): Pair<Int, Int> {
        val s = if (scale > 0.0001f) scale else 1f
        val nx = x + ((dxScreen / s) * sensitivity).toInt()
        val ny = y + ((dyScreen / s) * sensitivity).toInt()
        x = nx.coerceIn(0, (guestW - 1).coerceAtLeast(0))
        y = ny.coerceIn(0, (guestH - 1).coerceAtLeast(0))
        return x to y
    }

    /** Jump the cursor (e.g. Direct-mode taps realign the touchpad cursor). */
    fun teleport(gx: Int, gy: Int): Pair<Int, Int> {
        x = gx.coerceIn(0, (guestW - 1).coerceAtLeast(0))
        y = gy.coerceIn(0, (guestH - 1).coerceAtLeast(0))
        return x to y
    }

    fun center(): Pair<Int, Int> = teleport(guestW / 2, guestH / 2)
}
