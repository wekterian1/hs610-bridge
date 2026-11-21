#!/data/data/com.termux/files/usr/bin/bash
# ---------------------------------------------------------------------------
# Builds the JNI stub and the debug APK from *plain Termux*.
#
# Why a separate entry point: the tree lives inside the PRoot Debian rootfs so
# Aider/hx can edit it there, but neither toolchain can run inside that rootfs:
#   * Termux clang re-execs itself with -cc1, and PRoot's ptrace layer rejects
#     the resulting exec ("proot error: unknown option '-cc1'").
#   * Termux aapt2's ELF interpreter is /system/bin/linker64, which
#     proot-distro does not bind by default.
# Termux itself can read and write the rootfs, so we build from here.
#
# usage: bash scripts/termux-build.sh
#        PROJECT_DIR=/path/to/repo bash scripts/termux-build.sh
# ---------------------------------------------------------------------------
set -euo pipefail

PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"

# --- refuse to run inside PRoot -------------------------------------------
if [[ -n "${PROOT_TMP_DIR:-}${PROOT_LOADER:-}${PROOT_NO_SECCOMP:-}" ]]; then
    echo "error: run this from plain Termux, not from the PRoot Debian shell" >&2
    exit 1
fi
# proot-distro does not always export the variables above, and the rootfs has
# no /system mount. Plain Termux always sees /system.
if [[ ! -e /system/build.prop ]]; then
    echo "error: /system/build.prop is not visible, so this is not plain Termux." >&2
    echo "       (the previous run looked for the SDK under /root, a PRoot home," >&2
    echo "       which is why android.jar appeared to be missing)" >&2
    exit 1
fi

# --- toolchain checks ------------------------------------------------------
if ! command -v clang >/dev/null 2>&1; then
    echo "error: clang not found; run: pkg install clang" >&2
    exit 1
fi
if [[ -z "${JAVA_HOME:-}" && -d "$PREFIX/opt/openjdk" ]]; then
    export JAVA_HOME="$PREFIX/opt/openjdk"
fi
if ! command -v java >/dev/null 2>&1; then
    echo "error: java not found; run: pkg install openjdk-17" >&2
    exit 1
fi
GRADLE_BIN="${GRADLE_BIN:-$(command -v gradle || true)}"
if [[ -z "$GRADLE_BIN" ]]; then
    echo "error: gradle not found; run: pkg install gradle" >&2
    echo "       or set GRADLE_BIN=/path/to/gradle" >&2
    exit 1
fi

# --- locate the project inside the Debian rootfs ---------------------------
ROOTFS="${PREFIX}/var/lib/proot-distro/installed-rootfs/debian"
PROJECT_DIR="${PROJECT_DIR:-$ROOTFS/root}"
if [[ ! -f "$PROJECT_DIR/settings.gradle.kts" ]]; then
    echo "error: no settings.gradle.kts under $PROJECT_DIR" >&2
    echo "hint : set PROJECT_DIR=/path/to/repo" >&2
    if [[ -d "$ROOTFS" ]]; then
        echo "hint : candidates found:" >&2
        find "$ROOTFS" -maxdepth 5 -name settings.gradle.kts -print 2>/dev/null >&2 || true
    fi
    exit 1
fi

# --- Android SDK: the single real dependency is platforms/android-34 ------
SDK_DIR="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-${HOME}/android-sdk}}"
ANDROID_JAR="$SDK_DIR/platforms/android-34/android.jar"
if [[ ! -f "$ANDROID_JAR" ]]; then
    echo "error: missing $ANDROID_JAR" >&2
    echo "hint : curl -LO https://dl.google.com/android/repository/platform-34_r03.zip" >&2
    echo "       unzip platform-34_r03.zip -d $SDK_DIR/platforms/" >&2
    exit 1
fi

# --- AGP insists on a build-tools revision existing; give it a thin shim --
# Only the aarch64 Termux binaries actually run here; the rest of build-tools
# is pure JVM code that AGP ships itself.
BT_DIR="$SDK_DIR/build-tools/34.0.0"
mkdir -p "$BT_DIR"
printf 'Pkg.Revision=34.0.0\n' > "$BT_DIR/source.properties"
for tool in aapt2 aidl zipalign apksigner; do
    if [[ ! -e "$BT_DIR/$tool" && -x "$PREFIX/bin/$tool" ]]; then
        ln -sf "$PREFIX/bin/$tool" "$BT_DIR/$tool"
    fi
done
for tool in aapt2 aidl; do
    if [[ ! -x "$BT_DIR/$tool" ]]; then
        echo "error: $tool missing from both Termux and $BT_DIR" >&2
        echo "hint : pkg install aapt2    (aidl: pkg install aidl, or drop" >&2
        echo "       buildFeatures { aidl = true } until task 8)" >&2
        exit 1
    fi
done

export ANDROID_HOME="$SDK_DIR"
export ANDROID_SDK_ROOT="$SDK_DIR"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle-home}"
printf 'sdk.dir=%s\n' "$SDK_DIR" > "$PROJECT_DIR/local.properties"

echo "project : $PROJECT_DIR"
echo "sdk     : $SDK_DIR"
echo "gradle  : $GRADLE_BIN"
echo "java    : $(command -v java)"

# --- 1. native ------------------------------------------------------------
bash "$PROJECT_DIR/scripts/build-native.sh"

# --- 2. apk ---------------------------------------------------------------
cd "$PROJECT_DIR"
"$GRADLE_BIN" assembleDebug

echo
echo "apk:"
find "$PROJECT_DIR/app/build/outputs/apk" -name '*.apk' -print
