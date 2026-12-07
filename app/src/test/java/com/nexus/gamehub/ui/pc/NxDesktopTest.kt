package com.nexus.gamehub.ui.pc

import com.nexus.gamehub.data.pc.NxFeaturesIni
import com.nexus.gamehub.data.pc.PcVncClient
import com.nexus.gamehub.data.pc.PcVncKeysyms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.File.createTempFile

/**
 * Round 69 (NX DESKTOP): the dedicated Windows-desktop screen's pure pieces —
 * the Winlator-style touchpad mouse math, the RFB button masks/byte framing,
 * the desktop session anchor file, and human-readable storage sizes.
 */
class NxDesktopTest {

    // ---- RFB button masks (Winlator-style mouse: L/R/M click + wheel) ----

    @Test
    fun `rfb button mask bits`() {
        assertEquals(0x01, NxDesktop.MASK_LEFT)
        assertEquals(0x02, NxDesktop.MASK_MIDDLE)
        assertEquals(0x04, NxDesktop.MASK_RIGHT)
        assertEquals(0x08, NxDesktop.MASK_WHEEL_UP)
        assertEquals(0x10, NxDesktop.MASK_WHEEL_DOWN)
        assertEquals(0x08, NxDesktop.wheelMask(true))
        assertEquals(0x10, NxDesktop.wheelMask(false))
    }

    @Test
    fun `pointer event mask bytes`() {
        fun maskByte(buttons: Int) = PcVncClient.pointerEventBytesMask(512, 288, buttons)[1].toInt() and 0xFF
        assertEquals(1, maskByte(NxDesktop.MASK_LEFT))
        assertEquals(2, maskByte(NxDesktop.MASK_MIDDLE))
        assertEquals(4, maskByte(NxDesktop.MASK_RIGHT))
        assertEquals(8, maskByte(NxDesktop.MASK_WHEEL_UP))
        assertEquals(16, maskByte(NxDesktop.MASK_WHEEL_DOWN))
        // A 0-mask pointer event is a plain move/hover (touchpad cursor motion).
        assertEquals(0, maskByte(0))
    }

    @Test
    fun `pointer event is exactly 6 bytes per RFC 6143 - the r70 mouse fix`() {
        // THE r70 ROOT CAUSE: r63-r70 sent 10 bytes (4 bogus trailing) — the input
        // channel desynced and the X pointer never moved while pixels kept flowing.
        // RFC 6143 §5.2.6: type(1) + button-mask(1) + x U16 BE(2) + y U16 BE(2) = 6.
        for (buttons in intArrayOf(0, 1, 2, 4, 8, 16)) {
            val ev = PcVncClient.pointerEventBytesMask(1023, 575, buttons)
            assertEquals(6, ev.size)
            assertEquals(5, ev[0].toInt() and 0xFF)
            assertEquals(buttons, ev[1].toInt() and 0xFF)
            assertEquals(1023, ((ev[2].toInt() and 0xFF) shl 8) or (ev[3].toInt() and 0xFF))
            assertEquals(575, ((ev[4].toInt() and 0xFF) shl 8) or (ev[5].toInt() and 0xFF))
        }
    }

    @Test
    fun `pressed boolean wrapper is the same 6-byte event`() {
        val press = PcVncClient.pointerEventBytes(512, 288, true)
        val release = PcVncClient.pointerEventBytes(512, 288, false)
        assertEquals(6, press.size)
        assertEquals(6, release.size)
        assertEquals(1, press[1].toInt() and 0xFF)
        assertEquals(0, release[1].toInt() and 0xFF)
        // x = 512 BE at [2..3], y = 288 BE at [4..5]
        assertEquals(2, press[2].toInt())
        assertEquals(0, press[3].toInt())
        assertEquals(1, press[4].toInt())
        assertEquals(32, press[5].toInt())
    }

