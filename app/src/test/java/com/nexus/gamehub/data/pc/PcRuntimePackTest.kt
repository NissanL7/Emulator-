package com.nexus.gamehub.data.pc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PcRuntimePackTest {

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

            // An explicit override forces the strategy even when a piece is missing.
            val forced = PcRuntimePack.validate(tmp.absolutePath, PcRuntimePack.PackMeta("proot", null, emptyMap()))
            assertEquals("proot", forced.strategy)

            // With the loader present, auto-detection resolves the proot strategy on its own.
            File(tmp, "rootfs/lib").mkdirs()
            File(tmp, "rootfs/lib/ld-linux-aarch64.so.1").writeText("ELF-loader")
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
            assertTrue(x86Ld.contains("aarch64-linux-gnu")) // fallback kept

            val armPlan = PcRuntimePack.buildLaunchPlan(
                PcRuntimePack.Components(null, "/box64", wineArm.absolutePath, rootfs.absolutePath, null, "direct"),
                exe.absolutePath, "/prefix",
            )
            val armLd = armPlan.environment["BOX64_LD_LIBRARY_PATH"] ?: ""
            assertTrue(armLd.startsWith(wineArm.parentFile.resolve("../lib/wine").canonicalPath))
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

    private fun createTempDir(): File =
        File.createTempFile("nexuspack", "").apply {
            delete()
            mkdirs()
        }
}
