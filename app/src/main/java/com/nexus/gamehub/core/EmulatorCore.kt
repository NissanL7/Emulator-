package com.nexus.gamehub.core

/**
 * Contract every emulator core must satisfy. Cores are isolated behind this interface so new
 * systems can be added (libretro addons, future native cores) without touching the UI layer.
 */
interface EmulatorCore {
    val systemId: String
    val frameWidth: Int
    val frameHeight: Int

    fun isRomLoaded(): Boolean
    /** True when the core reached a halt/exit state and will ignore further cycles. */
    fun isHalted(): Boolean

    /** @throws IllegalArgumentException when the ROM is not valid for this core. */
    fun loadRom(data: ByteArray)
    fun reset()

    /** Execute up to [cycles] instructions (core may stop earlier if halted). */
    fun stepCycles(cycles: Int)

    /** Decrement audio/delay timers — call at 60 Hz. */
    fun tickTimers()

    /** Current video frame, 0/1 per pixel, row-major, [frameWidth] x [frameHeight]. */
    fun frame(): ByteArray

    /** [index] is the system-native key index (for CHIP-8: 0..15 hex keypad). */
    fun setKey(index: Int, pressed: Boolean)

    /** True while the core wants audio (e.g. CHIP-8 sound timer active). */
    fun isSoundActive(): Boolean

    /** Full serializable VM state (registers, memory, frame) for save states / rewind. */
    fun saveState(): ByteArray
    fun loadState(state: ByteArray)
}
