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

OUT_DIR="${1:?usage: build-proot-android.sh <out-dir>}"
# absolute OUT_DIR: the script cd's around ($BUILD_DIR, source dirs) and its
# EXIT trap deletes $BASE_DIR — a relative out-dir would be created relative to
# the CWD at write time and swept by the cleanup.
mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"
PROOT_V='5.1.107.104'
# sha256 of https://github.com/termux/proot/archive/v5.1.107.104.zip — pinned
# by termux-packages (packages/proot/build.sh).
PROOT_SHA256='7d4886c519b743afcdb30a0b796038c7bf58ecd3447e9edb517062ba3ca15de8'
TALLOC_V='2.1.14'  # links standalone (no lib/replace shims); ggavk's pinned version
TALLOC_SHA256='912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007' # packages/libtalloc/build.sh
ARCH='aarch64'
# API 24: termux's build floor. API 21 (ggavk's ancient floor) lacks bionic
# seekdir/telldir — the proot build fails to link on it. The app's minSdk is 26.
API=24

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

# --- talloc (static) — the EXACT green-green-avk/build-proot-android recipe ---
# talloc 2.1.14: links STANDALONE (no lib/replace shims — newer talloc needs
# them, 2.1.14 does not; proot uses only the ancient core API). waf
# cross-answers, `configure build`, then ar bin/default/talloc*.o. Requires a
# python <3.12 runner (ubuntu-22.04) for the old waf; a mock pkg-config on
# PATH covers its cross-compile probing.
cd "$BUILD_DIR"
wget -O talloc.tar.gz "https://download.samba.org/pub/talloc/talloc-$TALLOC_V.tar.gz" \
  || { echo "::error::talloc download failed"; exit 1; }
tar xzf talloc.tar.gz
mkdir -p "$STATIC_ROOT/include" "$STATIC_ROOT/lib" "$BASE_DIR/target-mock-bin"
printf '#!/bin/sh\nexit 0\n' > "$BASE_DIR/target-mock-bin/pkg-config"
chmod +x "$BASE_DIR/target-mock-bin/pkg-config"
(
  cd "talloc-$TALLOC_V"
  cat > cross-answers.txt <<'ANSWERS'
Checking uname sysname type: "Linux"
Checking uname machine type: "dontcare"
Checking uname release type: "dontcare"
Checking uname version type: "dontcare"
Checking simple C program: OK
rpath library support: OK
-Wl,--version-script support: FAIL
Checking getconf LFS_CFLAGS: OK
Checking for large file support without additional flags: OK
Checking for -D_FILE_OFFSET_BITS=64: OK
Checking for -D_LARGE_FILES: OK
Checking correct behavior of strtoll: OK
Checking for working strptime: OK
Checking for C99 vsnprintf: OK
Checking for HAVE_SHARED_MMAP: OK
Checking for HAVE_MREMAP: OK
Checking for HAVE_INCOHERENT_MMAP: OK
Checking for HAVE_SECURE_MKSTEMP: OK
Checking getconf large file support flags work: OK
Checking for HAVE_IFACE_IFCONF: FAIL
Checking for HAVE_IFACE_IFREQ: FAIL
Checking for HAVE_IFACE_AIX: FAIL
Checking for HAVE_IFACE_GETIFADDRS: FAIL
Checking for member sin6_len in struct sockaddr_in6: FAIL
Checking for HAVE_UNIXSOCKET: OK
Checking for declaration of getpwent_r: FAIL
Checking for declaration of getpwent_r (as enum): FAIL
Checking for declaration of getgrent_r: FAIL
Checking for declaration of getgrent_r (as enum): FAIL
Checking for strerror_r: OK
Checking for XSI (rather than GNU) prototype for strerror_r: FAIL
Checking for prctl syscall: OK
Checking for O_DIRECT flag to open(2): FAIL
Checking for IPV6_V6ONLY in linux/in6.h: FAIL
Checking whether we have ucontext_t: OK
Checking for __sync_fetch_and_add compiler builtin: OK
Checking for atomic_add_32 compiler builtin: FAIL
Checking for fallthrough attribute: OK
Checking for posix_fallocate-capable libc: FAIL
Checking whether we can use SO_PEERCRED to get socket credentials: FAIL
Checking whether xattr interface takes additional options: FAIL
Checking for tirpc rpc headers in default system path: FAIL
Checking for rpc/rpc.h: FAIL
ANSWERS
  PATH="$BASE_DIR/target-mock-bin:$PATH" \
  CFLAGS="-Wno-error=implicit-function-declaration -Wno-error=deprecated-declarations" \
    ./configure build --prefix="$INSTALL_ROOT" \
    --disable-rpath --disable-python \
    --cross-compile --cross-answers=cross-answers.txt
) || true   # waf exits nonzero when answers run out; the harvest decides
WAF_EXIT=$?
echo "talloc waf-exit: $WAF_EXIT"
echo "talloc objects found: $(find "talloc-$TALLOC_V" -name 'talloc*.o' 2>/dev/null | tr '\n' ' ')"
OBJS="$(ls "talloc-$TALLOC_V/bin/default"/talloc*.o 2>/dev/null | head -8)"
echo "talloc harvest: OBJS=[$OBJS] AR=$AR STATIC_ROOT=$STATIC_ROOT"
if [ -n "$OBJS" ]; then
  # shellcheck disable=SC2086 — intentional word splitting of object paths
  "$AR" rcu "$STATIC_ROOT/lib/libtalloc.a" $OBJS
fi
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
cp -f "$LOADER" "$OUT_DIR/libexec/proot/"
# loader32 is optional: aarch64-only builds may ship no m32 loader
if [ -n "$LOADER32" ]; then cp -f "$LOADER32" "$OUT_DIR/libexec/proot/"; fi
for FN in "$OUT_DIR/proot" "$OUT_DIR/libexec/proot/"*; do
  "$STRIP" "$FN" || true
done
for FN in "$OUT_DIR/proot" "$OUT_DIR/libexec/proot/loader"; do
  test -f "$FN" || { echo "::error::$FN missing after build — the loader layout must match <proot dir>/../libexec/proot"; exit 1; }
  head -c4 "$FN" | od -An -tx1 | grep -q "7f 45 4c 46" || { echo "::error::$FN is not an ELF"; exit 1; }
done
if [ -f "$OUT_DIR/libexec/proot/loader32" ]; then
  head -c4 "$OUT_DIR/libexec/proot/loader32" | od -An -tx1 | grep -q "7f 45 4c 46" \
    || { echo "::error::loader32 is not an ELF"; exit 1; }
fi
echo "=== built (termux/proot v$PROOT_V + talloc $TALLOC_V static) ==="
ls -la "$OUT_DIR" "$OUT_DIR/libexec/proot"
