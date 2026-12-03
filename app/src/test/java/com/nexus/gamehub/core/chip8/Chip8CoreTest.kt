package com.nexus.gamehub.core.chip8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Deterministic tests for the Nexus CHIP-8 core. These run on the JVM in CI on every push —
 * the "works end-to-end" guarantee for the built-in core is enforced here.
 */
class Chip8CoreTest {

    private lateinit var core: Chip8Core

    @Before
    fun setUp() {
        core = Chip8Core()
    }

    private fun loadAndRun(vararg program: Int, cycles: Int = program.size / 2 + 5) {
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(cycles)
    }

    @Test
    fun `rom too large is rejected`() {
        val tooBig = ByteArray(Chip8Core.ROM_MAX + 1)
        try {
            core.loadRom(tooBig)
            throw AssertionError("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `load sets font and program start`() {
        core.loadRom(byteArrayOf(0x00, 0xE0.toByte()))
        assertEquals(0x200, core.programCounter)
        // '0' glyph first byte at FONT_OFFSET
        val memory = coreSaveMemory()
        assertEquals(0xF0, memory[0x50].toInt() and 0xFF)
        assertEquals(0x90, memory[0x51].toInt() and 0xFF)
    }

    private fun coreSaveMemory(): ByteArray {
        // read memory indirectly via saveState (first 4096 bytes are memory)
        return core.saveState().copyOfRange(0, 4096)
    }

    @Test
    fun `draw sets xor and collision flag`() {
        // 00E0 clear; A20E I=sprite@0x20E; 6000; 6100; D015 draw at (0,0) 5 rows; D015 redraw (collision, clears); 00FD
        val program = intArrayOf(
            0x00, 0xE0,
            0xA2, 0x0E,
            0x60, 0x00,
            0x61, 0x00,
            0xD0, 0x15,
            0xD0, 0x15,
            0x00, 0xFD,
            0xF0, 0x90, 0x90, 0x90, 0xF0,
        )
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(5)
        // sprite row 0xF0 = pixels at columns 0..3
        assertEquals(1, core.frame()[0].toInt())
        assertEquals(1, core.frame()[1].toInt())
        assertEquals(1, core.frame()[2].toInt())
        assertEquals(1, core.frame()[3].toInt())
        assertEquals(0, core.frame()[4].toInt())
        assertFalse(core.isHalted())
        core.stepCycles(1)
        assertEquals(1, core.registersV[0xF]) // collision detected
        assertEquals(0, core.frame()[0].toInt()) // XOR erased
        core.stepCycles(1)
        assertTrue(core.isHalted())
    }

    @Test
    fun `sprite wraps horizontally`() {
        // draw 2-wide sprite at x=63 -> wraps to x=0
        val program = intArrayOf(
            0x00, 0xE0,
            0xA2, 0x0C,
            0x60, 0x3F, // V0 = 63
            0x61, 0x00,
            0xD0, 0x12, // 2 rows tall
            0x00, 0xFD,
            0xC0, 0xC0, // sprite rows: two pixels each
        )
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(5)
        assertEquals(1, core.frame()[63].toInt())
        assertEquals(1, core.frame()[0].toInt()) // wrapped
    }

    @Test
    fun `arithmetic add sub and skip`() {
        // V0=5; V1=3; V0+=V1(8xy4) -> 8; V0-=V1(8xy5) -> 5; V0-=V1 -> 2; V2=1; skip-if V0==2 -> skips V2=2
        val program = intArrayOf(
            0x60, 0x05,
            0x61, 0x03,
            0x80, 0x14,
            0x80, 0x15,
            0x80, 0x15,
            0x62, 0x01,
            0x30, 0x02,
            0x62, 0x02,
            0x00, 0xFD,
        )
        loadAndRun(*program)
        assertEquals(2, core.registersV[0])
        assertEquals(1, core.registersV[2])
        assertTrue(core.isHalted())
    }

    @Test
    fun `add carry flag`() {
        val program = intArrayOf(0x60, 0xFF, 0x61, 0x02, 0x80, 0x14, 0x00, 0xFD)
        loadAndRun(*program)
        assertEquals(1, core.registersV[0]) // (0xFF + 2) & 0xFF
        assertEquals(1, core.registersV[0xF])
    }

    @Test
    fun `shift right and left`() {
        val program = intArrayOf(0x60, 0x08, 0x80, 0x06, 0x00, 0xFD)
        loadAndRun(*program)
        assertEquals(4, core.registersV[0])
        assertEquals(0, core.registersV[0xF])

        val core2 = Chip8Core()
        core2.loadRom(intArrayOf(0x60, 0x01, 0x80, 0x0E, 0x00, 0xFD).map { it.toByte() }.toByteArray())
        core2.stepCycles(10)
        assertEquals(2, core2.registersV[0])
        assertEquals(0, core2.registersV[0xF])
    }

    @Test
    fun `call and return`() {
        // 2206 call 0x206; 6001; 00FD; at 0x206: 6102; 00EE
        val program = intArrayOf(
            0x22, 0x06,
            0x60, 0x01,
            0x00, 0xFD,
            0x61, 0x02,
            0x00, 0xEE,
        )
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(1)
        assertEquals(0x206, core.programCounter)
        assertEquals(1, core.stackSize)
        core.stepCycles(4) // 6102, 00EE, 6001, 00FD
        assertEquals(1, core.registersV[0])
        assertEquals(2, core.registersV[1])
        assertTrue(core.isHalted()) // 00FD executed after return
    }

    @Test
    fun `timers decrement at 60hz ticks`() {
        val program = intArrayOf(0x61, 0x05, 0xF1, 0x15, 0xF1, 0x18, 0x00, 0xFD)
        loadAndRun(*program)
        assertEquals(5, core.delayTimerValue)
        assertEquals(5, core.soundTimerValue)
        repeat(5) { core.tickTimers() }
        assertEquals(0, core.delayTimerValue)
        assertEquals(0, core.soundTimerValue)
        assertFalse(core.isSoundActive())
    }

    @Test
    fun `key wait blocks until key pressed`() {
        val program = intArrayOf(0xF0, 0x0A, 0x00, 0xFD)
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(10)
        assertEquals(0x200, core.programCounter) // still waiting
        core.setKey(3, true)
        core.stepCycles(1)
        assertEquals(3, core.registersV[0])
        core.setKey(3, false)
        core.stepCycles(5)
        assertTrue(core.isHalted())
    }

    @Test
    fun `bcd stores hundreds tens units`() {
        val c2 = Chip8Core()
        c2.loadRom(intArrayOf(0x61, 0x7B, 0xF1, 0x33, 0x00, 0xFD).map { it.toByte() }.toByteArray())
        c2.stepCycles(10)
        val mem = c2.saveState().copyOfRange(0, 4096)
        assertEquals(1, mem[0].toInt()) // 123 -> 1,2,3 at I=0
        assertEquals(2, mem[1].toInt())
        assertEquals(3, mem[2].toInt())
    }

    @Test
    fun `font opcode points to digit glyph`() {
        val program = intArrayOf(0x60, 0x0B, 0xF0, 0x29, 0x00, 0xFD) // V0=B -> glyph at 0x50 + 11*5 = 0x87
        loadAndRun(*program)
        val mem = core.saveState().copyOfRange(0, 4096)
        assertEquals(0x87, core.registerI)
        assertEquals(0xE0, mem[0x87].toInt() and 0xFF) // 'B' glyph starts E0 90 E0 90 E0
    }

    @Test
    fun `save state round trip resumes identically`() {
        val program = intArrayOf(
            0x60, 0x10,
            0x61, 0x20,
            0x62, 0x30,
            0x63, 0x40,
            0x00, 0xFD,
        )
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(2) // V0, V1 set; PC=0x204

        val saved = core.saveState()
        val reference = Chip8Core()
        reference.loadRom(program.map { it.toByte() }.toByteArray())
        reference.stepCycles(2)

        core.stepCycles(2) // V2, V3 set, halted
        core.loadState(saved)

        assertEquals(reference.programCounter, core.programCounter)
        assertEquals(reference.registersV[0], core.registersV[0])
        assertEquals(reference.registersV[1], core.registersV[1])
        assertEquals(reference.registersV[2], core.registersV[2])
        assertFalse(core.isHalted())
        core.stepCycles(3) // 62 30, 63 40, 00FD
        assertEquals(0x40, core.registersV[3])
        assertTrue(core.isHalted())
    }

    @Test
    fun `clear screen opcode`() {
        val program = intArrayOf(
            0x00, 0xE0,
            0xA2, 0x0E,
            0x60, 0x00, 0x61, 0x00,
            0xD0, 0x15,
            0x00, 0xE0,
            0x00, 0xFD,
            0xF0, 0x90, 0x90, 0x90, 0xF0,
        )
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(5)
        assertTrue(core.frame().any { it.toInt() == 1 })
        core.stepCycles(2)
        assertTrue(core.frame().none { it.toInt() == 1 })
    }

    @Test
    fun `unknown opcode halts safely`() {
        val program = intArrayOf(0x80, 0x09) // 8xyN with unknown N=9
        core.loadRom(program.map { it.toByte() }.toByteArray())
        core.stepCycles(10)
        assertTrue(core.isHalted())
    }
}