    @Test
    fun `key event framing for sticky modifiers`() {
        val down = PcVncClient.keyEventBytes(PcVncKeysyms.SUPER_L, true)
        assertEquals(0x00, down[4].toInt() and 0xFF)
        assertEquals(0x00, down[5].toInt() and 0xFF)
        assertEquals(0xFF, down[6].toInt() and 0xFF)
        assertEquals(0xEB, down[7].toInt() and 0xFF)
        assertEquals(1, down[1].toInt() and 0xFF)
        val up = PcVncClient.keyEventBytes(PcVncKeysyms.CONTROL_L, false)
        assertEquals(0xE3, up[7].toInt() and 0xFF)
        assertEquals(0, up[1].toInt() and 0xFF)
    }

    @Test
    fun `round 69 keysym constants`() {
        assertEquals(0xFFE1, PcVncKeysyms.SHIFT_L)
        assertEquals(0xFFE3, PcVncKeysyms.CONTROL_L)
        assertEquals(0xFFE9, PcVncKeysyms.ALT_L)
        assertEquals(0xFFEB, PcVncKeysyms.SUPER_L)
        assertEquals(0xFFFF, PcVncKeysyms.DELETE)
        assertEquals(0xFF50, PcVncKeysyms.HOME)
        assertEquals(0xFF57, PcVncKeysyms.END)
        assertEquals(0xFF55, PcVncKeysyms.PAGE_UP)
        assertEquals(0xFF56, PcVncKeysyms.PAGE_DOWN)
        assertEquals(0xFFBE, PcVncKeysyms.F1)
        assertEquals(0xFFC9, PcVncKeysyms.F12)
    }

    // ---- Winlator-style touchpad cursor ----

    @Test
    fun `touchpad cursor starts centered and clamped`() {
        val m = TouchpadMouse(1024, 576)
        assertEquals(512 to 288, m.pos)
        val clamped = TouchpadMouse(2, 2)
        assertEquals(1 to 1, clamped.pos)
    }

    @Test
    fun `touchpad drag scales by sensitivity over letterbox scale`() {
        val m = TouchpadMouse(1024, 576, TouchpadMouse.DEFAULT_SENSITIVITY)
        // scale 2.0 screen-px per guest-px: 20 screen px = 10 guest px * 1.7 = 17
        val (x, y) = m.moveBy(20f, 20f, 2f)
        assertEquals(529, x)
        assertEquals(305, y)
    }

    @Test
    fun `touchpad drag never leaves the guest frame`() {
        val m = TouchpadMouse(1024, 576)
        repeat(100) { m.moveBy(5000f, 5000f, 0.5f) }
        assertEquals(1023 to 575, m.pos)
        repeat(100) { m.moveBy(-5000f, -5000f, 0.5f) }
        assertEquals(0 to 0, m.pos)
    }

    @Test
    fun `touchpad teleport and center`() {
        val m = TouchpadMouse(1024, 576)
        m.teleport(10, 10)
        assertEquals(10 to 10, m.pos)
        assertEquals(512 to 288, m.center())
        // degenerate scale must not divide by zero
        m.moveBy(10f, 10f, 0f)
        assertTrue(m.x > 512)
    }

    @Test
    fun `sensitivity is clamped`() {
        assertEquals(TouchpadMouse.MIN_SENSITIVITY, TouchpadMouse(100, 100, 0.1f).sensitivity)
        assertEquals(TouchpadMouse.MAX_SENSITIVITY, TouchpadMouse(100, 100, 9f).sensitivity)
    }

    @Test
    fun `tap thresholds are Winlator-sane`() {
        assertTrue(TouchpadMouse.TAP_MAX_MS in 150..350)
        assertTrue(TouchpadMouse.TAP_MAX_PX in 6f..20f)
        assertTrue(TouchpadMouse.SCROLL_STEP_PX in 24f..80f)
        // round 74 gesture set
        assertTrue(TouchpadMouse.LONG_PRESS_MS in 350f..700f)
        assertTrue(TouchpadMouse.DRAG_SLOP_PX_AFTER_HOLD in 8f..30f)
        assertTrue(TouchpadMouse.DOUBLE_TAP_MS in 220f..500f)
        assertTrue(TouchpadMouse.DOUBLE_TAP_SLOP_PX in 16f..48f)
        assertTrue(TouchpadMouse.CLICK_HOLD_MS in 10..60)
        assertTrue(TouchpadMouse.DOUBLE_CLICK_GAP_MS in 40..120)
        // the long-press must be distinctly longer than a tap so the two never collide
        assertTrue(TouchpadMouse.LONG_PRESS_MS > TouchpadMouse.TAP_MAX_MS)
        assertTrue(TouchpadMouse.DOUBLE_TAP_MS > TouchpadMouse.TAP_MAX_MS)
    }

