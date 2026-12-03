package com.nexus.gamehub.data.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RomScannerTest {

    private fun nesRom(): ByteArray =
        byteArrayOf('N'.code.toByte(), 'E'.code.toByte(), 'S'.code.toByte(), 0x1A) + ByteArray(1024)

    private fun gbRom(): ByteArray {
        val bytes = ByteArray(0x4000)
        val logo = intArrayOf(0xCE, 0xED, 0x66, 0x66, 0xFA, 0x0D, 0x77, 0x7C)
        logo.forEachIndexed { i, v -> bytes[0x104 + i] = v.toByte() }
        return bytes
    }

    private fun gbaRom(): ByteArray {
        val bytes = ByteArray(0x1000)
        val header = intArrayOf(0x24, 0xFF, 0xAE, 0x51, 0x69, 0x9A, 0xA2, 0x21)
        header.forEachIndexed { i, v -> bytes[4 + i] = v.toByte() }
        return bytes
    }

    private fun genesisRom(): ByteArray {
        val bytes = ByteArray(0x2000)
        "SEGA".forEachIndexed { i, c -> bytes[0x100 + i] = c.code.toByte() }
        return bytes
    }

    @Test
    fun `detects ines magic`() {
        val result = RomScanner.scanBytes(nesRom(), "game.nes")
        assertEquals("nes", result.platformId)
        assertEquals("MAGIC", result.confidence)
    }

    @Test
    fun `detects gameboy boot logo`() {
        val result = RomScanner.scanBytes(gbRom(), "game.gb")
        assertEquals("gameboy", result.platformId)
        assertEquals("MAGIC", result.confidence)
    }

    @Test
    fun `detects gba header`() {
        val result = RomScanner.scanBytes(gbaRom(), "game.gba")
        assertEquals("gba", result.platformId)
    }

    @Test
    fun `detects sega header`() {
        val result = RomScanner.scanBytes(genesisRom(), "game.md")
        assertEquals("genesis", result.platformId)
    }

    @Test
    fun `chip8 by extension`() {
        val result = RomScanner.scanBytes(ByteArray(200) { it.toByte() }, "demo.ch8")
        assertEquals("chip8", result.platformId)
        assertEquals("WORKING", result.coreStatus)
    }

    @Test
    fun `snes copier header heuristic`() {
        val result = RomScanner.scanBytes(ByteArray(1024 + 512), "game.smc")
        assertEquals("snes", result.platformId)
        assertTrue(result.message.contains("copier header"))
    }

    @Test
    fun `unsupported platforms are labelled`() {
        val nds = RomScanner.scanBytes(ByteArray(4096), "game.nds")
        assertEquals("nds", nds.platformId)
        assertEquals("PLANNED", nds.coreStatus)

        val vita = RomScanner.scanBytes(ByteArray(4096), "game.vpk")
        assertEquals("UNSUPPORTED", vita.coreStatus)

        val exe = RomScanner.scanBytes(ByteArray(4096), "game.exe")
        assertEquals("pc", exe.platformId)
        assertEquals("EXPERIMENTAL", exe.coreStatus)
    }

    @Test
    fun `iso is recognised as unsupported disc`() {
        val bytes = ByteArray(0x9000)
        "CD001".forEachIndexed { i, c -> bytes[0x8001 + i] = c.code.toByte() }
        val result = RomScanner.scanBytes(bytes, "game.iso")
        assertEquals("disc", result.platformId)
        assertEquals("UNSUPPORTED", result.coreStatus)
    }

    @Test
    fun `zip with single nes rom is extracted`() {
        val inner = nesRom()
        val zipped = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("folder/game.nes"))
                zos.write(inner)
                zos.closeEntry()
            }
            bos.toByteArray()
        }
        val result = RomScanner.scanBytes(zipped, "archive.zip")
        assertEquals("nes", result.platformId)
        assertEquals("game.nes", result.effectiveName)
        assertTrue(result.effectiveBytes.contentEquals(inner))
        assertTrue(result.message.contains("ZIP"))
    }

    @Test
    fun `unknown extension stays unknown`() {
        val result = RomScanner.scanBytes(ByteArray(512), "mystery.xyz")
        assertEquals("unknown", result.platformId)
        assertEquals("UNSUPPORTED", result.coreStatus)
    }

    @Test
    fun `duplicate detection by name and size`() {
        assertTrue(RomScanner.isDuplicate("a.ch8", 100L, "a.ch8", 100L))
        assertFalse(RomScanner.isDuplicate("a.ch8", 100L, "a.ch8", 200L))
        assertFalse(RomScanner.isDuplicate("a.ch8", 100L, "b.ch8", 100L))
    }

    @Test
    fun `title derived from file name`() {
        assertEquals("Super Mario Demo", RomScanner.titleFromFileName("super_mario-demo.ch8"))
        assertEquals("Game", RomScanner.titleFromFileName("game.zip"))
    }

    @Test
    fun `exe detected via MZ magic`() {
        val bytes = byteArrayOf(0x4D, 0x5A) + ByteArray(2048)
        val result = RomScanner.scanBytes(bytes, "game.exe")
        assertEquals("pc", result.platformId)
        assertEquals("MAGIC", result.confidence)
        assertEquals("EXPERIMENTAL", result.coreStatus)
    }

    @Test
    fun `scanHeader uses full size for snes heuristic`() {
        val header = ByteArray(64 * 1024)
        val result = RomScanner.scanHeader(header, "game.smc", 6L * 1024 * 1024 + 512)
        assertEquals("snes", result.platformId)
        assertTrue(result.message.contains("copier header"))
    }

    @Test
    fun `file names are sanitized`() {
        val sanitized = RomScanner.sanitizeFileName("bad:name*here?.ch8")
        assertFalse(sanitized.contains(':'))
        assertFalse(sanitized.contains('*'))
    }
}
