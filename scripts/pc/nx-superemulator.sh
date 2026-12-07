#!/system/bin/sh
# ============================================================================
# nx-superemulator.sh — THE NEXUS SUPER-EMULATOR feature pack (round 78)
# "make a script on a super advance emulator thats all the features of all
#  emulators" — one script fusing the extracted feature sets of EVERY PC
# emulator the r77 research covered. Supersedes nx-winlator-parity.sh (r77)
# as the embedded FEATURE_SCRIPT (same ini contract, nx-features.sh filename,
# sourced by nexus-probe.sh before the wine chain starts).
#
# Feature provenance (see docs/PC-EMULATOR-FEATURES.md for the full matrix):
#   [WINLATOR]  containers, drive mappings, Box64 presets, registry graphics
#               knobs, per-game shortcut args, DXVK + user-DLL components,
#               GPU spoofing, CPU affinity, startup-style env vars
#   [MOBOX]     dynarec menus, audio latency, prefix backup/restore, a7xx
#               flicker fix (TU_DEBUG via ENV_), wine locale via ENV_LANG
#   [LIMBO/QEMU] machine-config report (RAM/CPU), virtual display geometry
#   [BOCHS]     precision debug logging (BOX64_LOG + WINEDEBUG)
#   [VECTRAS]   multi-OS installer pass-through (ISO folder as a drive)
#   [NEXUS]     Nexus Apps + My Games desktop layers, drive D: phone storage,
#               startup hook, nxrun side menu (r71), input profiles (r76)
#
# Config: a KEY=VAL ini read from the FIRST existing file:
#   1. /sdcard-mobile/NexusPC/features.ini   (drive D: in Windows — edit from
#      any Android file manager, no reinstall)
#   2. /nexusrom/nx-features.ini             (app roms/pc folder)
#
# KEYS (all optional; unset = off = the device-proven stock behaviour):
#   PROFILE=balance|gaming|compatibility|legacy
#       One-key bundles (Winlator preset rows): sets Box64 preset + env
#       defaults; individual keys below still override.
#   BOX64_PRESET=performance|compatibility|stability   [WINLATOR]
#   ENV_<NAME>=<value>      any guest env var                [WINLATOR/MOBOX]
#       e.g. ENV_DXVK_HUD=fps  ENV_MESA_EXTENSION_MAX_YEAR=2003
#            ENV_TU_DEBUG=sysmem (a7xx flicker fix)  ENV_LANG=en_US.utf8
#   AUDIO_LATENCY=<ms>      -> PULSE_LATENCY_MSEC            [MOBOX]
#   CSMT=<n>                wine Direct3D CSMT               [WINLATOR]
#   VIDEO_MEM=<MB>          wine VideoMemorySize             [WINLATOR]
#   GPU_ID=<dec-or-0xhex>   VideoPciDeviceID spoof           [WINLATOR]
#   GPU_VENDOR=<dec-or-0x>  VideoPciVendorID spoof           [WINLATOR]
#   ORM=fbo|backbuffer      OffscreenRenderingMode           [WINLATOR]
#   DPI=<n>                 wine LogPixels                   [WINLATOR]
#   SCREEN=<WxH>            xrandr resize of the Xvnc display [LIMBO/QEMU]
#   CPU_AFFINITY=<list>     taskset the session (children inherit) [WINLATOR]
#   DRIVE_<L>=/guest/path   extra drive letter               [WINLATOR]
#       e.g. DRIVE_E=/sdcard-mobile/ISO  (VECTRAS installer pass-through)
#   GAME_<NAME>_ARGS=...    per-shortcut exec args           [WINLATOR]
#       e.g. GAME_unitygame_ARGS=-force-gfx-direct
#   DLL install dirs (files copied into system32 + native overrides):
#       D:/NexusPC/dxvk/            d3d9/d3d10core/d3d11/dxgi  [WINLATOR DXVK]
#       D:/NexusPC/dxvk/x86/        32-bit variants -> syswow64
#       D:/NexusPC/dlls/            ANY user dll (cnc-ddraw, dxvk-async,
#                                   xinput1_3, ...)           [WINLATOR comps]
#   BACKUP=1                tar the wineprefix to D:/NexusPC/backups [MOBOX]
#   RESTORE=<basename>      untar a backup over the prefix   [MOBOX]
#   DEBUG=1                 BOX64_LOG=1 + WINEDEBUG=+seh,+loaddll  [BOCHS]
#   MY_GAMES=0 / STARTUP=0  disable those layers (default on)
#
# Startup hook: D:/NexusPC/nx-startup.bat (or /nexusrom/nx-startup.bat) runs
# in-session right after the desktop comes up.
# ============================================================================

