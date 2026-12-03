package com.nexus.gamehub.data.pc

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ProcessBuilder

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

    fun planFor(exePath: String): PcRuntimePack.LaunchPlan {
        val components = installer.installed()
        return PcRuntimePack.buildLaunchPlan(
            components = components,
            exePath = exePath,
            winePrefixDir = installer.prefixDir.absolutePath,
        )
    }

    suspend fun start(exePath: String, onOutput: (String) -> Unit): StartResult = withContext(Dispatchers.IO) {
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
        try {
            val process = ProcessBuilder(plan.command).apply {
                redirectErrorStream(true)
                val env = environment()
                env.putAll(plan.environment)
                env.putIfAbsent("PATH", "/system/bin:/system/xbin")
            }.start()

            // Console pump: real stdout/stderr, capped ring for the UI.
            Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        var count = 0
                        for (line in lines) {
                            if (count >= MAX_CONSOLE_LINES) break
                            onOutput(line)
                            count++
                        }
                    }
                } catch (_: Exception) {
                    // process killed or stream closed — expected on stop
                }
            }.apply { isDaemon = true }.start()

            StartResult(Session(process, plan), null)
        } catch (e: Exception) {
            StartResult(null, "Failed to start the runtime: ${e.message ?: e.javaClass.simpleName}. " +
                "Verify the pack binaries are Android (bionic) arm64 builds.")
        }
    }

    fun stop(session: Session) {
        runCatching { session.process.destroy() }
    }

    fun waitFor(session: Session): Int = runCatching { session.process.waitFor() }.getOrDefault(-1)

    companion object {
        const val MAX_CONSOLE_LINES = 800
    }
}