    // ---- round 79: the PC HUB rebuild (mockup interface) ----

    @Test
    fun `features ini round-trips through the super-script key grammar`() {
        val s = NxFeaturesIni.Settings(
            profile = "gaming",
            box64Preset = "stability",
            audioLatency = "90",
            debug = true,
            dxvkHud = true,
            legacyExtensions = false,
        )
        val text = NxFeaturesIni.build(s)
        // the r78 script parses KEY=VAL lines; PROFILE / BOX64_PRESET / AUDIO_LATENCY
        // / DEBUG=1 / ENV_DXVK_HUD=fps must all appear verbatim
        assertTrue(text.contains("PROFILE=gaming"))
        assertTrue(text.contains("BOX64_PRESET=stability"))
        assertTrue(text.contains("AUDIO_LATENCY=90"))
        assertTrue(text.contains("DEBUG=1"))
        assertTrue(text.contains("ENV_DXVK_HUD=fps"))
        assertFalse(text.contains("MESA_EXTENSION"))
        val back = NxFeaturesIni.parse(text)
        assertEquals(s, back)
        // empty settings build a comment-only ini (all features default-off)
        val empty = NxFeaturesIni.build(NxFeaturesIni.Settings())
        assertFalse(empty.contains("PROFILE="))
        assertTrue(NxFeaturesIni.parse(empty).isEmpty)
    }

    @Test
    fun `hub maps imported exes to the wine Z drive path`() {
        val romsPc = File("/data/app/roms/pc")
        val exe = File(romsPc, "Imported/Foo/game.exe")
        assertEquals("Z:\\nexusrom\\Imported\\Foo\\game.exe", zPathOf(exe, romsPc))
        val flat = File(romsPc, "Imported/setup.exe")
        assertEquals("Z:\\nexusrom\\Imported\\setup.exe", zPathOf(flat, romsPc))
    }

    // ---- round 76: input profiles + mobile storage ----

    @Test
    fun `input profile enum has the three Winlator profiles`() {
        assertEquals(3, NxInputProfile.values().size)
        assertEquals("TOUCHPAD", NxInputProfile.TOUCHPAD.name)
        assertEquals("GAMEPAD", NxInputProfile.GAMEPAD.name)
        assertEquals("GAMEKEYS", NxInputProfile.GAMEKEYS.name)
    }

    @Test
    fun `game keysym letters use the X ASCII convention`() {
        // The overlay sends letters via Char.code — X keysyms for ASCII letters
        // are the uppercase ASCII codes ('W' = 0x57), so the guest receives W.
        assertEquals(0x57, 'W'.code)
        assertEquals(0x45, 'E'.code)
        assertEquals(0x52, 'R'.code)
        assertEquals(0x31, '1'.code)
    }

    // ---- round 70: input-truth protocol (RAW + cursor-position encodings) ----

