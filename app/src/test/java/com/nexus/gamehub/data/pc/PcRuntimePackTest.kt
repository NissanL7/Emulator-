package com.nexus.gamehub.data.pc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PcRuntimePackTest {

    /** Real ELF64 LE with ONE PT_INTERP program header — the shape the glibc detector parses. */
    private fun elfWithInterp(interp: String, machine: Int = 183): ByteArray {
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun le64(v: Long): ByteArray {
            val b = ByteArray(8)
            for (i in 0 until 8) b[i] = ((v shr (8 * i)) and 0xFF).toByte()
            return b
        }
        val head = ByteArray(64)
        head[0] = 0x7F; head[1] = 'E'.code.toByte(); head[2] = 'L'.code.toByte(); head[3] = 'F'.code.toByte()
        head[4] = 2.toByte(); head[5] = 1.toByte()
        head[18] = (machine and 0xFF).toByte(); head[19] = ((machine shr 8) and 0xFF).toByte()
        le64(64L).copyInto(head, 0x20) // e_phoff
        le32(56).copyInto(head, 0x36)  // e_phentsize
        le32(1).copyInto(head, 0x38)   // e_phnum
        val ph = ByteArray(56)
        le32(3).copyInto(ph, 0) // PT_INTERP
        le64(128L).copyInto(ph, 8) // p_offset
        le64((interp.length + 1).toLong()).copyInto(ph, 32) // p_filesz
        return head + ph + ByteArray(128 - 64 - 56) + (interp + "\u0000").toByteArray(Charsets.US_ASCII)
    }

    private fun elfHeader(machine: Int): ByteArray {
        val bytes = ByteArray(20)
        bytes[0] = 0x7F; bytes[1] = 'E'.code.toByte(); bytes[2] = 'L'.code.toByte(); bytes[3] = 'F'.code.toByte()
        bytes[18] = (machine and 0xFF).toByte()
        bytes[19] = ((machine shr 8) and 0xFF).toByte()
        return bytes
    }

    @Test
    fun `elf arch detection`() {
        assertEquals(PcRuntimePack.ElfArch.AARCH64, PcRuntimePack.elfArch(elfHeader(183)))
        assertEquals(PcRuntimePack.ElfArch.X86_64, PcRuntimePack.elfArch(elfHeader(62)))
        assertEquals(PcRuntimePack.ElfArch.UNKNOWN, PcRuntimePack.elfArch(elfHeader(40)))
        assertEquals(PcRuntimePack.ElfArch.UNKNOWN, PcRuntimePack.elfArch(ByteArray(10)))
        assertEquals(PcRuntimePack.ElfArch.UNKNOWN, PcRuntimePack.elfArch("MZ...".toByteArray()))
    }

    @Test
    fun `direct strategy detected when box64 and wine exist`() {
        val tmp = createTempDir()
        try {
            File(tmp, "bin").mkdirs()
            File(tmp, "bin/box64").writeText("ELF-box64")
            File(tmp, "bin/wine").writeText("script")
            val c = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("direct", c.strategy)
            assertTrue(c.isLaunchable)
            assertEquals(File(tmp, "bin/box64").absolutePath, c.box64Path)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `proot strategy requires all four pieces`() {
        val tmp = createTempDir()
        try {
            File(tmp, "usr/bin").mkdirs()
            File(tmp, "usr/bin/proot").writeText("ELF-proot")
            File(tmp, "rootfs/usr/lib").mkdirs()
            File(tmp, "rootfs/usr/bin").mkdirs()
            File(tmp, "rootfs/usr/bin/wine").writeText("ELF-wine")

            // Without the guest loader, auto-detection cannot pick the proot strategy.
            val incomplete = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("none", incomplete.strategy)
            assertFalse(incomplete.isLaunchable)
            assertTrue(incomplete.missingRequirements().any { it.contains("linker") })

            // An explicit override is honored only when the required pieces actually exist —
            // a forced strategy with missing binaries produced unrunnable layouts.
            val forced = PcRuntimePack.validate(tmp.absolutePath, PcRuntimePack.PackMeta("proot", null, emptyMap()))
            assertEquals("none", forced.strategy)
            assertFalse(forced.isLaunchable)

            // With the loader present as a REAL ELF file, auto-detection resolves the proot
            // strategy on its own. A text stub (flattened symlink) must NOT count.
            File(tmp, "rootfs/lib").mkdirs()
            File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").writeText("ld-2.39.so")
            val stub = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("none", stub.strategy)
            // Self-heal: the stub's content names the real versioned loader shipped next to
            // it, so validate() repairs the file and the strategy resolves.
            File(tmp, "rootfs/lib/ld-2.39.so").writeBytes(elfHeader(183) + ByteArray(300000))
            val healed = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("proot", healed.strategy)
            assertTrue(healed.isLaunchable)
            val c = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("proot", c.strategy)
            assertTrue(c.isLaunchable)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `missing requirements are explicit`() {
        val none = PcRuntimePack.Components(null, null, null, null, null, "none")
        val reqs = none.missingRequirements()
        assertTrue(reqs.any { it.contains("box64") })
        assertTrue(reqs.any { it.contains("proot") })
        assertTrue(reqs.any { it.contains("rootfs") })
        assertTrue(reqs.any { it.contains("wine") })
        assertTrue(reqs.any { it.contains("linker") })

        val direct = PcRuntimePack.Components(null, null, "wine", null, null, "direct")
        assertTrue(direct.missingRequirements().any { it.contains("box64") })
    }

    @Test
    fun `launch plan for direct strategy`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        try {
            val components = PcRuntimePack.Components(null, "/pack/bin/box64", "/pack/bin/wine", null, null, "direct")
            val plan = PcRuntimePack.buildLaunchPlan(
                components, exe.absolutePath, "/prefix",
                extraEnv = mapOf("MY_VAR" to "1"),
            )
            assertEquals(listOf("/pack/bin/box64", "/pack/bin/wine", exe.absolutePath), plan.command)
            assertEquals("/prefix", plan.environment["WINEPREFIX"])
            assertEquals("1", plan.environment["MY_VAR"])
            assertEquals("direct", plan.strategy)
        } finally {
            exe.delete()
        }
    }

    @Test
    fun `launch plan picks guest lib dirs by wine elf arch`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val rootfs = createTempDir()
        val wineX86 = File.createTempFile("winex86", "").apply { writeBytes(elfHeader(62)) }
        val wineArm = File(rootfs, "usr/bin/wine")
        wineArm.parentFile.mkdirs()
        wineArm.writeBytes(elfHeader(183))
        File(rootfs, "usr/bin/../lib/wine").mkdirs() // wine helper lib dir exists -> must be prepended
        try {
            val x86Plan = PcRuntimePack.buildLaunchPlan(
                PcRuntimePack.Components(null, "/box64", wineX86.absolutePath, rootfs.absolutePath, null, "direct"),
                exe.absolutePath, "/prefix",
            )
            val x86Ld = x86Plan.environment["BOX64_LD_LIBRARY_PATH"] ?: ""
            assertTrue(x86Ld.trim().split(":").first().contains("x86_64-linux-gnu"))
            assertFalse(x86Ld.contains("aarch64")) // arch-pure: wrong-arch libs break box64's libc detection

            val armPlan = PcRuntimePack.buildLaunchPlan(
                PcRuntimePack.Components(null, "/box64", wineArm.absolutePath, rootfs.absolutePath, null, "direct"),
                exe.absolutePath, "/prefix",
            )
            val armLd = armPlan.environment["BOX64_LD_LIBRARY_PATH"] ?: ""
            assertTrue(armLd.startsWith(wineArm.parentFile.resolve("../lib/wine").canonicalPath))
            assertFalse(armLd.contains("x86_64"))
        } finally {
            exe.delete(); wineX86.delete()
        }
    }

    @Test
    fun `launch plan for proot strategy binds exe dir`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        try {
            val components = PcRuntimePack.Components("/pack/usr/bin/proot", null, "/usr/bin/wine", "/fs", "/fs/lib/ld-linux-aarch64.so.1", "proot")
            val plan = PcRuntimePack.buildLaunchPlan(components, exe.absolutePath, "/prefix")
            val cmd = plan.command
            assertEquals("/pack/usr/bin/proot", cmd[0])
            assertTrue(cmd.contains("-R"))
            assertTrue(cmd.contains("/fs"))
            assertTrue(cmd.contains("/nexusrom/" + exe.name))
            assertEquals("/usr/bin/wine", cmd[cmd.size - 2])
            assertEquals("proot", plan.strategy)
        } finally {
            exe.delete()
        }
    }

    @Test
    fun `launch plan with no strategy reports missing pieces`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        try {
            val components = PcRuntimePack.Components(null, null, null, null, null, "none")
            val plan = PcRuntimePack.buildLaunchPlan(components, exe.absolutePath, "/prefix")
            assertTrue(plan.command.isEmpty())
            assertTrue(plan.warnings.isNotEmpty())
        } finally {
            exe.delete()
        }
    }

    @Test
    fun `override is ignored when box64 is missing and versioned wine dir is detected`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            // Wine only, in a Mobox-style versioned dir; NO box64.
            File(tmp, "rootfs/wine-9.3-test/bin").mkdirs()
            File(tmp, "rootfs/wine-9.3-test/bin/wine").writeText("ELF-wine")
            File(tmp, "rootfs/usr/lib").mkdirs()
            File(tmp, "rootfs/lib").mkdirs()
            File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").writeText("ELF-loader")

            val forced = PcRuntimePack.validate(tmp.absolutePath, PcRuntimePack.PackMeta("direct", null, emptyMap()))
            assertEquals("none", forced.strategy)
            assertFalse(forced.isLaunchable)

            // With box64 present, auto-detection finds "direct" via the versioned wine dir.
            File(tmp, "bin").mkdirs()
            File(tmp, "bin/box64").writeText("ELF-box64")
            val ok = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("direct", ok.strategy)
            assertTrue(ok.isLaunchable)
            assertTrue(ok.winePath!!.endsWith("wine-9.3-test/bin/wine"))
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `host-executable box64 may run direct (round 45 semantic detection)`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            File(tmp, "rootfs/bin").mkdirs()
            File(tmp, "rootfs/usr/lib").mkdirs()
            File(tmp, "rootfs/usr/bin").mkdirs()
            File(tmp, "rootfs/usr/bin/wine").writeBytes(elfHeader(62))
            // proot pieces (needed for the proot branch in case b)
            File(tmp, "usr/bin").mkdirs()
            File(tmp, "usr/bin/proot").writeText("ELF-proot")
            File(tmp, "rootfs/lib").mkdirs()
            File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").writeBytes(elfHeader(183) + ByteArray(300000))
            // (a) bionic box64: NO PT_INTERP at all -> host-executable -> direct
            File(tmp, "rootfs/bin/box64").writeBytes(elfHeader(183) + ByteArray(200000))
            var c = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("direct", c.strategy)
            // (b) guest interp that does NOT exist on the host -> must NOT be direct.
            // NOTE: healPack patches every patchable PT_INTERP to the guest loader BEFORE
            // strategy detection, so "interp resolves on host" is not a stable state for
            // box64 — only a NO-interpreter (bionic) binary can legitimately run direct.
            File(tmp, "rootfs/bin/box64").writeBytes(elfWithInterp("/data/data/com.termux/files/usr/glibc/lib/ld-linux-aarch64.so.1"))
            c = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("proot", c.strategy)
        } finally {
            exe.delete(); tmp.deleteRecursively()
        }
    }

    @Test
    fun `glibc-linked box64 forces proot with guest argv chain`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            // Mobox-style pack: box64 linked against the rootfs glibc. Round 45: the
            // detector is SEMANTIC (parses PT_INTERP and checks the interp against the
            // HOST fs) — the fixture is a real ELF64 with a PT_INTERP whose path exists
            // only inside the guest rootfs, like the shipped Mobox box64.
            File(tmp, "rootfs/bin").mkdirs()
            File(tmp, "rootfs/usr/lib").mkdirs()
            File(tmp, "rootfs/bin/box64").writeBytes(elfWithInterp("/lib/ld-linux-aarch64.so.1"))
            File(tmp, "rootfs/usr/bin").mkdirs()
            File(tmp, "rootfs/usr/bin/wine").writeBytes(elfHeader(62))
            File(tmp, "rootfs/lib").mkdirs()
            // The guest loader must be a REAL ELF file — a text stub is rejected and healed
            File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").writeBytes(elfHeader(183) + ByteArray(300000))
            File(tmp, "usr/bin").mkdirs()
            File(tmp, "usr/bin/proot").writeText("ELF-proot")

            // Auto-detection must pick proot (direct exec of a glibc binary is impossible)
            val c = PcRuntimePack.validate(tmp.absolutePath)
            assertEquals("proot", c.strategy)
            val plan = PcRuntimePack.buildLaunchPlan(c, exe.absolutePath, "/prefix")
            // box64 execed via its REAL HOST path (patched PT_INTERP -> root-mapped guest
            // loader); NO explicit loader, NO glue bind (device-verbose-proven dead ends).
            val box64Idx = plan.command.indexOf(File(tmp, "rootfs/bin/box64").canonicalPath)
            assertTrue("box64 must be execed via its real host path", box64Idx > 0)
            assertTrue(
                "--kill-on-exit must precede the box64 exec (binds may follow the flag)",
                plan.command.subList(0, box64Idx).contains("--kill-on-exit"),
            )
            val rsCanon = File(tmp, "rootfs").canonicalPath.trimEnd('/')
            assertFalse("identity rootfs bind must not exist", plan.command.contains("$rsCanon:$rsCanon"))
            assertFalse("no glue bind", plan.command.any { it.endsWith(":/nexusbox64") })
            // The wine prefix lives INSIDE the rootfs (Mobox-exact): no prefix bind, and
            // buildLaunchPlan creates it on the host rootfs tree.
            assertFalse("no prefix bind", plan.command.any { it.endsWith(":/nexusprefix") || it.endsWith(":/wineprefix") })
            assertTrue(File(tmp, "rootfs/wineprefix").isDirectory)
            assertEquals("/wineprefix", plan.environment["WINEPREFIX"])
            // HOME = the rootfs-internal prefix AS THE HOST SEES IT (proot's -R binds $HOME;
            // a nonexistent host side = a dead binding shadowing /wineprefix — round-23 cause).
            assertEquals(File(tmp, "rootfs/wineprefix").canonicalPath, plan.environment["HOME"])
            assertFalse("no loader-first chain", plan.command.contains("--library-path"))
            assertFalse("no loader arg", plan.command.contains("/lib/ld-linux-aarch64.so.1"))
            assertTrue("no -b may appear after the command starts", plan.command.drop(box64Idx).none { it == "-b" })
            // Round-32: PROOT_NO_SECCOMP must stay UNSET — without seccomp, proot's
            // voided syscalls (chdir!) leak kernel -ENOSYS on this device (log 111357).
            assertNull(plan.environment["PROOT_NO_SECCOMP"])
            // Verbose was stripped once the exec chain was device-proven.
            assertEquals(null, plan.environment["PROOT_VERBOSE"])
            // Wine-env stage (Mobox-exact): guest PATH finds toybox via the /system bind
            // (only when running on Android — the sandbox has no /system); winegstreamer/
            // mscoree disabled so wine proceeds without them.
            assertTrue("no -b may appear after the command starts", plan.command.drop(box64Idx).none { it == "-b" })
            if (File("/system/bin").isDirectory) assertTrue(plan.command.contains("/system"))
            assertEquals("/bin:/usr/bin:/system/bin", plan.environment["PATH"])
            assertEquals("winegstreamer=disabled,mscoree=disabled", plan.environment["WINEDLLOVERRIDES"])
            assertTrue(
                "no host LD_LIBRARY_PATH may leak (bionic linker would ingest the guest's text libc.so script)",
                plan.environment["LD_LIBRARY_PATH"] == null ||
                    !plan.environment["LD_LIBRARY_PATH"]!!.contains(File(tmp, "rootfs").canonicalPath),
            )
            // Honest proot-loader check must be reported (MISSING in this fixture)
            assertTrue(
                "pack-check must report the proot loader state",
                plan.warnings.any { it.contains("proot loader=") && it.contains("MISSING") },
            )
            assertTrue(plan.command.contains("/data/data/com.termux/files/usr/glibc/usr/bin/wine"))
            assertEquals("/nexusrom/" + exe.name, plan.command.last())

            // A "direct" override must be ignored for a glibc-linked box64
            val forced = PcRuntimePack.validate(tmp.absolutePath, PcRuntimePack.PackMeta("direct", null, emptyMap()))
            assertEquals("proot", forced.strategy)
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `box64 PT_INTERP is patched in place to the root-mapped guest loader`() {
        val tmp = createTempDir()
        try {
            // Synthetic ELF64 LE with ONE program header: PT_INTERP pointing at the
            // Termux glibc loader (62 chars + NUL = 63 B) at offset 128.
            fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
            fun le64(v: Long): ByteArray {
                val b = ByteArray(8)
                for (i in 0 until 8) b[i] = ((v shr (8 * i)) and 0xFF).toByte()
                return b
            }
            val head = ByteArray(64)
            head[0] = 0x7F; head[1] = 'E'.code.toByte(); head[2] = 'L'.code.toByte(); head[3] = 'F'.code.toByte()
            head[4] = 2.toByte(); head[5] = 1.toByte() // 64-bit LE
            le64(64L).copyInto(head, 0x20)          // e_phoff
            le32(56).copyInto(head, 0x36)           // e_phentsize
            le32(1).copyInto(head, 0x38)            // e_phnum
            val ph = ByteArray(56)
            le32(3).copyInto(ph, 0)                 // p_type = PT_INTERP
            le32(5).copyInto(ph, 4)                 // p_flags = R+X
            le64(128L).copyInto(ph, 8)              // p_offset
            le64(64L).copyInto(ph, 32)              // p_filesz (63-char path + NUL)
            val termux = "/data/data/com.termux/files/usr/glibc/lib/ld-linux-aarch64.so.1"
            assertEquals(63, termux.length)
            val data = head + ph + ByteArray(128 - 64 - 56) + (termux + "\u0000").toByteArray(Charsets.US_ASCII)
            val f = File(tmp, "box64")
            f.writeBytes(data)

            assertTrue(PcRuntimePack.patchBox64Interp(f))
            val out = f.inputStream().use { it.readBytes() }
            assertEquals(data.size, out.size) // in place, no resize
            val patched = String(out, 128, 64, Charsets.US_ASCII)
            assertTrue(patched.startsWith(PcRuntimePack.GUEST_INTERP))
            assertTrue(patched.drop(PcRuntimePack.GUEST_INTERP.length).all { it == '\u0000' })

            // Idempotent: second patch leaves the bytes untouched.
            assertTrue(PcRuntimePatchIdempotent.check(f))
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Helper object kept out of the test body for clarity. */
    private object PcRuntimePatchIdempotent {
        fun check(f: File): Boolean {
            val before = f.readBytes()
            val again = PcRuntimePack.patchBox64Interp(f)
            return again && before.contentEquals(f.readBytes())
        }
    }

    @Test
    fun `zip slip guard`() {
        assertTrue(PcRuntimePack.isSafeZipEntryName("wine/bin/wine"))
        assertTrue(PcRuntimePack.isSafeZipEntryName("./a/b.txt"))
        assertFalse(PcRuntimePack.isSafeZipEntryName("/absolute/path"))
        assertFalse(PcRuntimePack.isSafeZipEntryName("../escape.txt"))
        assertFalse(PcRuntimePack.isSafeZipEntryName("a/../../escape"))
        assertFalse(PcRuntimePack.isSafeZipEntryName(""))
    }

    @Test
    fun `launch json parsing`() {
        val meta = PcRuntimePack.parseLaunchJson("{\"strategy\":\"proot\",\"guestWine\":\"/usr/bin/wine-stable\",\"WINEDEBUG\":\"all\"}")
        assertEquals("proot", meta.strategyOverride)
        assertEquals("/usr/bin/wine-stable", meta.guestWineOverride)
        assertEquals(mapOf("WINEDEBUG" to "all"), meta.extraEnv)
        assertEquals(PcRuntimePack.PackMeta(null, null, emptyMap()), PcRuntimePack.parseLaunchJson("garbage {"))
    }

    @Test
    fun `probe mode runs the guest-shell bisect script as proot init then execs wine`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            // The rootfs must carry a shell for the probe init (the device-proven glibc exec shape).
            File(tmp, "rootfs/bin").mkdirs()
            File(tmp, "rootfs/bin/bash").writeText("ELF-bash")
            val components = PcRuntimePack.Components(
                "/pack/usr/bin/proot", null, "/usr/bin/wine",
                File(tmp, "rootfs").absolutePath, File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").absolutePath, "proot",
            )
            val plan = PcRuntimePack.buildLaunchPlan(
                components, exe.absolutePath, "/prefix",
                probeScript = "/nexusrom/" + PcRuntimePack.PROBE_SCRIPT_NAME,
            )
            val cmd = plan.command
            // The probe REPLACES the box64 argv as the proot init command (guest shell)...
            assertEquals("/bin/bash", cmd[cmd.size - 4])
            assertEquals("/nexusrom/" + PcRuntimePack.PROBE_SCRIPT_NAME, cmd[cmd.size - 3])
            // ...but keeps the exact wine argv as the probe's exec handoff ($1 $2).
            assertEquals("/usr/bin/wine", cmd[cmd.size - 2])
            assertEquals("/nexusrom/" + exe.name, cmd[cmd.size - 1])
            // Same binds, same flag set: NO identity binds, kill-on-exit.
            assertTrue(cmd.contains("--kill-on-exit"))
            assertEquals(1, cmd.count { it == "-R" })
            // roms bind + rootfs->glibc bind + wineserver-tmp bind + /tmp bind (round 51:
            // Xvnc's hardcoded lock/socket paths need a guaranteed-writable guest /tmp)
            // (+ /system on device)
            assertEquals(4, cmd.count { it == "-b" })
            // Round-31: the verbose trace flood is OFF even in probe mode (it buried
            // every probe line and the chain output — log 104730).
            assertNull(plan.environment["PROOT_VERBOSE"])
            assertEquals("/wineprefix", plan.environment["WINEPREFIX"])
            assertTrue(plan.warnings.any { it.startsWith("probe:") })
            // The probe script itself exercises chdir with plain shell builtins.
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("cd /wineprefix"))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("exec \"\$1\" \"\$2\""))
            // Round-28: the probe must EXERCISE and HAND OFF via the real box64 chain
            // (x86_64 wine cannot exec directly on arm64 — device log 092335).
            // Round-31: the chain runs in the BACKGROUND with LIVE builtin streaming
            // (trace flood off, log 104730) and an explicit STILL-RUNNING verdict.
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("\"\$3\" \"\$1\" \"\$2\" >/nexusrom/.nxchain.out 2>&1 &"))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("CHAIN-EXIT rc="))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("CHAIN-STILL-RUNNING"))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("chain| "))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("BOX64_LOG=1"))
            // +process flooded every GetEnvironmentVariableW (round 40); +loaddll keeps DLL visibility
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("WINEDEBUG=+loaddll"))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("SUMMARY: box64="))
            // Round-29: capture + dumps + visibility must be BUILTIN-only (bionic
            // execs die under this proot — device log 095546), plus an explicit
            // bionic-direct stage.
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("bionic-direct"))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("PROOT_NO_SECCOMP="))
            assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("while IFS= read -r L"))
            // no external capture tools may remain
            assertFalse(PcRuntimePack.PROBE_SCRIPT.contains("head -1"))
            assertFalse(PcRuntimePack.PROBE_SCRIPT.contains("ls -ld"))
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `probe mode passes the box64 guest path for the real-chain battery and handoff`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            File(tmp, "rootfs/bin").mkdirs()
            File(tmp, "rootfs/bin/bash").writeText("ELF-bash")
            File(tmp, "rootfs/bin/box64").writeText("ELF-box64")
            val components = PcRuntimePack.Components(
                "/pack/usr/bin/proot", File(tmp, "rootfs/bin/box64").absolutePath, "/usr/bin/wine",
                File(tmp, "rootfs").absolutePath, File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").absolutePath, "proot",
            )
            val plan = PcRuntimePack.buildLaunchPlan(
                components, exe.absolutePath, "/prefix",
                probeScript = "/nexusrom/" + PcRuntimePack.PROBE_SCRIPT_NAME,
            )
            val cmd = plan.command
            // ... shell, script, wine, exe, THEN the box64 guest path as the probe's $3.
            assertEquals("/bin/bash", cmd[cmd.size - 5])
            assertEquals("/nexusrom/" + PcRuntimePack.PROBE_SCRIPT_NAME, cmd[cmd.size - 4])
            assertEquals("/bin/box64", cmd[cmd.size - 1])
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `probe mode without a guest shell falls back to the normal argv`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            // Rootfs WITHOUT any shell.
            File(tmp, "rootfs/usr/lib").mkdirs()
            val components = PcRuntimePack.Components(
                "/pack/usr/bin/proot", "/pack/bin/box64", "/usr/bin/wine",
                File(tmp, "rootfs").absolutePath, File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").absolutePath, "proot",
            )
            val plan = PcRuntimePack.buildLaunchPlan(
                components, exe.absolutePath, "/prefix",
                probeScript = "/nexusrom/" + PcRuntimePack.PROBE_SCRIPT_NAME,
            )
            // Normal argv: box64 stays the init command.
            val wineIdx = plan.command.indexOf("/usr/bin/wine")
            assertTrue(wineIdx > 0)
            assertTrue(plan.command[wineIdx - 1].endsWith("box64"))
            // Honest fallback warning, no verbose leak.
            assertTrue(plan.warnings.any { it.startsWith("probe: no shell found") })
            assertNull(plan.environment["PROOT_VERBOSE"])
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `default mode has no probe and no verbose`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        try {
            val components = PcRuntimePack.Components("/pack/usr/bin/proot", "/pack/bin/box64", "/usr/bin/wine", "/fs", "/fs/lib/ld-linux-aarch64.so.1", "proot")
            val plan = PcRuntimePack.buildLaunchPlan(components, exe.absolutePath, "/prefix")
            assertNull(plan.environment["PROOT_VERBOSE"])
            assertFalse(plan.command.contains("/system/bin/sh"))
            // HOME points at the rootfs-internal prefix AS THE HOST SEES IT — proot's -R
            // binds $HOME unconditionally; a nonexistent host side registers a dead binding
            // at /wineprefix that shadows the root mapping (device-proven round-23 cause).
            assertEquals("/fs/wineprefix", plan.environment["HOME"])
            // box64 stays the proot init command (device-proven exec chain).
            val wineIdx = plan.command.indexOf("/usr/bin/wine")
            assertTrue(wineIdx > 0)
            assertTrue(plan.command[wineIdx - 1].endsWith("box64"))
        } finally {
            exe.delete()
        }
    }

    @Test
    fun `launch plan forwards DISPLAY via extraEnv`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        try {
            val components = PcRuntimePack.Components("/pack/usr/bin/proot", null, "/usr/bin/wine", "/fs", "/fs/lib/ld-linux-aarch64.so.1", "proot")
            val plan = PcRuntimePack.buildLaunchPlan(
                components, exe.absolutePath, "/prefix",
                extraEnv = mapOf("DISPLAY" to "127.0.0.1:0"),
            )
            assertEquals("127.0.0.1:0", plan.environment["DISPLAY"])
        } finally {
            exe.delete()
        }
    }

    @Test
    fun `probe exposes DISPLAY and widens the cap when a display is set`() {
        // Round-41 device proof: the wow64 exe LOADED (native + kernel32/user32/shell32)
        // and exited rc=2 on nodrv_CreateWindow — DISPLAY is the remaining knob, so the
        // probe must surface it and give a GUI session a wider window (120s -> 600s).
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("DISPLAY"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("CAP=60"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("CAP=300"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("[nxprobe] display|"))
        // Round-43 XDIAG: libX11 presence + live X-port connect settle why winex11.drv
        // loaded+unloaded in the round-42 paste (X server not running vs libs missing).
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("libX11.so.6"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("/dev/tcp/"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("winex11.so"))
    }

    @Test
    fun `rfb handshake and raw frame decode`() {
        val server = java.io.ByteArrayOutputStream()
        server.write("RFB 003.008\n".toByteArray())
        server.write(byteArrayOf(1, 1)) // one security type: None(1)
        server.write(byteArrayOf(0, 0, 0, 0)) // SecurityResult ok
        server.write(byteArrayOf(0, 10, 0, 6)) // 10x6 framebuffer
        server.write(ByteArray(16)) // server pixel format (client overrides)
        server.write(byteArrayOf(0, 0, 0, 4)); server.write("test".toByteArray())
        // FramebufferUpdate: type 0, padding, 1 rect: x=1 y=2 w=2 h=1, RAW, pixels B,G,R,X
        server.write(byteArrayOf(0, 0)); server.write(byteArrayOf(0, 1))
        server.write(byteArrayOf(0, 1, 0, 2, 0, 2, 0, 1, 0, 0, 0, 0))
        server.write(byteArrayOf(0x10, 0x20, 0x30, 0x00, 0x40, 0x50, 0x60, 0x00))
        val inS = java.io.DataInputStream(java.io.ByteArrayInputStream(server.toByteArray()))
        val outB = java.io.ByteArrayOutputStream()
        val outS = java.io.DataOutputStream(outB)
        val (w, h) = PcVncClient.handshake(inS, outS)
        PcVncClient.clientToServer(outS, w, h)
        assertEquals(10, w); assertEquals(6, h)
        var rx = -1; var ry = -1; var rw = -1; var rh = -1
        val rects = mutableListOf<IntArray>()
        assertEquals(0, inS.readUnsignedByte()) // message type: FramebufferUpdate (read by the client loop)
        PcVncClient.readFrameUpdate(
            inS,
            onRect = { x, y, fw, fh, px -> rx = x; ry = y; rw = fw; rh = fh; rects.add(px) },
        )
        assertEquals(1, rx); assertEquals(2, ry); assertEquals(2, rw); assertEquals(1, rh)
        // LE B,G,R,X -> ARGB: (0x10,0x20,0x30) -> 0xFF302010 (hex compare: Int literals overflow)
        assertEquals("FF302010", "%08X".format(rects[0][0])); assertEquals("FF605040", "%08X".format(rects[0][1]))
        // client bytes: version(12) + None(1) + ClientInit(1) + pixfmt(20) + encodings(16:
        // hdr+count+RAW+RichCursor+cursorpos, round 73) + full req(10) = 60
        assertEquals(60, outB.size())
        assertEquals(1, outB.toByteArray()[12].toInt())
    }

    @Test
    fun `rfb pointer event framing and letterbox mapping contract`() {
        // Round 63 device screenshot: the Win32 dialog RENDERED in the in-app display
        // (exe + Xvnc + VNC client all work) but taps missed — the r44 handler mapped
        // screen->guest linearly while the overlay letterboxes (ContentScale.Fit), so
        // on the 19.5:9 screen every click landed tens of pixels off the real guest
        // position. Round 70 THE ROOT CAUSE of "the mouse is not moving": the message
        // is a **6-byte** RFB PointerEvent (RFC 6143 §5.2.6) — the r63-era 10-byte
        // framing desynced the client->server channel and the X pointer never moved.
        val pressed = PcVncClient.pointerEventBytes(1023, 575, true)
        assertEquals(6, pressed.size)
        assertEquals(5, pressed[0].toInt()) // PointerEvent type
        assertEquals(1, pressed[1].toInt()) // button-mask: left button
        assertEquals(1023, ((pressed[2].toInt() and 0xFF) shl 8) or (pressed[3].toInt() and 0xFF))
        assertEquals(575, ((pressed[4].toInt() and 0xFF) shl 8) or (pressed[5].toInt() and 0xFF))
        val released = PcVncClient.pointerEventBytes(100, 200, false)
        assertEquals(6, released.size)
        assertEquals(0, released[1].toInt())
        // 100,200 splits across the U16 x/y hi-lo bytes correctly:
        assertEquals(100, ((released[2].toInt() and 0xFF) shl 8) or (released[3].toInt() and 0xFF))
        assertEquals(200, ((released[4].toInt() and 0xFF) shl 8) or (released[5].toInt() and 0xFF))
        // Round 64: KeyEvent framing (type 4, down-flag, BE keysym) for the key bar.
        // keysym 0xFF0D -> BE bytes [0x00, 0x00, 0xFF, 0x0D] at indices 4..7.
        val kd = PcVncClient.keyEventBytes(PcVncKeysyms.RETURN, true)
        assertEquals(8, kd.size)
        assertEquals(4, kd[0].toInt())
        assertEquals(1, kd[1].toInt())
        assertEquals(0x00, kd[4].toInt() and 0xFF)
        assertEquals(0x00, kd[5].toInt() and 0xFF)
        assertEquals(0xFF, kd[6].toInt() and 0xFF)
        assertEquals(0x0D, kd[7].toInt() and 0xFF)
        val ku = PcVncClient.keyEventBytes(PcVncKeysyms.ESCAPE, false)
        assertEquals(0, ku[1].toInt())
        assertEquals(0x1B, ku[7].toInt() and 0xFF)
    }

    @Test
    fun `probe starts the in-app Xvnc display`() {
        // Round 44: the display lives INSIDE NexusGameHub — NXVNC=1 makes the probe run
        // the pack's Xvnc under box64 and surface the VNC-port verdict for our screen.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("NXVNC"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("/usr/bin/Xvnc"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("-SecurityTypes None"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("rfbport 5900"))
    }

    @Test
    fun `probe reports wow64 kernel32 ground truth compactly`() {
        // Round-46 device paste: rc=53 'could not load kernel32.dll c0000135' at exe
        // launch, and the OLD listing flagged EVERY file as KEY-DLL because *wow64*
        // matched the wine dir name wine-9.3-vanilla-wow64 (~1900 lines buried the
        // verdict). Compact basename matching + explicit kernel32 file checks now.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("[nxprobe] wow64|"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("syswow64"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("{F##*/}")) // basename match kills the flood
        assertFalse(PcRuntimePack.PROBE_SCRIPT.contains("final chain output (full)"))
    }

    @Test
    fun `scaffold dirs are ensured inside the rootfs so proot never builds glue`() {
        val exe = File.createTempFile("pkgexe", ".exe").apply { writeText("MZ") }
        val tmp = createTempDir()
        try {
            val rootfs = File(tmp, "rootfs")
            val components = PcRuntimePack.Components(
                "/pack/usr/bin/proot", "/pack/bin/box64", "/usr/bin/wine",
                rootfs.absolutePath, File(rootfs, "lib/ld-linux-aarch64.so.1").absolutePath, "proot",
            )
            PcRuntimePack.buildLaunchPlan(components, exe.absolutePath, "/prefix")
            // Every component of OUR binds' + proot -R's recommended binds' guest paths must
            // pre-exist; missing ones push proot into build_glue (mode-0 dirs or a BOUND GLUE
            // TEMP DIR — the "Function not implemented" family device-proven rounds 23-24).
            for (d in listOf(
                "wineprefix", "system", "dev", "proc", "sys", "tmp", "run", "var/run",
                "data/data/com.termux/files/usr",
            )) {
                assertTrue("missing scaffold dir: $d", File(rootfs, d).isDirectory)
            }
        } finally {
            exe.delete()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `bare display values fall back to the in-app vnc screen`() {
        // Round-48 device paste: the user stored the VNC port 5900 in the display
        // field -> DISPLAY=5900 (no ':') reached the guest, NXVNC was never set, the
        // probe took the external-XSDL branch (port 11900 refused) and wine died on
        // nodrv_CreateWindow rc=2 — the round-48 stubs were never exercised. A bare
        // value must normalize to the in-app screen; real X displays pass through.
        assertEquals("vnc", PcRuntimePack.normalizeDisplayPref("5900"))
        assertEquals("vnc", PcRuntimePack.normalizeDisplayPref(" 5900 "))
        assertEquals("vnc", PcRuntimePack.normalizeDisplayPref("vnc"))
        // Round 66: "vncdesktop" = in-app display + WINDOWS DESKTOP MODE — a real
        // pref value the normalizer must pass through untouched.
        assertEquals("vncdesktop", PcRuntimePack.normalizeDisplayPref("vncdesktop"))
        assertEquals("vncdesktop", PcRuntimePack.normalizeDisplayPref(" vncdesktop "))
        assertEquals(":0", PcRuntimePack.normalizeDisplayPref(":0"))
        assertEquals("127.0.0.1:0", PcRuntimePack.normalizeDisplayPref("127.0.0.1:0"))
        assertNull(PcRuntimePack.normalizeDisplayPref(null))
        assertEquals("", PcRuntimePack.normalizeDisplayPref(""))
    }

    @Test
    fun `probe self-heals a colon-less DISPLAY onto the in-app screen`() {
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("is not an X display"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("no colon - a bare number like 5900 is a VNC port"))
    }

    @Test
    fun `serializes wineboot before the target, preflights wow64 files, and appends post-chain diagnostics`() {
        // r56 device paste: the target died "init_wow64 could not load wow64.dll
        // c0000135" rc=53 while wineboot was mid-flight — wine 9.3 loads the LITERAL
        // file C:\windows\system32\wow64.dll (absolute-path loads have NO builtin
        // fallback, loader.c find_dll_file) and a fresh/re-imported prefix lacks it.
        // The probe must (a) mark its build, (b) run wineboot --init to completion
        // BEFORE the target, (c) copy the 64-bit wow64 set into the prefix's REAL
        // system32 (drive_c), (d) APPEND post-chain diagnostics (r56 overwrote the
        // wait-time section, losing the Xvnc log), and (e) scope job scans to PIDs
        // so a surviving Xvnc cannot hide a chain exit. Keeps the r56 90s socket
        // window + progress lines.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("probe-build: round 78"))
        // Round 73: Xvnc runs with full protocol logging — .xvnc.log carries the
        // server-side SetEncodings/PointerEvent truth for input diagnosis.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("-Log \"*:stderr:100\""))
        // Round 76: MOBILE STORAGE as wine drive D: (bind + dosdevices symlink)
        // and the Nexus Apps .bat launchers seeded onto the Windows desktop.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("/sdcard-mobile"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("dosdevices/d:"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("Nexus Apps"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("Notepad.bat"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("@start \"\" winecfg"))
        // Round 77: the probe SOURCES the winlator-parity feature script before the
        // wine chain and runs the armed startup .bat after the desktop chain.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("nx-features.sh"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains(". /nexusrom/nx-features.sh"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("NXF_STARTUP"))
    }

    @Test
    fun `feature script carries the super-emulator all-emulator feature pack`() {
        // Round 78 (research: docs/PC-EMULATOR-FEATURES.md) — the SUPER-EMULATOR
        // script fuses every researched emulator's host-side-feasible features.
        // [WINLATOR]
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("nx-superemulator"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("BOX64_PRESET"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("ENV_"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("My Games"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("NexusPC/dxvk"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("DllOverrides"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("VideoMemorySize"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("LogPixels"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("nx-startup.bat"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("PROFILE=gaming"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("DRIVE_"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("GAME_"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("force-gfx-direct"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("dlls"))
        // [MOBOX]
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("PULSE_LATENCY_MSEC"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("BACKUP"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("RESTORE"))
        // [LIMBO/QEMU]
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("MemTotal"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("xrandr"))
        // [BOCHS]
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("BOX64_LOG"))
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("WINEDEBUG"))
        // everything defaults off — no ini means stock behaviour
        assertTrue(PcRuntimePack.FEATURE_SCRIPT.contains("config="))
        // the launcher writes the script next to the probe
        assertTrue(PcRuntimePack.FEATURE_SCRIPT_NAME == "nx-features.sh")
        // Round 71: the app menu can launch programs INSIDE the running desktop
        // (Task Manager / Active Windows) via the .nxrun command file that the
        // stay-open loop polls every tick.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("/nexusrom/.nxrun"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("app menu requested"))
        // Round 66 WINDOWS DESKTOP MODE: NXDESKTOP=1 makes the chain run the desktop
        // shell (explorer /desktop) instead of the exe — a persistent desktop the
        // user drives from inside Windows. r68: the explorer window opens the roms
        // dir via the WINDOWS path Z:\nexusrom (the r67 Linux-style arg did not
        // visibly open a window on device — desktop painted solid black only).
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("WINDOWS DESKTOP MODE"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("explorer /desktop=default,1024x576 \"Z:\\\\nexusrom\""))
        // r60 device screenshot: Xvnc survived, the exe ran the full cap and the
        // app's VNC screen CONNECTED — but the probe cap expired, the probe exited
        // rc=0 and proot --kill-on-exit destroyed the working session mid-
        // connection. Display sessions must stay open; headless keeps the cap.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("the session STAYS OPEN for the in-app display"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("display session stays open"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("the exe itself exited — display session complete"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("-lt 90"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("Xvnc starting..."))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("wineboot --init >/nexusrom/.nxboot.out 2>&1 &"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("drive_c/windows/system32"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("no builtin fallback"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("} >> /nexusrom/nx-diag.txt 2>/dev/null"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("jobs -l"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("xkbcomp.bin"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("Failed to activate virtual core keyboard"))
        // r57 paste: the diag blocks used cat — a bionic external that cannot exec
        // under this proot — so both printed "(none)" while the log existed.
        assertFalse(PcRuntimePack.PROBE_SCRIPT.contains("cat /nexusrom"))
        // r58 paste: lost head AND tail — the verdict itself must persist to
        // nx-diag.txt and the post-chain block must carry the chain rc + shim state.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("FINAL VERDICT: rc="))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("chain result:"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("xkbcomp shim:"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("nx-diag.txt"))
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("post-chain"))
    }

    @Test
    fun `xvnc loads the gnutls stub instead of the device wrap`() {
        // Round-52 paste: the only surviving relocation warning was a versioned
        // gnutls symbol against the device's older wrapped libgnutls; forcing the
        // emulated stub (SecurityTypes None — gnutls is never exercised) clears it.
        assertTrue(PcRuntimePack.PROBE_SCRIPT.contains("BOX64_EMULATED_LIBS=libgnutls.so.30"))
    }

    private fun createTempDir(): File =
        File.createTempFile("nexuspack", "").apply {
            delete()
            mkdirs()
        }
}
