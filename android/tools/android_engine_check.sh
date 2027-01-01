#!/usr/bin/env bash
# Android and the computer do not have the same engine for regular expressions: a pattern that Java accepts here can
# close the app there. On a running emulator, this loads every class of the app that holds a Pattern and runs
# StrangerTextSelfTest with it, in some minutes. Nothing is installed and no data of the emulator is touched.
# Run it before each release:
#   bash android/build.sh && bash android/tools/android_engine_check.sh emulator-5554
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$BREW/share/android-commandlinetools}}"
JAR="$SDK/platforms/android-36/android.jar"
D8="$SDK/build-tools/35.0.0/d8"
ADB="$(command -v adb || echo "$SDK/platform-tools/adb")"
SERIAL="${1:-${ANDROID_SERIAL:-}}"
case "$SERIAL" in
  emulator-*) ;;
  *) echo "usage: $0 emulator-5554  (an emulator, never a phone)"; exit 1 ;;
esac
[ "$("$ADB" -s "$SERIAL" get-state 2>/dev/null)" = device ] || { echo "$SERIAL is not running"; exit 1; }
APK=build/with-dex.apk
[ -f "$APK" ] && [ -d build/classes ] || { echo "run bash build.sh first"; exit 1; }
if [ -n "$(find src -name '*.java' -newer "$APK" -print -quit)" ]; then echo "the build is older than the code: run bash build.sh"; exit 1; fi

OUT="build/android-engine-check"
DEVICE=/data/local/tmp/abueloos-engine-check
rm -rf "$OUT" && mkdir -p "$OUT/classes"
CLASSES="$(python3 -I tools/patterns_of_the_app.py "$OUT/PatternsOfTheApp.java")"
javac -encoding UTF-8 --release 11 -nowarn -Xlint:-options -classpath "$JAR:build/classes" -d "$OUT/classes" \
  tools/AndroidEngineCheck.java tools/StrangerTextSelfTest.java "$OUT/PatternsOfTheApp.java"
"$D8" --min-api 28 --lib "$JAR" --classpath build/classes --output "$OUT/check.jar" $(find "$OUT/classes" -name '*.class')

trap '"$ADB" -s "$SERIAL" shell rm -rf "$DEVICE"' EXIT
"$ADB" -s "$SERIAL" shell "rm -rf $DEVICE && mkdir -p $DEVICE"
"$ADB" -s "$SERIAL" push "$APK" "$DEVICE/app.apk" >/dev/null
"$ADB" -s "$SERIAL" push "$OUT/check.jar" "$DEVICE/check.jar" >/dev/null
"$ADB" -s "$SERIAL" shell "CLASSPATH=$DEVICE/app.apk:$DEVICE/check.jar app_process / org.abueloos.os.AndroidEngineCheck $CLASSES" | tee "$OUT/result.txt"
# The end is looked for: whatever stops it half way is a failure too.
grep -q "^a stranger's text:" "$OUT/result.txt" || { echo "FAIL: the check did not reach its end"; exit 1; }