    @Test
    fun `clientToServer requests RAW + RichCursor + cursor-position encodings`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d -> PcVncClient.clientToServer(d, 1024, 576) }
        val b = out.toByteArray()
        // layout: 4 (SetPixelFormat hdr) + 16 (pixel format) + 2 (SetEncodings hdr) = 22
        val count = ((b[22].toInt() and 0xFF) shl 8) or (b[23].toInt() and 0xFF)
        assertEquals(3, count)
        // first encoding: RAW = 0x00000000
        assertEquals(0, b[24].toInt()); assertEquals(0, b[25].toInt())
        assertEquals(0, b[26].toInt()); assertEquals(0, b[27].toInt())
        // second encoding: RichCursor -239 = 0xFFFFFF11 (big-endian)
        assertEquals(0xFF, b[28].toInt() and 0xFF)
        assertEquals(0xFF, b[29].toInt() and 0xFF)
        assertEquals(0xFF, b[30].toInt() and 0xFF)
        assertEquals(0x11, b[31].toInt() and 0xFF)
        // third encoding: TigerVNC cursor position 0x574d5666 (big-endian 57 4d 56 66).
        assertEquals(0x57, b[32].toInt() and 0xFF)
        assertEquals(0x4d, b[33].toInt() and 0xFF)
        assertEquals(0x56, b[34].toInt() and 0xFF)
        assertEquals(0x66, b[35].toInt() and 0xFF)
    }

    @Test
    fun `readFrameUpdate decodes a RichCursor shape with bitmask`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(0); d.writeByte(0); d.writeShort(1)
            // rect: x=1 y=2 (hotspot), 2x1 cursor, encoding -239
            d.writeShort(1); d.writeShort(2); d.writeShort(2); d.writeShort(1)
            d.writeInt(-239)
            // 2 BGRX pixels: red-ish and green-ish
            d.write(byteArrayOf(0x10, 0x20, 0x30, 0x00, 0x40, 0x50, 0x60, 0x00))
            // mask: stride ceil(2/8)=1, 1 row: bits 1,0 -> only pixel 0 opaque
            d.write(byteArrayOf(0x80.toByte()))
        }
        var shapeArgb: IntArray? = null
        var shapeW = 0; var shapeH = 0; var shapeHotX = 0; var shapeHotY = 0
        val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        assertEquals(0, inS.readUnsignedByte())
        PcVncClient.readFrameUpdate(
            inS,
            { _, _, _, _, _ -> },
            { _, _ -> },
            { argb, w, h, hx, hy -> shapeArgb = argb; shapeW = w; shapeH = h; shapeHotX = hx; shapeHotY = hy },
        )
        assertEquals(2, shapeW); assertEquals(1, shapeH)
        assertEquals(1, shapeHotX); assertEquals(2, shapeHotY) // rect x/y = the hotspot
        // pixel 0 opaque red: 0xFF302010; pixel 1 masked OUT: 0x00605040
        assertEquals(0xFF302010L.toInt(), shapeArgb!![0])
        assertEquals(0x00605040L.toInt(), shapeArgb!![1])
    }

    @Test
    fun `readFrameUpdate decodes CursorWithAlpha without mask`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(0); d.writeByte(0); d.writeShort(1)
            d.writeShort(0); d.writeShort(0); d.writeShort(1); d.writeShort(1)
            d.writeInt(-314)
            d.write(byteArrayOf(0x10, 0x20, 0x30, 0x40.toByte())) // BGRA
        }
        var argb: IntArray? = null
        val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        assertEquals(0, inS.readUnsignedByte())
        PcVncClient.readFrameUpdate(
            inS,
            { _, _, _, _, _ -> },
            { _, _ -> },
            { a, _, _, _, _ -> argb = a },
        )
        // BGRA 10 20 30 40 -> 0x40302010
        assertEquals(0x40302010L.toInt(), argb!![0])
    }

    @Test
    fun `readFrameUpdate parses cursor-position rect without payload`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(0)          // FramebufferUpdate
            d.writeByte(0)          // padding
            d.writeShort(2)         // two rects
            // rect 1: cursor-position pseudo-encoding — x/y carry the real pointer
            d.writeShort(733); d.writeShort(315)
            d.writeShort(0); d.writeShort(0)
            d.writeInt(PcVncClient.CURSOR_POS_ENCODING) // -223, no payload
            // rect 2: a normal 1x1 RAW rect
            d.writeShort(0); d.writeShort(0); d.writeShort(1); d.writeShort(1)
            d.writeInt(0)
            d.writeInt(0x11223344)  // one BGRX pixel
        }
        var cursor: Pair<Int, Int>? = null
        var rect: Pair<Int, IntArray>? = null
        val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        // The client loop reads the message-type byte BEFORE readFrameUpdate (which
        // then skips exactly one padding byte) — mirror that here.
        assertEquals(0, inS.readUnsignedByte())
        PcVncClient.readFrameUpdate(
            inS,
            { _, _, _, _, px -> rect = 1 to px },
            { x, y -> cursor = x to y },
        )
        assertEquals(733 to 315, cursor)
        assertEquals(1, rect?.second?.size)
        // BGRX bytes 11 22 33 44 decode to 0xFF332211 in our forced LE format.
        // R70 TRAP (device-proven via the JUnit XML): 0xFF332211 > Int.MAX so the
        // literal is a LONG — boxed Long vs Int never equals (r64 lesson class).
        // Normalize through toInt() — the r64 test used "%08X".format for this.
        assertEquals(0xFF332211L.toInt(), rect?.second?.get(0))
    }

    @Test
    fun `readFrameUpdate ignores DesktopSize and LastRect without desync`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(0); d.writeByte(0); d.writeShort(3)
            // DesktopSize (-223): header only, no payload — must be IGNORED (r70
            // misreported it as a cursor position)
            d.writeShort(0); d.writeShort(0); d.writeShort(800); d.writeShort(480)
            d.writeInt(-223)
            // LastRect (-224): header only, no payload
            d.writeShort(0); d.writeShort(0); d.writeShort(0); d.writeShort(0)
            d.writeInt(-224)
            // cursor position: x/y = the REAL pointer, zero payload
            d.writeShort(900); d.writeShort(40)
            d.writeShort(0); d.writeShort(0)
            d.writeInt(PcVncClient.CURSOR_POS_ENCODING)
        }
        var cursor: Pair<Int, Int>? = null
        var rects = 0
        val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
        assertEquals(0, inS.readUnsignedByte())
        PcVncClient.readFrameUpdate(
            inS,
            { _, _, _, _, _ -> rects++ },
            { x, y -> cursor = x to y },
        )
        assertEquals(0, rects)
        assertEquals(900 to 40, cursor)
    }

    @Test
    fun `readFrameUpdate still rejects unknown encodings`() {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(0); d.writeByte(0); d.writeShort(1)
            d.writeShort(0); d.writeShort(0); d.writeShort(2); d.writeShort(2)
            d.writeInt(16) // HEXTILE — never requested
        }
        try {
            val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(out.toByteArray()))
            assertEquals(0, inS.readUnsignedByte()) // message type, consumed by the client loop
            PcVncClient.readFrameUpdate(
                inS,
                { _, _, _, _, _ -> },
            )
            org.junit.Assert.fail("expected a require() failure for the unknown encoding")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("non-raw encoding"))
        }
    }

    // ---- desktop session anchor + storage helpers ----

    @Test
    fun `desktop session anchor is created idempotently`() {
        val tmp = createTempDir()
        try {
            val romsPc = File(tmp, "roms/pc")
            val exe1 = NxDesktop.desktopSessionExe(romsPc)
            assertTrue(exe1.isFile)
            assertEquals(romsPc, exe1.parentFile)
            val stamp = exe1.readText()
            val exe2 = NxDesktop.desktopSessionExe(romsPc)
            assertEquals(exe1, exe2)
            assertEquals(stamp, exe2.readText())
            // The imported-folder helper lives INSIDE the Z-drive.
            assertTrue(NxDesktop.importedDir(romsPc).path.endsWith("Imported"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `safe file name sanitizes picked SAF names`() {
        assertEquals("setup.exe", NxDesktop.safeFileName("setup.exe"))
        assertEquals("my game (2).exe", NxDesktop.safeFileName("my game (2).exe"))
        assertEquals("weird___name.exe", NxDesktop.safeFileName("weird/\$*name.exe"))
        assertEquals("imported.bin", NxDesktop.safeFileName("   "))
    }

    @Test
    fun `human bytes formatting`() {
        assertEquals("512 B", NxDesktop.humanBytes(512))
        assertEquals("1 KB", NxDesktop.humanBytes(1024))
        assertTrue(NxDesktop.humanBytes(5 * 1024 * 1024).endsWith("MB"))
        assertTrue(NxDesktop.humanBytes(3L * 1024 * 1024 * 1024).endsWith("GB"))
    }
}
