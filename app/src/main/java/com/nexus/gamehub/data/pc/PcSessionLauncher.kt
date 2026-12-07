package com.nexus.gamehub.data.pc

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Launches a Windows executable through the installed runtime pack (Box64/Wine[/proot]) and
 * streams the real process output into a console. Runs without root: every binary involved is
 * either inside the app-private pack or extracted by Android itself.
 *
 * Honesty contract: this pipeline is real (argv/env/process handling are fully implemented and
 * unit-tested), but end-to-end success depends on the user's pack quality and is UNVERIFIED on
 * physical hardware until Phase 7 testing — the UI states exactly that.
 */
class PcSessionLauncher(private val context: Context) {

    data class Session(
        val process: Process,
        val plan: PcRuntimePack.LaunchPlan,
    )

    data class StartResult(
        val session: Session?,
        val error: String?,
    )

    private val installer = PcRuntimeInstaller(context)

    /**
     * proot 0.15 (green-green-avk build) resolves its UNBUNDLED LOADER at
     * `<proot dir>/../libexec/proot/loader` (from /proc/self/exe). Packs imported before
     * the loader shipped lack it — and proot's loader-based exec (which maps guest ELF
     * interpreters) silently cannot work without it. The APK carries the loader files in
     * its assets, so this materializes them into ANY imported pack at launch.
     */
    private fun ensureProotLoader() {
        runCatching {
            val proot = File(installer.packDir, "bin/proot")
            if (!proot.isFile) return
            val loaderDir = File(installer.packDir, "libexec/proot")
            val loader = File(loaderDir, "loader")
            if (loader.isFile && loader.length() > 0 && isElf(loader)) return
            if (!loaderDir.isDirectory && !loaderDir.mkdirs()) return
            for (name in listOf("loader", "loader32")) {
                // loader32 is optional: aarch64-only termux/proot builds ship no m32 loader
                runCatching {
                    context.assets.open("proot/$name").use { inp ->
                        File(loaderDir, name).outputStream().use { inp.copyTo(it) }
                    }
                    File(loaderDir, name).setExecutable(true, false)
                }
            }
        }
    }

    private fun isElf(f: File): Boolean = runCatching {
        val b = ByteArray(4)
        val n = f.inputStream().use { it.read(b) }
        n == 4 && b[0] == 0x7F.toByte() && b[1] == 'E'.code.toByte() &&
            b[2] == 'L'.code.toByte() && b[3] == 'F'.code.toByte()
    }.getOrDefault(false)

    fun planFor(exePath: String): PcRuntimePack.LaunchPlan {
        ensureProotLoader()
        val components = installer.installed()
        // DIAGNOSTIC round (screenshot 205859 — "cannot use directory /wineprefix: Function
        // not implemented"): materialize the chdir-bisect probe script into the bound exe dir
        // and run it as the proot init command. It battery-tests chdir with native bionic
        // toybox (no box64/glibc/wine) under the EXACT session config, then execs wine.
        val exeFile = File(exePath)
        val exeDir = exeFile.parentFile
        var probeGuest: String? = null
        if (exeDir != null && exeDir.isDirectory && components.rootfsPath != null) {
            runCatching {
                val f = File(exeDir, PcRuntimePack.PROBE_SCRIPT_NAME)
                f.writeText(PcRuntimePack.PROBE_SCRIPT)
                f.setExecutable(true, false)
                probeGuest = "/nexusrom/${PcRuntimePack.PROBE_SCRIPT_NAME}"
                // Round 77: the Winlator-parity feature pack script travels with the
                // probe — the probe SOURCES it inside the session before the wine
                // chain starts (same shell, same positional args, exports reach box64).
                val fs = File(exeDir, PcRuntimePack.FEATURE_SCRIPT_NAME)
                fs.writeText(PcRuntimePack.FEATURE_SCRIPT)
                fs.setExecutable(true, false)
            }
        }
        return PcRuntimePack.buildLaunchPlan(
            components = components,
            exePath = exePath,
            winePrefixDir = installer.prootTmpDir.absolutePath,
            probeScript = probeGuest,
            // Display layer (round 42): the round-41 device paste PROVED the wow64 exe
            // launch (limboinstaller.exe loaded native + kernel32/user32/shell32, then
            // exited rc=2 on nodrv_CreateWindow) — the only missing piece is DISPLAY.
            // When configured (e.g. the XServer XSDL app at 127.0.0.1:0 = X over TCP
            // port 6000), the guest wine inherits DISPLAY and opens windows there.
            // "vnc" = the IN-APP display (round 44): the probe starts an Xvnc virtual
            // X server inside the session and our own VNC screen renders it — no
            // external app. NXVNC=1 is the probe's switch; DISPLAY :0 is the unix socket.
            extraEnv = when (displayAddress(context)) {
                null -> emptyMap()
                "vnc" -> mapOf("DISPLAY" to ":0", "NXVNC" to "1")
                // Round 66: Windows DESKTOP mode — same in-app Xvnc display, plus the
                // probe's NXDESKTOP switch: the chain runs the desktop shell
                // (explorer /desktop) instead of the exe directly, so the desktop
                // persists and exes are started from inside Windows.
                "vncdesktop" -> mapOf("DISPLAY" to ":0", "NXVNC" to "1", "NXDESKTOP" to "1")
                else -> mapOf("DISPLAY" to displayAddress(context)!!)
            },
        )
    }

