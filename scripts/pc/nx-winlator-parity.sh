#!/system/bin/sh
# ============================================================================
# nx-winlator-parity.sh — NexusGameHub PC runtime, Winlator-parity feature pack
# (round 77; user request: "search winlator full pc features + other pc emulators
#  and extract their features and make a script")
#
# Research sources this extracts from: Winlator README v11.2 + DeepWiki container
# docs (Box64 presets, container env vars, registry graphics knobs, per-game
# shortcuts), Mobox README (DXVK variants, dynarec menus, system settings).
# Full matrix: docs/PC-EMULATOR-FEATURES.md
#
# Runs INSIDE the proot guest (glibc rootfs), sourced by nexus-probe.sh right
# before the wine chain starts — after wineboot, before explorer/the exe.
# Positional context from the probe: $1 = wine guest path, $3 = box64 guest path.
#
# Configuration (Winlator "container settings" analog) — a KEY=VAL ini, read from
# the FIRST existing file:
#   1. /sdcard-mobile/NexusPC/features.ini   (drive D: in Windows — edit from any
#      Android file manager, no reinstall needed)
#   2. /nexusrom/nx-features.ini             (app roms/pc folder)
#
# Keys (all optional; unset = feature off = stock r76 behaviour):
#   BOX64_PRESET=performance | compatibility | stability
#       Box64 dynarec presets (Winlator Advanced tab): performance = big-block
#       max speed; compatibility = strongmem balanced; stability = safe-strongmem
#       (Unity/precision engines).
#   ENV_<NAME>=<value>
#       Any guest environment variable (Winlator container env vars):
#       ENV_DXVK_HUD=fps, ENV_MESA_EXTENSION_MAX_YEAR=2003, ENV_WINEDEBUG=...
#   CSMT=<n>              wine Direct3D CSMT (command-stream multithreading)
#   VIDEO_MEM=<MB>        wine VideoMemorySize override
#   DPI=<n>               wine LogPixels DPI (Winlator DPI scaling)
#   MY_GAMES=0            disable the My Games desktop folder (default on)
#   STARTUP=0             disable the startup.bat hook (default on)
#
# DXVK (user-supplied, since the pack is fixed): drop DXVK release DLLs into
#   D:/NexusPC/dxvk/          -> installed into the 64-bit system32
#   D:/NexusPC/dxvk/x86/      -> installed into the 32-bit syswow64 (if present)
# and the script sets native DLL overrides for every DLL it installs.
#
# Startup hook: D:/NexusPC/nx-startup.bat (or /nexusrom/nx-startup.bat) runs in
# the session right after the desktop comes up — installers, patches, autorun.
# ============================================================================

NXF_MARKER="round 77"
# Guest roots (overridable for host-side dry-run tests; the guest uses defaults).
NXROM="${NXROM:-/nexusrom}"
NXPC="${NXPC:-/sdcard-mobile/NexusPC}"
NXF_INI=""
NXF_STARTUP=""
NXF_STARTUP_SRC=""

# ---- 1. locate config ------------------------------------------------------
if [ -f "$NXPC/features.ini" ]; then
  NXF_INI=$NXPC/features.ini
elif [ -f "$NXROM/nx-features.ini" ]; then
  NXF_INI=$NXROM/nx-features.ini
fi

# ---- 2. Box64 dynarec preset (Winlator Advanced tab) -----------------------
nx_preset=""
nx_csmt=""
nx_vmem=""
nx_dpi=""
nx_mygames=""
nx_startup_off=""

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
          MY_GAMES)     nx_mygames="$NXFV" ;;
          STARTUP)      [ "$NXFV" = "0" ] && nx_startup_off=1 ;;
        esac
      ;;
    esac
  done < "$NXF_INI"
fi

echo "[nxprobe] features| winlator-parity feature script $NXF_MARKER: config=${NXF_INI:-none (defaults)}"

case "$nx_preset" in
  performance)
    export BOX64_DYNAREC_BIGBLOCK=1 BOX64_DYNAREC_STRONGMEM=0 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] features| BOX64 preset=performance (BIGBLOCK=1, max speed — Winlator 'Performance')"
    ;;
  compatibility)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=0
    echo "[nxprobe] features| BOX64 preset=compatibility (STRONGMEM=1 — Winlator 'Compatibility')"
    ;;
  stability)
    export BOX64_DYNAREC_BIGBLOCK=0 BOX64_DYNAREC_STRONGMEM=1 BOX64_DYNAREC_SAFE_STRONGMEM=1 BOX64_DYNAREC_MMAP=1
    echo "[nxprobe] features| BOX64 preset=stability (SAFE_STRONGMEM=1 — Winlator 'Stability', Unity engines)"
    ;;
esac

# ---- 3. container env vars (ENV_* passthrough) ------------------------------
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
             echo "[nxprobe] features| env $NXFN=$NXFV" ;;
        esac
      ;;
    esac
  done < "$NXF_INI"
fi

