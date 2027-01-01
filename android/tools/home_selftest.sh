#!/usr/bin/env bash
# Runs the home grid's pure-logic checks (tile order and pages) on a plain JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SDK="${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}"
JAR="$SDK/platforms/android-36/android.jar"
OUT="build/home-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
# Tile pulls in R and Android types: run build.sh first so build/gen/R.java exists.
# android.jar stubs are enough because no Android method runs.
[ -f build/gen/org/abueloos/os/R.java ] || { echo "run bash build.sh first"; exit 1; }
javac -encoding UTF-8 --release 11 -nowarn -classpath "$JAR:build/classes" -d "$OUT" -sourcepath src \
  src/org/abueloos/os/{Tile,Sheet,Language,ItalianTime}.java tools/HomeSelfTest.java build/gen/org/abueloos/os/R.java
java -cp "$OUT:$JAR:build/classes" org.abueloos.os.HomeSelfTest
