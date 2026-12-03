package com.nexus.gamehub.data.scanner

import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.core.CoreStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * ROM/format detection using magic bytes first, then extensions, then heuristics.
 * Pure JVM logic — covered by RomScannerTest in CI.
 */
object RomScanner {

    data class ScanResult(
        val platformId: String,
        val coreStatus: String,
        val confidence: String, // MAGIC / EXTENSION / HEURISTIC / NONE
        val message: String,
        val effectiveName: String,
        val effectiveBytes: ByteArray,
    )

    val knownExtensions: Set<String> = setOf(
        "ch8", "c8", "nes", "gb", "gbc", "smc", "sfc", "md", "gen", "smd", "gba",
        "nds", "n64", "z64", "v64", "iso", "cue", "bin", "pbp", "vpk", "exe", "apk",
        "3ds", "cci", "zip",
    )

    private const val MAX_ZIP_INNER = 64L * 1024 * 1024

    /** Main entry: detect format, unwrap single-ROM zips, return everything the importer needs. */
    fun scanBytes(data: ByteArray, fileName: String): ScanResult {
        if (isZip(data)) {
            val inner = extractFirstRom(data)
            if (inner != null) {
                val res = detectRaw(inner.bytes, inner.name)
                return res.copy(
                    message = "${res.message} (extracted from ZIP)",
                    effectiveName = inner.name,
                    effectiveBytes = inner.bytes,
                )
            }
            return ScanResult(
                platformId = "unknown",
                coreStatus = CoreStatus.UNSUPPORTED.name,
                confidence = "NONE",
                message = "ZIP contains no recognizable ROM file (multi-file or unknown contents).",
                effectiveName = fileName,
                effectiveBytes = data,
            )
        }
        return detectRaw(data, fileName)
    }

    /**
     * Header-only detection for the streaming import path. [header] is the first chunk of the
     * file (magic bytes live at fixed offsets, so 64 KB is enough); [fullSize] feeds the
     * size-based heuristics (e.g. the SNES 512-byte copier-header test).
     */
    fun scanHeader(header: ByteArray, fileName: String, fullSize: Long?): ScanResult =
        detectRaw(header, fileName, fullSize)

    private fun isZip(data: ByteArray): Boolean =
        data.size >= 4 && data[0] == 0x50.toByte() && data[1] == 0x4B.toByte()

    private fun extractFirstRom(data: ByteArray): Inner? {
        return try {
            ZipInputStream(ByteArrayInputStream(data)).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory && !name.contains("__MACOSX")) {
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext in knownExtensions && ext != "zip") {
                            val out = ByteArrayOutputStream()
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            var read: Int
                            while (zip.read(buffer).also { read = it } > 0) {
                                total += read
                                if (total > MAX_ZIP_INNER) return null
                                out.write(buffer, 0, read)
                            }
                            return Inner(name.substringAfterLast('/'), out.toByteArray())
                        }
                    }
                    entry = zip.nextEntry
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private data class Inner(val name: String, val bytes: ByteArray)

