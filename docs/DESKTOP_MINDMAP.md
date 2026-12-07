# NX DESKTOP — the dedicated "use your phone like a PC" place

> Round 69 mindmap. The desktop is no longer a feature buried in the PC-console top bar:
> it is a **top-level destination in the slider (drawer)**, boots on one tap, and is
> driven **Winlator-style** — touchpad mouse, on-screen keys, storage manager, installer
> picker, internet status.

```mermaid
mindmap
  root((NX Desktop<br/>a real PC on your phone))
    Entry point
      Slider drawer item<br/>"Windows Desktop"
      One tap boots the PC<br/>no game required
      Persistent: survives leaving the screen
    The desktop screen
      Fullscreen Windows desktop<br/>wine explorer /desktop on in-app Xvnc
      Status bar chip<br/>round · session state · internet · clock
      NX toolbar (right edge)
        Keyboard panel
          IME text field → guest keys
          Sticky Ctrl Alt Shift Win
          Esc Tab Del Enter arrows<br/>Home End PgUp PgDn F1–F12
        Mouse
          Winlator touchpad mode<br/>drag=move · tap=click<br/>2-finger tap=right click<br/>2-finger drag=scroll
          Direct mode (classic r63)
          On-screen L · R · M buttons
          Wheel up / down buttons
          Sticky modifiers wrap clicks
        Ctrl+Alt+Del
        Install EXE
          SAF file picker
          copies to Z:\nexusrom\Imported
          double-click it inside Windows
        Storage manager
          pack size (rootfs + wineprefix)
          Z:\nexusrom size
          device free space
          per-file delete
        Logs and diagnostics
          chain log tail (.nxchain.out)
          Xvnc log tail
          copy to clipboard
        Restart · Stop · Exit
    Mouse like Winlator
      Touchpad mode is DEFAULT
      local cursor dot (r65) tracks it
      sensitivity 1.7x, clamped to guest frame
      click lands at the CURSOR not the finger
    Storage
      Z:\nexusrom = app files/roms/pc
      Imported subfolder for picked files
      wine prefix inside rootfs
    Internet
      proot shares the host network stack
      status pill from ConnectivityManager
      any Win32 networked app can connect
    Shipped later
      P2 host-side run-in-desktop<br/>taskmgr · cmd · explorer targets
      P2 desktop shortcuts for games (.lnk)
      P2 Win32 browser shortcut story
      P3 resolution picker · rotation · gamepad
```

## Phases

