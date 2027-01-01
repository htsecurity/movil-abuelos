#!/usr/bin/env bash
# PREGUNTAR's real AskListener on a plain JVM, against a recognizer that fails as the Google app does
# without the offline Spanish pack (tools/ask_listener). Needs the SDK's android.jar, no device.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$BREW/share/android-commandlinetools}}"
JAR="$SDK/platforms/android-36/android.jar"
SRC="src/org/abueloos/os"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
JAVAC=(javac -encoding UTF-8 --release 11 -nowarn -XDsuppressNotes -Xlint:-options)
STANDINS=()
while IFS= read -r f; do STANDINS+=("$f"); done < <(find tools/ask_listener/standins -name '*.java')
"${JAVAC[@]}" -cp "$JAR" -d "$out/android" "${STANDINS[@]}"
# AskWeb is here only for its tag.
mkdir -p "$out/src/org/abueloos/os"
printf 'package org.abueloos.os;\nfinal class AskWeb { static final String TAG = "AbueloAsk"; }\n' > "$out/src/org/abueloos/os/AskWeb.java"
"${JAVAC[@]}" -cp "$out/android:$JAR" -d "$out/app" "$out/src/org/abueloos/os/AskWeb.java" \
  "$SRC/AskListener.java" "$SRC/MicBusy.java" "$SRC/Language.java" tools/AskListenerSelfTest.java
java -Dstdout.encoding=UTF-8 -cp "$out/app:$out/android:$JAR" org.abueloos.os.AskListenerSelfTest