    /**
     * HOST-SIDE pre-probe (outside proot entirely): the guest /wineprefix is backed by
     * <rootfs>/wineprefix on the host fs. If plain toybox `cd` into it fails on the host,
     * the failure is filesystem-level; if it succeeds but the in-proot probe fails, it is
     * proot/kernel-level. Runs before the session process and emits console lines.
     */
    private fun hostPreProbe(onOutput: (String) -> Unit) {
        val components = installer.installed()
        val rootfs = components.rootfsPath ?: return
        val prefixHost = File(rootfs, "wineprefix")
        val created = runCatching { prefixHost.mkdirs(); prefixHost.isDirectory }.getOrDefault(false)
        onOutput("[nxprobe] HOST pre-probe: ${prefixHost.canonicalPath} exists=${prefixHost.isDirectory} " +
            "canRead=${prefixHost.canRead()} canWrite=${prefixHost.canWrite()} (mkdir=$created)")
        val out = runCatching {
            ProcessBuilder("/system/bin/sh", "-c",
                "cd '${prefixHost.canonicalPath}' && echo HOST-CD-OK || echo HOST-CD-FAIL")
                .redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
        }.getOrDefault("HOST-CD-SKIPPED(sh unavailable)")
        onOutput("[nxprobe] HOST pre-probe cd: $out")
    }