# ---- 4. registry graphics knobs (only when set — each is one wine reg add) --
nx_reg() {
  if [ -n "$1" ] && [ -n "$2" ] && [ -n "$3" ] && [ -n "$4" ]; then
    "$5" "$6" reg add "$1" /v "$2" /t "$3" /d "$4" /f >"$NXROM/.nxreg.out" 2>&1 \
      && echo "[nxprobe] features| reg $2=$4" \
      || echo "[nxprobe] features| reg $2 FAILED (see /nexusrom/.nxreg.out)"
  fi
}
[ -n "$nx_csmt" ] && nx_reg 'HKCU\Software\Wine\Direct3D' CSMT REG_DWORD "$nx_csmt" "${3:-}" "${1:-}"
[ -n "$nx_vmem" ] && nx_reg 'HKCU\Software\Wine\Direct3D' VideoMemorySize REG_SZ "$nx_vmem" "${3:-}" "${1:-}"
[ -n "$nx_dpi" ]  && nx_reg 'HKCU\Control Panel\Desktop'  LogPixels REG_DWORD "$nx_dpi"  "${3:-}" "${1:-}"

# ---- 5. My Games desktop folder (Winlator shortcut layer) -------------------
if [ "$nx_mygames" != "0" ] && [ -d "$NXROM/Imported" ]; then
  NXGAMES="${WINEPREFIX:-/wineprefix}/drive_c/users/root/Desktop/My Games"
  mkdir -p "$NXGAMES" 2>/dev/null
  NXGCOUNT=0
  for NXEXE in "$NXROM"/Imported/*.exe "$NXROM"/Imported/*/*.exe; do
    [ -f "$NXEXE" ] || continue
    NXBASE="${NXEXE##*/}"
    NXREL="${NXEXE#"$NXROM"/}"
    NXWIN="Z:\\nexusrom\\${NXREL//\//\\}"
    printf '@start "" "%s"\r\n' "$NXWIN" > "$NXGAMES/${NXBASE%.exe}.bat" 2>/dev/null
    NXGCOUNT=$((NXGCOUNT+1))
  done
  printf 'One .bat per exe found in Z:\\nexusrom\\Imported (phone: Android/data/com.nexus.gamehub/files/roms/pc/Imported).\r\nDouble-click to launch in this desktop session.\r\n' > "$NXGAMES/READ ME.txt" 2>/dev/null
  echo "[nxprobe] features| My Games folder on the Windows desktop: $NXGCOUNT launcher(s) for Z:\\nexusrom\\Imported"
fi

# ---- 6. user-supplied DXVK install (pack is fixed; bring your own DXVK) -----
NXDXVK=0
for NXDLL in d3d9 d3d10core d3d11 dxgi; do
  if [ -s "$NXPC/dxvk/$NXDLL.dll" ]; then
    if cat "$NXPC/dxvk/$NXDLL.dll" > "${WINEPREFIX:-/wineprefix}/drive_c/windows/system32/$NXDLL.dll" 2>/dev/null \
       && [ -s "${WINEPREFIX:-/wineprefix}/drive_c/windows/system32/$NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "$NXDLL" REG_SZ native "${3:-}" "${1:-}"
      NXDXVK=$((NXDXVK+1))
    fi
  fi
  if [ -s "$NXPC/dxvk/x86/$NXDLL.dll" ] && [ -d "${WINEPREFIX:-/wineprefix}/drive_c/windows/syswow64" ]; then
    if cat "$NXPC/dxvk/x86/$NXDLL.dll" > "${WINEPREFIX:-/wineprefix}/drive_c/windows/syswow64/$NXDLL.dll" 2>/dev/null \
       && [ -s "${WINEPREFIX:-/wineprefix}/drive_c/windows/syswow64/$NXDLL.dll" ]; then
      nx_reg 'HKCU\Software\Wine\DllOverrides' "$NXDLL" REG_SZ native,builtin "${3:-}" "${1:-}"
      NXDXVK=$((NXDXVK+1))
    fi
  fi
done
[ "$NXDXVK" -gt 0 ] && echo "[nxprobe] features| DXVK: $NXDXVK DLL(s) installed from D:/NexusPC/dxvk into the prefix with native overrides"

# ---- 7. startup.bat hook (runs after the desktop is up) ---------------------
if [ "$nx_startup_off" != "1" ]; then
  if [ -f "$NXPC/nx-startup.bat" ]; then
    NXF_STARTUP='D:\NexusPC\nx-startup.bat'
    NXF_STARTUP_SRC=phone-storage
  elif [ -f "$NXROM/nx-startup.bat" ]; then
    NXF_STARTUP='Z:\nexusrom\nx-startup.bat'
    NXF_STARTUP_SRC=roms-dir
  fi
fi
[ -n "$NXF_STARTUP" ] && echo "[nxprobe] features| startup hook armed: $NXF_STARTUP ($NXF_STARTUP_SRC) — runs after the desktop comes up"

echo "[nxprobe] features| winlator-parity feature script done (preset=${nx_preset:-default} env=${NXF_INI:+loaded} mygames=${nx_mygames:-on} dxvk=$NXDXVK startup=${NXF_STARTUP:+armed})"