    private fun detectRaw(data: ByteArray, fileName: String, fullSize: Long? = null): ScanResult {
        val name = fileName.lowercase()
        val ext = name.substringAfterLast('.', "")
        // [fullSize] is the complete file size when only a header was read (streaming import).
        val size = fullSize ?: data.size.toLong()

        fun result(platformId: String, confidence: String, message: String): ScanResult {
            val status = CoreRegistry.statusOf(platformId)
            return ScanResult(
                platformId = platformId,
                coreStatus = status.name,
                confidence = confidence,
                message = message,
                effectiveName = fileName,
                effectiveBytes = data,
            )
        }

        // ---- Magic bytes ----
        if (size >= 2 && data[0] == 'M'.code.toByte() && data[1] == 'Z'.code.toByte()) {
            return result("pc", "MAGIC", "DOS/Windows executable (MZ header).")
        }
        if (size >= 4 && data[0] == 'N'.code.toByte() && data[1] == 'E'.code.toByte() &&
            data[2] == 'S'.code.toByte() && data[3] == 0x1A.toByte()
        ) {
            return result("nes", "MAGIC", "iNES header detected.")
        }
        if (size >= 0x134 && hasBytes(data, 0x104, intArrayOf(0xCE, 0xED, 0x66, 0x66, 0xFA, 0x0D, 0x77, 0x7C))) {
            return result("gameboy", "MAGIC", "Nintendo boot-logo header detected (Game Boy family).")
        }
        if (size >= 12 && hasBytes(data, 4, intArrayOf(0x24, 0xFF, 0xAE, 0x51, 0x69, 0x9A, 0xA2, 0x21))) {
            return result("gba", "MAGIC", "GBA fixed-header bytes detected.")
        }
        if (size >= 0x104 && hasAscii(data, 0x100, "SEGA")) {
            return result("genesis", "MAGIC", "Sega ROM header detected.")
        }
        if (size >= 0x812 && hasAscii(data, 0x8001, "CD001")) {
            return ScanResult(
                platformId = "disc",
                coreStatus = CoreStatus.UNSUPPORTED.name,
                confidence = "MAGIC",
                message = "ISO9660 disc image (PS1/PS2/PSP/Dreamcast era). No disc-based core is " +
                    "available in Nexus — the import is kept so you can see it, but it cannot run.",
                effectiveName = fileName,
                effectiveBytes = data,
            )
        }

        // ---- Extension map ----
        return when (ext) {
            "ch8", "c8" -> result("chip8", "EXTENSION", "CHIP-8 program — runs on the built-in core.")
            "nes" -> result("nes", "EXTENSION", "NES ROM (no iNES magic; trusting extension).")
            "gb", "gbc" -> result("gameboy", "EXTENSION", "Game Boy ROM.")
            "smc", "sfc" -> {
                val headered = size % 1024 == 512L && size > 1024
                result(
                    "snes", "HEURISTIC",
                    if (headered) "SNES ROM with 512-byte copier header." else "SNES ROM.",
                )
            }
            "md", "gen", "smd" -> result("genesis", "EXTENSION", "Mega Drive / Genesis ROM.")
            "gba" -> result("gba", "EXTENSION", "GBA ROM (header bytes not found; trusting extension).")
            "nds" -> result("nds", "EXTENSION", "Nintendo DS ROM — core not available yet.")
            "n64", "z64", "v64" -> result("n64", "EXTENSION", "Nintendo 64 ROM — no supported core.")
            "iso", "cue" -> result("disc", "EXTENSION", "Disc image — no disc-based core available.")
            "pbp" -> result("psp", "EXTENSION", "PSP EBOOT — core not available yet.")
            "vpk" -> result("vita", "EXTENSION", "PS Vita package — unsupported.")
            "3ds", "cci" -> result("n3ds", "EXTENSION", "3DS ROM — unsupported.")
            "exe" -> ScanResult(
                platformId = "pc",
                coreStatus = CoreStatus.EXPERIMENTAL.name,
                confidence = "EXTENSION",
                message = "Windows executable — stored for the experimental PC Compatibility " +
                    "module. Nexus cannot run Windows software directly yet; open the PC " +
                    "Compatibility screen for this device's real feasibility report.",
                effectiveName = fileName,
                effectiveBytes = data,
            )
            "apk" -> ScanResult(
                platformId = "android",
                coreStatus = CoreStatus.WORKING.name,
                confidence = "EXTENSION",
                message = "Android app package — install it in Android, then launch it from the " +
                    "Android Games section of Nexus.",
                effectiveName = fileName,
                effectiveBytes = data,
            )
            "zip" -> ScanResult(
                platformId = "unknown",
                coreStatus = CoreStatus.UNSUPPORTED.name,
                confidence = "NONE",
                message = "Nested ZIP is not supported — extract it first.",
                effectiveName = fileName,
                effectiveBytes = data,
            )
            else -> ScanResult(
                platformId = "unknown",
                coreStatus = CoreStatus.UNSUPPORTED.name,
                confidence = "NONE",
                message = if (ext in knownExtensions) {
                    "Format '$ext' recognized but not importable here."
                } else {
                    "Unrecognized file format (extension '$ext')."
                },
                effectiveName = fileName,
                effectiveBytes = data,
            )
        }
    }

    private fun hasBytes(data: ByteArray, offset: Int, expected: IntArray): Boolean {
        if (data.size < offset + expected.size) return false
        for (i in expected.indices) {
            if (data[offset + i] != expected[i].toByte()) return false
        }
        return true
    }

    private fun hasAscii(data: ByteArray, offset: Int, text: String): Boolean {
        if (data.size < offset + text.length) return false
        for (i in text.indices) {
            if (data[offset + i] != text[i].code.toByte()) return false
        }
        return true
    }

    /** Duplicate check: same file name + size already imported. */
    fun isDuplicate(existingFileName: String, existingSize: Long, fileName: String, size: Long): Boolean =
        existingFileName == fileName && existingSize == size

    fun titleFromFileName(fileName: String): String {
        val base = fileName.substringBeforeLast('.')
        val spaced = base.replace(Regex("[_.\\-]+"), " ").trim()
        if (spaced.isEmpty()) return fileName
        return spaced.split(" ").joinToString(" ") { word ->
            if (word.isEmpty()) word else word[0].uppercaseChar() + word.substring(1)
        }
    }

    fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._()\\- ]"), "_").take(120)
}
