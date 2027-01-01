#!/usr/bin/env bash
# Whole nights of medicines with the app's real alarms, store, sync and reminder screen on a plain
# JVM (tools/night_doses), and then the app broken one way at a time: every broken copy must be noticed.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$BREW/share/android-commandlinetools}}"
JAR="$SDK/platforms/android-36/android.jar"
OUT="build/night-doses-selftest"
JAVAC=(javac -encoding UTF-8 --release 11 -nowarn -XDsuppressNotes -Xlint:-options)
rm -rf "$OUT" && mkdir -p "$OUT"
python3 -I tools/night_doses/prepare.py "$OUT"
"${JAVAC[@]}" -cp "$JAR" -d "$OUT/real" "$OUT"/src/*.java
STANDINS=()
while IFS= read -r f; do STANDINS+=("$f"); done < <(find tools/night_doses/standins -name '*.java')
"${JAVAC[@]}" -cp "$OUT/real:$JAR" -d "$OUT/android" "${STANDINS[@]}"
"${JAVAC[@]}" -cp "$OUT/android:$OUT/real:$JAR" -d "$OUT/app" \
  tools/night_doses/app/*.java "$OUT"/screen/*.java tools/NightDosesSelfTest.java tools/AskNightSelfTest.java
java -Dstdout.encoding=UTF-8 -cp "$OUT/app:$OUT/android:$OUT/real:$JAR" org.abueloos.os.NightDosesSelfTest
python3 -I tools/night_doses_mutants.py "$OUT" "$JAR"
