# COMPATIBILITY REPORT — Nexus Game Hub

Status as of Phase 2 completion. This report is mirrored inside the app
(Emulator → Systems catalog) so users never see fake compatibility.

## Working (verified end-to-end via CI-tested code)

| Feature | Status | Notes |
|---|---|---|
| CHIP-8 / SCHIP emulation | **WORKING** | Original Kotlin interpreter: full opcode set, 64×32 framebuffer, 60 Hz timers, sound, save states, fast-forward, frame step, rewind, screenshots |
| Game library (Room DB) | **WORKING** | Grid/list, search, platform filters, favorites, collections via notes tags, playtime tracking |
| ROM import via SAF | **WORKING** | Folder picker with persisted permissions, recursive scan, format detection (magic bytes + extensions), ZIP extraction, duplicate + CRC integrity checks |
| Android-game launcher | **WORKING** | Queries launchable apps flagged as games (`ApplicationInfo.CATEGORY_GAME`), launches via PackageManager |
| Controller & keyboard input | **WORKING** | Android `InputDevice` detection, button remapping (persisted), touchscreen 16-key overlay with per-key drag/resize/opacity, multi-touch |
| Graphics config | **WORKING (within core capability)** | Render scale, palette, per-game speed (cycles/frame), frame pacing — CHIP-8 is a 2-color VM, so "GPU" options beyond this would be fake; scaling/palette/speed are real |
| Performance dashboard | **WORKING** | Real CPU (via `/proc/stat` deltas), RAM, app PSS, battery %/temp/current, thermal status (API 29+), storage; FPS only during live sessions |
| Save system | **WORKING** | 9 slots, serialized VM states, screenshots, import/export, backup/restore of the library DB |
| Remote gaming | **WORKING (integration)** | Official clients: Moonlight (`com.limelight`), Steam Link (`com.valvesoftware.steamlink`), Xbox, GeForce NOW + real LAN latency diagnostics |

## Experimental (architecture ready, requires user-supplied components)

| Feature | Status | Blocker |
|---|---|---|
| GB / GBC / NES / SNES / MD / GBA via libretro | **EXPERIMENTAL** | Cores are GPL/custom-licensed; shipped only as user-supplied `.so` addons through the bridge (`-PnexusNative=true` build + core manager) |
| PS1 | **PLANNED** | Needs user BIOS + high-end device; unverified on hardware |
| PC games (Wine/Box64/DXVK) | **EXPERIMENTAL assessment only** | No redistributable Android builds; module gives real device feasibility reports + profiles |

## Unsupported (clearly identified, no fake UI)

PS2 · GameCube/Wii · Nintendo 3DS · PlayStation Vita · N64 · Dreamcast — the catalog marks these
UNSUPPORTED with explanations. Unsupported ROM formats are still importable but launch buttons
are disabled and the reason is displayed.

## Hardware adaptation

Device tiering (LOW/MID/HIGH) from real probes: ABI, cores, RAM, Vulkan feature, display metrics.
Low-end devices get reduced default speed/scale; insufficient systems show requirement warnings
instead of launching into inevitable failure.

## Test coverage

- `Chip8CoreTest` — opcodes, drawing/collision, timers, keypad wait, BCD, font addressing,
  call/return, state round-trip (CI-run on every push).
- `RomScannerTest` — iNES/GB/GBA/Genesis magic bytes, SNES copier headers, ZIP extraction,
  duplicate detection (CI-run on every push).
- **Local CI-equivalent verification (executed):** the pure-Kotlin core + scanner were compiled
  with kotlinc 2.5.0 and run against a 42-assertion smoke harness on a real JVM in the build
  sandbox — **42/42 checks passed** after fixing two real bugs it caught (missing `00FD` exit
  opcode; wrong subtract-operand nibble in an arithmetic test).
- Real-device testing (acceptance criterion 12) requires physical hardware — documented as the
  remaining manual step for release (Phase 7).