NXS_MARKER="round 78"
# Guest roots (overridable for host-side dry-run tests; the guest uses defaults).
NXROM="${NXROM:-/nexusrom}"
NXPC="${NXPC:-/sdcard-mobile/NexusPC}"
NXPREFIX="${WINEPREFIX:-/wineprefix}"
NXF_INI=""
NXF_STARTUP=""
NXF_STARTUP_SRC=""

echo "[nxprobe] super| +==================================================================+"
echo "[nxprobe] super| | NEXUS SUPER-EMULATOR $NXS_MARKER — all-emulator feature fusion    |"
echo "[nxprobe] super| | winlator: presets/drive-maps/registry-knobs/shortcuts/DXVK/dlls  |"
echo "[nxprobe] super| | mobox: audio-latency/backup-restore/env (TU_DEBUG, LANG)         |"
echo "[nxprobe] super| | limbo-qemu: machine report + display geometry | bochs: debug      |"
echo "[nxprobe] super| | vectras: ISO drive pass-through | nexus: apps/games/startup       |"
echo "[nxprobe] super| +==================================================================+"
# [LIMBO/QEMU] machine-config report — what a Limbo VM dialog would show.
NXMEMKB=0
while IFS= read -r MXL || [ -n "$MXL" ]; do
  case "$MXL" in MemTotal:*) NXMEMKB="${MXL#MemTotal:}"; NXMEMKB="${NXMEMKB%%kB}";; esac
done < /proc/meminfo 2>/dev/null
NXMEMMB=$((NXMEMKB/1024))
echo "[nxprobe] super| machine: RAM ~${NXMEMMB} MB, cores $(grep -c processor /proc/cpuinfo 2>/dev/null || echo '?') (host values; proot shares them)"

# ---- 1. PROFILE bundles (defaults; ini keys below still override) ----------
nx_preset=""; nx_csmt=""; nx_vmem=""; nx_dpi=""; nx_mygames=""; nx_startup_off=""
nx_profile=""
if [ -f "$NXPC/features.ini" ]; then
  NXF_INI=$NXPC/features.ini
elif [ -f "$NXROM/nx-features.ini" ]; then
  NXF_INI=$NXROM/nx-features.ini
fi
echo "[nxprobe] super| config=${NXF_INI:-none (defaults)}"
if [ -n "$NXF_INI" ]; then
  while IFS= read -r NXPL || [ -n "$NXPL" ]; do
    case "$NXPL" in PROFILE=*) nx_profile="${NXPL#PROFILE=}";; esac
  done < "$NXF_INI"
fi
case "$nx_profile" in
  gaming)        nx_preset=performance; nx_csmt=1 ;;
  compatibility) nx_preset=stability ;;
  legacy)        nx_preset=compatibility ;;
esac
[ -n "$nx_profile" ] && echo "[nxprobe] super| PROFILE=$nx_profile bundle applied (individual keys still override)"

# ---- 2. Box64 dynarec preset [WINLATOR Advanced tab / MOBOX dynarec menu] --
if [ -n "$NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "$NXFL" ]; do
    case "$NXFL" in
      \#*|"") ;;
      *[*]*) ;;
      *=*)
        NXFK="${NXFL%%=*}"
        NXFV="${NXFL#*=}"
        case "$NXFK" in
          BOX64_PRESET) nx_preset="$NXFV" ;;
          CSMT)         nx_csmt="$NXFV" ;;
          VIDEO_MEM)    nx_vmem="$NXFV" ;;
          DPI)          nx_dpi="$NXFV" ;;
          CPU_AFFINITY) nx_affinity="$NXFV" ;;
          AUDIO_LATENCY) nx_audio="$NXFV" ;;
          SCREEN)       nx_screen="$NXFV" ;;
          GPU_ID)       nx_gpuid="$NXFV" ;;
          GPU_VENDOR)   nx_gpuven="$NXFV" ;;
          ORM)          nx_orm="$NXFV" ;;
          BACKUP)       [ "$NXFV" = "1" ] && nx_backup=1 ;;
          RESTORE)      nx_restore="$NXFV" ;;
          DEBUG)        [ "$NXFV" = "1" ] && nx_debug=1 ;;
          MY_GAMES)     nx_mygames="$NXFV" ;;
          STARTUP)      [ "$NXFV" = "0" ] && nx_startup_off=1 ;;
        esac
      ;;
    esac
  done < "$NXF_INI"
