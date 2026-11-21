#!/usr/bin/env bash
# Builds app/src/main/cpp/native-lib.cpp and uinput_stylus.c for arm64 Android using Termux clang.
# The Android NDK ships only linux-x86_64 host tools, so CMake cannot run here.
# Run this from a *Termux* session (not PRoot).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC_CPP="${SRC_CPP:-${SRC:-$ROOT/app/src/main/cpp/native-lib.cpp}}"
SRC_UINPUT="${SRC_UINPUT:-$ROOT/app/src/main/cpp/uinput_stylus.c}"
SRC_DAEMON="${SRC_DAEMON:-$ROOT/app/src/main/cpp/uinput_daemon.c}"
SRCS=("$SRC_CPP" "$SRC_UINPUT")
OUT_DIR="${OUT_DIR:-$ROOT/app/src/main/jniLibs/arm64-v8a}"
OUT="${OUT:-$OUT_DIR/libhs610_bridge.so}"
OUT_DAEMON="${OUT_DAEMON:-$OUT_DIR/libhs610_uinputd.so}"
CLANG="${CLANG:-${PREFIX:-/data/data/com.termux/files/usr}/bin/clang}"
API="${API:-29}"

echo "root   : $ROOT"
echo "sources: ${SRCS[*]}"
echo "daemon : $SRC_DAEMON"
echo "output : $OUT"
echo "daemon out: $OUT_DAEMON"
echo "clang  : $CLANG"
echo "api    : $API"

# Termux clang re-execs itself with -cc1; PRoot intercepts that exec and dies
# with "proot error: unknown option '-cc1'". Refuse early with a usable hint.
if [[ -n "${PROOT_TMP_DIR:-}${PROOT_LOADER:-}${PROOT_NO_SECCOMP:-}" ]]; then
    echo "error: running inside PRoot; Termux clang cannot perform its own" >&2
    echo "       -cc1 re-exec under ptrace. Run this from plain Termux:" >&2
    echo "       cd /data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/debian/root" >&2
    echo "       bash scripts/build-native.sh" >&2
    exit 1
fi

for src_file in "${SRCS[@]}" "$SRC_DAEMON"; do
    if [[ ! -f "$src_file" ]]; then
        echo "error: native source not found: $src_file" >&2
        if [[ -f "$ROOT/native-lib.cpp" ]]; then
            echo "hint : found a stray native-lib.cpp at $ROOT/native-lib.cpp" >&2
            echo "       run: mkdir -p app/src/main/cpp && mv native-lib.cpp app/src/main/cpp/" >&2
        else
            echo "hint : expected layout is app/src/main/cpp/{native-lib.cpp,uinput_stylus.c,uinput_daemon.c}" >&2
        fi
        exit 1
    fi
done

if [[ ! -x "$CLANG" ]]; then
    echo "error: clang is not executable: $CLANG" >&2
    echo "hint : run this from Termux, or set CLANG=/path/to/clang" >&2
    exit 1
fi

mkdir -p "$OUT_DIR"

CFLAGS=(
  --target="aarch64-linux-android${API}"
  -fPIC -shared -O2 -Wall -Wextra
  -Wl,-soname,libhs610_bridge.so
)

# Termux ships no per-API Android sysroot, so crtbegin_so.o/crtend_so.o are
# frequently missing for this target. Retry with -nostdlib -lc (for libc
# symbols used by uinput_stylus.c) when crt objects are absent.
if "$CLANG" "${CFLAGS[@]}" -o "$OUT" "${SRCS[@]}" 2>"$OUT_DIR/.link.log"; then
    echo "link mode: default sysroot"
else
    echo "note: default link failed, retrying with -nostdlib -lc" >&2
    sed -n '1,15p' "$OUT_DIR/.link.log" >&2 || true
    if "$CLANG" "${CFLAGS[@]}" -nostdlib -lc -o "$OUT" "${SRCS[@]}"; then
        echo "link mode: -nostdlib -lc (no crt objects for this target)"
    elif "$CLANG" "${CFLAGS[@]}" -nostdlib -o "$OUT" "${SRCS[@]}"; then
        echo "link mode: -nostdlib (no crt objects for this target)"
    else
        echo "error: clang failed for all link modes (see above)" >&2
        exit 1
    fi
fi
rm -f "$OUT_DIR/.link.log"

DAEMON_CFLAGS=(
  --target="aarch64-linux-android${API}"
  -fPIE -pie -O2 -Wall -Wextra
)
if ! "$CLANG" "${DAEMON_CFLAGS[@]}" -o "$OUT_DAEMON" "$SRC_DAEMON"; then
    echo "error: clang failed to build uinput daemon ($OUT_DAEMON)" >&2
    exit 1
fi

if command -v file >/dev/null 2>&1; then
    file "$OUT"
    file "$OUT_DAEMON"
else
    echo "built: $OUT"
    echo "built: $OUT_DAEMON"
fi
