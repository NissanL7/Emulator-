package com.nexus.gamehub.data.pc

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Minimal RFB (VNC) 3.8 client for the IN-APP Windows display (round 44).
 *
 * The guest session runs an Xvnc virtual X server (the probe starts it when NXVNC=1)
 * inside proot. proot virtualizes the FILESYSTEM only — it shares the app's network
 * namespace — so the guest's 127.0.0.1:5900 is this app's 127.0.0.1:5900, and the
 * Windows app's pixels stream straight into a screen rendered inside NexusGameHub.
 * No external X server app, no mirroring to other apps, nothing else to install.
 *
 * Scope: RFB 3.8, None security, forced 32bpp little-endian pixel format, RAW
 * encoding only, pointer clicks (tap = click). Enough to see and drive Windows
 * installer/app GUIs. The protocol core is pure JVM and unit-tested against a
 * scripted server byte stream; the Android UI wraps it with a Bitmap.
 */
class PcVncClient(
    private val host: String = "127.0.0.1",
    private val port: Int = DEFAULT_PORT,
    private val onReady: (width: Int, height: Int) -> Unit,
    private val onFrame: (x: Int, y: Int, w: Int, h: Int, pixels: IntArray) -> Unit,
    private val onStatus: (String) -> Unit,
    // Round 70/72: cursor-POSITION feedback — the 0x574d5666 pseudo-encoding rect
    // carries the REAL guest pointer position (r70 used -223 = DesktopSize; wrong),
    // so the desktop UI can prove the input actually reaches the PC (and sync the
    // touchpad cursor to the guest's arrow).
    private val onCursorPosition: (x: Int, y: Int) -> Unit = { _, _ -> },
    // Round 73: the CURSOR SHAPE (RichCursor / CursorWithAlpha rect) — with a cursor
    // encoding requested, Xvnc STOPS painting the arrow into the framebuffer and
    // hands the shape + hotspot to us; the desktop draws it locally at the real
    // reported position (how every real VNC viewer works).
    private val onCursorImage: (argb: IntArray, w: Int, h: Int, hotX: Int, hotY: Int) -> Unit = { _, _, _, _, _ -> },
) {
    /** Round 70: stream liveness — true after the handshake, false once the read loop
     *  ends (server closed, socket error, handshake failure). The desktop screen
     *  auto-reconnects when this drops while the session is still live. */
    @Volatile
    var isAlive: Boolean = false
        private set

    /** Round 70: input diagnostics — PointerEvents / KeyEvents successfully written. */
    @Volatile
    var sentPointerEvents: Long = 0
        private set

    @Volatile
    var sentKeyEvents: Long = 0
        private set

    /** Round 73: the LAST input write failure (null = never failed) — surfaced in
     *  the desktop's Logs dialog so a silently-dying input path is visible. */
    @Volatile
    var lastInputError: String? = null
        private set

    @Volatile private var running = false
    private val writeLock = Any()
    private var socket: Socket? = null
    private var out: DataOutputStream? = null

    // ROUND 75 — THE INPUT FIX (device logs: "last input write error:
    // NetworkOnMainThreadException" + "input written: 1 pointer events" despite a
    // full trace of clicks): every UI-thread socket write THREW — Android kills
    // network ops on the main thread and the runCatching swallowed it, so gestures
    // and toolbar clicks never reached the X server. ALL input methods now ENQUEUE
    // (thread-safe, non-blocking, main-thread-safe) and a dedicated WRITER thread
    // owns every socket write — input works from any caller thread, forever.
    private sealed class WriteOp {
        class Bytes(val bytes: ByteArray, val countPointer: Boolean, val countKey: Boolean) : WriteOp()
        class Sleep(val ms: Long) : WriteOp()
    }

    private val writeQueue = java.util.concurrent.LinkedBlockingQueue<WriteOp>()
    @Volatile private var writerThread: Thread? = null

    private fun enqueue(op: WriteOp) {
        if (running) writeQueue.offer(op)
    }

    private fun startWriter() {
        val t = Thread {
            try {
                while (running) {
                    val op = writeQueue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    val o = out ?: continue
                    when (op) {
                        is WriteOp.Sleep -> runCatching { Thread.sleep(op.ms) }
                        is WriteOp.Bytes -> synchronized(writeLock) {
                            runCatching {
                                o.write(op.bytes)
                                o.flush()
                                if (op.countPointer) sentPointerEvents++
                                if (op.countKey) sentKeyEvents++
                            }.onFailure { lastInputError = it.message ?: it.javaClass.simpleName }
                        }
                    }
                }
            } catch (_: Exception) {
                // interrupted/closed — the reader's finally handles teardown state
            }
        }
        t.isDaemon = true
        t.name = "nx-vnc-writer"
        writerThread = t
        t.start()
    }

    fun start() {
        running = true
        Thread {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), 5000)
                socket = s
                val inp = DataInputStream(s.getInputStream().buffered(64 * 1024))
                val o = DataOutputStream(s.getOutputStream().buffered(64 * 1024))
                out = o
                val (w, h) = handshake(inp, o)
                synchronized(writeLock) { clientToServer(o, w, h) }
                isAlive = true
                startWriter() // round 75: the writer owns every subsequent write
                onReady(w, h)
                while (running) {
                    when (inp.readUnsignedByte()) {
                        0 -> readFrameUpdate(
                            inp,
                            { x, y, rw, rh, px -> onFrame(x, y, rw, rh, px) },
                            { cx, cy -> onCursorPosition(cx, cy) },
                            { argb, cw, ch, hx, hy -> onCursorImage(argb, cw, ch, hx, hy) },
                        )
                        1 -> { // SetColourMapEntries (never sent to a trueColor client; consume safely)
                            inp.skipBytes(1)
                            val n = inp.readUnsignedShort()
                            var remaining = 2 + n * 6
                            while (remaining > 0) { val k = inp.skipBytes(remaining); if (k <= 0) break; remaining -= k }
                        }
                        2 -> Unit // Bell
                        3 -> { // ServerCutText
                            inp.skipBytes(3)
                            var len = inp.readInt()
                            while (len > 0) { val k = inp.skipBytes(len); if (k <= 0) break; len -= k }
                        }
                        else -> onStatus("display: unknown server message")
                    }
                    if (!running) break
                    synchronized(writeLock) { requestIncremental(o, w, h) }
                }
            } catch (e: Exception) {
                if (running) onStatus("display stream ended: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                running = false
                isAlive = false
                writeQueue.clear()
                runCatching { socket?.close() }
                socket = null
                out = null
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        writeQueue.clear()
        runCatching { socket?.close() }
    }

    /** Tap = click: press + release at guest coordinates. */
    fun click(x: Int, y: Int) {
        pointer(x, y, true)
        pointer(x, y, false)
    }

    /** Round 63: press/move/release — the overlay streams drags through this.
     *  Round 75: enqueue-only (the writer thread owns the socket). */
    fun pointer(x: Int, y: Int, pressed: Boolean) {
        enqueue(
            WriteOp.Bytes(
                pointerEventBytes(x, y, pressed),
                countPointer = true,
                countKey = false,
            ),
        )
    }

    /**
     * Round 69: explicit button-mask pointer event — right/middle clicks and the
     * scroll wheel (buttons bit0=left, bit1=middle, bit2=right, bit3=wheel-up,
     * bit4=wheel-down; masks live in NxDesktop, ui.pc). A mask of 0 is a plain
     * move/hover — the touchpad mode's cursor motion uses it. Round 75: enqueue-only.
     */
    fun pointerButtons(x: Int, y: Int, buttons: Int) {
        enqueue(
            WriteOp.Bytes(
                pointerEventBytesMask(x, y, buttons),
                countPointer = true,
                countKey = false,
            ),
        )
    }

    /** Round 69: full click of an arbitrary button-mask at guest coordinates.
     *  Round 74/75: the press is held for [holdMs] before the release — a zero-length
     *  press can be dropped by X clients racing their event loops; 20 ms is
     *  invisible to the user and visible to X. The hold happens on the WRITER thread
     *  (the old main-thread Thread.sleep froze the UI and the write still threw). */
    fun clickButtons(x: Int, y: Int, buttons: Int, holdMs: Long = 20L) {
        enqueue(WriteOp.Bytes(pointerEventBytesMask(x, y, buttons), true, false))
        if (holdMs > 0) enqueue(WriteOp.Sleep(holdMs))
        enqueue(WriteOp.Bytes(pointerEventBytesMask(x, y, 0), false, false))
    }

    /** Round 69: one wheel step at guest coordinates (up = wheel-away). */
    fun scroll(x: Int, y: Int, up: Boolean) {
        val mask = if (up) 8 else 16
        enqueue(WriteOp.Bytes(pointerEventBytesMask(x, y, mask), true, false))
        enqueue(WriteOp.Bytes(pointerEventBytesMask(x, y, 0), false, false))
    }

    /** Round 64: guest keyboard — RFB KeyEvent (X keysym), press or release. */
    fun key(keysym: Int, pressed: Boolean) {
        enqueue(
            WriteOp.Bytes(
                keyEventBytes(keysym, pressed),
                countPointer = false,
                countKey = true,
            ),
        )
    }

    private fun sendPointer(x: Int, y: Int, pressed: Boolean) = pointer(x, y, pressed)

    companion object {
        const val DEFAULT_PORT = 5900

        /** RFB 3.8 version/security/ClientInit/ServerInit handshake. Returns width x height. */
        fun handshake(inp: DataInputStream, out: DataOutputStream): Pair<Int, Int> {
            val proto = ByteArray(12)
            inp.readFully(proto)
            val server = String(proto, Charsets.US_ASCII)
            require(server.startsWith("RFB")) { "not an RFB server: ${server.take(12)}" }
            // The version message is exactly 12 bytes INCLUDING the trailing newline.
            out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII)); out.flush()
            val n = inp.readUnsignedByte()
            var none = false
            repeat(n) { if (inp.readUnsignedByte() == 1) none = true }
            require(none) { "Xvnc offers no None security — the probe must start it with -SecurityTypes None" }
            out.write(1); out.flush() // choose None
            require(inp.readInt() == 0) { "security handshake failed" }
            out.write(1); out.flush() // ClientInit: share the desktop
            val w = inp.readUnsignedShort()
            val h = inp.readUnsignedShort()
            inp.readFully(ByteArray(16)) // server pixel format (we override it below)
            val nameLen = inp.readInt()
            inp.readFully(ByteArray(nameLen)) // desktop name (unused)
            return w to h
        }

        /**
         * Cursor-POSITION feedback encoding. Round 70 used -223 — WRONG, -223 is
         * DesktopSize in the RFB spec, so the position feedback never existed and
         * the touchpad model drifted from the REAL pointer (the "not connected"
         * feeling: the arrow moved, the dot didn't follow it, clicks landed offset).
         * TigerVNC source (common/rfb/encodings.h + VNCSConnectionST.cxx): when the
         * client requests pseudoEncodingVMwareCursorPosition = 0x574d5666, the
         * server sends a ZERO-PAYLOAD rect on every real pointer move whose x/y IS
         * the REAL X pointer position (CMsgReader: handler->setCursorPos(tl)).
         */
        const val CURSOR_POS_ENCODING = 0x574d5666

        /**
         * Round 73: LOCAL CURSOR. encodings.h: RichCursor = -239, CursorWithAlpha =
         * -314. Requesting a cursor encoding flips TigerVNC's `supportsLocalCursor`:
         * needRenderedCursor() then returns FALSE — the server STOPS painting the
         * arrow into the framebuffer (the visible-arrow evidence in every r63-r72
         * screenshot was the server telling us "you have no local cursor") and
         * instead sends the cursor SHAPE + hotspot, which we draw locally at the
         * REAL reported position. This is exactly how real VNC viewers work.
         */
        const val RICH_CURSOR_ENCODING = -239
        const val CURSOR_ALPHA_ENCODING = -314

        /** Client → server setup: force 32bpp LE RGB, RAW + local-cursor + cursor-
         *  position encodings, first full update (round 73). */
        fun clientToServer(out: DataOutputStream, w: Int, h: Int) {
            out.write(0); out.write(0); out.write(0); out.write(0) // SetPixelFormat: type + 3 padding
            out.write(32) // bits-per-pixel
            out.write(24) // depth
            out.write(0)  // big-endian-flag
            out.write(1)  // true-colour-flag
            out.writeShort(255); out.writeShort(255); out.writeShort(255) // max R/G/B
            out.write(16); out.write(8); out.write(0) // shifts R/G/B
            out.write(0); out.write(0); out.write(0) // padding
            out.write(2); out.write(0) // SetEncodings + padding
            out.writeShort(3); out.writeInt(0); out.writeInt(RICH_CURSOR_ENCODING); out.writeInt(CURSOR_POS_ENCODING)
            out.write(3); out.write(0) // FramebufferUpdateRequest, incremental = 0
            out.writeShort(0); out.writeShort(0); out.writeShort(w); out.writeShort(h)
            out.flush()
        }

        fun requestIncremental(out: DataOutputStream, w: Int, h: Int) {
            out.write(3); out.write(1) // FramebufferUpdateRequest, incremental = 1
            out.writeShort(0); out.writeShort(0); out.writeShort(w); out.writeShort(h)
            out.flush()
        }

        /**
         * RFB PointerEvent (RFC 6143 §5.2.6) — type 5 + button-mask + x/y U16 BE
         * = **6 BYTES**. THE r70 ROOT CAUSE (the mouse was never connected): since
         * r63 this client sent 10 bytes — 4 bogus trailing bytes per event — which
         * permanently DESYNCED the client→server channel: the server parsed event
         * one, then consumed the trailing garbage as bogus message starts (misparsed
         * SetPixelFormat / invalid types), so the X pointer NEVER moved while pixels
         * (server→client) kept flowing — a perfect desktop with a frozen center
         * arrow on every screenshot. The r63-era "10 bytes" framing was only ever
         * verified against itself; the spec, noVNC's notes and every real client
         * say 6. KeyEvent (8 bytes) was always correct — which is why keys worked
         * until the first pointer event corrupted the stream.
         */
        fun pointerEventBytesMask(x: Int, y: Int, buttons: Int): ByteArray = byteArrayOf(
            5,
            (buttons and 0xFF).toByte(),
            ((x shr 8) and 0xFF).toByte(),
            (x and 0xFF).toByte(),
            ((y shr 8) and 0xFF).toByte(),
            (y and 0xFF).toByte(),
        )

        /** Round 63 compat wrapper: pressed boolean = left-button mask. */
        fun pointerEventBytes(x: Int, y: Int, pressed: Boolean): ByteArray =
            pointerEventBytesMask(x, y, if (pressed) 1 else 0)

        /** Round 64: RFB KeyEvent — type 4, down-flag, 2 pad bytes, big-endian keysym. */
        fun keyEventBytes(keysym: Int, pressed: Boolean): ByteArray = byteArrayOf(
            4,
            (if (pressed) 1 else 0).toByte(),
            0, 0,
            ((keysym shr 24) and 0xFF).toByte(),
            ((keysym shr 16) and 0xFF).toByte(),
            ((keysym shr 8) and 0xFF).toByte(),
            (keysym and 0xFF).toByte(),
        )

        /** One RAW pixel in our forced little-endian B,G,R,X byte order → ARGB int. */
        fun decodeRawPixel(buf: ByteArray, i: Int): Int =
            (0xFF shl 24) or
                ((buf[i + 2].toInt() and 0xFF) shl 16) or
                ((buf[i + 1].toInt() and 0xFF) shl 8) or
                (buf[i].toInt() and 0xFF)

        /** Reads ONE FramebufferUpdate and delivers each RAW rect (and the round-73
         *  pseudo-rects): cursor-position (0x574d5666, zero payload, x/y = the REAL
         *  pointer), RichCursor (-239: BGRX pixels + MSB-first bitmask → ARGB) and
         *  CursorWithAlpha (-314: BGRA pixels, no mask) carry the cursor shape +
         *  hotspot (rect x/y). DesktopSize (-223) and LastRect (-224) are ignored. */
        fun readFrameUpdate(
            inp: DataInputStream,
            onRect: (Int, Int, Int, Int, IntArray) -> Unit,
            onCursorPos: (Int, Int) -> Unit = { _, _ -> },
            onCursorImage: (argb: IntArray, w: Int, h: Int, hotX: Int, hotY: Int) -> Unit = { _, _, _, _, _ -> },
        ) {
            inp.skipBytes(1) // padding
            val rects = inp.readUnsignedShort()
            for (r in 0 until rects) {
                val x = inp.readUnsignedShort()
                val y = inp.readUnsignedShort()
                val w = inp.readUnsignedShort()
                val h = inp.readUnsignedShort()
                val enc = inp.readInt()
                if (enc == CURSOR_POS_ENCODING) {
                    // Cursor position: zero payload on TigerVNC; skip any stray
                    // payload bytes defensively so the stream stays byte-aligned.
                    var skip = w * h * 4
                    while (skip > 0) { val k = inp.skipBytes(skip); if (k <= 0) break; skip -= k }
                    onCursorPos(x, y)
                    continue
                }
                if (enc == -223 || enc == -224) {
                    // DesktopSize / LastRect: header only, no pixel payload — ignore.
                    continue
                }
                if (enc == RICH_CURSOR_ENCODING || enc == CURSOR_ALPHA_ENCODING) {
                    // Cursor shape. RichCursor: w*h*4 BGRX pixels + ceil(w/8)*h
                    // bitmask (bit 0x80 of byte (y*stride + x/8) = opaque).
                    // CursorWithAlpha: w*h*4 BGRA pixels, no mask.
                    val count = w * h
                    val buf = ByteArray(count * 4)
                    inp.readFully(buf)
                    val mask = if (enc == RICH_CURSOR_ENCODING) {
                        val m = ByteArray(((w + 7) / 8) * h)
                        inp.readFully(m)
                        m
                    } else null
                    val argb = IntArray(count)
                    for (i in 0 until count) {
                        val px = i * 4
                        val alpha = if (mask != null) {
                            val bit = (mask[(i / w) * ((w + 7) / 8) + (i % w) / 8].toInt()
                                shr (7 - (i % w) % 8)) and 1
                            if (bit == 1) 0xFF shl 24 else 0
                        } else {
                            (buf[px + 3].toInt() and 0xFF) shl 24
                        }
                        argb[i] = alpha or
                            ((buf[px + 2].toInt() and 0xFF) shl 16) or
                            ((buf[px + 1].toInt() and 0xFF) shl 8) or
                            (buf[px].toInt() and 0xFF)
                    }
                    onCursorImage(argb, w, h, x, y) // rect x/y = the hotspot
                    continue
                }
                require(enc == 0) { "non-raw encoding $enc — server ignored the RAW+cursor set" }
                val count = w * h
                val buf = ByteArray(count * 4)
                inp.readFully(buf)
                val px = IntArray(count)
                for (i in 0 until count) px[i] = decodeRawPixel(buf, i * 4)
                onRect(x, y, w, h, px)
            }
        }
    }
}

