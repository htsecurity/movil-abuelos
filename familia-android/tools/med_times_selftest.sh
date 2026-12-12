#!/usr/bin/env bash
# Runs MedTimes (familia-android) on a plain JVM: one medicine at several times (times, repeats, limits, same-dose clashes).
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SRC="$(find "$HERE/src" -name MedTimes.java)"
OUT="$HERE/build/med-times-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -d "$OUT" "$SRC" "$HERE/tools/MedTimesSelfTest.java"
java -cp "$OUT" "$(sed -n 's/^package \(.*\);/\1/p' "$SRC").MedTimesSelfTest"
