package com.nexus.gamehub.data.pc

/**
 * Round 79 — app-side editor for the SUPER-EMULATOR feature ini (r78 script
 * `scripts/pc/nx-superemulator.sh`, embedded as [PcRuntimePack.FEATURE_SCRIPT]).
 *
 * The script reads KEY=VAL from D:/NexusPC/features.ini (phone storage = drive
 * D: in Windows) or /nexusrom/nx-features.ini (app roms/pc). The hub writes both
 * when All-Files-Access is granted, roms-only otherwise. Pure Kotlin so the
 * unit tests cover the exact bytes the guest script will parse.
 */
object NxFeaturesIni {
    val PROFILES = listOf("default", "gaming", "compatibility", "legacy")
    val BOX64_PRESETS = listOf("default", "performance", "compatibility", "stability")

    data class Settings(
        val profile: String = "",        // "" = not set (script default)
        val box64Preset: String = "",    // "" = not set
        val audioLatency: String = "",   // ms, e.g. "90"
        val debug: Boolean = false,      // DEBUG=1 (BOX64_LOG + WINEDEBUG)
        val dxvkHud: Boolean = false,    // ENV_DXVK_HUD=fps
        val legacyExtensions: Boolean = false, // ENV_MESA_EXTENSION_MAX_YEAR=2003
    ) {
        val isEmpty: Boolean
            get() = this == Settings()
    }

    /** Renders the ini exactly as the guest script parses it (KEY=VAL lines). */
    fun build(s: Settings): String {
        val out = StringBuilder()
        out.append("# NexusGameHub SUPER-EMULATOR features (round 79)\n")
        out.append("# Consumed by nx-features.sh before the wine chain starts.\n")
        if (s.profile.isNotEmpty()) out.append("PROFILE=").append(s.profile).append('\n')
        if (s.box64Preset.isNotEmpty()) out.append("BOX64_PRESET=").append(s.box64Preset).append('\n')
        if (s.audioLatency.isNotBlank()) out.append("AUDIO_LATENCY=").append(s.audioLatency.trim()).append('\n')
        if (s.debug) out.append("DEBUG=1\n")
        if (s.dxvkHud) out.append("ENV_DXVK_HUD=fps\n")
        if (s.legacyExtensions) out.append("ENV_MESA_EXTENSION_MAX_YEAR=2003\n")
        return out.toString()
    }

    /** Parses an ini back (last occurrence wins, unknown keys ignored). */
    fun parse(text: String): Settings {
        var s = Settings()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("[")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim()
            val v = line.substring(eq + 1).trim()
            s = when (k) {
                "PROFILE" -> s.copy(profile = v)
                "BOX64_PRESET" -> s.copy(box64Preset = v)
                "AUDIO_LATENCY" -> s.copy(audioLatency = v)
                "DEBUG" -> s.copy(debug = v == "1" || v.equals("true", true))
                "ENV_DXVK_HUD" -> s.copy(dxvkHud = v.isNotEmpty())
                "ENV_MESA_EXTENSION_MAX_YEAR" -> s.copy(legacyExtensions = v.isNotEmpty())
                else -> s
            }
        }
        return s
    }
}
