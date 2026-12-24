#!/bin/sh
# Reproducible UI release: build, package, then run the independent verifier.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
VERSION=${VERSION:-6.6.4}
export VERSION
JAVA_HOME=${JAVA_HOME:-$HOME/.dsh/workspaces/incoming/.tools/ghidra/jdk21-bionic}
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
export LD_LIBRARY_PATH="$JAVA_HOME/lib:$JAVA_HOME/lib/extra:${PREFIX:-$HOME/../usr}/lib:${LD_LIBRARY_PATH:-}"
: "${D8_JAR:=$HOME/android-sdk/cmdline-tools/latest/lib/r8.jar}"
: "${ANDROID_JAR:=$HOME/android-sdk/platforms/android-34/android.jar}"
: "${SYSROOT:=$HOME/.dsh/workspaces/incoming/.tools/ndk-sysroot}"
export D8_JAR ANDROID_JAR SYSROOT

[ -x "$JAVA_HOME/bin/javac" ] || { echo "missing javac: $JAVA_HOME/bin/javac" >&2; exit 2; }
[ -f "$D8_JAR" ] || { echo "missing D8_JAR: $D8_JAR" >&2; exit 2; }
[ -f "$ANDROID_JAR" ] || { echo "missing ANDROID_JAR: $ANDROID_JAR" >&2; exit 2; }
[ -d "$SYSROOT" ] || { echo "missing SYSROOT: $SYSROOT" >&2; exit 2; }

# The release version is deliberately checked, not silently rewritten.
python3 "$ROOT/tools/verify_ui.py" --root "$ROOT" --version "$VERSION" --preflight
sh "$ROOT/build.sh"

sh "$ROOT/package.sh"
sh "$ROOT/source-package.sh"
mkdir -p "$ROOT/产出"
cp -f "$ROOT/dist/沉浸播放-${VERSION}.levipack" "$ROOT/产出/"
cp -f "$ROOT/dist/沉浸播放-${VERSION}-src.tar.gz" "$ROOT/产出/"
