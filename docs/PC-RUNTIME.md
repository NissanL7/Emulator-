# PC Runtime Pack (Experimental)

Nexus can import Windows `.exe` files from day one, but **executing** them on Android requires a
translation stack that Nexus legally cannot bundle. This document describes the user-supplied
**runtime pack** that enables the (experimental) execution pipeline — the same architecture the
established Termux-class setups use, and the same reason it works without root.

## What the pack contains

| Component | Role | License | Source |
|---|---|---|---|
| **Box64** (bionic, arm64) | Translates x86-64 Linux binaries to ARM64 | MIT | github.com/ptitSeb/box64 |
| **Wine** (x86-64 build) | Windows API layer | LGPL-2.1 | winehq.org / your build |
| **glibc rootfs** | Linux userland the guest binaries link against | varies (typically Ubuntu fs) | your chosen distro base |
| **proot** (bionic, arm64, *optional*) | Guest linker isolation / path binding without root | GPL-2.0 | built from github.com/termux/proot (pinned to the version termux-packages ships — the build that works on modern Android 15/16 kernels; `.github/scripts/build-proot-android.sh`) |

Nexus ships none of these (licensing + 500 MB+ size). You assemble the pack; Nexus validates,
extracts and drives it.

## Starter pack — built by CI, ready to download

The repository's `pc-runtime` workflow compiles Box64 from source (NDK, `ANDROID=ON`,
`ARM_DYNAREC=ON`, android-29) and assembles a **starter pack** containing what can be legally
redistributed today:

**Download:** [NexusPCRuntimePack.zip](https://github.com/NissanL7/Emulator-/releases/download/v0.1.0-debug/NexusPCRuntimePack.zip)
(≈15 MB, attached to release `v0.1.0-debug`; private repo — owner-only until the repo is public)

| Contents | Notes |
|---|---|
| `bin/box64` | compiled by CI — MIT, source: github.com/ptitSeb/box64 |
| `bin/proot` (+ `libexec/proot/loader`, `loader32`) | compiled by CI from github.com/termux/proot (pinned, sha256-verified, static libtalloc GPL-3.0) — proot GPL-2.0 |
| `launch.json` | empty (defaults; add overrides if needed) |
| `README-PACK.md` | pack contents + license attribution |

## Full pack — Wine + rootfs (Mobox components)

When the `full-pack` CI job succeeds it also attaches **NexusFullRuntimePack.zip**: the starter
components PLUS Wine (wow64 build, LGPL-2.1) and the glibc rootfs it needs (LGPL-2.1), fetched
from the same public GitLab package repos the open-source Mobox project downloads (all sources
linked below). Layout: `bin/box64`, `bin/proot`, `rootfs/` (glibc tree + wine at
`rootfs/usr/bin/wine`), `launch.json {"strategy": "direct"}`. Nexus auto-detects
box64 ✔ proot ✔ wine ✔ rootfs ✔ and strategy `direct` (box64 → wine → program).

Honest limits even with the full pack: GUI apps need a display layer (Mobox pairs with
Termux:X11-class apps; Nexus currently surfaces a console screen), GPU-accelerated DXVK needs
turnip/virgl drivers (extra Mobox packages), and performance depends on translation.

**Honest capability of the starter pack:** strategy auto-detects `"none"` — Nexus will report
box64 ✔ and proot ✔ but clearly list **Wine + glibc rootfs as missing** (they are the Windows
API layer and the Linux userland; not redistributable as-is and 100s of MB). A full Windows
execution pack = starter pack + Wine build + rootfs (see Mobox's documentation of the
components it uses: github.com/olegos2/mobox). Requires **Android 10 (API 29)+** devices for
the compiled Box64.

## Required ZIP layout

```
runtime-pack.zip
├── box64                      # bionic-native arm64 ELF (any of: /, bin/, usr/bin/, usr/local/bin/)
├── wine/                      # or rootfs/usr/bin/wine
│   └── bin/wine
├── rootfs/                    # optional but recommended
│   ├── usr/lib/…              # glibc libraries
│   └── lib/ld-linux-aarch64.so.1
├── proot                      # optional, bionic-native arm64 ELF
└── launch.json                # optional overrides (see below)
```

`launch.json` (optional):

```json
{
  "strategy": "proot",
  "guestWine": "/usr/bin/wine-stable",
  "WINEDEBUG": "all"
}
```

- `strategy: "direct"` — host box64 runs the x86-64 wine binary directly (default when box64+wine exist).
- `strategy: "proot"` — session runs inside the rootfs via proot with the guest's own dynamic
  linker; the `.exe`'s folder is bound at `/nexusrom` automatically.

## How Nexus runs it (no root, ever)

1. Every binary involved is either **inside the app-private pack directory** or executed by
   bionic directly. Android never needs to execute foreign-ABI binaries itself.
2. The session plan (argv + environment: `WINEPREFIX`, `BOX64_LD_LIBRARY_PATH`, `HOME`, `PATH`)
   is built by `PcRuntimePack.buildLaunchPlan` and shown verbatim on the console screen.
3. Real stdout/stderr of the runtime process streams into the console (800-line cap), with a
   stop button and the true exit code.

**Why Nexus targets SDK 28:** Android 10+ enforces W^X — apps targeting API 29+ may not
`execve()` any file inside their writable app storage, which would make Box64/Wine (stored in
the app-private pack directory) impossible to run. Targeting API 28 keeps the classic exec
rights; this is the same documented approach Termux, Mobox and Winlator use. The app is
distributed sideloaded, so Play Store targetSdk policy does not apply.

## Honest status

- The **pipeline is implemented and unit-tested** (pack validation, ELF ABI checks, argv/env
  construction, Zip-Slip guards, caps).
- **End-to-end success depends on your pack** and is **not yet verified on physical hardware**
  (Phase 7 acceptance step). Expect iteration on the pack side; the console screen exists
  precisely to make that debugging transparent.
- Where to get help building components: Box64's README documents Android builds; Wine needs a
  mingw/glibc cross or native build; Ubuntu rootfs tarballs can be repacked from a distro base.

## Size caps

Per file 768 MB · per pack 4 GB · extraction streams to app-private storage with Zip-Slip
protection. Removing the pack also clears the Wine prefix.
