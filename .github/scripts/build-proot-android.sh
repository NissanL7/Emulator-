#!/bin/bash
# Builds a self-contained Android (bionic) arm64 proot:
#   <out>/proot + <out>/libexec/proot/{loader,loader32}
#
# Source: the ACTIVELY MAINTAINED termux/proot fork (the build that powers
# proot-distro on modern Android 15/16 kernels), pinned to the exact version
# termux-packages ships, verified against the sha256 termux-packages publishes.
# talloc is compiled statically so the binary needs no external libs.
#
# WHY (rounds 23-25): the previously shipped proot build
# (green-green-avk/build-proot-android, dormant since mid-2023) predates
# modern Android kernel ptrace hardening. On an Android 16 device its
# syscall-number rewrite path fails and its fallback LEAKS -ENOSYS into the
# tracee: every traced chdir (wine prefix init!) and every child execve dies
# with "Function not implemented" while the path translation itself is
# perfectly healthy (device-proven with a full PROOT_VERBOSE=2 bisect,
# screenshots 20261204-2148/2253-2255). Termux's fork carries the fixes that
# make proot-distro work on these kernels.
#
# Output layout matches the proot-android-arm64 CI artifact and the pack
# layout the app expects (loader resolved at <proot dir>/../libexec/proot).
set -euo pipefail
shopt -s nullglob

OUT_DIR="${1:?usage: build-proot-android.sh <out-dir>}"
PROOT_V='5.1.107.104'
# sha256 of https://github.com/termux/proot/archive/v5.1.107.104.zip — pinned
# by termux-packages (packages/proot/build.sh).
PROOT_SHA256='7d4886c519b743afcdb30a0b796038c7bf58ecd3447e9edb517062ba3ca15de8'
TALLOC_V='2.5.0'   # the talloc version termux-packages pairs with this proot
TALLOC_SHA256='912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007' # packages/libtalloc/build.sh
ARCH='aarch64'
# API 24: termux's build floor. API 21 (ggavk's ancient floor) lacks bionic
# seekdir/telldir — the proot build fails to link on it. The app's minSdk is 26.
API=24

# talloc's waf configure script has a `#!/usr/bin/env python` shebang — modern
# runners ship only python3. Shim it onto the PATH.
PYDIR="$(dirname "$(command -v python3)")"
if [ ! -x "$PYDIR/python" ]; then
  SHIM_DIR="$(mktemp -d /tmp/pyshim.XXXXXX)"
  ln -s "$(command -v python3)" "$SHIM_DIR/python"
  PATH="$SHIM_DIR:$PATH"
  export PATH
fi

BASE_DIR="$(mktemp -d /tmp/prootbuild.XXXXXX)"
BUILD_DIR="$BASE_DIR/build"
mkdir -p "$BUILD_DIR"
cleanup() { rm -rf "$BASE_DIR"; }
trap cleanup EXIT

# --- NDK toolchain (runner-provided) ---
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
if [ -z "$NDK" ]; then
  NDK="$(ls -d "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[ -n "$NDK" ] || { echo "::error::Android NDK not found (set ANDROID_NDK_LATEST_HOME)"; exit 1; }
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-$(uname -m)"
CC="$TOOLCHAIN/bin/$ARCH-linux-android$API-clang"
AR="$TOOLCHAIN/bin/llvm-ar"
RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
CXX="$TOOLCHAIN/bin/$ARCH-linux-android$API-clang++"
STRIP="$TOOLCHAIN/bin/llvm-strip"
test -x "$CC" || { echo "::error::NDK clang not found at $CC"; exit 1; }
export CC AR RANLIB CXX

INSTALL_ROOT="$BUILD_DIR/root-$ARCH/root"
STATIC_ROOT="$BUILD_DIR/static-$ARCH/root"

# --- talloc (static) ---
# EXACTLY termux-packages' own libtalloc build recipe (packages/libtalloc/
# build.sh): their cross-answers list, their configure flags, and their
# bin/default/talloc*.o static-archive step — proven for talloc 2.5.0 on
# Android cross-compiles. Fallback: direct single-file compile with
# -Ilib/replace (talloc.c includes replace.h from the samba replace tree).
cd "$BUILD_DIR"
wget -O talloc.tar.gz "https://www.samba.org/ftp/talloc/talloc-$TALLOC_V.tar.gz" \
  || { echo "::error::talloc download failed"; exit 1; }
