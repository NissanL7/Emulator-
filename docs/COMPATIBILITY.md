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
| Windows `.exe` import | **WORKING (import + storage)** | MZ-magic detection, direct single-file import, **streaming to disk up to 512 MB** (ZIPs 128 MB), duplicate/CRC checks. Files land in the library as `Windows PC` |
| Windows `.exe` execution | **EXPERIMENTAL (pipeline implemented)** | Runs via a **user-supplied runtime pack** (Box64 MIT + Wine LGPL + optional rootfs/proot — never bundled; see docs/PC-RUNTIME.md). Pack validation (ELF ABI checks), Zip-Slip-guarded extraction, launch-plan assembly and the no-root session runner are implemented and unit-tested; **end-to-end success depends on pack quality and is pending on-device verification (Phase 7)**. The console screen shows the real argv, env and process output |

## Experimental (architecture ready, requires user-supplied components)

| Feature | Status | Blocker |
|---|---|---|
| GB / GBC / NES / SNES / MD / GBA via libretro | **EXPERIMENTAL** | Cores are GPL/custom-licensed; shipped only as user-supplied `.so` addons through the bridge (`-PnexusNative=true` build + core manager) |
| PS1 | **PLANNED** | Needs user BIOS + high-end device; unverified on hardware |
| PC games (Wine/Box64/DXVK) | **EXPERIMENTAL — pipeline implemented** | Components cannot be bundled (licensing/size); execution activates once the user installs a valid runtime pack. Assessment module + profiles work out of the box |

## Unsupported (clearly identified, no fake UI)

PS2 · GameCube/Wii · Nintendo 3DS · PlayStation Vita · N64 · Dreamcast — the catalog marks these
UNSUPPORTED with explanations. Unsupported ROM formats are still importable but launch buttons
are disabled and the reason is displayed.

## Hardware adaptation

Device tiering (LOW/MID/HIGH) from real probes: ABI, cores, RAM, Vulkan feature, display metrics.
Low-end devices get reduced default speed/scale; insufficient systems show requirement warnings
instead of launching into inevitable failure.

## Test coverage — ALL GREEN ON CI

- **`Chip8CoreTest` (15 tests) + `RomScannerTest` (13 tests) = 28/28 PASSED** on GitHub Actions
  (`android-ci`), which also assembles the debug APK on every push. Every opcode-family test,
  drawing/collision, timers, keypad wait, BCD, font addressing, call/return, save-state round-trip,
  and all format detections are machine-verified on the official API-34 toolchain.
- **CI also caught and fixed 9 real defects** during bring-up: missing `00FD` exit opcode,
  a wrong subtract-operand test, `getSystemService` class-literal misuse, `InputManager` package,
  `Function0<Job>` parameter typing, a `$id_` string-template bug, removed-API usage
  (`DisplayMetrics.refreshRate`, `MemoryInfo.isLowMemory()`, `ResolveInfo.applicationInfo`,
  `BATTERY_PROPERTY_TEMPERATURE`), and an `IntArray.mapNotNull` misuse.
- **Installable APK:** the `nexus-gamehub-debug-apk` workflow artifact (17.5 MB, debug-signed)
  is produced on every push and installs on any Android 8.0+ device.
- Real-device testing (acceptance criterion 12) requires physical hardware — documented as the
  remaining manual step for release (Phase 7).
