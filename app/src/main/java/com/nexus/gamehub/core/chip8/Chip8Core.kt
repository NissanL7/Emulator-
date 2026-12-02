package com.nexus.gamehub.core.chip8

import com.nexus.gamehub.core.EmulatorCore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.random.Random

/**
 * Nexus CHIP-8 core — an original from-scratch implementation in pure Kotlin (MIT, this project).
 *
 * - Full standard opcode set (00E0, 00EE, 0NNN ignored, 1NNN, 2NNN, 3XNN, 4XNN, 5XY0, 6XNN,
 *   7XNN, 8XY0..8XYE, 9XY0, ANNN, BNNN, CXNN, DXYN, EX9E, EXA1, FX07/0A/15/18/1E/29/33/55/65).
 * - Deterministic and JVM-testable: [Chip8CoreTest] exercises opcodes, drawing, timers, keypad
 *   wait, BCD, font addressing and state round-trips on CI.
 * - Quirk switches exist for cross-program compatibility; defaults are the common modern
 *   (SCHIP-style) behaviors. Tests only use quirk-independent opcodes.
 */
class Chip8Core : EmulatorCore {

    companion object {
        const val FRAME_W = 64
        const val FRAME_H = 32
        const val MEM_SIZE = 4096
        const val PROG_START = 0x200
        const val ROM_MAX = MEM_SIZE - PROG_START
        private const val FONT_OFFSET = 0x50

        private val FONT = intArrayOf(
            0xF0, 0x90, 0x90, 0x90, 0xF0, // 0
            0x20, 0x60, 0x20, 0x20, 0x70, // 1
            0xF0, 0x10, 0xF0, 0x80, 0xF0, // 2
            0xF0, 0x10, 0xF0, 0x10, 0xF0, // 3
            0x90, 0x90, 0xF0, 0x10, 0x10, // 4
            0xF0, 0x80, 0xF0, 0x10, 0xF0, // 5
            0xF0, 0x80, 0xF0, 0x90, 0xF0, // 6
            0xF0, 0x10, 0x20, 0x40, 0x40, // 7
            0xF0, 0x90, 0xF0, 0x90, 0xF0, // 8
            0xF0, 0x90, 0xF0, 0x10, 0xF0, // 9
            0xF0, 0x90, 0xF0, 0x90, 0x90, // A
            0xE0, 0x90, 0xE0, 0x90, 0xE0, // B
            0xF0, 0x80, 0x80, 0x80, 0xF0, // C
            0xE0, 0x90, 0x90, 0x90, 0xE0, // D
            0xF0, 0x80, 0xF0, 0x80, 0xF0, // E
            0xF0, 0x80, 0xF0, 0x80, 0x80, // F
        )
    }

    // Compatibility quirks (defaults = modern SCHIP-style behavior).
    var quirkShiftUsesVy: Boolean = false
    var quirkLoadStoreIncrementsI: Boolean = false
    var quirkClipSprites: Boolean = false
    var quirkLogicResetsVf: Boolean = true

    private val memory = ByteArray(MEM_SIZE)
    private val v = IntArray(16)
    private val stack = IntArray(16)
    private val display = ByteArray(FRAME_W * FRAME_H)
    private val keys = BooleanArray(16)
    private var stackPointer = 0
    private var pc = PROG_START
    private var index = 0
    private var delayTimer = 0
    private var soundTimer = 0
    private var halted = true
    private var romLoaded = false

    override val systemId: String = "chip8"
    override val frameWidth: Int = FRAME_W
    override val frameHeight: Int = FRAME_H

    // Introspection used by the UI and unit tests.
    val delayTimerValue: Int get() = delayTimer
    val soundTimerValue: Int get() = soundTimer
    val registersV: IntArray get() = v.copyOf()
    val registerI: Int get() = index
    val programCounter: Int get() = pc
    val stackSize: Int get() = stackPointer

    override fun isRomLoaded(): Boolean = romLoaded
    override fun isHalted(): Boolean = halted

    override fun loadRom(data: ByteArray) {
        if (data.size > ROM_MAX) {
            throw IllegalArgumentException(
                "CHIP-8 ROM too large: ${data.size} bytes (max $ROM_MAX). This is not a CHIP-8 program.",
            )
        }
        reset()
        System.arraycopy(data, 0, memory, PROG_START, data.size)
        romLoaded = true
        halted = false
    }

