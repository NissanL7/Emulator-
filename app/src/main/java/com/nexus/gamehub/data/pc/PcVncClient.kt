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
) {
    @Volatile private var running = false
    private val writeLock = Any()
    private var socket: Socket? = null
    private var out: DataOutputStream? = null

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
                onReady(w, h)
                while (running) {
                    when (inp.readUnsignedByte()) {
                        0 -> readFrameUpdate(inp) { x, y, rw, rh, px -> onFrame(x, y, rw, rh, px) }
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
                runCatching { socket?.close() }
                socket = null
                out = null
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
    }

    /** Tap = click: press + release at guest coordinates. */
    fun click(x: Int, y: Int) {
        pointer(x, y, true)
        pointer(x, y, false)
    }

    /** Round 63: press/move/release — the overlay streams drags through this. */
    fun pointer(x: Int, y: Int, pressed: Boolean) {
        synchronized(writeLock) {
            val o = out ?: return
            runCatching {
                o.write(pointerEventBytes(x, y, pressed))
                o.flush()
            }
        }
    }

    /** Round 64: guest keyboard — RFB KeyEvent (X keysym), press or release. */
    fun key(keysym: Int, pressed: Boolean) {
        synchronized(writeLock) {
            val o = out ?: return
            runCatching {
                o.write(keyEventBytes(keysym, pressed))
                o.flush()
            }
        }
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

        /** Client → server setup: force 32bpp LE RGB, RAW-only encodings, first full update. */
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
            out.writeShort(1); out.writeInt(0) // exactly one encoding: RAW
            out.write(3); out.write(0) // FramebufferUpdateRequest, incremental = 0
            out.writeShort(0); out.writeShort(0); out.writeShort(w); out.writeShort(h)
            out.flush()
        }

        fun requestIncremental(out: DataOutputStream, w: Int, h: Int) {
            out.write(3); out.write(1) // FramebufferUpdateRequest, incremental = 1
            out.writeShort(0); out.writeShort(0); out.writeShort(w); out.writeShort(h)
            out.flush()
        }

        /** Round 63: RFB PointerEvent — type 5 + button-mask, 10 bytes (testable bytes). */
        fun pointerEventBytes(x: Int, y: Int, pressed: Boolean): ByteArray = byteArrayOf(
            5,
            (if (pressed) 1 else 0).toByte(),
            ((x shr 8) and 0xFF).toByte(),
            (x and 0xFF).toByte(),
            ((y shr 8) and 0xFF).toByte(),
            (y and 0xFF).toByte(),
            0, 0, 0,
            (if (pressed) 1 else 0).toByte(),
        )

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

        /** Reads ONE FramebufferUpdate and delivers each RAW rect. */
        fun readFrameUpdate(inp: DataInputStream, onRect: (Int, Int, Int, Int, IntArray) -> Unit) {
            inp.skipBytes(1) // padding
            val rects = inp.readUnsignedShort()
            for (r in 0 until rects) {
                val x = inp.readUnsignedShort()
                val y = inp.readUnsignedShort()
                val w = inp.readUnsignedShort()
                val h = inp.readUnsignedShort()
                val enc = inp.readInt()
                require(enc == 0) { "non-raw encoding $enc — server ignored the RAW-only set" }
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
}
