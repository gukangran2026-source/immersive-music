#!/bin/sh
# Compile the native Android View UI (ui_shell/java) into assets/ui.dex and deps/ui-classes.jar.
# No HTML / WebView involved.
# Required env: D8_JAR, ANDROID_JAR. JAVA_HOME is optional (javac/java/jar from PATH otherwise).
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
if [ -n "${JAVA_HOME:-}" ]; then
  JAVAC="$JAVA_HOME/bin/javac"
  JAVA="$JAVA_HOME/bin/java"
  JAR="$JAVA_HOME/bin/jar"
else
  JAVAC=javac
  JAVA=java
  JAR=jar
fi
D8_JAR=${D8_JAR:?set D8_JAR to r8.jar}
ANDROID_JAR=${ANDROID_JAR:?set ANDROID_JAR to android.jar}
cd "$ROOT"
OUT="$ROOT/build/ui_dex"
rm -rf "$OUT"
mkdir -p "$OUT/stub-classes" "$OUT/app-classes" "$ROOT/assets" "$ROOT/deps"
echo "[1/4] compile stubs"
"$JAVAC" -encoding UTF-8 --release 8 -Xlint:-options -nowarn \
  -classpath "$ANDROID_JAR" -d "$OUT/stub-classes" \
  $(find ui_shell/stubs -name '*.java' | sort)
echo "[2/4] compile ui classes"
"$JAVAC" -encoding UTF-8 --release 8 -Xlint:-options -nowarn -implicit:none \
  -classpath "$ANDROID_JAR:$OUT/stub-classes" -d "$OUT/app-classes" \
  $(find ui_shell/java -name '*.java' | sort)
echo "[3/4] d8"
"$JAVA" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --release --min-api 26 --lib "$ANDROID_JAR" --classpath "$OUT/stub-classes" \
  --output "$OUT" $(find build/ui_dex/app-classes -name '*.class' | sort)
echo "[4/4] install assets/ui.dex + deps/ui-classes.jar"
cp -f "$OUT/classes.dex" "$ROOT/assets/ui.dex"
rm -f "$ROOT/deps/ui-classes.jar"
( cd "$OUT/app-classes" && "$JAR" cf "$ROOT/deps/ui-classes.jar" . )
ls -l "$ROOT/assets/ui.dex" "$ROOT/deps/ui-classes.jar"
