#!/bin/sh
# 6.5.6: 夜航电台原声 Android View UI + 统一账号中心 + 16 档逐像素几何（优化光晕）/极简小面板 + new Java backend + C++ host.
set -eu
ROOT=$(cd "$(dirname "$0")" && pwd)
if [ -n "${JAVA_HOME:-}" ]; then JAVAC="$JAVA_HOME/bin/javac"; JAVA="$JAVA_HOME/bin/java"; JAR="$JAVA_HOME/bin/jar"; else JAVAC=javac; JAVA=java; JAR=jar; fi
D8_JAR=${D8_JAR:?set D8_JAR to r8.jar}
ANDROID_JAR=${ANDROID_JAR:?set ANDROID_JAR to android.jar}
SYSROOT=${SYSROOT:-${NDK_SYSROOT:-}}
if [ -z "$SYSROOT" ]; then echo "set SYSROOT/NDK_SYSROOT" >&2; exit 1; fi
UI_CLASSES=${UI_CLASSES:-$ROOT/deps/ui-classes.jar}
PRELOADER=${PRELOADER:-$ROOT/deps/preloader}
FMT=${FMT:-$ROOT/deps/fmt}
CC=${CC:-clang++}
STRIP=${STRIP:-llvm-strip}
UNWIND=${UNWIND:-$SYSROOT/usr/lib/aarch64-linux-android/libunwind.a}
if [ ! -f "$UNWIND" ]; then
  UNWIND=$(ls "$SYSROOT"/../lib/clang/*/lib/linux/aarch64/libunwind.a 2>/dev/null | head -1)
fi
if [ -z "$UNWIND" ] || [ ! -f "$UNWIND" ]; then echo "libunwind.a not found" >&2; exit 1; fi
TARGET=${TARGET:-aarch64-linux-android26}
# Refresh the native UI dex + its class jar before compiling the Java backend.
sh "$ROOT/tools/build_ui_dex.sh"
rm -rf "$ROOT/build/classes" "$ROOT/build/dex"
mkdir -p "$ROOT/build/classes" "$ROOT/build/dex" "$ROOT/build/stubs" "$ROOT/dist"
"$JAVAC" -source 8 -target 8 -d "$ROOT/build/stubs" \
  "$ROOT/src/java/org/json/JSONObject.java" "$ROOT/src/java/org/json/JSONArray.java"
"$JAR" cf "$ROOT/build/stubs.jar" -C "$ROOT/build/stubs" .
"$JAVAC" -source 8 -target 8 -classpath "$ANDROID_JAR:$UI_CLASSES:$ROOT/build/stubs:$ROOT/deps/androidx-webkit.jar" \
  -d "$ROOT/build/classes" \
  "$ROOT/src/java/com/immersive/rewrite/World.java" \
  "$ROOT/src/java/com/immersive/rewrite/MusicHttp.java" \
  "$ROOT/src/java/com/immersive/rewrite/AccountStore.java" \
  "$ROOT/src/java/com/immersive/rewrite/Backend.java"
"$JAVA" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --release --lib "$ANDROID_JAR" --lib "$ROOT/build/stubs.jar" --min-api 26 \
  --output "$ROOT/build/dex" \
  $(find "$ROOT/build/classes/com/immersive/rewrite" -name '*.class') "$ROOT/deps/androidx-webkit.jar"
cp -f "$ROOT/build/dex/classes.dex" "$ROOT/dist/classes.dex"
CLANG_RES=$(ls -d "$SYSROOT"/../lib/clang/* 2>/dev/null | head -1)
if [ -z "$CLANG_RES" ]; then echo "clang resource dir not found" >&2; exit 1; fi
"$CC" --target="$TARGET" --sysroot="$SYSROOT" -std=c++20 -Os -fPIC \
  -resource-dir "$CLANG_RES" -rtlib=compiler-rt -fuse-ld=lld -nostdlib++ \
  -fvisibility=hidden -fexceptions -DFMT_HEADER_ONLY=1 \
  -I "$PRELOADER/include" -I "$FMT/include" -I "$ROOT/src" \
  -isystem "$SYSROOT/usr/include/c++/v1" -nostdinc++ -shared \
  -Wl,--threads=1 -Wl,-soname,libmusicmod.so -Wl,--build-id=none -Wl,-z,noexecstack -Wl,--gc-sections \
  -Wl,--exclude-libs,ALL -o "$ROOT/dist/libmusicmod.so" \
  "$ROOT/src/host.cpp" "$ROOT/src/JavaBridge.cpp" \
  "$ROOT/src/WorldMesh.cpp" "$ROOT/src/FontPick.cpp" \
  "$SYSROOT/usr/lib/aarch64-linux-android/libc++_static.a" \
  "$SYSROOT/usr/lib/aarch64-linux-android/libc++abi.a" \
  "$UNWIND" \
  -llog -ldl -landroid
"$STRIP" --strip-all "$ROOT/dist/libmusicmod.so"
ls -l "$ROOT/dist/libmusicmod.so" "$ROOT/dist/classes.dex" "$ROOT/assets/ui.dex"
