# NEXUS GAME HUB — Technical Feasibility Assessment

**Date:** 2026-12-02 · **Author:** build-agent engineering assessment (Phase 0)
**Project:** Advanced Universal Android Gaming Emulator & Launcher

---

## 0. Build-environment findings (verified, not assumed)

| Capability | Status in this sandbox | Consequence for the project |
|---|---|---|
| Java / JDK | **Not installed** | Provided by CI (`actions/setup-java`, Temurin 17) |
| Android SDK / NDK | **Not installed**, `dl.google.com` **blocked** | APK must be built on GitHub Actions runners (they ship the Android SDK with licenses accepted) |
| Gradle | **Not installed**, `services.gradle.org` **blocked** | Wrapper ships in-repo; CI downloads the distribution |
| Maven Central / Google Maven | **Blocked** | AndroidX/AGP dependencies resolve on CI runners only |
| GitHub (git, api, codeload) | **Reachable** | Wrapper files fetched via `api.github.com`; CI builds, tests and publishes the APK artifact |
| Kotlin compiler (local JVM) | **Not installable** (release-asset CDN blocked) | Emulator-core correctness is enforced by **JVM unit tests executed in CI on every push** |

**Decision:** the authoritative build/test loop is a committed GitHub Actions workflow
(`.github/workflows/android-ci.yml`) producing `app-debug.apk` artifacts and running the unit-test
suite on every push. This is a real, reproducible build pipeline — not a local-only setup.

---

## 1. Emulator cores

### 1.1 What can genuinely work end-to-end today

**CHIP-8 (public-domain virtual machine, 1977)** — chosen as the first working core:

- No BIOS, no firmware, no copyrighted assets involved. Games are freely redistributable
  homebrew (public-domain programs from the 1970s–80s are widely archived).
- The full instruction set is small (~35 opcodes) and can be implemented **from scratch, in pure
  Kotlin, with zero third-party licensing implications** (this is an original implementation,
  not a fork).
- It runs on *every* Android device this app supports — no hardware floor.
- It is fully unit-testable on the JVM: deterministic opcodes, framebuffer, timers, save-state
  serialization. CI runs these tests on every push.

This satisfies the acceptance criterion *"at least one legally usable emulator core works
end-to-end"* without shipping a single byte of questionable content.

### 1.2 Retro systems via libretro (experimental, user-supplied cores)

Established cores are **not bundled** for licensing and size reasons. The architecture ships:

- An `EmulatorCore` interface + `CoreRegistry` catalog with honest per-system status
  (`WORKING / EXPERIMENTAL / PLANNED / UNSUPPORTED`).
- A libretro bridge layer (`LibretroBridge`, JNI shim source under `core/native/`) that is
  **compiled only when the Gradle flag `-PnexusNative=true` is set** and only ever loads core
  `.so` files the user supplies. Default builds never fail because of it.

| System | Candidate core | License | Android viability |
|---|---|---|---|
| Game Boy/GBC | gambatte-libretro | GPLv2 | High |
| NES | Nestopia UE | GPLv2 | High |
| SNES | Snes9x | Snes9x (non-commercial terms) | High on mid+ devices |
| Mega Drive | Genesis Plus GX | Custom open-source (non-commercial terms) | High |
| GBA | mGBA | MPL-2.0 | High on mid+ devices |
| PS1 | SwanStation / Beetle PSX | GPLv3 | Requires BIOS (user-supplied) + high-end SoC; **not verified** |

Because GPL cores would make the combined work GPL if statically linked, they are kept as
**runtime-loaded addons the user provides** — the hub itself stays MIT.

### 1.3 Advanced consoles — declared unsupported

PS2, GameCube/Wii, 3DS, Vita: no core is integrated, no hardware compatibility has been verified
on real devices, and viable upstream projects (AetherSX2-style cores) are not redistributable in
this form. The catalog labels them **UNSUPPORTED** instead of advertising fake compatibility.

---