fi

case "$nx_preset" in
  performance)
    export BOX64_DYNAREC_BIGBLOCK=1 BOX64_DYNAREC_STRONGMEM=0 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] super| BOX64 preset=performance (BIGBLOCK=1 — Winlator 'Performance')"
    ;;
  compatibility)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] super| BOX64 preset=compatibility (STRONGMEM=1 — Winlator 'Compatibility')"
    ;;
  stability)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=1 BOX64_DYNAREC_MMAP=1
    echo "[nxprobe] super| BOX64 preset=stability (SAFE_STRONGMEM=1 — Unity engines)"
    ;;
esac

# ---- 3. container env vars [WINLATOR env rows / MOBOX TU_DEBUG, LANG] ------
if [ -n "$NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "$NXFL" ]; do
    case "$NXFL" in
      ENV_*=*)
        NXFK="${NXFL%%=*}"
        NXFV="${NXFL#*=}"
        NXFN="${NXFK#ENV_}"
        case "$NXFN" in
          *[!A-Za-z0-9_]*) ;;
          "") ;;
          *) export "$NXFN=$NXFV"
             echo "[nxprobe] super| env $NXFN=$NXFV" ;;
        esac
      ;;
    esac
  done < "$NXF_INI"
fi
# [MOBOX] audio latency — the ALSA/PulseAudio crackling fix (~90 ms for old titles)
[ -n "$nx_audio" ] && export PULSE_LATENCY_MSEC="$nx_audio" && echo "[nxprobe] super| audio latency ${nx_audio} ms (PULSE_LATENCY_MSEC)"

# ---- 4. registry graphics knobs [WINLATOR Container settings] --------------
nx_reg() {
  if [ -n "$1" ] && [ -n "$2" ] && [ -n "$3" ] && [ -n "$4" ] && [ -n "$5" ] && [ -n "$6" ]; then
    "$5" "$6" reg add "$1" /v "$2" /t "$3" /d "$4" /f >"$NXROM/.nxreg.out" 2>&1 \
      && echo "[nxprobe] super| reg $2=$4" \
      || echo "[nxprobe] super| reg $2 FAILED (see $NXROM/.nxreg.out)"
  fi
}
NXD3D='HKCU\Software\Wine\Direct3D'
[ -n "$nx_csmt" ]   && nx_reg "$NXD3D" CSMT REG_DWORD "$nx_csmt" "${3:-}" "${1:-}"
[ -n "$nx_vmem" ]   && nx_reg "$NXD3D" VideoMemorySize REG_SZ "$nx_vmem" "${3:-}" "${1:-}"
[ -n "$nx_gpuid" ]  && nx_reg "$NXD3D" VideoPciDeviceID REG_DWORD "$nx_gpuid" "${3:-}" "${1:-}"
[ -n "$nx_gpuven" ] && nx_reg "$NXD3D" VideoPciVendorID REG_DWORD "$nx_gpuven" "${3:-}" "${1:-}"
[ -n "$nx_orm" ]    && nx_reg "$NXD3D" OffscreenRenderingMode REG_SZ "$nx_orm" "${3:-}" "${1:-}"
[ -n "$nx_dpi" ]    && nx_reg 'HKCU\Control Panel\Desktop' LogPixels REG_DWORD "$nx_dpi" "${3:-}" "${1:-}"

