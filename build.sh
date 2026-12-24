#!/bin/sh
# 6.6.4: Nightdeck UI templates + Java backend + native host
set -eu
ROOT=$(cd "$(dirname "$0")" && pwd)
if [ -n "${JAVA_HOME:-}" ]; then JAVAC="$JAVA_HOME/bin/javac"; JAVA="$JAVA_HOME/bin/java"; JAR="$JAVA_HOME/bin/jar"; else JAVAC=javac; JAVA=java; JAR=jar; fi
D8_JAR=${D8_JAR:?set D8_JAR to r8.jar}
ANDROID_JAR=${ANDROID_JAR:?set ANDROID_JAR to android.jar}
SYSROOT=${SYSROOT:-${NDK_SYSROOT:-}}
if [ -z "$SYSROOT" ]; then echo "set SYSROOT/NDK_SYSROOT" >&2; exit 1; fi
UI_CLASSES=$ROOT/deps/ui-classes.jar
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH"
export LC_ALL=C
cd "$ROOT"
export PYTHONUTF8=1
VERSION=${VERSION:-6.6.4}
WEBKIT="$ROOT/deps/androidx-webkit.jar"
PRELOADER=${PRELOADER:-$ROOT/deps/preloader}
FMT=${FMT:-$ROOT/deps/fmt}
CC=${CC:-clang++}
STRIP=${STRIP:-llvm-strip}
TARGET=${TARGET:-aarch64-linux-android26}
# Refresh the native UI dex + its class jar before compiling the Java backend.
sh "$ROOT/tools/build_ui_dex.sh"
rm -rf "$ROOT/build/classes" "$ROOT/build/dex" "$ROOT/build/stubs"
mkdir -p "$ROOT/build/classes" "$ROOT/build/dex" "$ROOT/build/stubs" "$ROOT/dist"
"$JAVAC" -encoding UTF-8 --release 8 -Xlint:-options -d "$ROOT/build/stubs" \
  "$ROOT/src/java/org/json/JSONObject.java" "$ROOT/src/java/org/json/JSONArray.java"
"$JAR" cf "$ROOT/build/stubs.jar" -C "$ROOT/build/stubs" .
"$JAVAC" -encoding UTF-8 --release 8 -Xlint:-options -classpath "$ANDROID_JAR:$UI_CLASSES:$WEBKIT:$ROOT/build/stubs" \
  -d "$ROOT/build/classes" \
  $(find src/java/com/immersive/rewrite -name '*.java' | sort)
"$JAVA" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --release --lib "$ANDROID_JAR" --lib "$ROOT/build/stubs.jar" --min-api 26 \
  --output "$ROOT/build/dex" "$WEBKIT" \
  $(find build/classes/com/immersive/rewrite -name '*.class' | sort)
cp -f "$ROOT/build/dex/classes.dex" "$ROOT/dist/classes.dex"
set --
if "$CC" --help-hidden 2>&1 | grep -q -- '-fno-termux-rpath'; then set -- -fno-termux-rpath; fi
"$CC" "$@" --target="$TARGET" --sysroot="$SYSROOT" -std=c++20 -Os -fPIC \
  -ffile-prefix-map="$ROOT"=. -ffile-prefix-map="$SYSROOT"=ndk \
  -fvisibility=hidden -fexceptions -DFMT_HEADER_ONLY=1 \
  -I "$PRELOADER/include" -I "$FMT/include" -I "$ROOT/src" -I "$ROOT" \
  -isystem "$SYSROOT/usr/include/c++/v1" -nostdinc++ -nostdlib++ -shared \
  -Wl,-z,defs -Wl,-soname,libmusicmod.so -Wl,--build-id=none -Wl,-z,noexecstack -Wl,--gc-sections \
  -Wl,--exclude-libs,ALL -o "$ROOT/dist/libmusicmod.so" \
  "$ROOT/src/host.cpp" "$ROOT/src/JavaBridge.cpp" \
  "$ROOT/src/WorldMesh.cpp" "$ROOT/src/FontPick.cpp" \
  "$SYSROOT/usr/lib/aarch64-linux-android/libc++_static.a" \
  "$SYSROOT/usr/lib/aarch64-linux-android/libc++abi.a" \
  "$SYSROOT/usr/lib/aarch64-linux-android/libunwind.a" \
  -L"$PRELOADER/lib" -Wl,--no-as-needed -l:libpreloader-1.5.16.so \
  -llog -ldl -landroid
"$STRIP" --strip-all "$ROOT/dist/libmusicmod.so"
python3 "$ROOT/tools/verify_ui.py" --root "$ROOT" --version "$VERSION" --built --record-build
ls -l "$ROOT/dist/libmusicmod.so" "$ROOT/dist/classes.dex" "$ROOT/assets/ui.dex"
