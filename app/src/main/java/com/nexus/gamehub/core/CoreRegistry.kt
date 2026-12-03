package com.nexus.gamehub.core

/**
 * Honest catalog of emulated systems. A system is only ever advertised at the level that is
 * actually true for THIS project — never above it (dev rule 3).
 */
enum class CoreStatus { WORKING, EXPERIMENTAL, PLANNED, UNSUPPORTED }

data class EmulatedSystem(
    val id: String,
    val displayName: String,
    val manufacturer: String,
    val status: CoreStatus,
    val coreName: String,
    val license: String,
    val requiresUserFiles: Boolean,
    val notes: String,
)

object CoreRegistry {

    val systems: List<EmulatedSystem> = listOf(
        EmulatedSystem(
            id = "chip8",
            displayName = "CHIP-8 / SCHIP",
            manufacturer = "Public-domain VM (1977)",
            status = CoreStatus.WORKING,
            coreName = "Nexus Chip8Core (built-in, original Kotlin)",
            license = "MIT (this project)",
            requiresUserFiles = false,
            notes = "Complete interpreter: all opcodes, 64x32 framebuffer, 60 Hz timers, sound, " +
                "save states, rewind, fast-forward. No BIOS or firmware required. Freely " +
                "redistributable public-domain programs exist for testing.",
        ),
        EmulatedSystem(
            id = "pc",
            displayName = "Windows PC",
            manufacturer = "Microsoft",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "Wine / Box64 (Phase 4 — user-supplied runtime, never bundled)",
            license = "—",
            requiresUserFiles = true,
            notes = "Windows programs (.exe) can be imported and are stored for the PC " +
                "Compatibility module's assessment and profiles. Nexus cannot execute Windows " +
                "software directly yet — see the PC Compatibility screen.",
        ),
        EmulatedSystem(
            id = "gameboy",
            displayName = "Game Boy / Game Boy Color",
            manufacturer = "Nintendo",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "gambatte-libretro (user-supplied addon)",
            license = "GPLv2 (upstream)",
            requiresUserFiles = true,
            notes = "No core is bundled. Runs through the libretro bridge only when the native " +
                "shim is compiled (-PnexusNative=true) and a user-supplied core .so is loaded. " +
                "Unverified on real hardware.",
        ),
        EmulatedSystem(
            id = "nes",
            displayName = "NES / Famicom",
            manufacturer = "Nintendo",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "nestopia_ue-libretro (user-supplied addon)",
            license = "GPLv2 (upstream)",
            requiresUserFiles = true,
            notes = "Same addon mechanism as Game Boy. Not verified on hardware.",
        ),
        EmulatedSystem(
            id = "snes",
            displayName = "Super Nintendo",
            manufacturer = "Nintendo",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "snes9x-libretro (user-supplied addon)",
            license = "Snes9x license (non-commercial terms)",
            requiresUserFiles = true,
            notes = "Demands a mid/high-tier device. Addon mechanism only.",
        ),
        EmulatedSystem(
            id = "genesis",
            displayName = "Mega Drive / Genesis",
            manufacturer = "Sega",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "genesis_plus_gx (user-supplied addon)",
            license = "Custom open-source (non-commercial terms)",
            requiresUserFiles = true,
            notes = "Addon mechanism only.",
        ),
        EmulatedSystem(
            id = "gba",
            displayName = "Game Boy Advance",
            manufacturer = "Nintendo",
            status = CoreStatus.EXPERIMENTAL,
            coreName = "mgba-libretro (user-supplied addon)",
            license = "MPL-2.0 (upstream)",
            requiresUserFiles = true,
            notes = "Addon mechanism only; mid/high-tier device recommended.",
        ),
        EmulatedSystem(
            id = "psx",
            displayName = "PlayStation 1",
            manufacturer = "Sony",
            status = CoreStatus.PLANNED,
            coreName = "SwanStation / Beetle PSX (addon)",
            license = "GPLv3 (upstream)",
            requiresUserFiles = true,
            notes = "Requires user-supplied BIOS and a high-end SoC. Not implemented, not verified.",
        ),
        EmulatedSystem(
            id = "nds",
            displayName = "Nintendo DS",
            manufacturer = "Nintendo",
            status = CoreStatus.PLANNED,
            coreName = "melonDS (addon)",
            license = "GPLv3 (upstream)",
            requiresUserFiles = true,
            notes = "Heavy dual-screen system. Planned after the addon pipeline is proven.",
        ),
        EmulatedSystem(
            id = "psp",
            displayName = "PlayStation Portable",
            manufacturer = "Sony",
            status = CoreStatus.PLANNED,
            coreName = "PPSSPP (addon)",
            license = "GPLv2 (upstream)",
            requiresUserFiles = true,
            notes = "Planned integration with user-supplied core.",
        ),
        EmulatedSystem(
            id = "ps2",
            displayName = "PlayStation 2",
            manufacturer = "Sony",
            status = CoreStatus.UNSUPPORTED,
            coreName = "—",
            license = "—",
            requiresUserFiles = true,
            notes = "No viable redistributable Android core verified by this project. " +
                "Deliberately not advertised as supported.",
        ),
        EmulatedSystem(
            id = "gc_wii",
            displayName = "GameCube / Wii",
            manufacturer = "Nintendo",
            status = CoreStatus.UNSUPPORTED,
            coreName = "—",
            license = "—",
            requiresUserFiles = true,
            notes = "Dolphin-class emulation is beyond the verified scope of this project.",
        ),
        EmulatedSystem(
            id = "n3ds",
            displayName = "Nintendo 3DS",
            manufacturer = "Nintendo",
            status = CoreStatus.UNSUPPORTED,
            coreName = "—",
            license = "—",
            requiresUserFiles = true,
            notes = "No integrated core; unverified compatibility.",
        ),
        EmulatedSystem(
            id = "vita",
            displayName = "PlayStation Vita",
            manufacturer = "Sony",
            status = CoreStatus.UNSUPPORTED,
            coreName = "—",
            license = "—",
            requiresUserFiles = true,
            notes = "No integrated core; unverified compatibility.",
        ),
        EmulatedSystem(
            id = "n64",
            displayName = "Nintendo 64",
            manufacturer = "Nintendo",
            status = CoreStatus.UNSUPPORTED,
            coreName = "—",
            license = "—",
            requiresUserFiles = true,
            notes = "No integrated core; unverified compatibility.",
        ),
    )

    val byId: Map<String, EmulatedSystem> = systems.associateBy { it.id }
    val chip8: EmulatedSystem = byId.getValue("chip8")

    fun statusOf(platformId: String): CoreStatus = byId[platformId]?.status ?: CoreStatus.UNSUPPORTED

    fun displayNameOf(platformId: String): String =
        byId[platformId]?.displayName ?: "Unknown platform"

    fun statusLabel(status: CoreStatus): String = when (status) {
        CoreStatus.WORKING -> "WORKING"
        CoreStatus.EXPERIMENTAL -> "EXPERIMENTAL"
        CoreStatus.PLANNED -> "PLANNED"
        CoreStatus.UNSUPPORTED -> "UNSUPPORTED"
    }
}
