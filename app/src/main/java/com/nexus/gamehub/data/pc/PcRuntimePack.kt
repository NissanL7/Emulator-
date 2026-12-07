package com.nexus.gamehub.data.pc

import java.io.File

/**
 * PC runtime execution pipeline (EXPERIMENTAL, Phase 4).
 *
 * Windows software on Android needs a translation stack: a bionic-native x86->ARM translator
 * (Box64, MIT) plus Wine (LGPL) and a glibc rootfs, optionally driven through proot (GPL-2.0)
 * when guest linker isolation is needed. Nexus never bundles GPL/LGPL components or a rootfs —
 * they come from a user-supplied runtime pack (ZIP imported via SAF), exactly like the
 * established Termux-class setups. This file holds the pure, unit-tested logic: pack layout
 * validation, ELF ABI checks, command and environment assembly.
 */
object PcRuntimePack {

    // ------------------------------------------------------------------ model

    data class Components(
        val prootPath: String?,        // bionic-native (host) proot binary, optional
        val box64Path: String?,        // bionic-native (host) box64 binary
        val winePath: String?,         // wine launcher (host path or guest path used via proot)
        val rootfsPath: String?,       // glibc rootfs directory, optional but recommended
        val guestLoaderPath: String?,  // guest ld-linux*.so, when the pack declares proot strategy
        val strategy: String,          // "direct" | "proot" | "none"
    ) {
        val isLaunchable: Boolean
            get() = strategy == "direct" || strategy == "proot"

        fun missingRequirements(): List<String> {
            val missing = mutableListOf<String>()
            when (strategy) {
                "direct" -> {
                    if (box64Path == null) missing += "box64 binary (MIT, bionic-native)"
                    if (winePath == null) missing += "wine launcher"
                }
                "proot" -> {
                    if (prootPath == null) missing += "proot binary (GPL-2.0, bionic-native)"
                    if (rootfsPath == null) missing += "glibc rootfs directory"
                    if (winePath == null) missing += "wine launcher inside the rootfs"
                    if (guestLoaderPath == null) missing += "guest dynamic linker (ld-linux*.so)"
                }
                else -> {
                    if (prootPath == null) missing += "proot binary (GPL-2.0, bionic-native)"
                    if (box64Path == null) missing += "box64 binary (MIT, bionic-native)"
                    if (winePath == null) missing += "wine launcher"
                    if (rootfsPath == null) missing += "glibc rootfs directory"
                    if (guestLoaderPath == null) missing += "guest dynamic linker (ld-linux*.so)"
                    if (missing.isEmpty()) missing += "a recognized runtime layout (see PC Runtime guide)"
                }
            }
            return missing
        }
    }

    data class PackMeta(
        val strategyOverride: String?,          // from launch.json
        val guestWineOverride: String?,         // from launch.json
        val extraEnv: Map<String, String>,      // from launch.json
    )

    // ------------------------------------------------------------- ELF header

    /** e_machine values (ELF header offset 18, little-endian). */
    const val EM_AARCH64: Int = 183
    const val EM_X86_64: Int = 62

    enum class ElfArch { AARCH64, X86_64, UNKNOWN }