| Phase | Scope | Status |
|---|---|---|
| **P1 — the place (r69)** | Slider entry, dedicated fullscreen desktop screen, Winlator mouse (touchpad + direct), toolbar (keys/mouse/wheel/CAD), Install-EXE picker → `Z:\nexusrom\Imported`, storage manager, internet pill, logs | **shipped r69** |
| **P1.5 — input truth + edge slider (r70)** | Device screenshot (desktop painted, taskbar+Start): guest arrow frozen at center while the local dot moved. Fixes: (1) self-healing display stream — a dead client is detected via `PcVncClient.isAlive` and recreated (stale frame cleared, reconnects counted, status chip honest); (2) `-223` cursor-position pseudo-encoding requested — the app now knows the REAL guest pointer, snaps the touchpad cursor to it at gesture start and before clicks, and reports sent-event counters in the logs dialog; (3) slider opens ONLY from the left edge (M3 full-area anchoredDraggable disabled; 28 dp edge band, events never consumed; BackHandler closes the drawer since M3 gates scrim-tap on the same flag) | **shipped r70** |
| **P1.6 — THE mouse root cause + Winlator menu (r71)** | (1) **RFB PointerEvent was 10 bytes since r63 — the spec (RFC 6143 §5.2.6) says 6**: the 4 bogus trailing bytes per event desynced the client→server channel, so the X pointer never moved while pixels flowed — every "mouse not moving/touch not working" report from r63→r70 traces to this ONE bug. Fixed to 6 bytes everywhere + tests. (2) The Winlator side menu shipped in the NX toolbar: Keyboard, Input Controls (mouse mode + sensitivity slider), Toggle Fullscreen (immersive + hidden overlays), Task Manager & Active Windows (launch `taskmgr` INSIDE the running session via the `/nexusrom/.nxrun` command file the probe's stay-open loop polls — one X server, one prefix), Magnifier (1x/2x/3x zoom around the cursor), Screen Effect (scanlines), PiP Mode (Android picture-in-picture), Touchpad Help, Exit | **shipped r71** |
| **P1.7 — real pointer sync (r72)** | Device evidence: the arrow MOVED off center (6-byte events land) but the touchpad model drifted from it — taps clicked offset from the visible arrow. Root cause of the drift: r70's "-223 cursor-position" was WRONG (-223 = DesktopSize in RFB; the feedback never existed). TigerVNC source-verified: requesting pseudo-encoding **0x574d5666 (VMware cursor position)** makes the server send a zero-payload rect with the REAL pointer position on every move. The touchpad model now chases the real pointer continuously (outside drags; AtomicBoolean dragging gate), clicks prefer the server position, the Logs dialog shows model-vs-server sync/divergence, and a tiny "NX r72" tag renders even in fullscreen so every screenshot self-identifies its APK | **shipped r72** |
| **P1.8 — local cursor + self-test (r73)** | r72 screenshot: arrow still at guest-center → server receives no pointer events; every prior screenshot showed the arrow RENDERED IN THE FRAMEBUFFER — TigerVNC source explains: `needRenderedCursor()` returns true when the client supports no cursor encoding ("you have no local cursor" — the server painted it for us). r73: request RichCursor (-239) + CursorWithAlpha (-314) handling + 0x574d5666 position feedback → the arrow LEAVES the framebuffer, the app draws the real shape + hotspot locally at the real position (how real viewers work); `lastInputError` surfaced; Logs dialog gains an **input self-test** (one pointer event to (10,10) → does server position feedback arrive?); Xvnc now runs `-Log *:stderr:100` so roms/pc/.xvnc.log contains full server-side protocol truth; top chips no longer overlap in portrait | **shipped r73** |
| **P1.9 — full Winlator gestures + input trace (r74)** | r73 device report: "I can move mouse but nothing else — no right/left click, no keyboard." r74: the complete Winlator touchpad gesture set — quick tap = click, **double-tap = double-click** (opens icons/exes in explorer), **long-press without movement = right click**, **long-press then move = press-and-drag** (file/text selection), two-finger tap = right click, two-finger drag = scroll; clicks now HOLD the button 20 ms before release (a zero-length press can be dropped by X clients); **input event trace** (last 24 actions: sent clicks/keys/wheel vs server-reported pointer positions) rendered in the Logs dialog — the next screenshot of it is the complete sent-vs-received story; keyboard Send now confirms the count with a toast | **shipped r74** |
| **P1.10 — THE input fix + whole-app audit (r75)** | The r74 Logs screenshot delivered the definitive clue: `last input write error: NetworkOnMainThreadException` + `input written: 1 pointer events` despite a full trace of clicks — **every UI-thread socket write threw and was swallowed**; the one success came from the reader thread. Fix: PcVncClient gets a dedicated WRITER THREAD + queue — all input methods enqueue (thread-safe, non-blocking), the writer owns every socket write (holds/sleeps happen there too, so `clickButtons` no longer sleeps on main). Whole-app audit fixed three more main-thread I/O bugs: PCCompatScreen `packStats()` (GB walk in composition), ImportsScreen `dirSizes()` (GB walk in composition), and the 1-second log-tail/socket-stat loops on Main in both PCDesktopScreen and PCConsoleScreen — all moved to Dispatchers.IO | **shipped r75** |
| **P1.11 — 🎉 INPUT WORKS + Winlator profiles, apps, drive D: (r76)** | Device: **Limbo runs at 36 FPS through wine+box64 with working mouse AND keyboard** — the milestone. r76 delivers the three requests: (1) **Winlator input profiles** — 🖐 touchpad / 🎮 gamepad overlay (L1/L2/R1/R2 pills, d-pad, analog stick → held arrows with hysteresis, Y/X/B/A, L3/R3) / ⌨ game-keyboard overlay (1-4, F1-F4, MLB/MRB, R/E/SPACE, CTRL/TAB/ALT/SHIFT/ESC/ENTER + d-pad) — buttons HOLD their keysym while pressed, switcher pills bottom-left like Winlator's; (2) **useful apps**: a "Nexus Apps" folder seeded on the Windows desktop with double-clickable .bat launchers (Notepad, Command Prompt, Task Manager, Control Panel, Wine Configuration, Registry Editor + READ ME); (3) **mobile storage as drive D:** — proot binds /storage/emulated/0 at /sdcard-mobile, the probe symlinks dosdevices `d:` → /sdcard-mobile, manifest gains MANAGE_EXTERNAL_STORAGE, the desktop shows an All-files-access grant card (the Winlator mechanism) | **shipped r76** |
| **P1.12 — Winlator-parity FEATURE SCRIPT (research → script, r77)** | Internet research extracted Winlator 11.x's full feature set (containers, Box64 presets, DXVK/VKD3D/D8VK, Turnip/Zink/VirGL/Vortek, per-game shortcuts, env vars, registry knobs, task manager, screen effects, HUD) + Mobox / Limbo-QEMU / Bochs / Vectras / ExaGear for context — matrix in **docs/PC-EMULATOR-FEATURES.md**. Delivered `scripts/pc/nx-winlator-parity.sh` (= embedded `PcRuntimePack.FEATURE_SCRIPT` → `nx-features.sh`, sourced by the probe before the wine chain): Box64 dynarec presets, `ENV_*` container env vars, CSMT/VideoMemorySize/DPI registry knobs, **My Games** desktop folder (.bat per Imported exe), **user-supplied DXVK** install from `D:/NexusPC/dxvk/` with native overrides, `nx-startup.bat` hook after the desktop comes up — all driven by an editable `features.ini` on phone storage (Winlator container-settings analog), everything defaults OFF so the proven boot path can't regress | **shipped r77** |
| **P1.13 — THE SUPER-EMULATOR script (all emulators' features fused, r78)** | User: "make a script on a super advance emulator thats all the features of all emulators" + interface concept images. `scripts/pc/nx-superemulator.sh` (embedded FEATURE_SCRIPT → nx-features.sh) fuses the researched feature sets: PROFILE bundles, Box64 presets, ENV_* vars (TU_DEBUG a7xx fix), AUDIO_LATENCY, DXVK + ANY-user-DLL installs with overrides, CSMT/VIDEO_MEM/GPU_ID/ORM/DPI registry knobs, DRIVE_ extra letters (Vectras ISO pass-through), machine-config report + SCREEN xrandr (Limbo), CPU_AFFINITY taskset (Winlator), GAME_*_ARGS per-shortcut args baked into My Games .bat, BACKUP/RESTORE prefix tar.gz (Mobox), DEBUG logging (Bochs), startup hook — all ini-driven from D:/NexusPC/features.ini, all default-off. Interface mockups committed to docs/mockups/ | **shipped r78** |
| **P1.14 — THE PC HUB rebuild (mockup → real UI, r79)** | The approved mockup rebuilt as the app's PC entry: **PCHubScreen** = hero START WINDOWS DESKTOP button, CONTAINER card (rootfs/wine/box64/proot component truth + pack size + Manage-pack → PCCompat), input-method chips (🖐🎮⌨ persisted to `nx-pc` prefs, applied by the desktop screen at session start), PHONE STORAGE → DRIVE D: grant card, **MY PC GAMES** (Imported exe scan → tap writes .nxrun Z:-path and boots the desktop, the r71 mechanism), **SUPER-EMULATOR card + editor** (PROFILE/BOX64_PRESET/AUDIO_LATENCY/DEBUG/DXVK-HUD/legacy-GL toggles → NxFeaturesIni writer → roms/pc/nx-features.ini + D:/NexusPC/features.ini when granted). Routes.PC = hub, Routes.PC_COMPAT = pack manager | **shipped r79** |
| P2 — desktop superpowers | Real desktop shortcuts (.lnk) for imported games, packaged Win32 browser story, host-side run targets beyond taskmgr (`cmd`, `explorer Z:\…`) | planned |
| P3 — comfort | Desktop resolution/orientation picker, gamepad-to-mouse mapping, multi-monitor-ish sizing, clipboard sync dialog | planned |

## Acceptance criteria for r69 (what to verify on device)

1. Slider shows **"Windows Desktop"**; tapping it boots the PC without picking a game.
2. The desktop screen shows a **fullscreen Windows desktop** (black first, taskbar + explorer within ~1 min — unchanged r68 behavior).
3. **Winlator mouse**: dragging one finger moves the cursor (with the r65 dot); a quick tap clicks; a two-finger tap right-clicks; two-finger vertical drag scrolls. Toolbar L/R/M buttons and wheel buttons work in both mouse modes.
4. **Keyboard button** opens the key panel: typing in the text field types into Windows; Ctrl/Alt/Shift/Win are sticky and wrap the next click.
5. **Install EXE** copies any picked file to `Z:\nexusrom\Imported` — visible immediately in the already-running explorer.
6. **Storage** dialog shows pack + Z-drive sizes and device free space, with per-file delete.
7. **Internet** pill reflects real connectivity (wine shares the host network).
8. Leaving the screen keeps the desktop running; returning reattaches to it (single-session guard r67 still guarantees one desktop).