    override fun reset() {
        memory.fill(0)
        v.fill(0)
        stack.fill(0)
        display.fill(0)
        keys.fill(false)
        stackPointer = 0
        pc = PROG_START
        index = 0
        delayTimer = 0
        soundTimer = 0
        for (i in FONT.indices) {
            memory[FONT_OFFSET + i] = FONT[i].toByte()
        }
        halted = true
        romLoaded = false
    }

    override fun stepCycles(cycles: Int) {
        if (halted) return
        var remaining = cycles
        while (remaining-- > 0 && !halted) {
            stepOnce()
        }
    }

    private fun stepOnce() {
        val op = ((memory[pc].toInt() and 0xFF) shl 8) or (memory[pc + 1].toInt() and 0xFF)
        pc = (pc + 2) and 0xFFF
        val x = (op shr 8) and 0xF
        val y = (op shr 4) and 0xF
        val n = op and 0xF
        val nn = op and 0xFF
        val nnn = op and 0xFFF

        when (op shr 12) {
            0x0 -> when (op) {
                0x00E0 -> display.fill(0)
                0x00EE -> {
                    if (stackPointer == 0) {
                        halted = true
                        return
                    }
                    stackPointer--
                    pc = stack[stackPointer]
                }
                0x00FD -> {
                    // Exit: programs end here (standard CHIP-8 exit instruction).
                    halted = true
                    return
                }
                else -> {
                    // 0NNN (machine-code call to RCA 1802) is intentionally a no-op.
                }
            }

            0x1 -> pc = nnn

            0x2 -> {
                if (stackPointer >= stack.size) {
                    halted = true
                    return
                }
                stack[stackPointer] = pc
                stackPointer++
                pc = nnn
            }

            0x3 -> if (v[x] == nn) pc = (pc + 2) and 0xFFF
            0x4 -> if (v[x] != nn) pc = (pc + 2) and 0xFFF
            0x5 -> if (n == 0 && v[x] == v[y]) pc = (pc + 2) and 0xFFF
            0x6 -> v[x] = nn
            0x7 -> v[x] = (v[x] + nn) and 0xFF

            0x8 -> when (n) {
                0x0 -> v[x] = v[y]
                0x1 -> {
                    v[x] = v[x] or v[y]
                    if (quirkLogicResetsVf) v[0xF] = 0
                }
                0x2 -> {
                    v[x] = v[x] and v[y]
                    if (quirkLogicResetsVf) v[0xF] = 0
                }
                0x3 -> {
                    v[x] = v[x] xor v[y]
                    if (quirkLogicResetsVf) v[0xF] = 0
                }
                0x4 -> {
                    val sum = v[x] + v[y]
                    v[x] = sum and 0xFF
                    v[0xF] = if (sum > 0xFF) 1 else 0
                }
                0x5 -> {
                    val diff = v[x] - v[y]
                    v[x] = diff and 0xFF
                    v[0xF] = if (diff < 0) 0 else 1
                }
                0x6 -> {
                    val src = if (quirkShiftUsesVy) v[y] else v[x]
                    v[0xF] = src and 1
                    v[x] = (src shr 1) and 0xFF
                }
                0x7 -> {
                    val diff = v[y] - v[x]
                    v[x] = diff and 0xFF
                    v[0xF] = if (diff < 0) 0 else 1
                }
                0xE -> {
                    val src = if (quirkShiftUsesVy) v[y] else v[x]
                    v[0xF] = (src shr 7) and 1
                    v[x] = (src shl 1) and 0xFF
                }
                else -> {
                    halted = true
                    return
                }
            }

            0x9 -> if (n == 0 && v[x] != v[y]) pc = (pc + 2) and 0xFFF
            0xA -> index = nnn
            0xB -> pc = (nnn + v[0]) and 0xFFF
            0xC -> v[x] = Random.nextInt(256) and nn

            0xD -> {
                val originX = v[x] % FRAME_W
                val originY = v[y] % FRAME_H
                var collision = 0
                for (row in 0 until n) {
                    if (index + row >= MEM_SIZE) break
                    val py = if (quirkClipSprites) originY + row else (originY + row) % FRAME_H
                    if (py >= FRAME_H) break
                    val spriteRow = memory[index + row].toInt() and 0xFF
                    for (col in 0 until 8) {
                        if (spriteRow and (0x80 shr col) == 0) continue
                        val px = if (quirkClipSprites) originX + col else (originX + col) % FRAME_W
                        if (px >= FRAME_W) break
                        val p = py * FRAME_W + px
                        if (display[p].toInt() == 1) collision = 1
                        display[p] = (display[p].toInt() xor 1).toByte()
                    }
                }
                v[0xF] = collision
            }

            0xE -> when (nn) {
                0x9E -> if (keys[v[x] and 0xF]) pc = (pc + 2) and 0xFFF
                0xA1 -> if (!keys[v[x] and 0xF]) pc = (pc + 2) and 0xFFF
                else -> {
                    halted = true
                    return
                }
            }

            0xF -> when (nn) {
                0x07 -> v[x] = delayTimer
                0x0A -> {
                    val pressed = keys.indexOfFirst { it }
                    if (pressed >= 0) {
                        v[x] = pressed
                    } else {
                        pc = (pc - 2) and 0xFFF
                    }
                }
                0x15 -> delayTimer = v[x]
                0x18 -> soundTimer = v[x]
                0x1E -> index = (index + v[x]) and 0xFFF
                0x29 -> index = FONT_OFFSET + (v[x] and 0xF) * 5
                0x33 -> {
                    if (index + 2 >= MEM_SIZE) {
                        halted = true
                        return
                    }
                    memory[index] = ((v[x] / 100) % 10).toByte()
                    memory[index + 1] = ((v[x] / 10) % 10).toByte()
                    memory[index + 2] = (v[x] % 10).toByte()
                }
                0x55 -> {
                    for (j in 0..x) {
                        if (index + j >= MEM_SIZE) break
                        memory[index + j] = v[j].toByte()
                    }
                    if (!quirkLoadStoreIncrementsI) index = (index + x + 1) and 0xFFF
                }
                0x65 -> {
                    for (j in 0..x) {
                        if (index + j >= MEM_SIZE) break
                        v[j] = memory[index + j].toInt() and 0xFF
                    }
                    if (!quirkLoadStoreIncrementsI) index = (index + x + 1) and 0xFFF
                }
                else -> {
                    halted = true
                    return
                }
            }
        }
    }