# ---- 5. CPU affinity [WINLATOR setCPUList] ---------------------------------
# Pin the SESSION shell; the wine chain + startup children inherit the mask.
if [ -n "$nx_affinity" ] && command -v taskset >/dev/null 2>&1; then
  taskset -pc "$nx_affinity" $$ >/dev/null 2>&1 \
    && echo "[nxprobe] super| CPU affinity pinned to $nx_affinity (session children inherit)" \
    || echo "[nxprobe] super| CPU affinity FAILED (taskset could not pin $$)"
fi

# ---- 6. display geometry [LIMBO/QEMU machine config analog] -----------------
if [ -n "$nx_screen" ] && command -v xrandr >/dev/null 2>&1 && [ -n "$DISPLAY" ]; then
  xrandr -s "$nx_screen" >/dev/null 2>&1 \
    && echo "[nxprobe] super| display geometry $nx_screen (xrandr)" \
    || echo "[nxprobe] super| display geometry $nx_screen FAILED (xrandr)"
fi

# ---- 7. extra drive letters [WINLATOR drive mappings / VECTRAS ISO] --------
if [ -n "$NXF_INI" ]; then
  while IFS= read -r NXFL || [ -n "$NXFL" ]; do
    case "$NXFL" in
      DRIVE_?*=*)
        NXFK="${NXFL%%=*}"
        NXFV="${NXFL#*=}"
        NXDL="${NXFK#DRIVE_}"
        NXDLC="${NXDL,,}"
        case "$NXDLC" in
          [a-z]) mkdir -p "${NXPREFIX}/dosdevices" 2>/dev/null
                 ln -sfn "$NXFV" "${NXPREFIX}/dosdevices/$NXDLC:" 2>/dev/null \
                   && echo "[nxprobe] super| drive $NXDLC: -> $NXFV" ;;
        esac
      ;;
    esac
  done < "$NXF_INI"
fi

# ---- 8. prefix backup / restore [MOBOX backup&restore / BOCHS snapshot] -----
if [ "$nx_backup" = "1" ] && command -v tar >/dev/null 2>&1; then
  NXBKDIR="$NXPC/backups"
  mkdir -p "$NXBKDIR" 2>/dev/null
  NXBK="$NXBKDIR/wineprefix-$(date +%Y%m%d-%H%M%S).tar.gz"
  tar -czf "$NXBK" -C / "${NXPREFIX##*/}" 2>/dev/null
  # tar's exit code trips on benign warnings (file-changed during read); the
  # archive itself is the truth.
  [ -s "$NXBK" ] \
    && echo "[nxprobe] super| BACKUP ok: $NXBK" \
    || echo "[nxprobe] super| BACKUP FAILED (prefix size or storage)"
fi
if [ -n "$nx_restore" ] && command -v tar >/dev/null 2>&1 && [ -f "$NXPC/backups/$nx_restore" ]; then
  tar -xzf "$NXPC/backups/$nx_restore" -C / 2>/dev/null \
    && echo "[nxprobe] super| RESTORE ok: $nx_restore" \
    || echo "[nxprobe] super| RESTORE FAILED"
fi

