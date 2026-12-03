# ROADMAP — Nexus Game Hub

## Phase 1 — Foundation ✅ (CI-built, 28/28 tests green)
- [x] Android project (Kotlin 2.0.21, Jetpack Compose, Material 3, single-activity navigation)
- [x] Dark gaming UI: Home dashboard, Library, Emulator catalog, Imports, Controllers,
      Performance, PC Compat, Remote, Platforms, Android Games, Settings
- [x] Navigation drawer + bottom bar, per-screen top bars
- [x] Game library: Room database, cover art, favorites, playtime, search/filter/sort
- [x] Local game-file management: SAF folder import, scanner, duplicate/CRC checks, storage overview

## Phase 2 — Emulator engine ✅ (CI-built, 28/28 tests green)
- [x] First working core: CHIP-8 (original pure-Kotlin interpreter, 15 CI tests)
- [x] Real emulation screen: 60 Hz frame loop, framebuffer rendering, sound (AudioTrack),
      pause/reset, speed control, fast-forward, frame step, rewind ring buffer
- [x] Controller + keyboard + touchscreen input (Activity-level key bridge, multi-touch pad)
- [x] Graphics & audio configuration (global + per-game overrides)
- [x] Save/load states (9 slots) with screenshots; DB backup/restore
- [x] **Debug APK artifact produced by CI on every push (17.5 MB, Android 8.0+)**

## Phase 3 — Multi-system support 🔜 next
- [ ] libretro bridge build (`-PnexusNative=true`) hardened in CI
- [ ] In-app core manager for user-supplied `.so` addons (license prompt per core)
- [ ] First verified device tests for gambatte (GB) end-to-end
- [ ] Compatibility reporting per system on actual hardware

## Phase 4 — PC compatibility 🔶 (pipeline implemented, on-device verification pending)
- [x] `.exe` import: MZ magic, streaming storage (512 MB), duplicate/CRC checks
- [x] Runtime-pack pipeline: validation + ELF ABI checks + Zip-Slip-guarded extraction (unit-tested)
- [x] Launch plans: `direct` (Box64+Wine) and `proot` (rootfs + guest linker) strategies
- [x] No-root session runner + live console (argv/env verbatim, real output, stop, exit codes)
- [x] Optional CI builders for Box64 (MIT) / proot (GPL-2.0) arm64 artifacts
- [ ] Verify end-to-end on real arm64 hardware with a community pack (requires physical device)
- [ ] DXVK/VKD3D requirement matrix per device profile

## Phase 5 — Gaming services
- [ ] Deep-link launch into official clients (Steam/Xbox/GeForce NOW) with per-game deep links
- [ ] Metadata enrichment via user-supplied artwork import workflows
- [ ] Cloud backup connectors that store credentials in `EncryptedSharedPreferences` only

## Phase 6 — Advanced features
- [ ] Shader/post-processing pipeline for cores that support it
- [ ] Gameplay recording (MediaProjection + muxer)
- [ ] Achievement bridging for cores exposing RetroAchievements (user-keyed, opt-in)

## Phase 7 — Optimization & release
- [ ] Physical-device test matrix (documented in COMPATIBILITY.md as the open manual step)
- [ ] R8-minified release APK + signed release workflow
- [ ] Battery/thermal regression checks on low-tier devices