    override fun tickTimers() {
        if (delayTimer > 0) delayTimer--
        if (soundTimer > 0) soundTimer--
    }

    override fun frame(): ByteArray = display.copyOf()

    override fun setKey(index: Int, pressed: Boolean) {
        if (index in 0..15) keys[index] = pressed
    }

    override fun isSoundActive(): Boolean = soundTimer > 0

    override fun saveState(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.write(memory)
        val vBytes = ByteArray(16)
        for (i in 0..15) vBytes[i] = v[i].toByte()
        out.write(vBytes)
        for (s in stack) out.writeInt(s)
        out.writeInt(pc)
        out.writeInt(index)
        out.writeInt(delayTimer)
        out.writeInt(soundTimer)
        out.writeInt(stackPointer)
        out.write(display)
        val kBytes = ByteArray(16)
        for (i in 0..15) kBytes[i] = if (keys[i]) 1 else 0
        out.write(kBytes)
        out.writeBoolean(halted)
        out.writeBoolean(romLoaded)
        out.flush()
        return bytes.toByteArray()
    }

    override fun loadState(state: ByteArray) {
        val input = DataInputStream(ByteArrayInputStream(state))
        input.readFully(memory, 0, MEM_SIZE)
        val vBytes = ByteArray(16)
        input.readFully(vBytes)
        for (i in 0..15) v[i] = vBytes[i].toInt() and 0xFF
        for (i in stack.indices) stack[i] = input.readInt()
        pc = input.readInt()
        index = input.readInt()
        delayTimer = input.readInt()
        soundTimer = input.readInt()
        stackPointer = input.readInt()
        input.readFully(display, 0, display.size)
        val kBytes = ByteArray(16)
        input.readFully(kBytes)
        for (i in 0..15) keys[i] = kBytes[i].toInt() != 0
        halted = input.readBoolean()
        romLoaded = input.readBoolean()
    }
}