# ---- 9. DLL components [WINLATOR DXVK + installable_components] -------------
NXPREFIX_SYS32="${NXPREFIX}/drive_c/windows/system32"
NXPREFIX_SYSWOW="${NXPREFIX}/drive_c/windows/syswow64"
NXDLLS=0
for NXDLL in d3d9 d3d10core d3d11 dxgi; do
  if [ -s "$NXPC/dxvk/$NXDLL.dll" ]; then
    if cat "$NXPC/dxvk/$NXDLL.dll" > "$NXPREFIX_SYS32/$NXDLL.dll" 2>/dev/null \
       && [ -s "$NXPREFIX_SYS32/$NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "$NXDLL" REG_SZ native "${3:-}" "${1:-}"
      NXDLLS=$((NXDLLS+1))
    fi
  fi
  if [ -s "$NXPC/dxvk/x86/$NXDLL.dll" ] && [ -d "$NXPREFIX_SYSWOW" ]; then
    if cat "$NXPC/dxvk/x86/$NXDLL.dll" > "$NXPREFIX_SYSWOW/$NXDLL.dll" 2>/dev/null \
       && [ -s "$NXPREFIX_SYSWOW/$NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "$NXDLL" REG_SZ native,builtin "${3:-}" "${1:-}"
      NXDLLS=$((NXDLLS+1))
    fi
  fi
done
[ "$NXDLLS" -gt 0 ] && echo "[nxprobe] super| DXVK: $NXDLLS DLL(s) installed from D:/NexusPC/dxvk with native overrides"
# [WINLATOR installable_components analog] ANY user dll -> system32 + native override
if [ -d "$NXPC/dlls" ]; then
  for NXDLLF in "$NXPC"/dlls/*.dll; do
    [ -f "$NXDLLF" ] || continue
    NXDLLB="${NXDLLF##*/}"
    NXDLLN="${NXDLLB%.dll}"
    if cat "$NXDLLF" > "$NXPREFIX_SYS32/$NXDLLB" 2>/dev/null && [ -s "$NXPREFIX_SYS32/$NXDLLB" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "$NXDLLN" REG_SZ native "${3:-}" "${1:-}"
      NXDLLS=$((NXDLLS+1))
    fi
  done
  echo "[nxprobe] super| user DLL dir D:/NexusPC/dlls processed (total installs: $NXDLLS)"
fi

# ---- 10. precision debug [BOCHS accuracy / MOBOX debug settings] ------------
if [ "$nx_debug" = "1" ]; then
  export BOX64_LOG=1 WINEDEBUG="+seh,+loaddll"
  echo "[nxprobe] super| DEBUG on: BOX64_LOG=1 WINEDEBUG=+seh,+loaddll (chain log becomes verbose)"
fi

# ---- 11. My Games desktop folder [WINLATOR per-game shortcuts] --------------
if [ "$nx_mygames" != "0" ] && [ -d "$NXROM/Imported" ]; then
  NXGAMES="${NXPREFIX}/drive_c/users/root/Desktop/My Games"
  mkdir -p "$NXGAMES" 2>/dev/null
  NXGCOUNT=0
  for NXEXE in "$NXROM"/Imported/*.exe "$NXROM"/Imported/*/*.exe; do
    [ -f "$NXEXE" ] || continue
    NXBASE="${NXEXE##*/}"
    NXREL="${NXEXE#"$NXROM"/}"
    NXWIN="Z:\\nexusrom\\${NXREL//\//\\}"
    NXARGS=""
    if [ -n "$NXF_INI" ]; then
      while IFS= read -r NXGL || [ -n "$NXGL" ]; do
        case "$NXGL" in
          GAME_${NXBASE%.exe}_ARGS=*) NXARGS="${NXGL#*=}" ;;
        esac
      done < "$NXF_INI"
    fi
    printf '@start "" "%s" %s\r\n' "$NXWIN" "$NXARGS" > "$NXGAMES/${NXBASE%.exe}.bat" 2>/dev/null
    NXGCOUNT=$((NXGCOUNT+1))
  done
  printf 'One .bat per exe in Z:\\nexusrom\\Imported. GAME_<name>_ARGS keys add launch arguments.\r\n' > "$NXGAMES/READ ME.txt" 2>/dev/null
  echo "[nxprobe] super| My Games folder: $NXGCOUNT launcher(s) (per-game args supported)"
fi

# ---- 12. startup.bat hook [WINLATOR autorun / general] ----------------------
if [ "$nx_startup_off" != "1" ]; then
  if [ -f "$NXPC/nx-startup.bat" ]; then
    NXF_STARTUP='D:\NexusPC\nx-startup.bat'
    NXF_STARTUP_SRC=phone-storage
  elif [ -f "$NXROM/nx-startup.bat" ]; then
    NXF_STARTUP='Z:\nexusrom\nx-startup.bat'
    NXF_STARTUP_SRC=roms-dir
  fi
fi
[ -n "$NXF_STARTUP" ] && echo "[nxprobe] super| startup hook armed: $NXF_STARTUP ($NXF_STARTUP_SRC)"

echo "[nxprobe] super| done (profile=${nx_profile:-none} preset=${nx_preset:-default} env=${NXF_INI:+loaded} dlls=$NXDLLS mygames=${nx_mygames:-on} startup=${NXF_STARTUP:+armed} debug=${nx_debug:-off})"