/** X keysyms used by the display overlay's guest key bar (round 64). */
object PcVncKeysyms {
    const val BACKSPACE = 0xFF08
    const val TAB = 0xFF09
    const val RETURN = 0xFF0D
    const val ESCAPE = 0xFF1B
    const val LEFT = 0xFF51
    const val UP = 0xFF52
    const val RIGHT = 0xFF53
    const val DOWN = 0xFF54
    const val SPACE = 0x0020

    // Round 69 (NX desktop keyboard panel): navigation + sticky modifiers.
    const val HOME = 0xFF50
    const val PAGE_UP = 0xFF55
    const val PAGE_DOWN = 0xFF56
    const val END = 0xFF57
    const val INSERT = 0xFF63
    const val DELETE = 0xFFFF
    const val SHIFT_L = 0xFFE1
    const val CONTROL_L = 0xFFE3
    const val ALT_L = 0xFFE9
    const val SUPER_L = 0xFFEB // the Windows key
    const val F1 = 0xFFBE
    const val F2 = 0xFFBF
    const val F3 = 0xFFC0
    const val F4 = 0xFFC1
    const val F5 = 0xFFC2
    const val F6 = 0xFFC3
    const val F7 = 0xFFC4
    const val F8 = 0xFFC5
    const val F9 = 0xFFC6
    const val F10 = 0xFFC7
    const val F11 = 0xFFC8
    const val F12 = 0xFFC9
}
