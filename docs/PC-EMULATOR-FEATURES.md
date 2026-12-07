# PC Emulator Feature Research — Winlator & the field (Dec 2026)

Internet research round (user request: "search from Internet winlator full pc features
and search about different pc emulator and extract their features and make a script").
Sources: Winlator GitHub README (brunodev85/winlator, v11.2), the winebox64 fork README,
DeepWiki container-configuration docs (brunodev85/winlator), Mobox GitHub README +
DeepWiki (olegos2/mobox, archived 2025-06), F-Droid Limbo page, Emulation General Wiki
(Bochs), QEMU Wikipedia, Kotaku/AirDroid/mspoweruser comparisons. All data below was
pulled from those pages this round.

## 1. The field at a glance

| | Emulation model | Engine stack | Performance | State |
|---|---|---|---|---|
| **Winlator 11.2** | Wine compatibility layer + x86→ARM binary translation | Wine + Box86/Box64 + PRoot (Ubuntu Focal rootfs) | **Native-class** (dynarec; Limbo-class workloads run 30+ FPS) | Active, single dev (brunodev85), LGPL v2.1 |
| **Mobox** | Same model, Termux-hosted | wine-9.3-vanilla-wow64 (the same wine build our pack ships) + Box64/Box86 + Termux-X11 | Native-class for DX9 via VirGL; Turnip+DXVK best on Adreno 6xx/725-740 | Archived 2025-06, still the reference for Termux stacks |
| **Limbo x86** | Full-system VM (QEMU) | QEMU TCG emulating the whole PC (CPU, disks, NIC, sound) | Very poor (full instruction emulation; XP-class only) | Active (F-Droid 6.0.1), KVM only on x86 hosts |
| **Bochs** | Full-system IA-32 emulator | Precise software emulation of every instruction + devices, own BIOS/SeaBIOS | Unusable for games; dev/debug tool | Active (3.0) |
| **Vectras VM** | Full-system VM (QEMU) | QEMU on Android, UI for ISO boot | Win95/98/XP OK, Win10/11 slideshow | Community project |
| **ExaGear** | ARM translation (HMA) | Closed-source x86→ARM | Was fast | **Discontinued/dead** (licenses lapsed) |
| **GameNative / Steam Link / Moonlight / GameHub (GameSir)** | Not emulators — local install of ARM ports or PC **streaming** | — | Depends on network/host | Streaming path (our app already covers it under Remote) |

**NexusGameHub PC runtime belongs in the Winlator/Mobox column** — same architecture
(proot + box64 + wine; we ship wine-9.3-vanilla-wow64, exactly Mobox's recommended
build, + Xvnc + in-app VNC client instead of Termux-X11). That is the parity target the
user set in r60. Limbo/Bochs/Vectras are a different (full-VM) family — our device
benchmark, Limbo the game running at 36 FPS, is a *wine app*, not a Limbo-VM session.

## 2. Winlator's full feature set (extracted)

**Core engine**: Wine compatibility layer; Box86/Box64 dynarec with 4 presets
(Stability / Compatibility / Intermediate / Performance); PRoot rootless container
(Ubuntu Focal); WoW64 mode toggle for 32-bit-on-64-bit wine.

**Graphics**: multiple selectable GPU drivers — Turnip (Vulkan for Adreno; v11.2 ships
26.1.0 patched for Adreno 8-series), Zink (OpenGL-on-Vulkan), VirGL, and the closed
**Vortek** driver for non-Turnip GPUs, plus **Gladio** (v11.x experimental OpenGL
wrapper for Mali). DirectX translation as installable components: **DXVK** (D3D9/10/11
→ Vulkan, versions 0.96–2.6.1), **VKD3D** (D3D12), **D8VK** (D3D8), **D7VK**, **CNC-DDraw**
(legacy DirectDraw → OpenGL). Registry-driven graphics knobs: CSMT, GPU name
(VideoPciDeviceID), VideoMemorySize, OffscreenRenderingMode.

**Containers**: isolated per-environment wine prefixes with independent screen size
(default 800x600), graphics driver, DX wrapper (dxvk/wined3d), WoW64 mode, drive
mappings, installed software; container file manager inside the guest.

**Per-game shortcuts**: each shortcut carries its own settings — screen size, graphics
driver, Box64 preset, **Force Fullscreen**, extra exec args (Unity's
`-force-gfx-direct`), env vars.

**Advanced/env**: CPU affinity (core list), per-container environment variables
(MESA_EXTENSION_MAX_YEAR=2003 for legacy games, DXVK_HUD=fps, WINEDEBUG), DXVK-ASYNC /
GPLASYNC variants in Mobox for stutter reduction, a7xx flickering fix (TU_DEBUG).

**Apps layer**: Wine Mono installer (10.1.0) and Gecko in Start Menu → System Tools;
task manager (process list, force-close, bring-to-front); audio with adjustable latency
(ALSA/PulseAudio, ~90 ms for old titles).

**Input**: on-screen control editor with profiles, physical gamepad support
(DirectInput/XInput toggles), v11 adds controller vibration + multi-controller;
touchpad + keyboard overlays (the r76 reference we implemented).

**Display/UX**: resolution + DPI scaling per container, screen post-processing effects
(FXAA, CRT, color), v11 performance HUD, drive mapping of Android storage dirs to
D:/E: letters, desktop shortcuts, backup/restore (Mobox), debug logging (Mobox).

## 3. Feature-by-feature gap table vs NexusGameHub PC runtime (r76)

| Winlator/Mobox feature | Us (r76) | Where |
|---|---|---|
| Wine + Box64 + PRoot | ✅ same stack | pack + launch plan |
| Full Windows desktop + explorer shell | ✅ | r66/r68 `explorer /desktop` |
| In-app display | ✅ (Xvnc + own VNC client) | r44/r73 |
| Working mouse + keyboard | ✅ device-proven | r74/r75 |
| Touchpad/gamepad/game-keyboard overlays | ✅ | r76 GamepadOverlay |
| Android storage as drive letters | ✅ D: = /storage/emulated/0 | r76 bind + dosdevices |
| Desktop app launchers | ✅ Nexus Apps folder | r76 probe |
| App menu / task launching inside session | ✅ `.nxrun` side menu | r71 |
| Task Manager (guest) | ✅ via app menu | r71 |
| winecfg/regedit/control panel | ✅ via Nexus Apps | r76 |
| Box64 dynarec presets (perf/compat/stability) | ⚠️ fixed env in launch plan | → **r77 script (BOX64 preset)** |
| Per-container env vars (DXVK_HUD, MESA_EXTENSION_MAX_YEAR, WINEDEBUG) | ❌ not user-reachable | → **r77 script (features.ini env)** |
| DXVK/VKD3D/D8VK install | ❌ not in pack (pack is fixed; wine vanilla wined3d only) | → r77 script installs **user-supplied DXVK** from phone storage; native Turnip/Zink needs Vulkan in the guest = P2 pack work |
| Per-game shortcuts w/ own settings | ⚠️ desktop .bat layer only | → r77 script adds My Games folder; per-game ini = P2 |
| CPU affinity | ❌ | P2 (needs app-side taskset) |
| Registry graphics knobs (CSMT, VideoMemorySize, DPI) | ❌ | → **r77 script (optional ini keys)** |
| Startup script hook | ❌ | → **r77 script (nx-startup.bat)** |
| User env/file tweaks without reinstall | ❌ | → **r77 script (features.ini on phone storage)** |
| Wine Mono/Gecko installers | ❌ not in pack | P2 (pack components) |
| Screen effects (FXAA/CRT) | ❌ (our display is raw VNC) | P3 |
| Performance HUD in-guest | ❌ (we have host-side FPS) | P3 (DXVK_HUD via ini covers DXVK case) |
| Audio latency setting | ⚠️ wineaudio default | P3 |
| Multiple wine versions | ❌ single pinned wine | P2/P3 |
| Backup/restore container | ⚠️ prefix is pack-managed | P3 |

## 4. What "make a script" delivers (r77)

`scripts/pc/nx-winlator-parity.sh` — the canonical **Winlator-parity feature pack
script**, embedded in the app (`PcRuntimePack.FEATURE_SCRIPT` → written next to the
probe as `nx-features.sh`, sourced by the probe right before the wine chain starts).
It reads `/nexusrom/nx-features.ini` or `D:/NexusPC/features.ini` (phone-storage
editable, no reinstall) and applies, in Winlator order:

1. **Box64 preset** (`BOX64_PRESET=performance|compatibility|stability` → the same
   dynarec env sets Winlator uses).
2. **Container env** (`ENV_*` keys → DXVK_HUD, MESA_EXTENSION_MAX_YEAR, WINEDEBUG, …).
3. **Registry graphics knobs** (`CSMT`, `VIDEO_MEM`, `DPI` → wine reg add through the
   session's own wine, only when set).
4. **My Games desktop folder** — a .bat launcher per exe found in `Z:\nexusrom\Imported`,
   the Winlator shortcut layer.
5. **User-supplied DXVK install** — drop `d3d9.dll/dxgi.dll/d3d11.dll` into
   `D:/NexusPC/dxvk/` and the script copies them into the prefix's system32 and sets
   native DLL overrides (the only DXVK path available while the pack stays fixed).
6. **Startup hook** — `D:/NexusPC/nx-startup.bat` (or roms-dir copy) runs in the
   session after the desktop comes up.

Everything defaults OFF — with no ini the script is a no-op apart from the My Games
folder, so the proven r76 boot path cannot regress.

## 5. THE SUPER-EMULATOR (r78) — "all the features of all emulators" in one script

`scripts/pc/nx-superemulator.sh` (embedded as `PcRuntimePack.FEATURE_SCRIPT` →
written next to the probe as `nx-features.sh`, sourced by the probe before the
wine chain). Every key defaults OFF; `D:/NexusPC/features.ini` (drive D:) or
`roms/pc/nx-features.ini` turns features on. Feature → key → origin:

| Feature (from research) | ini key / action | Origin emulator |
|---|---|---|
| One-key container bundles | `PROFILE=balance\|gaming\|compatibility\|legacy` | Winlator presets |
| Box64 dynarec presets | `BOX64_PRESET=performance\|compatibility\|stability` | Winlator Advanced / Mobox dynarec menu |
| Container env vars | `ENV_<NAME>=<value>` (DXVK_HUD, MESA_EXTENSION_MAX_YEAR, TU_DEBUG=a7xx fix, LANG…) | Winlator env rows / Mobox TU_DEBUG |
| Audio latency fix | `AUDIO_LATENCY=90` → PULSE_LATENCY_MSEC | Mobox (~90 ms for old titles) |
| DX9-11 → Vulkan (user-supplied) | drop dlls in `D:/NexusPC/dxvk/` (+`x86/`) → installed + native overrides | Winlator DXVK component |
| ANY user DLL component | `D:/NexusPC/dlls/*.dll` → system32 + override (cnc-ddraw, dxvk-async, xinput1_3…) | Winlator installable_components / CNC-DDraw |
| Registry graphics knobs | `CSMT`, `VIDEO_MEM`, `GPU_ID`, `GPU_VENDOR`, `ORM`, `DPI` | Winlator registry editor |
| Extra drive mappings | `DRIVE_E=/sdcard-mobile/ISO` (any letter) | Winlator drive maps |
| Multi-OS installer pass-through | ISO folder as a drive letter | Vectras VM |
| Machine config report | RAM + cores echoed at start (proot shares host) | Limbo/QEMU VM dialog |
| Virtual display geometry | `SCREEN=1280x720` → xrandr on the Xvnc display | Limbo resolution setting |
| CPU affinity | `CPU_AFFINITY=0-3` → taskset on the session (children inherit) | Winlator setCPUList |
| Per-shortcut exec args | `GAME_<name>_ARGS=-force-gfx-direct` baked into My Games .bat | Winlator shortcut args (Unity fix) |
| My Games folder | auto `.bat` per Imported exe | Winlator shortcuts |
| Prefix backup | `BACKUP=1` → tar.gz into `D:/NexusPC/backups/` | Mobox backup & restore / Bochs snapshot |
| Prefix restore | `RESTORE=<basename>` | Mobox |
| Precision debug | `DEBUG=1` → BOX64_LOG=1 + WINEDEBUG=+seh,+loaddll | Bochs accuracy / Mobox debug |
| Startup script | `D:/NexusPC/nx-startup.bat` runs after desktop up | Winlator/general autorun |
| App layers (always on) | Nexus Apps folder, My Games, `.nxrun` side menu, 🖐🎮⌨ profiles, drive D: | Nexus r66–r76 |

Not scriptable on the current fixed pack (P2): DXVK/Turnip/VirGL **as shipped
pack components** (needs Vulkan in the guest), Wine Mono/Gecko installers,
multiple wine versions, per-container isolated prefixes, screen post-FX.

## 6. Prioritized roadmap extracted from the research (P2+)

1. **P2 pack work**: ship DXVK (+ VKD3D later) as pack components like Winlator's
   `installable_components/*.tzst`; then Turnip/Zink evaluation (needs Vulkan into the
   guest — the big one for DX9-11 games).
2. **P2 app work**: per-game shortcut settings (screen size / preset / env per exe),
   CPU affinity, wine Mono/Gecko installers, wine version pinning.
3. **P3**: guest HUD, screen effects, audio latency UI, container backup/restore.