    suspend fun start(exePath: String, onOutput: (String) -> Unit): StartResult = withContext(Dispatchers.IO) {
        // ROUND-67 SINGLE-SESSION GUARD (device screenshot): a leftover session from
        // a previous run keeps its Xvnc alive ("_XSERVTransMakeAllCOTSServerListeners:
        // server already running" -> new Xvnc dies "Cannot establish any listening
        // sockets"; the pre-launch cleanup had unlinked the socket file the OLD
        // server was serving, so wine connected to nothing -> nodrv_CreateWindow
        // rc=2). Stop the previous session and wait for its teardown BEFORE cleaning
        // and spawning, so only one session (one Xvnc on :0) can ever own the display.
        activeSession?.let { prev ->
            onOutput("[nxprobe] session| previous session still alive — stopping it first (single-session guard)")
            runCatching { prev.process.destroy() }
            runCatching { prev.process.waitFor() }
            activeSession = null
        }
        cleanStaleXvncFiles(onOutput)
        val plan = planFor(exePath)
        if (plan.command.isEmpty()) {
            return@withContext StartResult(null, plan.warnings.joinToString("\n").ifEmpty {
                "No launchable runtime pack is installed."
            })
        }
        val missing = installer.installed().missingRequirements()
        if (missing.isNotEmpty() && installer.installed().strategy == "none") {
            return@withContext StartResult(null, "Runtime pack incomplete — missing: ${missing.joinToString("; ")}")
        }
        // proot needs host dirs up-front: its scratch (PROOT_TMP_DIR) and the prefix
        // bind source. Guest-side paths are created by wine inside the rootfs bind.
        installer.prootTmpDir.mkdirs()
        plan.environment["PROOT_TMP_DIR"]?.let { java.io.File(it).mkdirs() }

        // Self-heal exec bits: java.util.zip drops unix permissions when a pack ZIP is
        // extracted, and imports made before the import-time repair predate that fix.
        // Every launch repairs the executable bit of every file the OS must exec —
        // cheap, idempotent, and covers legacy imports without a re-import.
        plan.command.forEach { arg ->
            val f = java.io.File(arg)
            if (f.isFile) runCatching { f.setExecutable(true, false) }
        }
        try {
            // Honest pre-exec diagnostics: what THIS device's pack actually contains.
            plan.warnings.forEach { onOutput(it) }
            // Full plan echo: the exact argv + env the session runs with — screenshots
            // become fully interpretable (which binds, which init, which env won).
            if (plan.command.isNotEmpty()) {
                onOutput("[plan] argv: " + plan.command.joinToString(" "))
                onOutput("[plan] env: " + plan.environment.entries.joinToString(" ") { "${it.key}=${it.value}" })
            }
            hostPreProbe(onOutput)
            val process = ProcessBuilder(plan.command).apply {
                redirectErrorStream(true)
                val env = environment()
                env.putAll(plan.environment)
                env.putIfAbsent("PATH", "/system/bin:/system/xbin")
            }.start()

            // Console pump: real stdout/stderr. ROUND-40 ROOT CAUSE (pasted console:
            // session died "code 2" at ~28s mid-flood): the old pump BROKE out of the
            // loop at MAX_CONSOLE_LINES — useLines then CLOSED the pipe, the probe's
            // next echo died on SIGPIPE and the whole session (wine's first-boot
            // install in progress!) was killed. The pump now DRAINS FOREVER (until
            // process EOF) and only stops FORWARDING to the UI past the cap.
            Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        var count = 0
                        for (line in lines) {
                            if (count < MAX_CONSOLE_LINES) onOutput(line)
                            count++
                        }
                    }
                } catch (_: Exception) {
                    // process killed or stream closed — expected on stop
                }
            }.apply { isDaemon = true }.start()

            StartResult(Session(process, plan), null).also { activeSession = it.session }
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            val first = plan.command.firstOrNull()?.let { java.io.File(it) }
            val hint = when {
                (msg.contains("error=13") || msg.contains("Permission denied")) ->
                    "Exec was blocked by the OS (W^X policy). This build targets SDK 28 to allow it — " +
                        "if you see this, the installed app predates that change: update the APK."
                (msg.contains("error=2") || msg.contains("No such file")) && first?.isFile == true ->
                    "The binary exists but the OS cannot load its interpreter — a glibc-linked runtime " +
                        "must be started through proot. Update the app and re-import the latest full pack."
                msg.contains("Function not implemented") ->
                    "The device kernel or its seccomp policy rejected a runtime syscall. " +
                        "Send a screenshot of the console output (pack-check lines included) for diagnosis."
                msg.contains("CANNOT LINK EXECUTABLE") || msg.contains("bad ELF magic") ->
                    "A runtime binary was linked against a non-ELF file (typically a guest glibc " +
                        "linker script leaking into the Android linker path). Update the APK — this " +
                        "build fixes the library search path."
                else ->
                    "Verify the pack binaries are Android (bionic) arm64 builds."
            }
            StartResult(null, "Failed to start the runtime: $msg. $hint")
        }
    }

    fun stop(session: Session) {
        runCatching { session.process.destroy() }
        if (activeSession === session) activeSession = null
        cleanStaleXvncFiles(null)
    }

    /** Round 67: the session this launcher currently owns (single-session policy). */
    @Volatile
    var activeSession: Session? = null
        private set

    /**
     * Host-side removal of Xvnc's stale lock/socket files (files/pcruntime/winetmp —
     * bound to guest /tmp). Same paths as the launch-plan cleanup; called before every
     * spawn AND after stop so a dead session never blocks the next one from binding :0.
     */
    private fun cleanStaleXvncFiles(onOutput: ((String) -> Unit)?) {
        runCatching {
            // same host dir the launch plan binds to guest /tmp:
            // prootTmpDir = files/pcruntime/proottmp -> winetmp = files/pcruntime/winetmp
            val winetmp = File(installer.prootTmpDir.parentFile, "winetmp")
            File(winetmp, ".X11-unix").apply { mkdirs() }.listFiles()?.forEach { f ->
                if (f.name.startsWith("X")) {
                    f.delete()
                    onOutput?.invoke("[nxprobe] session| removed stale display socket ${f.name}")
                }
            }
            winetmp.listFiles()?.forEach { f ->
                val n = f.name
                if (n.endsWith("-lock") && (n.startsWith(".X") || n.startsWith(".tX"))) {
                    f.delete()
                    onOutput?.invoke("[nxprobe] session| removed stale lock $n")
                }
            }
        }
    }

    fun waitFor(session: Session): Int = runCatching { session.process.waitFor() }.getOrDefault(-1)

    companion object {
        const val MAX_CONSOLE_LINES = 800

        /** Display-mode prefs: null/blank = headless; "vnc" = the IN-APP display
         *  (built-in Xvnc + built-in VNC screen, round 44); any other value is an
         *  external X11 address passed to the guest verbatim (XServer XSDL app =
         *  127.0.0.1:0, X over TCP 6000) — kept as an optional fallback only. */
        private const val DISPLAY_PREFS = "pc_display"

        fun displayAddress(context: Context): String? =
            PcRuntimePack.normalizeDisplayPref(
                context.getSharedPreferences(DISPLAY_PREFS, Context.MODE_PRIVATE)
                    .getString("address", null)
            )

        /**
         * Round 56 (device paste): the console is scroll-truncated and pastes keep
         * losing the probe's display section, so the UI must know Xvnc's state by
         * itself. The guest /tmp is a bind of files/pcruntime/winetmp — proot shares
         * the app's network namespace AND filesystem view — so the Xvnc socket
         * /tmp/.X11-unix/X0 appears HOST-side at exactly this path. Polling it gives
         * the console live "Xvnc starting…/ready" truth independent of any paste.
         */
        fun xvncSocketFile(context: Context): File =
            File(File(File(context.filesDir, "pcruntime"), "winetmp"), ".X11-unix/X0")

        fun setDisplayAddress(context: Context, value: String?) {
            context.getSharedPreferences(DISPLAY_PREFS, Context.MODE_PRIVATE)
                .edit().putString("address", value?.trim()?.takeIf { it.isNotEmpty() }).apply()
        }
    }
}