## 2. PC-game compatibility layer

Wine / Box64 / DXVK **cannot be bundled** by this project (licensing: Wine LGPL + proot GPL +
rootfs provenance; size: hundreds of MB). They are supplied by the user as a runtime pack.

**Delivered (experimental, Phase 4 pipeline):**

1. **Import** — MZ-magic detection, streaming storage up to 512 MB.
2. **Assessment** — real device capability report vs Box64/Wine/DXVK requirements.
3. **Execution pipeline** — `PcRuntimePack` (pure, unit-tested): pack layout validation with
   ELF-header ABI checks, Zip-Slip-guarded streaming extraction (768 MB/file, 4 GB/pack caps),
   launch-plan assembly for `direct` (host Box64+Wine) and `proot` (rootfs + guest linker)
   strategies, full environment construction (`WINEPREFIX`, `BOX64_LD_LIBRARY_PATH`, …).
4. **Session runner** — no-root `ProcessBuilder` execution of the pack's bionic-native binaries,
   real stdout/stderr streamed to a console screen with argv/env shown verbatim, stop control
   and true exit codes.
5. **Optional CI builders** — manual `pc-runtime.yml` workflow cross-compiles Box64 (MIT) and
   proot (GPL-2.0) for arm64/bionic as artifacts for pack builders.

**Honest status:** the pipeline is real and tested at the unit level; end-to-end success depends
on the user's pack quality and is **not verified on physical hardware until Phase 7** — the UI
labels the feature EXPERIMENTAL everywhere and lists precisely which pack components are missing.

---

## 3. Gaming-platform integrations

- **No passwords, ever.** Steam, Xbox and Epic do not offer third-party OAuth for full library
  listing without partner agreements — pretending otherwise would violate dev rule 2.
- **Delivered:** unified launcher for the official Android clients (verified package IDs:
  Steam Link `com.valvesoftware.steamlink`, Xbox `com.microsoft.xboxone.smartglass`, GeForce NOW
  `com.nvidia.geforce.now`, Moonlight `com.limelight`), installed-state detection, install links,
  plus real LAN diagnostics (TCP latency, link bandwidth).
- **Not delivered:** scraping or fake library sync. Clearly labelled.

---

## 4. Remote streaming

Re-implementing a streaming protocol (NVENC/GameStream/WebRTC stack) in this project is out of
scope for a first release; the module integrates the **official/open clients** (Moonlight +
Sunshine host guidance, Steam Remote Play) and adds real network diagnostics. Local emulation and
remote streaming remain separate technologies per the spec.

---

## 5. Android platform constraints honored

- **Scoped storage:** game import uses the Storage Access Framework
  (`ACTION_OPEN_DOCUMENT_TREE`, persisted URI grants); files are copied into app-private storage.
  No `MANAGE_EXTERNAL_STORAGE`, no root required.
- **No QUERY_ALL_PACKAGES:** installed-game discovery uses `<queries>` intent filters
  (launcher intents) — Play-policy safe.
- **Thermal/battery:** only public APIs (`PowerManager` thermal status API 29+, `BatteryManager`
  properties), guarded by SDK checks. **No fake FPS counters** — FPS comes from real frame
  pacing (`withFrameNanos`) and is displayed only while a session is active.
- **Hardware tiering:** RAM/CPU/ABI/display probing drives LOW / MID / HIGH profiles; graphics
  options that a device cannot support are disabled, not lied about.

---

## 6. Licensing summary

| Component | License | Bundled? |
|---|---|---|
| Nexus CHIP-8 core (this repo) | MIT | Yes (original code) |
| AndroidX / Compose / Room / DataStore / Kotlin | Apache-2.0 | Yes (Maven) |
| Coil | Apache-2.0 | Yes (Maven) |
| Moonlight (external client) | GPLv3 | No — external app |
| libretro cores | per-upstream | No — user-supplied addons |

No commercial ROMs, BIOS images, firmware, or DRM circumvention of any kind is included.