    /** Reads the machine type from the first bytes of an ELF binary. */
    /**
     * Detects the C runtime a host-side binary is linked against by scanning its ELF
     * headers for the interpreter string: glibc-linked binaries carry "ld-linux*" while
     * bionic binaries reference "/system/bin/linker64". A glibc-linked box64 CANNOT be
     * execed directly by Android (its interpreter path does not exist outside the rootfs)
     * — it must run under proot, exactly how Mobox launches it.
     */
    /**
     * Reads the PT_INTERP interpreter path of an ELF64 LE binary (null when absent —
     * bionic/static builds have no interpreter segment).
     */
    fun elfInterp(file: File): String? = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(64).also { raf.readFully(it) }
            if (head[4] != 2.toByte() || head[5] != 1.toByte()) return@runCatching null
            val phOff = leLong(head, 0x20)
            val phEnt = ((head[0x36].toInt() and 0xFF) or ((head[0x37].toInt() and 0xFF) shl 8))
            val phNum = ((head[0x38].toInt() and 0xFF) or ((head[0x39].toInt() and 0xFF) shl 8))
            if (phOff <= 0L || phEnt < 56 || phNum == 0) return@runCatching null
            for (i in 0 until phNum) {
                raf.seek(phOff + i * phEnt)
                val ph = ByteArray(56).also { raf.readFully(it) }
                if (leInt(ph, 0) != 3) continue // PT_INTERP
                val pOffset = leLong(ph, 8)
                val pFilesz = leLong(ph, 32)
                if (pFilesz <= 1 || pFilesz > 4096) return@runCatching null
                raf.seek(pOffset)
                val cur = ByteArray(pFilesz.toInt()).also { raf.readFully(it) }
                return@runCatching cur.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.US_ASCII)
            }
            null
        }
    }.getOrNull()

    /**
     * Round 45 SEMANTIC glibc detection (device round-44 root cause): the old check
     * grepped "ld-linux" in the FIRST 8KB of the file — a heuristic that silently broke
     * when the shipped box64's interp string sat outside that window (or the binary was
     * relaid out), flipping strategy to "direct" and host-execing a guest ELF (device:
     * error=2, session dead before the probe). Now: an ELF with a PT_INTERP that does
     * NOT resolve to a host file MUST run under proot; no interpreter (bionic build) or
     * a host-resolvable interpreter (patched) may run directly.
     */
    fun isGlibcLinked(file: File): Boolean = runCatching {
        val interp = elfInterp(file) ?: return@runCatching false
        !java.io.File(interp).isFile
    }.getOrDefault(false)

    /**
     * Round 49 (device paste): the display field accepts free text and the user had
     * stored the bare VNC port 5900 — but a bare number is NOT an X display (Xlib
     * requires host:display or :display). The launcher then passed DISPLAY=5900,
     * NXVNC was never set, the probe took the external-XSDL branch, and wine died on
     * nodrv_CreateWindow (rc=2) — the stubs shipped in round 48 were never exercised.
     * Self-heal: any value without a colon falls back to the in-app VNC screen,
     * which is the only display that exists inside the guest. Real X display
     * strings (:0, 127.0.0.1:0) pass through for the external-XSDL fallback.
     */
    fun normalizeDisplayPref(raw: String?): String? {
        if (raw == null) return null
        val t = raw.trim()
        // "vncdesktop" (round 66) = in-app display + WINDOWS DESKTOP MODE — a real
        // pref value, never rewrite it to "vnc".
        if (t.isEmpty() || t == "vnc" || t == "vncdesktop" || t.contains(':')) return t
        return "vnc"
    }

    fun elfArch(header: ByteArray): ElfArch {
        if (header.size < 20) return ElfArch.UNKNOWN
        if (header[0] != 0x7F.toByte() || header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
        ) {
            return ElfArch.UNKNOWN
        }
        val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
        return when (machine) {
            EM_AARCH64 -> ElfArch.AARCH64
            EM_X86_64 -> ElfArch.X86_64
            else -> ElfArch.UNKNOWN
        }
    }

    // ------------------------------------------------------------- validation

    /**
     * Locates components inside an extracted pack directory. Recognized layouts:
     *  - host binaries at pack root or under bin/ / usr/bin/ / usr/local/bin/
     *  - rootfs = a directory that contains usr/lib
     *  - wine   = usr/bin/wine, wine/bin/wine or bin/wine (first found)
     *  - launch.json may override strategy and guest wine path
     */
    fun validate(packRoot: String, meta: PackMeta = PackMeta(null, null, emptyMap())): Components {
        val root = packRoot.trimEnd('/')
        if (root.isEmpty()) return Components(null, null, null, null, null, "none")

        val binCandidates = listOf(
            "$root/box64", "$root/bin/box64", "$root/usr/bin/box64", "$root/usr/local/bin/box64",
        )
        val prootCandidates = listOf(
            "$root/proot", "$root/bin/proot", "$root/usr/bin/proot", "$root/usr/local/bin/proot",
        )
        val wineCandidates = listOf(
            "$root/usr/bin/wine", "$root/wine/bin/wine", "$root/bin/wine", "$root/usr/bin/wine64",
        )

        val rootfs = findRootfs(root)?.also { healPack(root, it) }
        val box64 = rootfs?.let { rs ->
            // ROOTFS-FIRST (device-verbose-proven): the mirror bind serves box64 at the
            // Termux path, and a rootfs-internal file makes the FIRST exec resolve to a
            // REAL file on the real filesystem — bind-glue placeholders (proot's -b
            // file:/guest/path glue) ENOENT on the first exec on-device.
            listOf("$rs/bin/box64", "$rs/usr/bin/box64", "$rs/usr/local/bin/box64")
                .firstOrNull { isUsableFile(it) }
        } ?: binCandidates.firstOrNull { isUsableFile(it) }
        val proot = prootCandidates.firstOrNull { isUsableFile(it) }
        val wine = wineCandidates.firstOrNull { isUsableFile(it) }
            ?: rootfs?.let { rs ->
                listOf("$rs/usr/bin/wine", "$rs/wine/bin/wine", "$rs/usr/bin/wine64")
                    .firstOrNull { isUsableFile(it) }
            }
            // Mobox-style packs keep Wine in a versioned directory (e.g. rootfs/wine-9.3/bin/wine)
            // and run it in place — wine self-locates its libs relative to the real binary path.
            ?: rootfs?.let { rs ->
                File(rs).listFiles()
                    ?.filter { it.isDirectory && it.name != "usr" && it.name != "bin" }
                    ?.sortedBy { it.name }
                    ?.firstOrNull { isUsableFile(File(it, "bin/wine").path) }
                    ?.let { File(it, "bin/wine").path }
            }
        // The guest loader MUST be a real ELF file: zip-stored symlink entries flatten into
        // small text files on import (the link target as content), and a non-ELF loader makes
        // proot's exec fail with `execve(...): No such file or directory` even though a file
        // "exists" — proot's add_interp() resolves the interpreter through translated paths
        // and returns ENOENT/ENOEXEC from the loader when it cannot be mapped.
        val guestLoader = rootfs?.let { rs ->
            val canonical = listOf(
                "$rs/lib/ld-linux-aarch64.so.1",
                "$rs/lib64/ld-linux-x86-64.so.2",
                "$rs/lib/ld-linux-x86-64.so.2",
            ).firstOrNull { isElfFile(it) && isUsableFile(it) }
            canonical ?: run {
                // Real loader present under its versioned name (ld-<ver>.so) while the
                // canonical name is missing or flattened beyond repair: copy the real
                // aarch64 loader to the canonical path.
                val real = File(rs, "lib").listFiles()
                    ?.filter { it.isFile && it.name.startsWith("ld-") && it.name.endsWith(".so") }
                    ?.firstOrNull { elfArch(readHeader(it)) == ElfArch.AARCH64 && it.length() > 65536 }
                if (real != null) {
                    val target = File(rs, "lib/ld-linux-aarch64.so.1")
                    runCatching {
                        real.copyTo(target, overwrite = true)
                        target.setExecutable(true, false)
                    }
                    if (isElfFile(target.path) && isUsableFile(target.path)) target.path else null
                } else null
            }
        }

        val strategy = when {
            // An explicit launch.json override is honored ONLY when its required binaries
            // actually exist — forcing "direct" with box64 missing produced unrunnable
            // layouts (ProcessBuilder executed the literal fallback "box64").
            meta.strategyOverride == "direct" && box64 != null && wine != null && !isGlibcLinked(File(box64)) -> "direct"
            meta.strategyOverride == "proot" &&
                proot != null && rootfs != null && wine != null && guestLoader != null -> "proot"
            // A glibc-linked box64 (e.g. Mobox builds) cannot be execed directly by Android
            // — its ELF interpreter lives inside the rootfs, so it must run under proot.
            box64 != null && wine != null && !isGlibcLinked(File(box64)) -> "direct"
            proot != null && rootfs != null && wine != null && guestLoader != null &&
                (box64 == null || isGlibcLinked(File(box64))) -> "proot"
            else -> "none"
        }
        val effectiveWine = if (meta.guestWineOverride != null && strategy == "proot") {
            meta.guestWineOverride
        } else {
            wine
        }
        return Components(proot, box64, effectiveWine, rootfs, guestLoader, strategy)
    }

    private fun isUsableFile(path: String): Boolean = runCatching {
        val f = File(path)
        f.isFile && f.length() > 0 && f.canRead()
    }.getOrDefault(false)

    /** True when the file starts with the ELF magic (a real binary, not a flattened stub). */
    private fun isElfFile(path: String): Boolean {
        val head = readHeader(File(path))
        return head.size >= 4 && head[0] == 0x7F.toByte() && head[1] == 'E'.code.toByte() &&
            head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()
    }

    /**
     * Repairs packs whose zip stored symlinks as entries: java.util.zip writes the link
     * TARGET PATH as the file content, so e.g. rootfs/lib/ld-linux-aarch64.so.1 becomes a
     * tiny text file and every guest exec fails. A file is treated as a flattened link
     * when it is tiny, its whole content is a bare relative file name that exists as a
     * larger real sibling, and it is not an ELF. The repair copies the real sibling over
     * the stub — idempotent, bounded to rootfs lib trees, safe to run on every launch.
     */
    /** Guest-interp path patched into box64 by THIS app (legacy imports): resolved by the
     *  symmetric root mapping under proot. Fresh packs from CI carry a REAL HOST PATH
     *  instead (see patchBox64Interp) because this device's kernel resolves the first
     *  execve's interpreter RAW against the real filesystem — a guest-only path ENOENTs
     *  even when proot's translation resolves it (device-verbose-proven). */
    const val GUEST_INTERP: String = "/lib/ld-linux-aarch64.so.1"

    /** DIAGNOSTIC probe script (materialized into the bound exe dir at launch): runs under
     *  the ROOTFS'S OWN glibc shell as the proot INIT command — the exact exec shape of the
     *  device-proven box64→wine chain (guest ELF, root-mapped interp resolved by proot's
     *  loader; a bionic /system/bin/sh init died ENOSYS at the init execve, screenshot
     *  214826) — bisects the prefix/chdir/bind visibility, then execs the exact same wine
     *  argv ($1 wine, $2 exe) so one session yields the full bisect. */
    const val PROBE_SCRIPT_NAME: String = "nexus-probe.sh"

    // ROUND-78: THE NEXUS SUPER-EMULATOR feature pack (user request: "make a
    // script on a super advance emulator thats all the features of all
    // emulators") — fuses Winlator + Mobox + Limbo/QEMU + Bochs + Vectras
    // features; canonical copy scripts/pc/nx-superemulator.sh, research matrix
    // docs/PC-EMULATOR-FEATURES.md. Written next to the probe as nx-features.sh
    // and SOURCED by the probe before the wine chain starts.
    const val FEATURE_SCRIPT_NAME: String = "nx-features.sh"
    const val FEATURE_SCRIPT: String = """#!/system/bin/sh
# ============================================================================
# nx-superemulator.sh — THE NEXUS SUPER-EMULATOR feature pack (round 78)
# "make a script on a super advance emulator thats all the features of all
#  emulators" — one script fusing the extracted feature sets of EVERY PC
# emulator the r77 research covered. Supersedes nx-winlator-parity.sh (r77)
# as the embedded FEATURE_SCRIPT (same ini contract, nx-features.sh filename,
# sourced by nexus-probe.sh before the wine chain starts).
#
# Feature provenance (see docs/PC-EMULATOR-FEATURES.md for the full matrix):
#   [WINLATOR]  containers, drive mappings, Box64 presets, registry graphics
#               knobs, per-game shortcut args, DXVK + user-DLL components,
#               GPU spoofing, CPU affinity, startup-style env vars
#   [MOBOX]     dynarec menus, audio latency, prefix backup/restore, a7xx
#               flicker fix (TU_DEBUG via ENV_), wine locale via ENV_LANG
#   [LIMBO/QEMU] machine-config report (RAM/CPU), virtual display geometry
#   [BOCHS]     precision debug logging (BOX64_LOG + WINEDEBUG)
#   [VECTRAS]   multi-OS installer pass-through (ISO folder as a drive)
#   [NEXUS]     Nexus Apps + My Games desktop layers, drive D: phone storage,
#               startup hook, nxrun side menu (r71), input profiles (r76)
#
# Config: a KEY=VAL ini read from the FIRST existing file:
#   1. /sdcard-mobile/NexusPC/features.ini   (drive D: in Windows — edit from
#      any Android file manager, no reinstall)
#   2. /nexusrom/nx-features.ini             (app roms/pc folder)
#
# KEYS (all optional; unset = off = the device-proven stock behaviour):
#   PROFILE=balance|gaming|compatibility|legacy
#       One-key bundles (Winlator preset rows): sets Box64 preset + env
#       defaults; individual keys below still override.
#   BOX64_PRESET=performance|compatibility|stability   [WINLATOR]
#   ENV_<NAME>=<value>      any guest env var                [WINLATOR/MOBOX]
#       e.g. ENV_DXVK_HUD=fps  ENV_MESA_EXTENSION_MAX_YEAR=2003
#            ENV_TU_DEBUG=sysmem (a7xx flicker fix)  ENV_LANG=en_US.utf8
#   AUDIO_LATENCY=<ms>      -> PULSE_LATENCY_MSEC            [MOBOX]
#   CSMT=<n>                wine Direct3D CSMT               [WINLATOR]
#   VIDEO_MEM=<MB>          wine VideoMemorySize             [WINLATOR]
#   GPU_ID=<dec-or-0xhex>   VideoPciDeviceID spoof           [WINLATOR]
#   GPU_VENDOR=<dec-or-0x>  VideoPciVendorID spoof           [WINLATOR]
#   ORM=fbo|backbuffer      OffscreenRenderingMode           [WINLATOR]
#   DPI=<n>                 wine LogPixels                   [WINLATOR]
#   SCREEN=<WxH>            xrandr resize of the Xvnc display [LIMBO/QEMU]
#   CPU_AFFINITY=<list>     taskset the session (children inherit) [WINLATOR]
#   DRIVE_<L>=/guest/path   extra drive letter               [WINLATOR]
#       e.g. DRIVE_E=/sdcard-mobile/ISO  (VECTRAS installer pass-through)
#   GAME_<NAME>_ARGS=...    per-shortcut exec args           [WINLATOR]
#       e.g. GAME_unitygame_ARGS=-force-gfx-direct
#   DLL install dirs (files copied into system32 + native overrides):
#       D:/NexusPC/dxvk/            d3d9/d3d10core/d3d11/dxgi  [WINLATOR DXVK]
#       D:/NexusPC/dxvk/x86/        32-bit variants -> syswow64
#       D:/NexusPC/dlls/            ANY user dll (cnc-ddraw, dxvk-async,
#                                   xinput1_3, ...)           [WINLATOR comps]
#   BACKUP=1                tar the wineprefix to D:/NexusPC/backups [MOBOX]
#   RESTORE=<basename>      untar a backup over the prefix   [MOBOX]
#   DEBUG=1                 BOX64_LOG=1 + WINEDEBUG=+seh,+loaddll  [BOCHS]
#   MY_GAMES=0 / STARTUP=0  disable those layers (default on)
#
# Startup hook: D:/NexusPC/nx-startup.bat (or /nexusrom/nx-startup.bat) runs
# in-session right after the desktop comes up.
# ============================================================================

NXS_MARKER="round 78"
# Guest roots (overridable for host-side dry-run tests; the guest uses defaults).
NXROM="${'$'}{NXROM:-/nexusrom}"
NXPC="${'$'}{NXPC:-/sdcard-mobile/NexusPC}"
NXPREFIX="${'$'}{WINEPREFIX:-/wineprefix}"
NXF_INI=""
NXF_STARTUP=""
NXF_STARTUP_SRC=""

echo "[nxprobe] super| +==================================================================+"
echo "[nxprobe] super| | NEXUS SUPER-EMULATOR ${'$'}NXS_MARKER — all-emulator feature fusion    |"
echo "[nxprobe] super| | winlator: presets/drive-maps/registry-knobs/shortcuts/DXVK/dlls  |"
echo "[nxprobe] super| | mobox: audio-latency/backup-restore/env (TU_DEBUG, LANG)         |"
echo "[nxprobe] super| | limbo-qemu: machine report + display geometry | bochs: debug      |"
echo "[nxprobe] super| | vectras: ISO drive pass-through | nexus: apps/games/startup       |"
echo "[nxprobe] super| +==================================================================+"
# [LIMBO/QEMU] machine-config report — what a Limbo VM dialog would show.
NXMEMKB=0
while IFS= read -r MXL || [ -n "${'$'}MXL" ]; do
  case "${'$'}MXL" in MemTotal:*) NXMEMKB="${'$'}{MXL#MemTotal:}"; NXMEMKB="${'$'}{NXMEMKB%%kB}";; esac
done < /proc/meminfo 2>/dev/null
NXMEMMB=${'$'}((NXMEMKB/1024))
echo "[nxprobe] super| machine: RAM ~${'$'}{NXMEMMB} MB, cores ${'$'}(grep -c processor /proc/cpuinfo 2>/dev/null || echo '?') (host values; proot shares them)"

# ---- 1. PROFILE bundles (defaults; ini keys below still override) ----------
nx_preset=""; nx_csmt=""; nx_vmem=""; nx_dpi=""; nx_mygames=""; nx_startup_off=""
nx_profile=""
if [ -f "${'$'}NXPC/features.ini" ]; then
  NXF_INI=${'$'}NXPC/features.ini
elif [ -f "${'$'}NXROM/nx-features.ini" ]; then
  NXF_INI=${'$'}NXROM/nx-features.ini
fi
echo "[nxprobe] super| config=${'$'}{NXF_INI:-none (defaults)}"
if [ -n "${'$'}NXF_INI" ]; then
  while IFS= read -r NXPL || [ -n "${'$'}NXPL" ]; do
    case "${'$'}NXPL" in PROFILE=*) nx_profile="${'$'}{NXPL#PROFILE=}";; esac
  done < "${'$'}NXF_INI"
fi
case "${'$'}nx_profile" in
  gaming)        nx_preset=performance; nx_csmt=1 ;;
  compatibility) nx_preset=stability ;;
  legacy)        nx_preset=compatibility ;;
esac
[ -n "${'$'}nx_profile" ] && echo "[nxprobe] super| PROFILE=${'$'}nx_profile bundle applied (individual keys still override)"

# ---- 2. Box64 dynarec preset [WINLATOR Advanced tab / MOBOX dynarec menu] --
if [ -n "${'$'}NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "${'$'}NXFL" ]; do
    case "${'$'}NXFL" in
      \#*|"") ;;
      *[*]*) ;;
      *=*)
        NXFK="${'$'}{NXFL%%=*}"
        NXFV="${'$'}{NXFL#*=}"
        case "${'$'}NXFK" in
          BOX64_PRESET) nx_preset="${'$'}NXFV" ;;
          CSMT)         nx_csmt="${'$'}NXFV" ;;
          VIDEO_MEM)    nx_vmem="${'$'}NXFV" ;;
          DPI)          nx_dpi="${'$'}NXFV" ;;
          CPU_AFFINITY) nx_affinity="${'$'}NXFV" ;;
          AUDIO_LATENCY) nx_audio="${'$'}NXFV" ;;
          SCREEN)       nx_screen="${'$'}NXFV" ;;
          GPU_ID)       nx_gpuid="${'$'}NXFV" ;;
          GPU_VENDOR)   nx_gpuven="${'$'}NXFV" ;;
          ORM)          nx_orm="${'$'}NXFV" ;;
          BACKUP)       [ "${'$'}NXFV" = "1" ] && nx_backup=1 ;;
          RESTORE)      nx_restore="${'$'}NXFV" ;;
          DEBUG)        [ "${'$'}NXFV" = "1" ] && nx_debug=1 ;;
          MY_GAMES)     nx_mygames="${'$'}NXFV" ;;
          STARTUP)      [ "${'$'}NXFV" = "0" ] && nx_startup_off=1 ;;
        esac
      ;;
    esac
  done < "${'$'}NXF_INI"
fi

case "${'$'}nx_preset" in
  performance)
    export BOX64_DYNAREC_BIGBLOCK=1 BOX64_DYNAREC_STRONGMEM=0 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] super| BOX64 preset=performance (BIGBLOCK=1 — Winlator 'Performance')"
    ;;
  compatibility)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] super| BOX64 preset=compatibility (STRONGMEM=1 — Winlator 'Compatibility')"
    ;;
  stability)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=1 BOX64_DYNAREC_MMAP=1
    echo "[nxprobe] super| BOX64 preset=stability (SAFE_STRONGMEM=1 — Unity engines)"
    ;;
esac

# ---- 3. container env vars [WINLATOR env rows / MOBOX TU_DEBUG, LANG] ------
if [ -n "${'$'}NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "${'$'}NXFL" ]; do
    case "${'$'}NXFL" in
      ENV_*=*)
        NXFK="${'$'}{NXFL%%=*}"
        NXFV="${'$'}{NXFL#*=}"
        NXFN="${'$'}{NXFK#ENV_}"
        case "${'$'}NXFN" in
          *[!A-Za-z0-9_]*) ;;
          "") ;;
          *) export "${'$'}NXFN=${'$'}NXFV"
             echo "[nxprobe] super| env ${'$'}NXFN=${'$'}NXFV" ;;
        esac
      ;;
    esac
  done < "${'$'}NXF_INI"
fi
# [MOBOX] audio latency — the ALSA/PulseAudio crackling fix (~90 ms for old titles)
[ -n "${'$'}nx_audio" ] && export PULSE_LATENCY_MSEC="${'$'}nx_audio" && echo "[nxprobe] super| audio latency ${'$'}{nx_audio} ms (PULSE_LATENCY_MSEC)"

# ---- 4. registry graphics knobs [WINLATOR Container settings] --------------
nx_reg() {
  if [ -n "${'$'}1" ] && [ -n "${'$'}2" ] && [ -n "${'$'}3" ] && [ -n "${'$'}4" ] && [ -n "${'$'}5" ] && [ -n "${'$'}6" ]; then
    "${'$'}5" "${'$'}6" reg add "${'$'}1" /v "${'$'}2" /t "${'$'}3" /d "${'$'}4" /f >"${'$'}NXROM/.nxreg.out" 2>&1 \
      && echo "[nxprobe] super| reg ${'$'}2=${'$'}4" \
      || echo "[nxprobe] super| reg ${'$'}2 FAILED (see ${'$'}NXROM/.nxreg.out)"
  fi
}
NXD3D='HKCU\Software\Wine\Direct3D'
[ -n "${'$'}nx_csmt" ]   && nx_reg "${'$'}NXD3D" CSMT REG_DWORD "${'$'}nx_csmt" "${'$'}{3:-}" "${'$'}{1:-}"
[ -n "${'$'}nx_vmem" ]   && nx_reg "${'$'}NXD3D" VideoMemorySize REG_SZ "${'$'}nx_vmem" "${'$'}{3:-}" "${'$'}{1:-}"
[ -n "${'$'}nx_gpuid" ]  && nx_reg "${'$'}NXD3D" VideoPciDeviceID REG_DWORD "${'$'}nx_gpuid" "${'$'}{3:-}" "${'$'}{1:-}"
[ -n "${'$'}nx_gpuven" ] && nx_reg "${'$'}NXD3D" VideoPciVendorID REG_DWORD "${'$'}nx_gpuven" "${'$'}{3:-}" "${'$'}{1:-}"
[ -n "${'$'}nx_orm" ]    && nx_reg "${'$'}NXD3D" OffscreenRenderingMode REG_SZ "${'$'}nx_orm" "${'$'}{3:-}" "${'$'}{1:-}"
[ -n "${'$'}nx_dpi" ]    && nx_reg 'HKCU\Control Panel\Desktop' LogPixels REG_DWORD "${'$'}nx_dpi" "${'$'}{3:-}" "${'$'}{1:-}"

# ---- 5. CPU affinity [WINLATOR setCPUList] ---------------------------------
# Pin the SESSION shell; the wine chain + startup children inherit the mask.
if [ -n "${'$'}nx_affinity" ] && command -v taskset >/dev/null 2>&1; then
  taskset -pc "${'$'}nx_affinity" ${'$'}${'$'} >/dev/null 2>&1 \
    && echo "[nxprobe] super| CPU affinity pinned to ${'$'}nx_affinity (session children inherit)" \
    || echo "[nxprobe] super| CPU affinity FAILED (taskset could not pin ${'$'}${'$'})"
fi

# ---- 6. display geometry [LIMBO/QEMU machine config analog] -----------------
if [ -n "${'$'}nx_screen" ] && command -v xrandr >/dev/null 2>&1 && [ -n "${'$'}DISPLAY" ]; then
  xrandr -s "${'$'}nx_screen" >/dev/null 2>&1 \
    && echo "[nxprobe] super| display geometry ${'$'}nx_screen (xrandr)" \
    || echo "[nxprobe] super| display geometry ${'$'}nx_screen FAILED (xrandr)"
fi

# ---- 7. extra drive letters [WINLATOR drive mappings / VECTRAS ISO] --------
if [ -n "${'$'}NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "${'$'}NXFL" ]; do
    case "${'$'}NXFL" in
      DRIVE_?*=*)
        NXFK="${'$'}{NXFL%%=*}"
        NXFV="${'$'}{NXFL#*=}"
        NXDL="${'$'}{NXFK#DRIVE_}"
        NXDLC="${'$'}{NXDL,,}"
        case "${'$'}NXDLC" in
          [a-z]) mkdir -p "${'$'}{NXPREFIX}/dosdevices" 2>/dev/null
                 ln -sfn "${'$'}NXFV" "${'$'}{NXPREFIX}/dosdevices/${'$'}NXDLC:" 2>/dev/null \
                   && echo "[nxprobe] super| drive ${'$'}NXDLC: -> ${'$'}NXFV" ;;
        esac
      ;;
    esac
  done < "${'$'}NXF_INI"
fi

# ---- 8. prefix backup / restore [MOBOX backup&restore / BOCHS snapshot] -----
if [ "${'$'}nx_backup" = "1" ] && command -v tar >/dev/null 2>&1; then
  NXBKDIR="${'$'}NXPC/backups"
  mkdir -p "${'$'}NXBKDIR" 2>/dev/null
  NXBK="${'$'}NXBKDIR/wineprefix-${'$'}(date +%Y%m%d-%H%M%S).tar.gz"
  tar -czf "${'$'}NXBK" -C / "${'$'}{NXPREFIX##*/}" 2>/dev/null
  # tar's exit code trips on benign warnings (file-changed during read); the
  # archive itself is the truth.
  [ -s "${'$'}NXBK" ] \
    && echo "[nxprobe] super| BACKUP ok: ${'$'}NXBK" \
    || echo "[nxprobe] super| BACKUP FAILED (prefix size or storage)"
fi
if [ -n "${'$'}nx_restore" ] && command -v tar >/dev/null 2>&1 && [ -f "${'$'}NXPC/backups/${'$'}nx_restore" ]; then
  tar -xzf "${'$'}NXPC/backups/${'$'}nx_restore" -C / 2>/dev/null \
    && echo "[nxprobe] super| RESTORE ok: ${'$'}nx_restore" \
    || echo "[nxprobe] super| RESTORE FAILED"
fi

# ---- 9. DLL components [WINLATOR DXVK + installable_components] -------------
NXPREFIX_SYS32="${'$'}{NXPREFIX}/drive_c/windows/system32"
NXPREFIX_SYSWOW="${'$'}{NXPREFIX}/drive_c/windows/syswow64"
NXDLLS=0
for NXDLL in d3d9 d3d10core d3d11 dxgi; do
  if [ -s "${'$'}NXPC/dxvk/${'$'}NXDLL.dll" ]; then
    if cat "${'$'}NXPC/dxvk/${'$'}NXDLL.dll" > "${'$'}NXPREFIX_SYS32/${'$'}NXDLL.dll" 2>/dev/null \
       && [ -s "${'$'}NXPREFIX_SYS32/${'$'}NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "${'$'}NXDLL" REG_SZ native "${'$'}{3:-}" "${'$'}{1:-}"
      NXDLLS=${'$'}((NXDLLS+1))
    fi
  fi
  if [ -s "${'$'}NXPC/dxvk/x86/${'$'}NXDLL.dll" ] && [ -d "${'$'}NXPREFIX_SYSWOW" ]; then
    if cat "${'$'}NXPC/dxvk/x86/${'$'}NXDLL.dll" > "${'$'}NXPREFIX_SYSWOW/${'$'}NXDLL.dll" 2>/dev/null \
       && [ -s "${'$'}NXPREFIX_SYSWOW/${'$'}NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "${'$'}NXDLL" REG_SZ native,builtin "${'$'}{3:-}" "${'$'}{1:-}"
      NXDLLS=${'$'}((NXDLLS+1))
    fi
  fi
done
[ "${'$'}NXDLLS" -gt 0 ] && echo "[nxprobe] super| DXVK: ${'$'}NXDLLS DLL(s) installed from D:/NexusPC/dxvk with native overrides"
# [WINLATOR installable_components analog] ANY user dll -> system32 + native override
if [ -d "${'$'}NXPC/dlls" ]; then
  for NXDLLF in "${'$'}NXPC"/dlls/*.dll; do
    [ -f "${'$'}NXDLLF" ] || continue
    NXDLLB="${'$'}{NXDLLF##*/}"
    NXDLLN="${'$'}{NXDLLB%.dll}"
    if cat "${'$'}NXDLLF" > "${'$'}NXPREFIX_SYS32/${'$'}NXDLLB" 2>/dev/null && [ -s "${'$'}NXPREFIX_SYS32/${'$'}NXDLLB" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "${'$'}NXDLLN" REG_SZ native "${'$'}{3:-}" "${'$'}{1:-}"
      NXDLLS=${'$'}((NXDLLS+1))
    fi
  done
  echo "[nxprobe] super| user DLL dir D:/NexusPC/dlls processed (total installs: ${'$'}NXDLLS)"
fi

# ---- 10. precision debug [BOCHS accuracy / MOBOX debug settings] ------------
if [ "${'$'}nx_debug" = "1" ]; then
  export BOX64_LOG=1 WINEDEBUG="+seh,+loaddll"
  echo "[nxprobe] super| DEBUG on: BOX64_LOG=1 WINEDEBUG=+seh,+loaddll (chain log becomes verbose)"
fi

# ---- 11. My Games desktop folder [WINLATOR per-game shortcuts] --------------
if [ "${'$'}nx_mygames" != "0" ] && [ -d "${'$'}NXROM/Imported" ]; then
  NXGAMES="${'$'}{NXPREFIX}/drive_c/users/root/Desktop/My Games"
  mkdir -p "${'$'}NXGAMES" 2>/dev/null
  NXGCOUNT=0
  for NXEXE in "${'$'}NXROM"/Imported/*.exe "${'$'}NXROM"/Imported/*/*.exe; do
    [ -f "${'$'}NXEXE" ] || continue
    NXBASE="${'$'}{NXEXE##*/}"
    NXREL="${'$'}{NXEXE#"${'$'}NXROM"/}"
    NXWIN="Z:\\nexusrom\\${'$'}{NXREL//\//\\}"
    NXARGS=""
    if [ -n "${'$'}NXF_INI" ]; then
      while IFS= read -r NXGL || [ -n "${'$'}NXGL" ]; do
        case "${'$'}NXGL" in
          GAME_${'$'}{NXBASE%.exe}_ARGS=*) NXARGS="${'$'}{NXGL#*=}" ;;
        esac
      done < "${'$'}NXF_INI"
    fi
    printf '@start "" "%s" %s\r\n' "${'$'}NXWIN" "${'$'}NXARGS" > "${'$'}NXGAMES/${'$'}{NXBASE%.exe}.bat" 2>/dev/null
    NXGCOUNT=${'$'}((NXGCOUNT+1))
  done
  printf 'One .bat per exe in Z:\\nexusrom\\Imported. GAME_<name>_ARGS keys add launch arguments.\r\n' > "${'$'}NXGAMES/READ ME.txt" 2>/dev/null
  echo "[nxprobe] super| My Games folder: ${'$'}NXGCOUNT launcher(s) (per-game args supported)"
fi

# ---- 12. startup.bat hook [WINLATOR autorun / general] ----------------------
if [ "${'$'}nx_startup_off" != "1" ]; then
  if [ -f "${'$'}NXPC/nx-startup.bat" ]; then
    NXF_STARTUP='D:\NexusPC\nx-startup.bat'
    NXF_STARTUP_SRC=phone-storage
  elif [ -f "${'$'}NXROM/nx-startup.bat" ]; then
    NXF_STARTUP='Z:\nexusrom\nx-startup.bat'
    NXF_STARTUP_SRC=roms-dir
  fi
fi
[ -n "${'$'}NXF_STARTUP" ] && echo "[nxprobe] super| startup hook armed: ${'$'}NXF_STARTUP (${'$'}NXF_STARTUP_SRC)"

echo "[nxprobe] super| done (profile=${'$'}{nx_profile:-none} preset=${'$'}{nx_preset:-default} env=${'$'}{NXF_INI:+loaded} dlls=${'$'}NXDLLS mygames=${'$'}{nx_mygames:-on} startup=${'$'}{NXF_STARTUP:+armed} debug=${'$'}{nx_debug:-off})"
"""
    // Round-30/31 rewrite. 095546 proved box64 loads through the guest loader but
    // every BIONIC exec dies under this proot (capture must be builtin-only).
    // 102824/104730 showed the box64->wine chain reaching wine's own lib tree with
    // NO verdict — the PROOT_VERBOSE=2 flood buried everything and the old exec
    // handoff could not report the chain's exit/output at all. This version turns
    // the trace OFF (readable console), LIVE-STREAMS the chain's captured output
    // (background run + builtin drain loop + builtin SECONDS ticks — bionic sleep/
    // head/tail cannot exec here), reports CHAIN-EXIT rc or CHAIN-STILL-RUNNING
    // (120s cap = headless-launch success), and enables BOX64_LOG + WINEDEBUG for
    // the chain so the stall point names itself.
    const val PROBE_SCRIPT: String = """echo "[nxprobe] probe-build: round 79 (THE PC HUB rebuild: mockup interface — hero START WINDOWS DESKTOP, container component card, input-method chips persisted to nx-pc prefs, drive D: grant card, MY PC GAMES launcher via .nxrun, SUPER-EMULATOR features editor writing nx-features.ini for the r78 script; super-script itself unchanged)"
echo "[nxprobe] === guest-shell bisect (rootfs shell under proot) ==="
echo "[nxprobe] shell=$0 pwd=$(pwd 2>&1)"
echo "[nxprobe] env: HOME=${'$'}HOME WINEPREFIX=${'$'}WINEPREFIX TMPDIR=${'$'}TMPDIR PROOT_TMP_DIR=${'$'}PROOT_TMP_DIR PROOT_NO_SECCOMP=${'$'}PROOT_NO_SECCOMP PATH=${'$'}PATH"
unset TERMUX_EXEC__PROC_SELF_EXE
export TERMUX_EXEC__SYSTEM_LINKER_EXEC__MODE=disable
echo "[nxprobe] --- /wineprefix battery (round-23 blocker; builtin tests only) ---"
[ -d /wineprefix ]; echo "[nxprobe] /wineprefix is-dir(builtin) -> ${'$'}?"
cd /wineprefix 2>&1; echo "[nxprobe] cd /wineprefix -> ${'$'}?"
: > /wineprefix/.nxwrite 2>&1; echo "[nxprobe] write /wineprefix/.nxwrite -> ${'$'}?"
cd /wineprefix/.nxprobe 2>&1; echo "[nxprobe] cd .nxprobe(may-not-exist) -> ${'$'}?"
cd / 2>&1; echo "[nxprobe] cd / -> ${'$'}?"
echo "[nxprobe] --- bind visibility (SHELL BUILTINS ONLY — external ls is bionic and dies under this proot) ---"
[ -f /system/bin/toybox ]; echo "[nxprobe] /system/bin/toybox is-file -> ${'$'}?"
[ -e /proc/self ]; echo "[nxprobe] /proc/self exists -> ${'$'}?"
[ -c /dev/urandom ]; echo "[nxprobe] /dev/urandom is-char-dev -> ${'$'}?"
[ -d /nexusrom ]; echo "[nxprobe] /nexusrom is-dir -> ${'$'}?"
echo "[nxprobe] --- exec battery (output to files, dumped via the shell's OWN read builtin — bionic head/ls cannot run here) ---"
B1=ERR; B2=ERR; B3=ERR; B4=ERR
if [ -n "${'$'}3" ]; then
  "${'$'}3" -v >/nexusrom/.nxstage.1 2>&1; B1=${'$'}?
  "${'$'}3" "${'$'}1" --version >/nexusrom/.nxstage.2 2>&1; B2=${'$'}?
else
  echo "[nxprobe] no box64 arg (no box64 in pack) — box64 stages skipped"
fi
/bin/bash -c 'echo nxexec-ok' >/nexusrom/.nxstage.3 2>&1; B3=${'$'}?
/system/bin/toybox echo bionic-ok >/nexusrom/.nxstage.4 2>&1; B4=${'$'}?
dump() {
  echo "[nxprobe] ---- ${'$'}1 ----"
  while IFS= read -r L || [ -n "${'$'}L" ]; do echo "[nxprobe] | ${'$'}L"; done < "${'$'}1" 2>&1
}
# KEY lines only (builtin case patterns — no grep exec): the smoking gun without flood.
# 135338: wine exits rc=1 with NO loader/prefix errors — a no-display or other
# "could not …" failure wouldn't match the old patterns, so they're broadened.
keys() {
  while IFS= read -r L || [ -n "${'$'}L" ]; do
    case "${'$'}L" in
      *not*found*|*No*such*|*cannot*|*could*not*|*unable*|*error*while*loading*|*failed*|*denied*|*FATAL*|*Fatal*|*Xlib*|*display*|*wineserver*|*wine:*|*err:*)
        echo "[nxprobe] KEY| ${'$'}L";;
    esac
  done < "${'$'}1" 2>&1
}
# dir listing via pure globbing (no ls/head exec), capped with a builtin counter
lsdir() {
  echo "[nxprobe] dir ${'$'}1:"
  N=0
  for F in "${'$'}1"/*; do
    [ -e "${'$'}F" ] || continue
    N=${'$'}((N+1))
    [ "${'$'}N" -le 50 ] && echo "[nxprobe]   ${'$'}F"
  done
  echo "[nxprobe] dir-end (${'$'}N entries)"
}
if [ -n "${'$'}3" ]; then
  echo "[nxprobe] stage box64 rc=${'$'}B1"; dump /nexusrom/.nxstage.1
  echo "[nxprobe] stage box64-wine rc=${'$'}B2"; dump /nexusrom/.nxstage.2
fi
echo "[nxprobe] stage native-bash rc=${'$'}B3"; dump /nexusrom/.nxstage.3
echo "[nxprobe] stage bionic-direct (toybox echo) rc=${'$'}B4"; dump /nexusrom/.nxstage.4
rm -f /nexusrom/.nxstage.1 /nexusrom/.nxstage.2 /nexusrom/.nxstage.3 /nexusrom/.nxstage.4
echo "[nxprobe] glibc ld.so.preload content:"; dump /data/data/com.termux/files/usr/glibc/etc/ld.so.preload
echo "[nxprobe] SUMMARY: box64=${'$'}B1 box64-wine=${'$'}B2 native-bash=${'$'}B3 bionic-direct=${'$'}B4 (rc 0=ok, 126/127=exec failure)"
echo "[nxprobe] --- chain run (default-mode argv, LIVE-STREAMED; trace flood is OFF this round) ---"
if [ -n "${'$'}3" ]; then
  [ -f "${'$'}3" ]; echo "[nxprobe] box64 path is-file -> ${'$'}?"
  [ -f "${'$'}1" ]; echo "[nxprobe] wine path is-file -> ${'$'}?"
  export BOX64_LOG=1
  # +process traced every GetEnvironmentVariableW call — thousands of lines per
  # second during wineboot's wine.inf install (round 40). +loaddll keeps DLL-load
  # visibility; err:/fixme lines print regardless of WINEDEBUG.
  export WINEDEBUG=+loaddll
  # Round 42: display layer. The round-41 paste PROVED the wow64 exe launch:
  # limboinstaller.exe loaded native + kernel32/user32/shell32 and exited rc=2 on
  # nodrv_CreateWindow - the only missing piece is DISPLAY. When the launcher
  # configures one (XServer XSDL = 127.0.0.1:0, X over TCP port 6000) it arrives
  # via the environment; surface it here and widen the probe cap so a GUI session
  # has time to open its window (headless stays 120s).
  CAP=60
  case "${'$'}DISPLAY" in
    "")
      echo "[nxprobe] display| DISPLAY is UNSET - headless (a GUI app will fail nodrv_CreateWindow and exit)"
      ;;
    *)
      CAP=300
      # Round 49 self-heal: a value with no colon (e.g. the user typed the VNC port
      # 5900) is NOT an X display — Xlib fails, winex11.drv unloads, wine dies on
      # nodrv_CreateWindow. Route it to the built-in in-app screen instead.
      case "${'$'}DISPLAY" in
        *:*) : ;;
        *)
          if [ "${'$'}NXVNC" != 1 ]; then
            echo "[nxprobe] display| DISPLAY=${'$'}DISPLAY is not an X display (no colon - a bare number like 5900 is a VNC port) - using the built-in in-app screen instead"
            NXVNC=1
            DISPLAY=:0
            export DISPLAY NXVNC
          fi ;;
      esac
      XVNCPORTRC=2
      echo "[nxprobe] display| DISPLAY=${'$'}DISPLAY - GUI windows open on the X server app (probe cap ${'$'}((CAP*2))s)"
      # Round 43 XDIAG: the round-42 device paste showed winex11.drv LOADED and
      # IMMEDIATELY UNLOADED (null-driver fallback -> nodrv_CreateWindow) even with
      # DISPLAY delivered. Either the X server app was not listening, or the rootfs
      # lacks the x86_64 X11 client libs the driver's unix side dlopens. Settle it:
      if [ "${'$'}NXVNC" = 1 ]; then
        # Round 44 IN-APP display: no external app. A virtual X server (Xvnc, shipped in
        # the pack) runs INSIDE the session under box64 like wine; our app connects to its
        # VNC port (proot shares the app's network namespace, so guest 127.0.0.1:5900 IS
        # the app's 127.0.0.1:5900) and renders the screen natively. X clients reach it
        # via the literal guest /tmp/.X11-unix socket (one namespace for Xvnc and wine).
        echo "[nxprobe] display| in-app display: starting built-in Xvnc under box64 (:0 1024x576, VNC 127.0.0.1:5900)"
        echo "[nxprobe] display| xkbcomp: usr/bin/xkbcomp $([ -e /usr/bin/xkbcomp ] && echo present || echo MISSING), shim xkbcomp.bin $([ -e /usr/bin/xkbcomp.bin ] && echo ACTIVE || echo not-applied) - Xvnc spawns xkbcomp directly; the app replaces the ELF with a bash->box64 wrapper (r58: Xvnc died 'Failed to activate virtual core keyboard' without it)"
        rm -f /tmp/.X0-lock /tmp/.X11-unix/X0 2>/dev/null
        BOX64_EMULATED_LIBS=libgnutls.so.30 "${'$'}3" /usr/bin/Xvnc :0 -geometry 1024x576 -depth 32 -rfbport 5900 -localhost -SecurityTypes None -AlwaysShared -nolisten tcp -Log "*:stderr:100" >/nexusrom/.xvnc.log 2>&1 &
        XVNCWAIT=0
        while [ "${'$'}XVNCWAIT" -lt 90 ]; do
          [ -S /tmp/.X11-unix/X0 ] && break
          XVNCWAIT=${'$'}((XVNCWAIT+1))
          S0=${'$'}SECONDS
          while [ ${'$'}((SECONDS-S0)) -lt 1 ]; do :; done
          if [ ${'$'}((XVNCWAIT % 10)) = 0 ]; then
            echo "[nxprobe] display| Xvnc starting... ${'$'}XVNCWAIT s (socket not up yet - first start compiles a lot of code; wine launches when the server is ready)"
          fi
        done
        if [ -S /tmp/.X11-unix/X0 ]; then
          XVNCSTATE="socket-ok-after-${'$'}XVNCWAIT s"
          echo "[nxprobe] display| Xvnc socket OK after ${'$'}XVNCWAIT s - tap the display icon in the console top bar to open the screen"
          XVNCPORTRC=1
          if exec 3<>"/dev/tcp/127.0.0.1/5900" 2>/nexusrom/.xtcp.err; then
            XVNCPORTRC=0
            echo "[nxprobe] display| VNC port 5900 OPEN (the app's display screen can connect)"
            exec 3<&-
          else
            echo "[nxprobe] display| VNC port 5900 NOT CONNECTABLE - detail:"
            dump /nexusrom/.xtcp.err
          fi
        else
          XVNCSTATE="socket-MISSING-after-${'$'}XVNCWAIT s"
          echo "[nxprobe] display| Xvnc socket MISSING after ${'$'}XVNCWAIT s - wine will fail nodrv_CreateWindow; full Xvnc log re-printed at the END of this run (see nx-diag.txt)"
          dump /nexusrom/.xvnc.log
        fi
        # Round 54: long chain runs scroll the console and pastes lose the display
        # section (r53 paste had no display| lines at all). Persist the verdict +
        # the full Xvnc log to the roms dir — /nexusrom IS the app's roms/pc folder
        # on the host, so nx-diag.txt survives next to the exe for any file manager.
        {
          echo "=== NexusGameHub display diagnostics (round 58, wait-time) ==="
          echo "DISPLAY=${'$'}DISPLAY NXVNC=${'$'}NXVNC"
          echo "Xvnc state: ${'$'}XVNCSTATE"
          echo "socket /tmp/.X11-unix/X0: $([ -S /tmp/.X11-unix/X0 ] && echo PRESENT || echo MISSING)"
          echo "--- Xvnc log ---"
          # builtin-only read loop: cat is a bionic external and CANNOT exec under
          # this proot (r57 paste: both diag blocks printed "(none)" while the log
          # existed — cat died and the || fallback fired)
          if [ -e /nexusrom/.xvnc.log ]; then
            while IFS= read -r XL || [ -n "${'$'}XL" ]; do echo "${'$'}XL"; done < /nexusrom/.xvnc.log
          else
            echo "(none)"
          fi
        } > /nexusrom/nx-diag.txt 2>/dev/null
        # Round 56: the Xvnc log must SURVIVE until the end-of-run diagnosis — the
        # chain takes minutes and Xvnc may create the socket late or die mid-run.
        rm -f /nexusrom/.xtcp.err
      else
        XLIBDIR=/data/data/com.termux/files/usr/glibc/usr/lib/x86_64-linux-gnu
      for XL in libX11.so.6 libXext.so.6 libxcb.so.1; do
        if [ -f "${'$'}XLIBDIR/${'$'}XL" ]; then
          echo "[nxprobe] display| xlib ${'$'}XL PRESENT"
        else
          echo "[nxprobe] display| xlib ${'$'}XL MISSING - winex11.drv cannot load (re-import the updated full pack)"
        fi
      done
      XDRV="${'$'}{1%/*}/../lib/wine/x86_64-unix/winex11.so"
      if [ -f "${'$'}XDRV" ]; then
        echo "[nxprobe] display| x86_64-unix/winex11.so PRESENT"
      else
        echo "[nxprobe] display| x86_64-unix/winex11.so MISSING at ${'$'}XDRV - the X11 driver has no unix side"
      fi
      XPART="${'$'}{DISPLAY##*:}"
      XPART="${'$'}{XPART%%.*}"
      case "${'$'}XPART" in ""|*[!0-9]*) XPART=0;; esac
      XPORT=${'$'}((6000+XPART))
      if exec 3<>"/dev/tcp/127.0.0.1/${'$'}XPORT" 2>/nexusrom/.xtcp.err; then
        echo "[nxprobe] display| X port 127.0.0.1:${'$'}XPORT OPEN (an X server app is listening - good)"
        exec 3<&-
      else
        echo "[nxprobe] display| X port 127.0.0.1:${'$'}XPORT NOT CONNECTABLE - START THE X SERVER APP (XServer XSDL) FIRST and keep it open; detail:"
        dump /nexusrom/.xtcp.err
      fi
      rm -f /nexusrom/.xtcp.err
      fi
      ;;
  esac
  # Round 57 SERIALIZE + WOW64 PREFLIGHT — root cause of the r56-paste rc=53:
  # wine 9.3's init_wow64 loads the LITERAL file C:\windows\system32\wow64.dll and
  # absolute-path loads have NO builtin fallback (loader.c find_dll_file ->
  # open_dll_file -> STATUS_DLL_NOT_FOUND on a missing file). That file is a
  # prefix fake-dll created by wineboot's INF phase, which a fresh/re-imported
  # prefix lacks -> the target dies "init_wow64 could not load wow64.dll
  # c0000135" before any exe code runs (r56 device paste, tick=3). Fix: run
  # wineboot --init to completion FIRST (creates drive_c + registries), then
  # copy the 64-bit wow64 loader set from the pack into the prefix's REAL
  # system32 (dosdevices/c: -> ../drive_c) via cat > dst (the only guaranteed
  # write pattern in this guest; guest rm/mkdir/cp can be bionic and unrunnable).
  # Later sessions skip the boot once wow64.dll is in place (fast path).
  BOOTRC=skipped
  if [ -s /wineprefix/drive_c/windows/system32/wow64.dll ]; then
    echo "[nxprobe] boot| prefix already has system32/wow64.dll - skipping the serialized boot (fast path)"
  else
    BOOTCAP=180
    echo "[nxprobe] boot| running wineboot --init to completion BEFORE the target (cap ${'$'}BOOTCAP s) - init_wow64 needs real prefix files"
    "${'$'}3" "${'$'}1" wineboot --init >/nexusrom/.nxboot.out 2>&1 &
    BOOTPID=${'$'}!
    BOOTALIVE=1
    SECONDS=0
    BOOTCK=0
    while :; do
      RUNNING=0
      jobs -l >/nexusrom/.nxjobs 2>&1
      while IFS= read -r JL; do
        case "${'$'}JL" in *" ${'$'}BOOTPID "*Running*) RUNNING=1;; esac
      done </nexusrom/.nxjobs
      if [ "${'$'}RUNNING" = 0 ]; then BOOTALIVE=0; break; fi
      [ "${'$'}SECONDS" -ge "${'$'}BOOTCAP" ] && break
      BOOTCK=${'$'}((BOOTCK+1))
      if [ ${'$'}((BOOTCK % 15)) = 0 ]; then echo "[nxprobe] boot| still booting (${'$'}SECONDS s) - first init compiles a lot of code under box64"; fi
      S0=${'$'}SECONDS
      while [ ${'$'}((SECONDS-S0)) -lt 2 ]; do :; done
    done
    if [ "${'$'}BOOTALIVE" = 0 ]; then
      wait "${'$'}BOOTPID"; BOOTRC=${'$'}?
      echo "[nxprobe] boot| wineboot --init rc=${'$'}BOOTRC in ${'$'}SECONDS s"
    else
      BOOTRC=TIMEOUT-after-${'$'}BOOTCAP s
      echo "[nxprobe] boot| wineboot --init STILL RUNNING after ${'$'}BOOTCAP s - continuing anyway (the target's auto-boot waits on the same boot event)"
    fi
    echo "[nxprobe] boot| boot log KEY lines:"
    keys /nexusrom/.nxboot.out
  fi
  SYS32=/wineprefix/drive_c/windows/system32
  if [ ! -d "${'$'}SYS32" ]; then
    command -v mkdir >/dev/null 2>&1 && mkdir -p "${'$'}SYS32" 2>/dev/null
  fi
  for FN in wow64.dll wow64cpu.dll ntdll.dll kernel32.dll; do
    if [ -s "${'$'}SYS32/${'$'}FN" ]; then
      echo "[nxprobe] wow64| prefix system32/${'$'}FN PRESENT"
    elif [ -s "${'$'}{1%/*}/../lib/wine/x86_64-windows/${'$'}FN" ]; then
      if cat "${'$'}{1%/*}/../lib/wine/x86_64-windows/${'$'}FN" > "${'$'}SYS32/${'$'}FN" 2>/dev/null && [ -s "${'$'}SYS32/${'$'}FN" ]; then
        echo "[nxprobe] wow64| prefix system32/${'$'}FN copied from pack - init_wow64 needs a REAL file (no builtin fallback)"
      else
        echo "[nxprobe] wow64| prefix system32/${'$'}FN COPY FAILED - drive_c/windows/system32 may not exist yet (see boot| lines)"
      fi
    else
      echo "[nxprobe] wow64| pack x86_64-windows/${'$'}FN MISSING - re-import NexusPCRuntimePack.zip"
    fi
  done
  # ROUND-77: Winlator-parity feature pack. nx-features.sh (written next to this
  # probe from PcRuntimePack.FEATURE_SCRIPT) applies the user's container settings
  # — Box64 preset, env vars, registry knobs, My Games launchers, user DXVK,
  # startup hook — BEFORE the wine chain starts. Sourced (same shell) so its
  # exports reach the box64->wine chain and its positional $1/$3 stay intact.
  if [ -f /nexusrom/nx-features.sh ]; then
    echo "[nxprobe] features| sourcing nx-features.sh (round-77 winlator-parity feature pack)"
    . /nexusrom/nx-features.sh
  else
    echo "[nxprobe] features| nx-features.sh MISSING (old pack?) - feature pack skipped, stock r76 behaviour"
  fi
  if [ "${'$'}NXDESKTOP" = 1 ]; then
    # ROUND-76: (a) MOBILE STORAGE as drive D: — the launch plan binds the phone's
    # shared storage at /sdcard-mobile; symlink the wineprefix dosdevices "d:" to
    # it so explorer/My Computer shows D: = your phone (Winlator mounts /sdcard
    # the same way). (b) A "Nexus Apps" folder ON THE WINDOWS DESKTOP with
    # double-clickable .bat launchers for the useful apps wine ships — the
    # wine shell is bare, so the apps layer lives on the desktop like Winlator's.
    if [ -d /sdcard-mobile ]; then
      mkdir -p "${'$'}WINEPREFIX/dosdevices" 2>/dev/null
      ln -sfn /sdcard-mobile "${'$'}WINEPREFIX/dosdevices/d:" 2>/dev/null
      echo "[nxprobe] desktop| mobile storage bound: drive D: = /sdcard-mobile (your phone; grant All-files-access in the app for real files)"
    fi
    NXAPPS="${'$'}WINEPREFIX/drive_c/users/root/Desktop/Nexus Apps"
    mkdir -p "${'$'}NXAPPS" 2>/dev/null
    printf '@start "" notepad\r\n' > "${'$'}NXAPPS/Notepad.bat" 2>/dev/null
    printf '@start "" cmd\r\n' > "${'$'}NXAPPS/Command Prompt.bat" 2>/dev/null
    printf '@start "" taskmgr\r\n' > "${'$'}NXAPPS/Task Manager.bat" 2>/dev/null
    printf '@start "" control\r\n' > "${'$'}NXAPPS/Control Panel.bat" 2>/dev/null
    printf '@start "" winecfg\r\n' > "${'$'}NXAPPS/Wine Configuration.bat" 2>/dev/null
    printf '@start "" regedit\r\n' > "${'$'}NXAPPS/Registry Editor.bat" 2>/dev/null
    printf 'Your phone storage opens as drive D: (Download, DCIM, ...).\r\nInstallers live in Z:\\nexusrom\\Imported.\r\nDouble-click the .bat files to run the built-in apps.\r\n' > "${'$'}NXAPPS/READ ME.txt" 2>/dev/null
    echo "[nxprobe] desktop| 'Nexus Apps' folder seeded on the Windows desktop (Notepad, Command Prompt, Task Manager, Control Panel, Wine Configuration, Registry Editor) + D: = phone storage"
    # Round 66/68 WINDOWS DESKTOP MODE (user request: "full proper windows desktop like
    # Winlator"): the chain runs the Windows DESKTOP SHELL instead of the exe
    # directly — explorer /desktop keeps the desktop + file explorer open as long
    # as the session lives (the r61 stay-open logic keys on chain-alive), so a
    # failing installer can no longer take the whole desktop down. r68: the
    # explorer window opens the roms dir via its WINDOWS path (Z:\nexusrom — wine's
    # z: drive maps to /), which wine's explorer resolves reliably; the Linux-style
    # trailing arg did not visibly open (r67 device screenshots: desktop painted
    # solid black = shell alive, but no window). First paint takes up to a minute
    # under box64; the desktop is black until the taskbar draws.
    echo "[nxprobe] desktop| WINDOWS DESKTOP MODE: chain = explorer /desktop=default,1024x576 Z:\\nexusrom (the exe arg is not auto-run — browse Z:\\nexusrom in the explorer window and double-click it, Winlator-style)"
    echo "[nxprobe] desktop| confirm it is alive: the console chain log must show 'Detected running wine with \"explorer.exe\"' + explorer.exe module loads; the desktop paints black first, the taskbar + explorer window appear within ~1 min"
    "${'$'}3" "${'$'}1" explorer /desktop=default,1024x576 "Z:\\nexusrom" >/nexusrom/.nxchain.out 2>&1 &
    # ROUND-77 startup hook: the feature script armed ${'$'}NXF_STARTUP (D:/NexusPC/
    # nx-startup.bat or Z:/nexusrom/nx-startup.bat) — run it inside this session
    # right after the desktop chain, Winlator startup-script style.
    if [ -n "${'$'}NXF_STARTUP" ]; then
      echo "[nxprobe] features| startup hook: launching ${'$'}NXF_STARTUP in-session"
      "${'$'}3" "${'$'}1" cmd /c "${'$'}NXF_STARTUP" >/nexusrom/.nxstartup.out 2>&1 &
    fi
  else
    echo "[nxprobe] running (background): ${'$'}3 ${'$'}1 ${'$'}2"
    "${'$'}3" "${'$'}1" "${'$'}2" >/nexusrom/.nxchain.out 2>&1 &
  fi
  CHPID=${'$'}!
  echo "[nxprobe] live chain output follows as [nxprobe] chain| lines (builtin 2s ticks, cap ${'$'}((CAP*2))s):"
  # liveness via the jobs builtin — kill -0 lies for zombies (bash may not have
  # reaped the child yet); jobs reaps + reports Running/Exit accurately.
  FD3=0
  SECONDS=0
  TICKS=0
  ALIVE=1
  while :; do
    if [ "${'$'}FD3" = 0 ]; then exec 3< /nexusrom/.nxchain.out 2>/dev/null && FD3=1; fi
    if [ "${'$'}FD3" = 1 ]; then
      while IFS= read -r L <&3 || [ -n "${'$'}L" ]; do [ -n "${'$'}L" ] && echo "[nxprobe] chain| ${'$'}L"; done
    fi
    RUNNING=0
    jobs -l >/nexusrom/.nxjobs 2>&1
    while IFS= read -r JL; do
      case "${'$'}JL" in *" ${'$'}CHPID "*Running*) RUNNING=1;; esac
    done < /nexusrom/.nxjobs
    # Round 57: PID-scoped scan — a plain *Running* match latches onto the Xvnc
    # background job and would HIDE a real chain exit once Xvnc survives (r56
    # paste only detected CHAIN-EXIT because Xvnc had already died).
    if [ "${'$'}RUNNING" = 0 ]; then ALIVE=0; break; fi
    TICKS=${'$'}((TICKS+1))
    echo "[nxprobe] tick=${'$'}TICKS chain-alive pid=${'$'}CHPID"
    [ "${'$'}TICKS" -ge "${'$'}CAP" ] && break
    S0=${'$'}SECONDS
    while [ ${'$'}((SECONDS-S0)) -lt 2 ]; do :; done
  done
  if [ "${'$'}ALIVE" = 0 ]; then
    [ "${'$'}FD3" = 1 ] && while IFS= read -r L <&3 || [ -n "${'$'}L" ]; do [ -n "${'$'}L" ] && echo "[nxprobe] chain| ${'$'}L"; done
    wait "${'$'}CHPID"; RC=${'$'}?
    echo "[nxprobe] CHAIN-EXIT rc=${'$'}RC (126/127=exec-level, 1/133=guest exit code, 139=segv, 143=killed)"
  else
    RUNNING=0
    jobs -l >/nexusrom/.nxjobs 2>&1
    while IFS= read -r JL; do
      case "${'$'}JL" in *" ${'$'}CHPID "*Running*) RUNNING=1;; esac
    done < /nexusrom/.nxjobs
    if [ "${'$'}RUNNING" = 1 ]; then
      if [ "${'$'}NXVNC" = 1 ]; then
        # Round 61 (device screenshot): the r60 run PROVED the whole display path —
        # Xvnc survived (no xkbcomp fatal), the exe ran the FULL 10-min cap, the
        # app's VNC screen CONNECTED ("Connections: accepted: 127.0.0.1::43082") —
        # but the cap expired while the exe was still running, the probe exited
        # rc=0, and proot --kill-on-exit tore down the WORKING session mid-
        # connection ("Clean disconnection", "Framebuffer updates: 0"). A GUI
        # session must stay alive as long as the user keeps the screen open:
        # keep live-streaming with minute ticks under a 48-min extended cap and
        # only report CHAIN-EXIT when the exe itself exits.
        echo "[nxprobe] CHAIN-STILL-RUNNING after ${'$'}((CAP*2))s — LAUNCH SUCCESS. Round 61: the session STAYS OPEN for the in-app display — the exe keeps running; open it via the Computer icon (top bar). Press Stop / go Back to end the session."
        RC=0
        CAPWAIT=1440
        SECONDS=0
        TICKS2=0
        ALIVE=1
        while :; do
          if [ "${'$'}FD3" = 1 ]; then
            while IFS= read -r L <&3 || [ -n "${'$'}L" ]; do [ -n "${'$'}L" ] && echo "[nxprobe] chain| ${'$'}L"; done
          fi
          RUNNING=0
          jobs -l >/nexusrom/.nxjobs 2>&1
          while IFS= read -r JL; do
            case "${'$'}JL" in *" ${'$'}CHPID "*Running*) RUNNING=1;; esac
          done < /nexusrom/.nxjobs
          if [ "${'$'}RUNNING" = 0 ]; then ALIVE=0; break; fi
          # Round 71 (the Winlator-style app menu): the app drops a program name
          # into /nexusrom/.nxrun (roms/pc on the host — e.g. "taskmgr"); the
          # stay-open loop launches it inside the SAME desktop session — one X
          # server, one prefix, no second session (the r67 guard stays intact).
          if [ -f /nexusrom/.nxrun ]; then
            NXRUNPROG=""
            IFS= read -r NXRUNPROG < /nexusrom/.nxrun 2>/dev/null || NXRUNPROG=""
            rm -f /nexusrom/.nxrun
            if [ -n "${'$'}NXRUNPROG" ]; then
              echo "[nxprobe] run| app menu requested: ${'$'}NXRUNPROG"
              "${'$'}3" "${'$'}1" "${'$'}NXRUNPROG" >>/nexusrom/.nxchain.out 2>&1 &
              echo "[nxprobe] run| launched pid=${'$'}! — output joins the chain log as [nxprobe] chain| lines"
            fi
          fi
          TICKS2=${'$'}((TICKS2+1))
          if [ ${'$'}((TICKS2 % 30)) = 0 ]; then echo "[nxprobe] tick=${'$'}((TICKS2/30))min chain-alive pid=${'$'}CHPID — display session stays open (extended cap ${'$'}((CAPWAIT*2/60)) min)"; fi
          [ "${'$'}TICKS2" -ge "${'$'}CAPWAIT" ] && break
          S0=${'$'}SECONDS
          while [ ${'$'}((SECONDS-S0)) -lt 2 ]; do :; done
        done
        if [ "${'$'}ALIVE" = 0 ]; then
          [ "${'$'}FD3" = 1 ] && while IFS= read -r L <&3 || [ -n "${'$'}L" ]; do [ -n "${'$'}L" ] && echo "[nxprobe] chain| ${'$'}L"; done
          wait "${'$'}CHPID"; RC=${'$'}?
          echo "[nxprobe] CHAIN-EXIT rc=${'$'}RC (the exe itself exited — display session complete)"
        fi
      else
        echo "[nxprobe] CHAIN-STILL-RUNNING after ${'$'}((CAP*2))s — treat as LAUNCH SUCCESS (the app keeps running; with DISPLAY set, open the X server app to see its window; closing the session stops it)"
        RC=0
      fi
    else
      wait "${'$'}CHPID"; RC=${'$'}?
      echo "[nxprobe] CHAIN-EXIT rc=${'$'}RC (126/127=exec-level, 1/133=guest exit code, 139=segv, 143=killed)"
    fi
  fi
  [ "${'$'}FD3" = 1 ] && exec 3<&-
  WINEDIR="${'$'}{1%/*}"
  # Round 46: the full chain dump is GONE - the live [nxprobe] chain| stream already
  # delivered every line, and re-printing it (plus the old 1900-line DLL listing)
  # overflowed the console ring and BURIED the verdict sections (device round 46).
  echo "[nxprobe] ===== ground truth (compact; live stream above, KEY lines below) ====="
  lsdir "${'$'}WINEDIR"
  lsdir "${'$'}WINEDIR/../lib"
  lsdir "${'$'}WINEDIR/../lib/wine"
  # arch-specific PE DLL sets: a 32-bit exe in wow64 mode loads kernel32 from
  # i386-windows (syswow64); its absence = "could not load kernel32.dll c0000135".
  # Round 46 COMPACT arch listing: count + KEY DLLs matched by BASENAME. The old
  # full-path pattern *wow64* matched the wine dir name itself
  # (wine-9.3-vanilla-wow64), flagging every one of the ~1900 files and flooding
  # the console (device pastes rounds 41-46).
  for D in x86_64-windows i386-windows; do
    N=0
    for F in "${'$'}WINEDIR/../lib/wine/${'$'}D"/*; do
      [ -e "${'$'}F" ] || continue
      N=${'$'}((N+1))
      case "${'$'}{F##*/}" in
        *kernel32*|*ntdll*|*user32*|*gdi32*) echo "[nxprobe]   ${'$'}D/${'$'}{F##*/} PRESENT";;
      esac
    done
    echo "[nxprobe] dir ${'$'}D: ${'$'}N entries"
  done
  lsdir "${'$'}WINEDIR/../lib/wine/x86_64-unix"
  # Round 46 wow64 ground truth: the exe-launch failure 'could not load kernel32.dll
  # c0000135' (device round 46, rc=53) names kernel32 - answer WHERE it is missing:
  echo "[nxprobe] wow64| pack x86_64 kernel32.dll: ${'$'}([ -s "${'$'}WINEDIR/../lib/wine/x86_64-windows/kernel32.dll" ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64| pack i386 kernel32.dll: ${'$'}([ -s "${'$'}WINEDIR/../lib/wine/i386-windows/kernel32.dll" ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64| prefix system32 kernel32.dll (legacy check path /wineprefix/windows/...): ${'$'}([ -s /wineprefix/windows/system32/kernel32.dll ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64| prefix syswow64 kernel32.dll (legacy check path): ${'$'}([ -s /wineprefix/windows/syswow64/kernel32.dll ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64| prefix dosdevices: ${'$'}([ -d /wineprefix/dosdevices ] && echo present || echo missing)"
  # Round 57: the checks above probe the WRONG path — C:\ maps to
  # /wineprefix/drive_c (dosdevices/c: -> ../drive_c), so /wineprefix/windows/...
  # never exists and every prefix DLL read MISSING regardless of real state.
  # Report the REAL system32 state, incl. the wow64 loader set init_wow64 needs.
  echo "[nxprobe] wow64| REAL C:\\windows\\system32 = /wineprefix/drive_c/windows/system32:"
  echo "[nxprobe] wow64|   drive_c system32 kernel32.dll: ${'$'}([ -s /wineprefix/drive_c/windows/system32/kernel32.dll ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64|   drive_c system32 wow64.dll: ${'$'}([ -s /wineprefix/drive_c/windows/system32/wow64.dll ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64|   drive_c system32 wow64cpu.dll: ${'$'}([ -s /wineprefix/drive_c/windows/system32/wow64cpu.dll ] && echo PRESENT || echo MISSING)"
  echo "[nxprobe] wow64|   pack x86_64 wow64.dll: ${'$'}([ -s "${'$'}WINEDIR/../lib/wine/x86_64-windows/wow64.dll" ] && echo PRESENT || echo MISSING)"
  if [ "${'$'}RC" = 53 ]; then
    echo "[nxprobe] wow64| rc=53 c0000135 = a DLL the loader needed was NOT loadable. wine 9.3 init_wow64 loads the LITERAL file C:\\windows\\system32\\wow64.dll - absolute-path loads have NO builtin fallback; the 64-bit set must be REAL files in the prefix's system32:"
    echo "[nxprobe] wow64|   drive_c system32 wow64.dll MISSING = the pre-flight copy step could not populate it (see the boot|/wow64| lines above for the copy result and boot log)"
    echo "[nxprobe] wow64|   pack x86_64 wow64.dll MISSING = the import lacks the wow64 loader set -> re-download NexusPCRuntimePack.zip and re-import"
    echo "[nxprobe] wow64|   i386-side failures name i386 DLLs - those load from pack lib/wine/i386-windows (syswow64)"
  fi
  echo "[nxprobe] BOX64_LD_LIBRARY_PATH=${'$'}BOX64_LD_LIBRARY_PATH"
  # KEY lines + verdict LAST — the console end must carry the smoking guns no
  # matter how much dump precedes them (133259: they scrolled off above it).
  echo "[nxprobe] ===== KEY LINES (errors/failures extracted) ====="
  keys /nexusrom/.nxchain.out
  # Round 56: POST-CHAIN diagnosis — the chain ran for minutes, so this is the
  # authoritative final state: was Xvnc's socket present when everything ended,
  # and Xvnc's complete startup log (survives every paste truncation: the file
  # also persists at roms/pc/nx-diag.txt on the HOST filesystem).
  # Round 57: APPEND to the wait-time diagnostics — r56 OVERWROTE nx-diag.txt
  # here, destroying the Xvnc log the wait section had captured ("Xvnc log
  # (none)" in the r56 paste). Also separate DURING-RUN truth (XVNCSTATE +
  # port result, captured while Xvnc was freshly up) from AT-DIAG state: a
  # socket that vanished by diag time may just mean Xvnc stopped after the
  # chain exited — never read the end-state as "never started".
  XVNCJOBS=not-running
  jobs -l >/nexusrom/.nxjobs 2>&1
  while IFS= read -r JL; do
    case "${'$'}JL" in *Running*Xvnc*|*Xvnc*Running*) XVNCJOBS=still-running;; esac
  done </nexusrom/.nxjobs
  {
    echo "=== NexusGameHub display diagnostics (round 59, post-chain) ==="
    echo "DISPLAY=${'$'}DISPLAY NXVNC=${'$'}NXVNC"
    echo "chain result: ${'$'}RC (CHAIN-EXIT / CHAIN-STILL-RUNNING in the stream above)"
    echo "xkbcomp shim: $([ -e /usr/bin/xkbcomp.bin ] && echo ACTIVE || echo not-applied) - Xvnc spawns xkbcomp directly; without the bash->box64 wrapper it dies 'Failed to activate virtual core keyboard'"
    echo "DURING-RUN: ${'$'}XVNCSTATE; VNC port 5900: $([ "${'$'}XVNCPORTRC" = 0 ] && echo OPEN || echo closed-or-unchecked)"
    echo "AT DIAG TIME: socket $([ -S /tmp/.X11-unix/X0 ] && echo PRESENT || echo MISSING); Xvnc job ${'$'}XVNCJOBS; .xvnc.log $([ -e /nexusrom/.xvnc.log ] && echo exists || echo ABSENT)"
    echo "boot step: ${'$'}BOOTRC"
    echo "--- Xvnc log (full) ---"
    if [ -e /nexusrom/.xvnc.log ]; then
      while IFS= read -r XL || [ -n "${'$'}XL" ]; do echo "${'$'}XL"; done < /nexusrom/.xvnc.log
    else
      echo "(none)"
    fi
  } >> /nexusrom/nx-diag.txt 2>/dev/null
  echo "[nxprobe] diag| persisted display diagnostics follow:"
  dump /nexusrom/nx-diag.txt 2>/dev/null
  echo "[nxprobe] ===== FINAL VERDICT: rc=${'$'}RC (126/127=exec-level, 1/133=guest exit, 139=segv, 143=killed; no rc here = still running) ====="
  # Round 59: the verdict itself goes into nx-diag.txt — the r58 paste lost BOTH
  # the head (display section) and the tail (diag + verdict), so the ONE complete
  # artifact is this file; the app also mirrors the Xvnc log host-side from it.
  echo "[nxprobe] ===== FINAL VERDICT: rc=${'$'}RC (126/127=exec-level, 1/133=guest exit, 139=segv, 143=killed; no rc here = still running) =====" >> /nexusrom/nx-diag.txt 2>/dev/null
  echo "[nxprobe] ===== END OF PROBE — nothing below this line ====="
  rm -f /nexusrom/.nxchain.out
  exit ${'$'}RC
fi
echo "[nxprobe] legacy handoff (no box64): exec ${'$'}1 ${'$'}2"
exec "${'$'}1" "${'$'}2"
"""


    private fun leInt(b: ByteArray, o: Int): Int {
        var v = 0
        for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toInt() and 0xFF)
        return v
    }

    private fun leLong(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }

    /** Reads box64's ELF PT_INTERP string (ELF64 LE only; null when absent/foreign). */
    fun readBox64Interp(file: File): String? = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(64).also { raf.readFully(it) }
            if (head[4] != 2.toByte() || head[5] != 1.toByte()) return null
            val phOff = leLong(head, 0x20)
            val phEnt = ((head[0x36].toInt() and 0xFF) or ((head[0x37].toInt() and 0xFF) shl 8))
            val phNum = ((head[0x38].toInt() and 0xFF) or ((head[0x39].toInt() and 0xFF) shl 8))
            if (phOff <= 0L || phEnt < 56 || phNum == 0) return null
            for (i in 0 until phNum) {
                raf.seek(phOff + i * phEnt)
                val ph = ByteArray(56).also { raf.readFully(it) }
                if (leInt(ph, 0) != 3) continue // PT_INTERP
                val pOffset = leLong(ph, 8)
                val pFilesz = leLong(ph, 32)
                if (pFilesz <= 1 || pFilesz > 4096) return null
                raf.seek(pOffset)
                val cur = ByteArray(pFilesz.toInt()).also { raf.readFully(it) }
                return cur.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.US_ASCII)
            }
            null
        }
    }.getOrNull()

    /**
     * Reads the PE machine type from an MZ executable: 0x14c = i386 (32-bit, needs the
     * wow64 syswow64/i386-windows DLL set), 0x8664 = x86_64 (system32/x86_64-windows).
     * Device log (round 39): a 32-bit exe in the wow64 wine died
     * "could not load kernel32.dll, status c0000135" when its arch's DLL set is absent —
     * the pack-check line now names the required set up front.
     */
    fun peMachine(file: File): String? = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(0x100)
            raf.readFully(head)
            if (!(head[0] == 'M'.code.toByte() && head[1] == 'Z'.code.toByte())) return null
            val peOff = leInt(head, 0x3C)
            if (peOff <= 0 || peOff + 6 > head.size) return null
            val sig = ByteArray(6)
            raf.seek(peOff.toLong())
            raf.readFully(sig)
            if (!(sig[0] == 'P'.code.toByte() && sig[1] == 'E'.code.toByte() && sig[2] == 0.toByte() && sig[3] == 0.toByte())) return null
            return when (((sig[4].toInt() and 0xFF) or ((sig[5].toInt() and 0xFF) shl 8))) {
                0x014C -> "i386-32bit(0x14c)"
                0x8664 -> "x86_64-64bit(0x8664)"
                0x01C4 -> "arm-32bit(0x1c4)"
                0xAA64 -> "arm64-64bit(0xaa64)"
                else -> "machine=0x" + Integer.toHexString(((sig[4].toInt() and 0xFF) or ((sig[5].toInt() and 0xFF) shl 8)))
            }
        }
    }.getOrNull()

    /**
     * Rewrites box64's ELF PT_INTERP IN PLACE to [GUEST_INTERP] (the root-mapped guest
     * loader). proot's add_interp translates this path via the symmetric root binding to
     * the real ELF in <rootfs>/lib, and proot's UNBUNDLED LOADER (libexec/proot/loader,
     * shipped beside the proot binary) maps it. A HOST-path interp is WRONG here: add_interp
     * resolves interp strings as GUEST paths, so it would fail. Length-safe (the target is
     * shorter — the tail is NUL-padded), idempotent, pure JVM, no external tools.
     */
    fun patchBox64Interp(file: File): Boolean = runCatching {
        if (!file.isFile || !isElfFile(file.path)) return false
        java.io.RandomAccessFile(file, "rw").use { raf ->
            val head = ByteArray(64).also { raf.readFully(it) }
            if (head[4] != 2.toByte() || head[5] != 1.toByte()) return false
            val phOff = leLong(head, 0x20)
            val phEnt = ((head[0x36].toInt() and 0xFF) or ((head[0x37].toInt() and 0xFF) shl 8))
            val phNum = ((head[0x38].toInt() and 0xFF) or ((head[0x39].toInt() and 0xFF) shl 8))
            if (phOff <= 0L || phEnt < 56 || phNum == 0) return false
            for (i in 0 until phNum) {
                raf.seek(phOff + i * phEnt)
                val ph = ByteArray(56).also { raf.readFully(it) }
                if (leInt(ph, 0) != 3) continue // PT_INTERP
                val pOffset = leLong(ph, 8)
                val pFilesz = leLong(ph, 32)
                if (pFilesz <= 1 || pFilesz > 4096) return false
                raf.seek(pOffset)
                val cur = ByteArray(pFilesz.toInt()).also { raf.readFully(it) }
                val curStr = cur.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.US_ASCII)
                if (curStr == GUEST_INTERP) return true // already patched
                if (pFilesz <= GUEST_INTERP.length) return false
                if (!curStr.startsWith("/")) return false // not an interp-style string
                val buf = ByteArray(pFilesz.toInt()) // NUL-filled tail
                GUEST_INTERP.toByteArray(Charsets.US_ASCII).copyInto(buf)
                raf.seek(pOffset)
                raf.write(buf)
                return true
            }
            false
        }
    }.getOrDefault(false)

    private fun healFlattenedSymlinks(rootfs: String) {
        runCatching {
            listOf(File(rootfs, "lib"), File(rootfs, "usr/lib")).forEach { dir ->
                if (dir.isDirectory) {
                    dir.walkTopDown().filter { it.isFile }.forEach { healFlattenedLink(it) }
                }
            }
        }
    }

    /**
     * Materializes box64 INSIDE the rootfs when the pack only ships it at the pack level:
     * the mirror bind (rootfs -> Termux glibc path) then serves it at exactly the path
     * Mobox's launch scripts use, and — decisively — the FIRST exec of the session
     * resolves to a real file on the real filesystem. proot's first exec of a file-bind
     * GLUE placeholder (-b file:/guest/path) ENOENTs on-device even though the binding
     * itself is valid (verbose-proven), so the session must start with a rootfs-internal
     * path. Idempotent; skips silently when the rootfs is not writable.
     */
    private fun healPack(packRoot: String, rootfs: String) {
        healFlattenedSymlinks(rootfs)
        runCatching {
            val packLevel = listOf("box64", "bin/box64", "usr/bin/box64", "usr/local/bin/box64")
                .map { File(packRoot, it) }
                .firstOrNull { it.isFile && isElfFile(it.path) && it.length() > 65536 }
            if (packLevel != null) {
                val binDir = File(rootfs, "bin")
                if (binDir.isDirectory || binDir.mkdirs()) {
                    val dst = File(binDir, "box64")
                    if (!(dst.isFile && isElfFile(dst.path) && dst.length() > 65536)) {
                        packLevel.copyTo(dst, overwrite = true)
                    }
                    dst.setExecutable(true, false)
                }
            }
            // Patch EVERY box64 copy to the root-mapped guest interp (see patchBox64Interp);
            // the loader file must be executable for the raw-exec fallback too.
            listOfNotNull(packLevel, File(rootfs, "bin/box64").takeIf { it.isFile })
                .forEach { patchBox64Interp(it) }
            File(rootfs, "lib/ld-linux-aarch64.so.1").takeIf { it.isFile }?.setExecutable(true, false)
        }
    }

    private fun healFlattenedLink(f: File) {
        runCatching {
            if (f.length() <= 0L || f.length() > 512L) return
            if (isElfFile(f.path)) return
            val content = f.readText(Charsets.US_ASCII)
            // A zip-stored symlink flattens to exactly the bare relative target name.
            if (content.isEmpty() || content.length > 128 || content == f.name) return
            if (content.any { it.code < 32 || it.code > 126 || it == '/' }) return
            val target = File(f.parentFile, content)
            if (!target.isFile || target.length() <= f.length()) return
            val executable = target.canExecute() || isElfFile(target.path)
            target.copyTo(f, overwrite = true)
            if (executable) f.setExecutable(true, false)
        }
    }

    /** A rootfs is a directory holding usr/lib (glibc layout). Deepest match wins. */
    private fun findRootfs(root: String): String? {
        val candidates = listOf(root, "$root/rootfs", "$root/fs", "$root/ubuntu")
            .filter { File("$it/usr/lib").isDirectory }
        return candidates.lastOrNull()
    }

    /** Parses the optional launch.json from the pack root (strategy / guest wine / extra env). */
    fun parseLaunchJson(json: String?): PackMeta {
        if (json.isNullOrBlank()) return PackMeta(null, null, emptyMap())
        return runCatching {
            val strategy = Regex("\"strategy\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.getOrNull(1)
            val guestWine = Regex("\"guestWine\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.getOrNull(1)
            val envPairs = Regex("\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*:\\s*\"([^\"]*)\"")
                .findAll(json)
                .mapNotNull { m ->
                    val key = m.groupValues[1]
                    if (key == "strategy" || key == "guestWine") null else key to m.groupValues[2]
                }
                .toMap()
            PackMeta(strategy, guestWine, envPairs)
        }.getOrDefault(PackMeta(null, null, emptyMap()))
    }

    // ------------------------------------------------------- command assembly

    data class LaunchPlan(
        val command: List<String>,
        val environment: Map<String, String>,
        val strategy: String,
        val warnings: List<String>,
    )

    /**
     * Guest-absolute path of a shell inside [components]' rootfs (a glibc ELF — the exec
     * shape device-proven to work through proot's loader: box64→wine), or null when the
     * rootfs carries none. Used as the diagnostic probe's init command.
     */
    private fun guestShellPath(components: Components): String? {
        val rootfs = components.rootfsPath ?: return null
        for (candidate in listOf("bin/bash", "usr/bin/bash", "bin/sh", "usr/bin/sh")) {
            if (File(rootfs, candidate).isFile) return "/" + candidate
        }
        return null
    }

    /**
     * Builds the exact argv + environment for launching [exePath]. Pure function — covered by
     * unit tests. The exe's parent directory is always bound/made visible to the session.
     *
     * When [probeScript] is set (DIAGNOSTIC mode), the session instead runs the probe script
     * under the rootfs's own glibc shell (the file must be inside the bound exe dir, hence a
     * guest path) which bisects the chdir failure with the exact same proot config: the probe
     * runs BEFORE any box64/wine involvement and ends with an exec handoff into the normal
     * wine argv. When no guest shell exists the plan falls back to the normal argv (honest
     * warning emitted).
     */
    fun buildLaunchPlan(
        components: Components,
        exePath: String,
        winePrefixDir: String,
        extraEnv: Map<String, String> = emptyMap(),
        probeScript: String? = null,
    ): LaunchPlan {
        val warnings = mutableListOf<String>()
        val exe = File(exePath)
        if (!exe.isFile) {
            return LaunchPlan(emptyList(), emptyMap(), "none", listOf("Executable not found: $exePath"))
        }
        if (elfArch(readHeader(exe)) == ElfArch.UNKNOWN && exe.extension.lowercase() != "exe") {
            warnings += "File does not look like a Windows PE (no .exe extension) - Box64/Wine may still be able to run it."
        }

        val env = mutableMapOf(
            "WINEPREFIX" to winePrefixDir,
            "WINEDEBUG" to "-all",
            "BOX64_LOG" to "0",
            "HOME" to winePrefixDir,
            "TMPDIR" to winePrefixDir,
        )
        components.rootfsPath?.let {
            // Box64 needs the guest's own-arch glibc libs: pick the lib dirs by the WINE
            // binary's ELF machine type (x86_64 Wine = Mobox-style, aarch64 Wine = native
            // glibc build), falling back to a combined search path.
            val wineArch = elfArch(readHeader(File(components.winePath)))
            // Arch-pure search path: box64 must not find a libc of the WRONG arch (and
            // bionic-targeted box64 builds emulate libc themselves — a guest libc.so.6 in
            // the path triggers an unsupported glibc-wrapping path). Only dirs matching the
            // wine binary's own architecture are listed.
            val dirs = when (wineArch) {
                ElfArch.X86_64 ->
                    listOf("$it/usr/lib/x86_64-linux-gnu", "$it/usr/lib64", "$it/usr/lib", "$it/lib/x86_64-linux-gnu", "$it/lib")
                ElfArch.AARCH64 ->
                    listOf("$it/usr/lib/aarch64-linux-gnu", "$it/usr/lib", "$it/lib/aarch64-linux-gnu", "$it/lib")
                else -> listOf("$it/usr/lib", "$it/lib")
            }
            val combined = dirs.joinToString(":")
            // Wine's own helper libs (lib/wine/...) live next to the binary — add them when
            // present AND contained in the rootfs (never leak host-side dirs into the search path).
            val rootfsCanonical = File(it).canonicalPath.trimEnd('/')
            val wineDir = File(components.winePath ?: "").parentFile
            val extraDirs = buildList {
                wineDir?.resolve("../lib/wine")?.canonicalFile?.let { f ->
                    if (f.isDirectory && f.path.startsWith("$rootfsCanonical/")) add(f.path)
                }
                wineDir?.resolve("../lib")?.canonicalFile?.let { f ->
                    if (f.isDirectory && f.path.startsWith("$rootfsCanonical/")) add(f.path)
                }
            }
            env["BOX64_LD_LIBRARY_PATH"] = (extraDirs + combined).joinToString(":")
        }
        env.putAll(extraEnv)

        return when (components.strategy) {
            "direct" -> {
                val cmd = mutableListOf(components.box64Path ?: "box64", components.winePath ?: "wine", exePath)
                components.rootfsPath?.let { env["PATH"] = "$it/usr/bin:$it/bin:/system/bin" }
                LaunchPlan(cmd, env, "direct", warnings)
            }
            "proot" -> {
                val exeDir = exe.parent ?: "/"
                val rootfsCanonical = File(components.rootfsPath ?: "/").canonicalPath.trimEnd('/')
                fun guestPath(p: String?): String? {
                    if (p == null) return null
                    val c = File(p).canonicalPath
                    return if (c.startsWith("$rootfsCanonical/")) "/" + c.substring(rootfsCanonical.length + 1) else null
                }
                // proot itself needs a HOST-writable scratch dir (PROOT_TMP_DIR) — without it
                // it cannot create its glue rootfs and every execve fails ("can't create
                // temporary directory: Permission denied"). Dedicated host dir (proot-only;
                // the wine prefix lives inside the rootfs).
                env["PROOT_TMP_DIR"] = winePrefixDir
                env["WINESERVER_TMP"] = "${winePrefixDir}/../winetmp"
                // ROUND-32 ROOT CAUSE (device log 111357): without seccomp filtering,
                // proot's VOIDED syscalls (chdir/fchdir/getcwd are fully emulated in
                // enter.c and voided to the SYSCALL_AVOIDER) leak the kernel's -ENOSYS
                // for the avoider number into the tracee — the exit-stage re-poke never
                // lands on this kernel. Device-proven twice: round 25 (ggavk proot) and
                // round 31 (termux proot) BOTH showed chdir -> "Function not
                // implemented" (bash battery + wine's fatal "cannot use directory
                // /wineprefix : Function not implemented") — the common factor was
                // PROOT_NO_SECCOMP=1, a round-24 legacy of the OLD ggavk proot. Termux
                // proot is ENGINEERED for Android WITH its seccomp filter (it handles
                // voided syscalls and sandbox TRAP quirks; proot-distro runs with it on
                // Android 15/16 daily). Run the designed path; the probe battery will
                // show if the old first-execve entry-stop issue ever reappears.
                // (PROOT_NO_SECCOMP=1 intentionally NOT set.)
                // The prefix is bound INTO the guest; wine sees guest paths only.
                // The wine prefix lives INSIDE the rootfs (Mobox-exact: their prefix is a
                // plain directory in the glibc tree). Device-proven: a host bind for the
                // prefix yields "cannot use directory /nexusprefix: Function not
                // implemented" (proot's extension chain mishandles fs ops on that bound
                // dir); a rootfs-internal path is plain fs ops through the root mapping.
                val prefixGuest = "/wineprefix"
                val prefixDir = components.rootfsPath?.let { File(File(it), "wineprefix") }
                // Scaffold dirs: proot canonicalizes EVERY binding's guest path THROUGH the
                // rootfs (path/canon.c substitute_binding_stat). Missing components push
                // proot into its GLUE machinery (path/glue.c build_glue): mode-0 dirs in the
                // rootfs or, worse, the GLUE TEMP DIR BOUND INTO THE GUEST — bound-dir fs ops
                // are the "Function not implemented" family device-proven in rounds 23–24
                // (chdir(proot-tmp-XXX)/chdir("/") ENOSYS, execve ENOSYS at the init exec).
                // These are every component our binds' guest paths need:
                //  - wineprefix: the prefix itself;
                //  - system: the -b /system bind (toybox for wine's helper scripts);
                //  - dev/proc/sys/tmp/run: proot -R's RECOMMENDED binds ("/dev/", "/proc/",
                //    ...) so real Android /dev (urandom), /proc (/proc/self — wineserver!)
                //    and /sys actually get bound instead of glue-dropped;
                //  - var/run: the recommended dbus-socket bind walk;
                //  - data/data/com.termux/files/usr: the Mobox glibc bind's guest path
                //    (<rootfs>:/data/data/com.termux/files/usr/glibc);
                //  - data/data/com.termux/files/usr/tmp: the Mobox wine build's compiled-in
                //    runtime dir — wineserver does mkdir <that>/.wine-0 (uid 0) for its
                //    socket dir and DIES ENOENT when it's missing (device log via pasted
                //    console: "wineserver: mkdir /data/data/com.termux/files/usr/tmp/
                //    .wine-0: No such file or directory" -> wine rc=1). mkdir is not
                //    recursive, so the parent walk must pre-exist in the rootfs.
                if (components.rootfsPath != null) {
                    val scaffold = listOf(
                        "wineprefix", "system", "dev", "proc", "sys", "tmp", "run", "var/run",
                        "data/data/com.termux/files/usr",
                        "data/data/com.termux/files/usr/tmp",
                    )
                    var scaffoldOk = true
                    for (d in scaffold) {
                        val f = File(components.rootfsPath, d)
                        val ok = runCatching { f.mkdirs(); f.isDirectory }.getOrDefault(false)
                        if (!ok) scaffoldOk = false
                    }
                    warnings += "pack-check: rootfs scaffold dirs " +
                        (if (scaffoldOk) "ensured (no glue path for proot's bind canonicalization)" else "partially FAILED (see log)") +
                        ": wineprefix system dev proc sys tmp run var/run data/…/usr data/…/usr/tmp"
                }
                val prefixReady = prefixDir?.let { runCatching { it.mkdirs(); it.isDirectory }.getOrDefault(false) } ?: false
                if (!prefixReady) {
                    warnings += "wine prefix directory could not be created inside the rootfs — wine will fail to initialize it."
                }
                env["WINEPREFIX"] = prefixGuest
                // HOME: MUST be a HOST-EXISTING path. proot's -R unconditionally binds $HOME
                // (src/cli/proot.h recommended_bindings) with host side = $HOME as-is; a
                // nonexistent host side registers a DEAD binding at the guest prefix path
                // that SHADOWS the root mapping exactly there — wine's chdir("/wineprefix")
                // hit that dead binding and died "Function not implemented" (device-proven
                // rounds 23–24; the proot source-verified root cause). Point HOME at the
                // rootfs-internal prefix dir AS THE HOST SEES IT: the $HOME bind then
                // canonicalizes onto a real dir, and /wineprefix resolves through the clean
                // root mapping. Wine itself uses WINEPREFIX (still the guest path).
                env["HOME"] = prefixDir?.canonicalPath ?: prefixGuest
                env["TMPDIR"] = prefixGuest
                // BOX64_LD_LIBRARY_PATH must be GUEST paths — box64 runs inside the rootfs.
                if (components.rootfsPath != null) {
                    val rs = components.rootfsPath
                    val wineArchForDirs = if (components.winePath != null) elfArch(readHeader(File(components.winePath))) else ElfArch.UNKNOWN
                    val dirs = when (wineArchForDirs) {
                        ElfArch.X86_64 ->
                            listOf("$rs/usr/lib/x86_64-linux-gnu", "$rs/usr/lib64", "$rs/usr/lib", "$rs/lib/x86_64-linux-gnu", "$rs/lib")
                        ElfArch.AARCH64 ->
                            listOf("$rs/usr/lib/aarch64-linux-gnu", "$rs/usr/lib", "$rs/lib/aarch64-linux-gnu", "$rs/lib")
                        else -> listOf("$rs/usr/lib", "$rs/lib")
                    }
                    val wineDir = File(components.winePath ?: "").parentFile
                    val wineLibDirs = buildList {
                        wineDir?.resolve("../lib/wine")?.canonicalFile?.let { f -> if (f.isDirectory) add(f.path) }
                        wineDir?.resolve("../lib")?.canonicalFile?.let { f -> if (f.isDirectory) add(f.path) }
                    }
                    val guestLd = (wineLibDirs + dirs).map { d ->
                        val c = File(d).canonicalPath
                        if (c.startsWith("$rootfsCanonical/")) "/" + c.substring(rootfsCanonical.length + 1) else null
                    }.filterNotNull().toMutableList()
                    // Mobox binaries expect their glibc tree at the Termux prefix — bind the
                    // rootfs there too and add its lib dir to the search path.
                    val termuxGlibc = "/data/data/com.termux/files/usr/glibc"
                    guestLd.add("$termuxGlibc/lib")
                    env["BOX64_LD_LIBRARY_PATH"] = guestLd.joinToString(":")
                }
                val termuxGlibc = "/data/data/com.termux/files/usr/glibc"
                val wineGuest = guestPath(components.winePath)?.let { "$termuxGlibc$it" }
                    ?: components.winePath
                    ?: "$termuxGlibc/usr/bin/wine"
                val cmd = mutableListOf(
                    components.prootPath ?: "proot",
                    "-0",
                    "-R", components.rootfsPath ?: "/",
                    "-b", "$exeDir:/nexusrom",
                    // NO prefix bind: the prefix lives inside the rootfs (see prefixGuest).
                )
                if (components.rootfsPath != null) {
                    cmd.add("-b")
                    cmd.add("${components.rootfsPath}:$termuxGlibc")
                }
                // NO identity binds: device-verbose-proven (PROOT_VERBOSE=2) — `-b rootfs:rootfs`
                // collides with `-R rootfs`'s own rootfs<->"/" mapping and REPLACES it, leaving
                // the guest "/" unmapped so every exec ENOENTs. proot converts command paths
                // host<->guest itself; ALL command paths below are GUEST-absolute.
                // box64 via its REAL HOST path — no binds, no glue: proot detranslates the
                // host path to /bin/… (symmetric root mapping, trace-proven), the first
                // exec re-translates to the real rootfs file (real on the raw fs too), and
                // its PATCHED PT_INTERP (/lib/ld-linux-aarch64.so.1 — see patchBox64Interp)
                // resolves through the same proven root mapping inside proot's interp
                // machinery. This makes the exec proot-distro-shaped (bash-style), the most
                // battle-tested pattern on Android. NO /nexusbox64 file bind: its GLUE
                // placeholder ENOENTed on the first exec (device-verbose-proven).
                var box64Exec: String? = null
                if (components.box64Path != null) {
                    box64Exec = File(components.box64Path).canonicalPath
                } else {
                    warnings += "box64 binary not found — x86-64 wine cannot be translated; only native-arm guest programs can start."
                }
                cmd.add("--kill-on-exit")
                // The guest shell scripts (wine's startup helpers) call grep/sed/sh: the
                // guest glibc tree has no coreutils, but ANDROID ships toybox at /system/bin.
                // Bind the host /system at the same guest path (proot's own android
                // start-script model) and give the guest a PATH that finds it. The 127
                // exits of wine's helper scripts on device were exactly this.
                if (File("/system/bin").isDirectory) {
                    cmd.add("-b")
                    cmd.add("/system")
                }
                // ROUND-76: MOBILE STORAGE as a wine drive. Bind the phone's shared
                // storage into the guest at /sdcard-mobile; the probe symlinks the
                // prefix's dosdevices "d:" to it, so Windows sees D: = your phone
                // (Winlator mounts /sdcard the same way). Reading real files needs
                // All-Files-Access (the desktop screen shows the grant card) — the
                // bind itself is harmless either way.
                if (File("/storage/emulated/0").isDirectory) {
                    cmd.add("-b")
                    cmd.add("/storage/emulated/0:/sdcard-mobile")
                }
                // ROUND-38: wineserver's runtime dir. The Mobox wine build does
                // mkdir <compiled-in prefix>/tmp/.wine-<uid> for its socket dir and
                // died ENOENT there (pasted console: "wineserver: mkdir
                // /data/data/com.termux/files/usr/tmp/.wine-0: No such file or
                // directory" -> wine rc=1). Two-part fix:
                //  1) the rootfs scaffold now creates that guest path, AND
                //  2) this bind backs it with a SHORT host dir — unix sockets cap
                //     sun_path at 108 bytes KERNEL-side (the host path of the socket
                //     file), and <rootfs>/data/data/com.termux/files/usr/tmp/.wine-0/
                //     server-… would be ~130. Through this bind the socket path is
                //     files/pcruntime/winetmp/.wine-0/server-… ≈ 80. WINESERVER_TMP
                //     is also exported as a hint for builds that honor it.
                val wineTmpHost = File(File(winePrefixDir).parentFile, "winetmp").apply { mkdirs() }
                cmd.add("-b")
                cmd.add("${wineTmpHost.absolutePath}:/data/data/com.termux/files/usr/tmp")
                // ROUND-51: guest /tmp for the X server. Xvnc hardcodes its lock files
                // (/tmp/.X0-lock, /tmp/.tX0-lock) and unix socket (/tmp/.X11-unix/X0).
                // r51 device paste: "Fatal server error: Could not create lock file in
                // /tmp/.tX0-lock" — stale locks from earlier crashed runs persist in the
                // rootfs /tmp because the guest has NO working rm (every rm in the log
                // dies: bionic binaries cannot exec under this proot), so bind the SAME
                // short-path host dir over /tmp: fresh, writable, and the X0 unix socket
                // keeps a short sun_path (…/winetmp/.X11-unix/X0, same r38 lesson).
                // Because this dir persists across sessions, a SIGKILLed Xvnc would leave
                // stale locks here too — clean them on the HOST side before every launch
                // (host File.delete; the guest cannot do it).
                runCatching {
                    File(wineTmpHost, ".X11-unix").apply { mkdirs() }
                    File(wineTmpHost, ".X11-unix").listFiles()?.forEach { f ->
                        if (f.name.startsWith("X")) f.delete()
                    }
                    wineTmpHost.listFiles()?.forEach { f ->
                        val n = f.name
                        if (n.endsWith("-lock") && (n.startsWith(".X") || n.startsWith(".tX"))) f.delete()
                    }
                }
                // ROUND-58/60: Xvnc spawns xkbcomp DIRECTLY by absolute path via /bin/sh —
                // the spawning shell is a NATIVE arm64 process, so box64's exec-hook
                // cannot reroute it, and the x86_64 ELF's PT_INTERP
                // (/lib64/ld-linux-x86-64.so.2) does not exist in the rootfs →
                // "cannot execute: required file not found" → "XKB: Failed to compile
                // keymap" → "Failed to activate virtual core keyboard" → Xvnc dies
                // (r57 device paste). ROUND-60 FIX: the r58 shim NEVER APPLIED — its
                // ELF check compared byte[0] against 'E', but ELF magic is
                // 0x7F 'E' 'L' 'F', so the condition was always false and the raw ELF
                // stayed in place (r59 screenshot via the app-read Xvnc log mirror:
                // "sh: /usr/bin/xkbcomp: cannot execute: required file not found").
                // Correct 4-byte magic check now; copy+delete fallback when rename
                // fails; the wrapper is (re)written whenever the real ELF is in place
                // (covers pack re-imports and partial previous shims). Host-side so
                // ALREADY-IMPORTED packs are fixed; pc-runtime.yml ships the same
                // wrapper so fresh packs come pre-shimmed.
                runCatching {
                    components.rootfsPath?.let { rootfs ->
                        val xkbc = File(rootfs, "usr/bin/xkbcomp")
                        val real = File(rootfs, "usr/bin/xkbcomp.bin")
                        if (xkbc.isFile) {
                            val head = ByteArray(4)
                            val n = xkbc.inputStream().use { ins ->
                                var off = 0
                                while (off < 4) {
                                    val r = ins.read(head, off, 4 - off)
                                    if (r <= 0) break
                                    off += r
                                }
                                off
                            }
                            val isElf = n == 4 && head[0] == 0x7F.toByte() &&
                                head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() &&
                                head[3] == 'F'.code.toByte()
                            if (isElf && !real.exists()) {
                                val moved = xkbc.renameTo(real) || runCatching {
                                    xkbc.copyTo(real, overwrite = true)
                                    xkbc.delete()
                                    true
                                }.getOrDefault(false)
                                if (moved) real.setExecutable(true, false)
                            }
                            // The spawned absolute path must hold the wrapper whenever
                            // the real ELF is shimmed away — overwrite a stale/raw file.
                            if (real.exists()) {
                                val alreadyWrapper = runCatching {
                                    xkbc.inputStream().bufferedReader().use { r ->
                                        r.readLine()?.startsWith("#!/bin/bash") == true
                                    }
                                }.getOrDefault(false)
                                if (!alreadyWrapper) {
                                    xkbc.writeText("#!/bin/bash\nexec /bin/box64 /usr/bin/xkbcomp.bin \"\$@\"\n")
                                    xkbc.setExecutable(true, false)
                                }
                            }
                        }
                        // Xvnc's compiled-keymap output dir (XKM_OUTPUT_DIR) — must exist.
                        File(rootfs, "var/lib/xkb").mkdirs()
                    }
                }
                cmd.add("-b")
                cmd.add("${wineTmpHost.absolutePath}:/tmp")
                if (probeScript != null) {
                    // DIAGNOSTIC mode (chdir-ENOSYS bisect, screenshots 205859/214826): run
                    // the probe script as the proot INIT command under the ROOTFS'S OWN
                    // glibc shell — the exact exec shape of the device-proven box64→wine
                    // chain (guest ELF + root-mapped interp via proot's loader). The first
                    // probe attempt used /system/bin/sh (bionic interp OUTSIDE the rootfs):
                    // its init execve translated through the root mapping to
                    // <rootfs>/system/bin/sh and died "Function not implemented" — bionic
                    // init execs are not a safe shape on this device.
                    val shellGuest = guestShellPath(components)
                    if (shellGuest != null) {
                        cmd.add(shellGuest)
                        cmd.add(probeScript)
                        cmd.add(wineGuest)
                        cmd.add("/nexusrom/" + exe.name)
                        // $3 = box64's GUEST path: the probe's exec battery and handoff
                        // must run the REAL default-mode chain (box64 -> wine). The old
                        // probe exec'd wine directly — an x86_64 ELF that can never exec
                        // on arm64, so its "Function not implemented"/126 handoff failure
                        // (device log 092335) said nothing about proot's health.
                        components.box64Path?.let {
                            guestPath(File(it).canonicalPath)?.let { box64Guest -> cmd.add(box64Guest) }
                        }
                        // Round-31: verbose trace OFF — the flood buried every
                        // [nxprobe] line and the chain's own output (104730). The
                        // probe script now streams the chain's captured output itself.
                        warnings += "probe: DIAGNOSTIC bisect active — guest shell $shellGuest runs the builtin battery, then LIVE-STREAMS the box64→wine chain's output and reports CHAIN-EXIT/CHAIN-STILL-RUNNING (trace flood off for readability)"
                    } else {
                        warnings += "probe: no shell found in the rootfs (bin/bash, usr/bin/bash, bin/sh, usr/bin/sh) — running the normal argv; the HOST pre-probe still applies"
                        box64Exec?.let { cmd.add(it) }
                        cmd.add(wineGuest)
                        cmd.add("/nexusrom/" + exe.name)
                    }
                } else {
                    box64Exec?.let { cmd.add(it) }
                    cmd.add(wineGuest)
                    cmd.add("/nexusrom/" + exe.name)
                }
                // NO host LD_LIBRARY_PATH: Android's bionic linker honors it when loading
                // proot itself, and the guest glibc tree contains libc.so as a TEXT linker
                // script (magic bytes "/* G") — bionic picks it up and proot dies with
                // "CANNOT LINK EXECUTABLE … bad ELF magic: 2f2a2047" (device-proven). The
                // guest aarch64 loader finds its libs via its compiled-in default paths
                // (/lib…) inside the root mapping, and box64's own search path is the
                // guest-absolute BOX64_LD_LIBRARY_PATH set above.
                // Guest-absolute PATH: /bin and /usr/bin come from the rootfs, /system/bin
                // from the /system bind (toybox grep/sed/sh for wine's helper scripts).
                env["PATH"] = "/bin:/usr/bin:/system/bin"
                // Mobox-exact wine env: their launch stack disables winegstreamer (the
                // gstreamer-1.0 lookup stalled the run) and mscoree (.NET) — wine proceeds
                // without them. Keep WINEDEBUG=-all (already set) for clean console output.
                env["WINEDLLOVERRIDES"] = "winegstreamer=disabled,mscoree=disabled"
                // PROOT_LOADER: absolute-path override for proot's unbundled loader —
                // immune to any /proc/self/exe relative-layout issue. Without this loader
                // file proot cannot map guest interpreters (the 12-round root cause).
                val loaderAbs = components.prootPath?.let { p ->
                    File(File(p).parentFile, "../libexec/proot/loader").canonicalFile
                }
                if (loaderAbs != null && loaderAbs.isFile) {
                    env["PROOT_LOADER"] = loaderAbs.path
                }
                // Honest diagnostics of what THIS device actually has, printed to the console.
                fun probe(path: String?): String {
                    if (path == null) return "missing"
                    val f = File(path)
                    if (!f.isFile) return "missing"
                    val magic = runCatching {
                        val b = ByteArray(4)
                        val n = f.inputStream().use { it.read(b) }
                        if (n == 4 && b[0] == 0x7F.toByte() && b[1] == 'E'.code.toByte() &&
                            b[2] == 'L'.code.toByte() && b[3] == 'F'.code.toByte()
                        ) "elf" else "NOT-ELF"
                    }.getOrDefault("unreadable")
                    return "${f.length()} B $magic"
                }
                warnings += "pack-check: loader=${probe(components.guestLoaderPath)}"
                warnings += "pack-check: box64=${probe(components.box64Path)}"
                val interpNow = components.box64Path?.let { readBox64Interp(File(it)) }
                warnings += "pack-check: box64 interp=$interpNow (target $GUEST_INTERP — proot maps it via its loader)"
                // Honest check of the ONE thing that broke every earlier attempt: the
                // unbundled loader must sit at <proot dir>/../libexec/proot/loader.
                val prootFile = components.prootPath?.let { File(it) }
                val loaderFile = prootFile?.parentFile?.resolve("../libexec/proot/loader")
                warnings += "pack-check: proot loader=" +
                    (if (loaderFile != null && loaderFile.isFile) "present (${loaderFile.canonicalPath})" else "MISSING — guest exec cannot work without it; re-import the pack")
                warnings += "pack-check: proot=${probe(components.prootPath)} wine=${probe(components.winePath)}"
                val exeMachine = peMachine(exe)
                warnings += "pack-check: exe PE machine=$exeMachine — " +
                    when {
                        exeMachine?.startsWith("i386") == true ->
                            "32-bit: wow64 mode loads DLLs from lib/wine/i386-windows (syswow64) — kernel32.dll MUST be there"
                        exeMachine?.startsWith("x86_64") == true ->
                            "64-bit: DLLs from lib/wine/x86_64-windows (system32) — proven present (wineboot loads kernel32)"
                        else -> "unknown PE machine — arch-specific DLL set requirement unresolved"
                    }
                warnings += "pack-check: seccomp filtering ON (termux proot's designed voided-syscall path; NO_SECCOMP leaked ENOSYS into chdir on device), box64 execed via real host path, interp root-mapped (proot-distro shape), no host LD_LIBRARY_PATH"
                warnings += "note: display layers available — set one via the Monitor icon (in-app VNC screen; an external X server app is the fallback)"
                LaunchPlan(cmd, env, "proot", warnings)
            }
            else -> {
                warnings += components.missingRequirements().joinToString("; ")
                LaunchPlan(emptyList(), emptyMap(), "none", warnings)
            }
        }
    }

    private fun readHeader(file: File): ByteArray = runCatching {
        file.inputStream().use { inp ->
            val buf = ByteArray(20)
            var n = 0
            while (n < buf.size) {
                val r = inp.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
    }.getOrDefault(ByteArray(0))

    // ------------------------------------------------------------ zip safety

    /** Guards against Zip Slip: rejects absolute paths, parent traversal and empty names. */
    fun isSafeZipEntryName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.startsWith("/")) return false
        if (name.any { it.code == 0 }) return false
        var depth = 0
        for (part in name.split('/')) {
            when (part) {
                "", "." -> {}
                ".." -> depth--
                else -> depth++
            }
            if (depth < 0) return false
        }
        return depth > 0
    }
}