echo "$TALLOC_SHA256  talloc.tar.gz" | sha256sum -c - >/dev/null
tar xzf talloc.tar.gz
mkdir -p "$STATIC_ROOT/include" "$STATIC_ROOT/lib"
TALLOC_OK=false
# The waf run may exit nonzero on its TEST programs (bionic lacks some symbols
# they link; modern clang errors on implicit decls) while talloc.o itself built
# fine — harvest the objects regardless of the waf exit code.
(
  cd "talloc-$TALLOC_V"
  cat > cross-answers.txt <<'ANSWERS'
Checking uname sysname type: "Linux"
Checking uname machine type: "dontcare"
Checking uname release type: "dontcare"
Checking uname version type: "dontcare"
Checking simple C program: OK
building library support: OK
Checking for large file support: OK
Checking for -D_FILE_OFFSET_BITS=64: OK
Checking for WORDS_BIGENDIAN: OK
Checking for C99 vsnprintf: OK
Checking for HAVE_SECURE_MKSTEMP: OK
rpath library support: OK
-Wl,--version-script support: FAIL
Checking correct behavior of strtoll: OK
Checking correct behavior of strptime: OK
Checking for HAVE_IFACE_GETIFADDRS: OK
Checking for HAVE_IFACE_IFCONF: OK
Checking for HAVE_IFACE_IFREQ: OK
Checking getconf LFS_CFLAGS: OK
Checking for large file support without additional flags: OK
Checking for working strptime: OK
Checking for HAVE_SHARED_MMAP: OK
Checking for HAVE_MREMAP: OK
Checking for HAVE_INCOHERENT_MMAP: OK
Checking getconf large file support flags work: OK
ANSWERS
  # ggavk's proven single-invocation style: `configure build` configures AND
  # builds in the same waf env (CC from the environment), so the build phase
  # reuses the cross compiler instead of re-probing for 'gcc' in PATH.
  # ./configure is samba's SH wrapper that execs `python .../waf` — the python
  # shim (PATH) makes that work on runners without `python`.
  # replace.h demands __STDC_WANT_LIB_EXT1__; modern NDK clang treats implicit
  # function declarations as ERRORS (samba's test programs rely on warnings).
  CFLAGS="-D__STDC_WANT_LIB_EXT1__=1 -Wno-error=implicit-function-declaration -Wno-error=deprecated-declarations" \
    ./configure build --prefix="$STATIC_ROOT/root" \
    --disable-rpath \
    --disable-python \
    --cross-compile \
    --cross-answers=cross-answers.txt
) || true
OBJS="$(ls "talloc-$TALLOC_V/bin/default"/talloc*.o 2>/dev/null | head -8)"
if [ -n "$OBJS" ]; then
  # shellcheck disable=SC2086 — intentional word splitting of object paths
  "$AR" rcu "$STATIC_ROOT/lib/libtalloc.a" $OBJS && TALLOC_OK=true
fi
if [ "$TALLOC_OK" != true ]; then
  echo "::warning::talloc waf build failed — falling back to the direct single-file compile"
  (
    cd "talloc-$TALLOC_V"
    # talloc.c -> lib/replace/replace.h includes "config.h" unconditionally:
    # reuse the waf-generated one when it exists, else a minimal stub.
    if [ ! -f config.h ]; then
      cp -f bin/default/config.h . 2>/dev/null || cat > config.h <<'CONF'
#define _GNU_SOURCE 1
#define HAVE_VA_COPY 1
#define HAVE___VA_COPY 1
#define HAVE_SECURE_MKSTEMP 1
CONF
    fi
    "$CC" -O2 -I. -Ilib/replace -D_GNU_SOURCE -D__STDC_WANT_LIB_EXT1__=1 -c talloc.c -o "$BUILD_DIR/talloc-static.o"
  ) && "$AR" rcs "$STATIC_ROOT/lib/libtalloc.a" "$BUILD_DIR/talloc-static.o" && TALLOC_OK=true
fi
[ "$TALLOC_OK" = true ] || { echo "::error::talloc static library could not be built"; exit 1; }
cp -f "talloc-$TALLOC_V/talloc.h" "$STATIC_ROOT/include"
"$AR" t "$STATIC_ROOT/lib/libtalloc.a" >/dev/null  # sanity: archive is real

# --- proot (termux fork, unbundled loader layout identical to the app's) ---
cd "$BUILD_DIR"
wget -O proot-src.zip "https://github.com/termux/proot/archive/refs/tags/v$PROOT_V.zip" \
  || { echo "::error::proot source download failed"; exit 1; }
echo "$PROOT_SHA256  proot-src.zip" | sha256sum -c - >/dev/null
unzip -q proot-src.zip
PROOT_DIR="$(find . -maxdepth 1 -type d -name 'proot-*' | sort | tail -1)"
test -n "$PROOT_DIR" || { echo "::error::proot source dir not found after unzip"; exit 1; }
cd "$PROOT_DIR/src"
export CFLAGS="-I$STATIC_ROOT/include -DARG_MAX=131072 -DVERSION='\"$PROOT_V\"' -Wno-error=implicit-function-declaration -Wno-error=deprecated-declarations"
export LDFLAGS="-L$STATIC_ROOT/lib"
export PROOT_UNBUNDLE_LOADER='../libexec/proot'
make distclean >/dev/null 2>&1 || true
make V=1 "PREFIX=$INSTALL_ROOT" install

# --- assemble + strip + gates ---
# The install rule writes the loader relative to the make CWD
# (<source>/../libexec/proot) and the binary into PREFIX/bin — collect both.
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/libexec/proot"
test -f "$INSTALL_ROOT/bin/proot" || { echo "::error::proot binary was not installed"; exit 1; }
cp -f "$INSTALL_ROOT/bin/proot" "$OUT_DIR/proot"
LOADER="$(find "$BUILD_DIR/proot-$PROOT_V" -type f -path '*libexec/proot/loader' | head -1)"
LOADER32="$(find "$BUILD_DIR/proot-$PROOT_V" -type f -path '*libexec/proot/loader32' | head -1)"
test -n "$LOADER" || { echo "::error::loader not found after install"; exit 1; }
test -n "$LOADER32" || { echo "::error::loader32 not found after install"; exit 1; }
cp -f "$LOADER" "$LOADER32" "$OUT_DIR/libexec/proot/"
for FN in "$OUT_DIR/proot" "$OUT_DIR/libexec/proot/"*; do
  "$STRIP" "$FN" || true
done
for FN in "$OUT_DIR/proot" "$OUT_DIR/libexec/proot/loader" "$OUT_DIR/libexec/proot/loader32"; do
  test -f "$FN" || { echo "::error::$FN missing after build — the loader layout must match <proot dir>/../libexec/proot"; exit 1; }
  head -c4 "$FN" | od -An -tx1 | grep -q "7f 45 4c 46" || { echo "::error::$FN is not an ELF"; exit 1; }
done
echo "=== built (termux/proot v$PROOT_V + talloc $TALLOC_V static) ==="
ls -la "$OUT_DIR" "$OUT_DIR/libexec/proot"
