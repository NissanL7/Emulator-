# NEXUS GAME HUB

**Advanced Universal Android Gaming Emulator & Launcher** — Kotlin · Jetpack Compose · Room · DataStore

Nexus Game Hub unifies game organization, real emulation (starts with a fully working,
original CHIP-8 interpreter), an experimental PC-compatibility assessor, official remote-play
client integration (Moonlight / Steam Link / Xbox / GeForce NOW), deep controller customization
and a real-data performance dashboard — with honest, clearly-labelled compatibility everywhere.

> **Legal:** No commercial ROMs, BIOS images, firmware or DRM circumvention are included or
> distributed by this project. Users supply their own legally obtained files. See
> [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) and [docs/FEASIBILITY.md](docs/FEASIBILITY.md).

## Build

Requirements: JDK 17, Android SDK 34 (Android Studio Hedgehog+ recommended).

```bash
./gradlew :app:assembleDebug     # debug APK  -> app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest # 28 emulator-core + scanner tests
```

**CI builds the APK on every push** — download the `nexus-gamehub-debug-apk` artifact
(17.5 MB, debug-signed, Android 8.0+) from the latest green
[Actions run](../../actions).

## Architecture (10 modules-in-code per spec §14)

| Spec requirement | Implementation |
|---|---|
| Native Android frontend | Compose UI, `app/src/main/java/com/nexus/gamehub/ui/**` |
| Emulator-core manager | `core/EmulatorCore` interface + `core/CoreRegistry` (honest status catalog) |
| Working core | `core/chip8/Chip8Core` — original interpreter, CI-tested |
| Platform compatibility modules | libretro bridge (`core/libretro/`, addon-only) + catalog |
| PC compatibility module | `ui/pc/PCCompatScreen` + real `DeviceProfile` feasibility engine |
| Controller & input manager | `ui/controllers/**` + persisted remaps/touch layouts |
| Graphics configuration manager | global + per-game overrides (Room), applied to live core |
| Game-library database | Room (`data/db`): games, save states |
| Save & backup manager | `data/repo/GameRepository` (9-slot states, screenshots, DB backup/restore) |
| Performance monitoring | `data/perf/PerformanceMonitor` — /proc/stat CPU, RAM, battery, thermal, storage |
| Remote streaming module | `data/remote/RemoteIntegrations` + LAN diagnostics |

## Roadmap & reports

- [docs/ROADMAP.md](docs/ROADMAP.md) — phase status
- [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) — what works / experimental / unsupported
- [docs/FEASIBILITY.md](docs/FEASIBILITY.md) — environment, licensing and hardware assessment
- [docs/PC-RUNTIME.md](docs/PC-RUNTIME.md) — experimental Windows-execution pipeline: user runtime packs (Box64/Wine/proot), layout, caps, honest status
